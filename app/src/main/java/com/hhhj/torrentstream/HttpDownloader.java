package com.hhhj.torrentstream;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * IDM-style HTTP/HTTPS downloader: probes Range support, splits the file
 * into chunks and downloads them with many parallel connections, with
 * per-chunk retry. Chunks are taken in order so playback can start early.
 */
public class HttpDownloader {

    public interface Listener {
        void onProbe(String fileName, long totalSize, boolean rangeSupported);
        void onError(String message);
    }

    private static final long CHUNK_SIZE = 4L * 1024 * 1024;
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36";

    private final String url;
    private final File saveDir;
    private final int threadCount;
    private final Listener listener;

    private volatile File targetFile;
    private volatile long totalSize = -1;
    private volatile boolean rangeSupported;
    private volatile boolean paused;
    private volatile boolean stopped;
    private volatile boolean finished;
    private boolean[] chunkDone;
    private int chunkCount;
    private final AtomicLong downloaded = new AtomicLong();
    private final AtomicInteger doneChunks = new AtomicInteger();
    private ExecutorService pool;

    public HttpDownloader(String url, File saveDir, int threadCount, Listener listener) {
        this.url = url;
        this.saveDir = saveDir;
        this.threadCount = Math.max(1, Math.min(32, threadCount));
        this.listener = listener;
    }

    public File targetFile() { return targetFile; }
    public long totalSize() { return totalSize; }
    public long downloaded() { return downloaded.get(); }
    public boolean isFinished() { return finished; }
    public boolean rangeSupported() { return rangeSupported; }
    public int activeThreads() { return threadCount; }

    public float progress() {
        if (totalSize <= 0) return 0f;
        return Math.min(1f, (float) downloaded.get() / (float) totalSize);
    }

    /** True when the chunk covering this offset is fully on disk. */
    public boolean isAvailable(long offset) {
        if (finished) return true;
        if (!rangeSupported) return offset < downloaded.get();
        if (chunkDone == null) return false;
        int idx = (int) (offset / CHUNK_SIZE);
        return idx < chunkDone.length && chunkDone[idx];
    }

    public void setPaused(boolean value) { paused = value; }
    public boolean isPaused() { return paused; }

    public void stop() {
        stopped = true;
        if (pool != null) pool.shutdownNow();
    }

    public void start() {
        Thread t = new Thread(this::run, "http-downloader");
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        try {
            probe();
            if (targetFile == null) return;
            if (rangeSupported && totalSize > 0) {
                downloadSegmented();
            } else {
                downloadSingle();
            }
            if (!stopped && (totalSize <= 0 || downloaded.get() >= totalSize)) {
                finished = true;
            }
        } catch (Exception e) {
            if (!stopped) listener.onError("HTTP 下载失败：" + e.getMessage());
        }
    }

    private HttpURLConnection open(String method) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept", "*/*");
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    private void probe() throws IOException {
        HttpURLConnection conn = open("GET");
        conn.setRequestProperty("Range", "bytes=0-0");
        int code = conn.getResponseCode();
        String fileName = fileNameFrom(conn);
        if (code == 206) {
            rangeSupported = true;
            String range = conn.getHeaderField("Content-Range");
            if (range != null && range.contains("/")) {
                try {
                    totalSize = Long.parseLong(range.substring(range.indexOf('/') + 1).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (code == 200) {
            rangeSupported = false;
            totalSize = conn.getContentLengthLong();
        } else {
            conn.disconnect();
            throw new IOException("服务器返回 HTTP " + code);
        }
        drainQuietly(conn);
        conn.disconnect();
        if (!saveDir.exists()) saveDir.mkdirs();
        targetFile = uniqueFile(new File(saveDir, sanitize(fileName)));
        listener.onProbe(targetFile.getName(), totalSize, rangeSupported);
    }

    private String fileNameFrom(HttpURLConnection conn) throws IOException {
        String disposition = conn.getHeaderField("Content-Disposition");
        if (disposition != null) {
            int idx = disposition.toLowerCase(Locale.US).indexOf("filename=");
            if (idx >= 0) {
                String name = disposition.substring(idx + 9).trim()
                        .replace("\"", "").replace("'", "");
                int semi = name.indexOf(';');
                if (semi >= 0) name = name.substring(0, semi);
                if (!name.isEmpty()) {
                    try {
                        return URLDecoder.decode(name, StandardCharsets.UTF_8.name());
                    } catch (Exception ignored) {
                        return name;
                    }
                }
            }
        }
        String path = new URL(url).getPath();
        String name = path.substring(path.lastIndexOf('/') + 1);
        try {
            name = URLDecoder.decode(name, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
        }
        if (name.isEmpty() || !name.contains(".")) name = "video.mp4";
        return name;
    }

    private static String sanitize(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static File uniqueFile(File file) {
        if (!file.exists()) return file;
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File candidate = new File(file.getParentFile(), base + " (" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return file;
    }

    private void downloadSegmented() throws Exception {
        chunkCount = (int) ((totalSize + CHUNK_SIZE - 1) / CHUNK_SIZE);
        chunkDone = new boolean[chunkCount];
        try (RandomAccessFile raf = new RandomAccessFile(targetFile, "rw")) {
            raf.setLength(totalSize);
        }
        ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < chunkCount; i++) queue.add(i);
        pool = Executors.newFixedThreadPool(threadCount);
        AtomicInteger failures = new AtomicInteger();
        for (int t = 0; t < threadCount; t++) {
            pool.execute(() -> {
                Integer idx;
                while (!stopped && (idx = queue.poll()) != null) {
                    boolean ok = downloadChunk(idx);
                    if (ok) {
                        chunkDone[idx] = true;
                        doneChunks.incrementAndGet();
                    } else if (!stopped) {
                        failures.incrementAndGet();
                        queue.add(idx); // retry later
                        sleepQuietly(1000);
                        if (failures.get() > chunkCount * 10 + 50) {
                            listener.onError("分段下载反复失败，服务器可能限速或链接已失效。");
                            stopped = true;
                        }
                    }
                }
            });
        }
        pool.shutdown();
        while (!pool.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS)) {
            if (stopped) {
                pool.shutdownNow();
                break;
            }
        }
    }

    private boolean downloadChunk(int idx) {
        long start = idx * CHUNK_SIZE;
        long end = Math.min(totalSize - 1, start + CHUNK_SIZE - 1);
        long expected = end - start + 1;
        for (int attempt = 0; attempt < 3 && !stopped; attempt++) {
            waitIfPaused();
            try {
                HttpURLConnection conn = open("GET");
                conn.setRequestProperty("Range", "bytes=" + start + "-" + end);
                int code = conn.getResponseCode();
                if (code != 206 && code != 200) {
                    conn.disconnect();
                    continue;
                }
                long written = 0;
                try (InputStream in = conn.getInputStream();
                     RandomAccessFile raf = new RandomAccessFile(targetFile, "rw")) {
                    raf.seek(start);
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (stopped) return false;
                        waitIfPaused();
                        raf.write(buf, 0, n);
                        written += n;
                        downloaded.addAndGet(n);
                    }
                } finally {
                    conn.disconnect();
                }
                if (written >= expected) return true;
                downloaded.addAndGet(-written);
            } catch (IOException e) {
                sleepQuietly(500);
            }
        }
        return false;
    }

    private void downloadSingle() throws IOException {
        HttpURLConnection conn = open("GET");
        int code = conn.getResponseCode();
        if (code != 200 && code != 206) {
            conn.disconnect();
            throw new IOException("服务器返回 HTTP " + code);
        }
        if (totalSize <= 0) totalSize = conn.getContentLengthLong();
        try (InputStream in = conn.getInputStream();
             RandomAccessFile raf = new RandomAccessFile(targetFile, "rw")) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (stopped) return;
                waitIfPaused();
                raf.write(buf, 0, n);
                downloaded.addAndGet(n);
            }
        } finally {
            conn.disconnect();
        }
    }

    private void waitIfPaused() {
        while (paused && !stopped) sleepQuietly(200);
    }

    private static void drainQuietly(HttpURLConnection conn) {
        try (InputStream in = conn.getInputStream()) {
            byte[] buf = new byte[4096];
            while (in.read(buf) > 0) {
                // discard probe body
            }
        } catch (IOException ignored) {
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
