package com.hhhj.torrentstream;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local HTTP server that serves a file which is still being downloaded.
 * Supports Range requests (seeking) and blocks a read until the torrent
 * piece covering that byte range has actually been downloaded.
 */
public class StreamServer {

    public interface PieceChecker {
        /** True when the piece covering this file offset is on disk. */
        boolean isAvailable(long fileOffset);
    }

    private final File file;
    private final long fileSize;
    private final PieceChecker checker;
    private final String contentType;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private volatile boolean running;

    public StreamServer(File file, long fileSize, PieceChecker checker) {
        this.file = file;
        this.fileSize = fileSize;
        this.checker = checker;
        this.contentType = guessContentType(file.getName());
    }

    public int start() throws IOException {
        serverSocket = new ServerSocket(0);
        pool = Executors.newCachedThreadPool();
        running = true;
        Thread acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    pool.execute(() -> handle(socket));
                } catch (IOException e) {
                    if (running) {
                        // transient accept error; keep serving
                    }
                }
            }
        }, "stream-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return serverSocket.getLocalPort();
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        if (pool != null) pool.shutdownNow();
    }

    private void handle(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(30000);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String requestLine = reader.readLine();
            if (requestLine == null) return;
            boolean headOnly = requestLine.startsWith("HEAD");
            long rangeStart = 0;
            long rangeEnd = fileSize - 1;
            boolean hasRange = false;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("range:")) {
                    String spec = line.substring(6).trim();
                    if (spec.startsWith("bytes=")) {
                        spec = spec.substring(6);
                        int dash = spec.indexOf('-');
                        if (dash >= 0) {
                            String a = spec.substring(0, dash).trim();
                            String b = spec.substring(dash + 1).trim();
                            try {
                                if (!a.isEmpty()) rangeStart = Long.parseLong(a);
                                if (!b.isEmpty()) rangeEnd = Long.parseLong(b);
                                hasRange = true;
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
            }
            if (rangeStart < 0) rangeStart = 0;
            if (rangeEnd >= fileSize) rangeEnd = fileSize - 1;
            if (rangeStart > rangeEnd) {
                writeHeaders(s.getOutputStream(), 416, 0, rangeStart, rangeEnd, false);
                return;
            }
            long length = rangeEnd - rangeStart + 1;
            OutputStream out = s.getOutputStream();
            writeHeaders(out, hasRange ? 206 : 200, length, rangeStart, rangeEnd, hasRange);
            if (headOnly) {
                out.flush();
                return;
            }
            streamBytes(out, rangeStart, rangeEnd);
        } catch (IOException ignored) {
            // player disconnected or seeked; normal
        }
    }

    private void writeHeaders(OutputStream out, int code, long length,
                              long start, long end, boolean hasRange) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code)
                .append(code == 206 ? " Partial Content" : code == 416 ? " Range Not Satisfiable" : " OK")
                .append("\r\n");
        sb.append("Content-Type: ").append(contentType).append("\r\n");
        sb.append("Accept-Ranges: bytes\r\n");
        sb.append("Content-Length: ").append(length).append("\r\n");
        if (hasRange) {
            sb.append("Content-Range: bytes ").append(start).append('-')
                    .append(end).append('/').append(fileSize).append("\r\n");
        }
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private void streamBytes(OutputStream out, long start, long end) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long pos = start;
        // Wait for the file to be created by libtorrent.
        long deadline = System.currentTimeMillis() + 180_000;
        while (!file.exists() && System.currentTimeMillis() < deadline) {
            sleepQuietly(200);
        }
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            while (pos <= end && running) {
                // Block until the piece covering pos is downloaded.
                long waitDeadline = System.currentTimeMillis() + 300_000;
                while (!checker.isAvailable(pos)) {
                    if (!running || System.currentTimeMillis() > waitDeadline) return;
                    sleepQuietly(200);
                }
                int toRead = (int) Math.min(buffer.length, end - pos + 1);
                raf.seek(pos);
                int read = raf.read(buffer, 0, toRead);
                if (read <= 0) {
                    sleepQuietly(200);
                    continue;
                }
                out.write(buffer, 0, read);
                out.flush();
                pos += read;
            }
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String guessContentType(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".avi")) return "video/x-msvideo";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".ts")) return "video/mp2t";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".flac")) return "audio/flac";
        return "application/octet-stream";
    }
}
