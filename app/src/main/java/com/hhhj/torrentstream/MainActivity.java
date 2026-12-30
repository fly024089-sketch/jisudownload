package com.hhhj.torrentstream;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.libtorrent4j.FileStorage;
import org.libtorrent4j.Priority;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;
import org.libtorrent4j.swig.settings_pack;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Multi-engine downloader + streamer:
 *  - Magnet links (auto-appended public trackers, DHT/PeX/LSD/uTP)
 *  - .torrent files and .torrent URLs
 *  - HTTP/HTTPS direct links with IDM-style multi-thread segmented download
 * Playback starts while downloading through a local HTTP Range server.
 * Intended for public / openly licensed content.
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN_TORRENT = 42;
    private static final String[] VIDEO_EXTS = {
            ".mp4", ".mkv", ".avi", ".mov", ".webm", ".m4v", ".ts", ".wmv", ".flv"
    };
    private static final String[] PUBLIC_TRACKERS = {
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://tracker.bittor.pw:1337/announce",
            "udp://public.popcorn-tracker.org:6969/announce",
            "udp://tracker.dler.org:6969/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://opentracker.i2p.rocks:6969/announce",
            "udp://tracker.moeking.me:6969/announce",
            "udp://tracker1.bt.moack.co.kr:80/announce",
            "udp://tracker.0x7c0.com:6969/announce",
            "udp://tracker-udp.gbitt.info:80/announce",
            "https://tracker.tamersunion.org:443/announce",
            "http://tracker.bt4g.com:2095/announce",
            "udp://tracker.srv00.com:6969/announce",
            "udp://tracker.zhuqiy.com:6969/announce",
            "udp://tracker.hifimarket.com:6969/announce",
            "udp://retracker01-msk-virt.corbina.net:80/announce",
            "http://tracker.openbittorrent.com:80/announce",
            "http://tracker.opentrackr.org:1337/announce",
            "https://tracker.opentrackr.org:443/announce",
            "http://tracker.torrent.eu.org:451/announce",
            "https://tracker.torrent.eu.org:443/announce",
            "http://tracker.dler.org:6969/announce",
            "https://tracker.dler.org:443/announce",
            "http://open.tracker.cl:1337/announce",
            "udp://open.tracker.cl:1337/announce",
            "http://tracker1.itzmx.com:8080/announce",
            "http://tracker2.itzmx.com:6961/announce",
            "http://tracker3.itzmx.com:6961/announce",
            "http://tracker4.itzmx.com:2710/announce",
            "udp://tracker.tiny-vps.com:6969/announce",
            "udp://tracker.zerobytes.xyz:1337/announce",
            "udp://tracker.gmi.gd:6969/announce",
            "udp://tracker.ipv6tracker.ru:6969/announce",
            "http://tracker.ipv6tracker.ru:80/announce",
            "udp://tracker.filemail.com:6969/announce",
            "udp://tracker.renfei.net:8080/announce",
            "http://tracker.renfei.net:8080/announce"
    };
    private static final int[] THREAD_CHOICES = {4, 8, 16, 32};

    private EditText input;
    private EditText searchInput;
    private LinearLayout searchResults;
    private EditText sourceNameInput;
    private EditText sourceUrlInput;
    private LinearLayout sourceList;
    private TextView statusView;
    private TextView statsView;
    private TextView fileListView;
    private TextView modeView;
    private ProgressBar progressBar;
    private Button pauseButton;
    private Button threadButton;
    private CheckBox trackerCheck;
    private CheckBox boostCheck;
    private SpeedGraphView speedGraph;
    private VideoView videoView;

    private final ExecutorService worker = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private SessionManager session;
    private volatile TorrentHandle handle;
    private volatile TorrentInfo torrentInfo;
    private volatile HttpDownloader httpDownloader;
    private volatile String currentMode = "";
    private volatile boolean paused;
    private volatile boolean playing;
    private int threadChoiceIndex = 2; // 16 threads
    private long lastDownloaded;
    private long lastSpeedTime;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    // ---------- UI ----------

private ScrollView pageSearch;
    private ScrollView pageDownload;
    private ScrollView pageSettings;
    private Button tabSearch;
    private Button tabDownload;
    private Button tabSettings;

    private android.graphics.drawable.GradientDrawable rounded(String color, int radiusDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(Color.parseColor(color));
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private void showPage(int index) {
        pageSearch.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        pageDownload.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        pageSettings.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        styleTab(tabSearch, index == 0);
        styleTab(tabDownload, index == 1);
        styleTab(tabSettings, index == 2);
    }

    private void styleTab(Button b, boolean active) {
        b.setBackground(rounded(active ? "#1D4E79" : "#161C23", 14));
        b.setTextColor(Color.parseColor(active ? "#FFFFFF" : "#8AA0B5"));
    }

    private EditText makeInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Color.parseColor("#5B6B7B"));
        e.setTextColor(Color.WHITE);
        e.setTextSize(15);
        e.setBackground(rounded("#1A212B", 14));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        return e;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0D1117"));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(6));
        TextView title = new TextView(this);
        title.setText("⚡ 极速下载");
        title.setTextColor(Color.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        header.addView(title, weightWrap());
        modeView = chip("就绪");
        header.addView(modeView);
        root.addView(header);

        // Pages container
        android.widget.FrameLayout pages = new android.widget.FrameLayout(this);
        root.addView(pages, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- Search page ----
        pageSearch = new ScrollView(this);
        LinearLayout searchContent = pageContent();
        pageSearch.addView(searchContent);
        pages.addView(pageSearch);

        TextView searchTitle = bigTitle("搜索资源");
        searchContent.addView(searchTitle);
        TextView searchHint = hintText("内置公开库 + 你添加的自定义索引，一起搜索。点结果直接开始下载。");
        searchContent.addView(searchHint, matchWrap());
        searchInput = makeInput("输入关键词，例如 Big Buck Bunny");
        searchInput.setSingleLine(true);
        searchContent.addView(searchInput, matchWrap());
        Button searchButton = primaryButton("🔍 搜索");
        searchButton.setOnClickListener(v -> searchArchive());
        searchContent.addView(searchButton, matchWrap());
        LinearLayout chips = row();
        for (String keyword : new String[]{"Big Buck Bunny", "Sintel", "documentary", "NASA"}) {
            Button c = makeButton(keyword);
            c.setTextSize(12);
            c.setOnClickListener(v -> {
                searchInput.setText(keyword);
                searchArchive();
            });
            chips.addView(c, weightWrap());
        }
        searchContent.addView(chips, matchWrap());
        searchResults = new LinearLayout(this);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        searchContent.addView(searchResults, matchWrap());

        // ---- Download page ----
        pageDownload = new ScrollView(this);
        LinearLayout downloadContent = pageContent();
        pageDownload.addView(downloadContent);
        pages.addView(pageDownload);

        downloadContent.addView(bigTitle("添加下载"));
        downloadContent.addView(hintText("粘贴磁力链接、种子链接、HTTP 直链或 40 位哈希，自动选择最快方式。"), matchWrap());
        input = makeInput("粘贴链接…");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2);
        input.setMaxLines(3);
        downloadContent.addView(input, matchWrap());
        Button startButton = primaryButton("🚀 开始下载");
        startButton.setOnClickListener(v -> startFromInput());
        downloadContent.addView(startButton, matchWrap());
        LinearLayout row1 = row();
        Button pasteButton = makeButton("📋 粘贴");
        pasteButton.setOnClickListener(v -> pasteFromClipboard());
        Button openButton = makeButton("📁 种子文件");
        openButton.setOnClickListener(v -> openTorrentPicker());
        pauseButton = makeButton("⏸ 暂停");
        pauseButton.setOnClickListener(v -> togglePause());
        row1.addView(pasteButton, weightWrap());
        row1.addView(openButton, weightWrap());
        row1.addView(pauseButton, weightWrap());
        downloadContent.addView(row1, matchWrap());

        LinearLayout task = card();
        task.addView(cardTitle("📥 当前任务"));
        statusView = new TextView(this);
        statusView.setText("就绪。搜索或粘贴链接开始下载，文件保存在应用下载目录。");
        statusView.setTextColor(Color.parseColor("#D6E4F0"));
        statusView.setTextSize(14);
        task.addView(statusView, matchWrap());
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        task.addView(progressBar, matchWrap());
        statsView = new TextView(this);
        statsView.setText("速度 — · 进度 — · 剩余 —");
        statsView.setTextColor(Color.parseColor("#8FD0FF"));
        statsView.setTextSize(13);
        task.addView(statsView, matchWrap());
        speedGraph = new SpeedGraphView(this);
        LinearLayout.LayoutParams graphParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
        graphParams.topMargin = dp(8);
        task.addView(speedGraph, graphParams);
        downloadContent.addView(task, matchWrap());

        LinearLayout files = card();
        files.addView(cardTitle("🎬 文件列表"));
        fileListView = new TextView(this);
        fileListView.setText("获取到种子信息后，这里会列出文件并自动选择最大的视频。");
        fileListView.setTextColor(Color.parseColor("#B9C9D9"));
        fileListView.setTextSize(13);
        files.addView(fileListView, matchWrap());
        downloadContent.addView(files, matchWrap());

        // ---- Settings page ----
        pageSettings = new ScrollView(this);
        LinearLayout settingsContent = pageContent();
        pageSettings.addView(settingsContent);
        pages.addView(pageSettings);

        settingsContent.addView(bigTitle("设置"));
        LinearLayout settings = card();
        settings.addView(cardTitle("⚙️ 加速设置"));
        threadButton = makeButton("HTTP 线程：16（点按切换）");
        threadButton.setOnClickListener(v -> {
            threadChoiceIndex = (threadChoiceIndex + 1) % THREAD_CHOICES.length;
            threadButton.setText("HTTP 线程：" + THREAD_CHOICES[threadChoiceIndex] + "（点按切换）");
        });
        settings.addView(threadButton, matchWrap());
        trackerCheck = makeCheck("磁力自动补公共 Tracker（强烈推荐）", true);
        boostCheck = makeCheck("极速模式：多连接 + DHT/uTP + 头尾优先", true);
        settings.addView(trackerCheck);
        settings.addView(boostCheck);
        settingsContent.addView(settings, matchWrap());

        LinearLayout custom = card();
        custom.addView(cardTitle("🧩 自定义索引库"));
        custom.addView(hintText("添加你自己的搜索接口：地址里用 {q} 代表关键词，接口返回 JSON 数组，每项含 title 与 magnet 或 url。例如 https://example.com/api/search?q={q}"), matchWrap());
        TextView presetHint = hintText("一键添加公开索引预设：");
        custom.addView(presetHint, matchWrap());
        LinearLayout presetRow = row();
        Button preset1 = makeButton("📚 Gutenberg 电子书");
        preset1.setOnClickListener(v -> addPresetSource("Gutenberg 电子书",
                "https://gutendex.com/books/?search={q}"));
        Button preset2 = makeButton("🖼 Openverse 图片");
        preset2.setOnClickListener(v -> addPresetSource("Openverse 图片",
                "https://api.openverse.org/v1/images/?q={q}&page_size=30"));
        presetRow.addView(preset1, weightWrap());
        presetRow.addView(preset2, weightWrap());
        custom.addView(presetRow, matchWrap());
        LinearLayout presetRow2 = row();
        Button preset3 = makeButton("🎵 Openverse 音频");
        preset3.setOnClickListener(v -> addPresetSource("Openverse 音频",
                "https://api.openverse.org/v1/audio/?q={q}&page_size=30"));
        presetRow2.addView(preset3, weightWrap());
        custom.addView(presetRow2, matchWrap());
        sourceNameInput = makeInput("索引名称，例如：我的资源站");
        sourceNameInput.setSingleLine(true);
        custom.addView(sourceNameInput, matchWrap());
        sourceUrlInput = makeInput("接口地址，含 {q}");
        sourceUrlInput.setSingleLine(true);
        custom.addView(sourceUrlInput, matchWrap());
        Button addSourceButton = primaryButton("➕ 添加索引");
        addSourceButton.setOnClickListener(v -> addCustomSource());
        custom.addView(addSourceButton, matchWrap());
        sourceList = new LinearLayout(this);
        sourceList.setOrientation(LinearLayout.VERTICAL);
        custom.addView(sourceList, matchWrap());
        settingsContent.addView(custom, matchWrap());

        LinearLayout engines = card();
        engines.addView(cardTitle("🧩 下载引擎"));
        TextView engineText = new TextView(this);
        engineText.setText("• BitTorrent：libtorrent，DHT / PeX / LSD / uTP / UPnP"
                + "\n• 磁力增强：自动补 40+ 公共 Tracker（含 HTTP/TCP）"
                + "\n• HTTP 直链：IDM 式多线程分段，4-32 线程"
                + "\n• 仅用于公开/授权内容");
        engineText.setTextColor(Color.parseColor("#B9C9D9"));
        engineText.setTextSize(13);
        engines.addView(engineText, matchWrap());
        settingsContent.addView(engines, matchWrap());

        // Bottom navigation
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.parseColor("#11161D"));
        nav.setPadding(dp(10), dp(8), dp(10), dp(10));
        tabSearch = makeButton("🔍 搜索");
        tabDownload = makeButton("⬇ 下载");
        tabSettings = makeButton("⚙ 设置");
        tabSearch.setOnClickListener(v -> showPage(0));
        tabDownload.setOnClickListener(v -> showPage(1));
        tabSettings.setOnClickListener(v -> showPage(2));
        nav.addView(tabSearch, weightWrap());
        nav.addView(tabDownload, weightWrap());
        nav.addView(tabSettings, weightWrap());
        root.addView(nav);

        setContentView(root);
        refreshSourceList();
        showPage(0);
    }

    private LinearLayout pageContent() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(8), dp(16), dp(20));
        return c;
    }

    private TextView bigTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(19);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView hintText(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.parseColor("#9FB3C8"));
        t.setTextSize(13);
        return t;
    }

    private Button primaryButton(String text) {
        Button b = makeButton(text);
        b.setBackground(rounded("#1D6FB8", 14));
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setMinHeight(dp(52));
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded("#161C23", 16));
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        return c;
    }

    private TextView cardTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView chip(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.parseColor("#8FD0FF"));
        t.setTextSize(12);
        t.setBackground(rounded("#1D2A3A", 12));
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        return t;
    }

    private CheckBox makeCheck(String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(Color.parseColor("#D6E4F0"));
        cb.setTextSize(13);
        cb.setChecked(checked);
        return cb;
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setMinHeight(dp(48));
        b.setBackground(rounded("#232D38", 14));
        b.setTextColor(Color.parseColor("#E6EEF6"));
        return b;
    }

    private LinearLayout.LayoutParams matchWrap() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(8);
        return p;
    }

    private LinearLayout.LayoutParams weightWrap() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMarginEnd(dp(8));
        return p;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ---------- input routing ----------

    private void startFromInput() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            toast("先粘贴链接");
            return;
        }
        route(text);
    }

    private void route(String text) {
        ui.post(() -> showPage(1));
        String lower = text.toLowerCase(Locale.US);
        resetTaskUi();
        if (lower.startsWith("magnet:")) {
            setMode("磁力 · BitTorrent");
            startMagnet(text);
        } else if (lower.startsWith("http://") || lower.startsWith("https://")) {
            if (lower.contains(".torrent")) {
                setMode("种子链接 · BitTorrent");
                startTorrentUrl(text);
            } else {
                setMode("HTTP 直链 · 多线程");
                startHttp(text);
            }
        } else if (lower.matches("[0-9a-f]{40}") || lower.matches("[0-9a-f]{64}")) {
            setMode("哈希 · BitTorrent");
            startMagnet("magnet:?xt=urn:btih:" + text);
        } else {
            toast("无法识别的链接，支持磁力、种子链接、HTTP 直链或 40 位哈希");
        }
    }

    private void resetTaskUi() {
        playing = false;
        paused = false;
        pauseButton.setText("⏸ 暂停");
        progressBar.setProgress(0);
        speedGraph.clear();
        lastDownloaded = 0;
        lastSpeedTime = System.currentTimeMillis();
        if (httpDownloader != null) {
            httpDownloader.stop();
            httpDownloader = null;
        }
    }

    private void setMode(String mode) {
        currentMode = mode;
        ui.post(() -> modeView.setText(mode));
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence text = clip.getItemAt(0).coerceToText(this);
                if (text != null) {
                    input.setText(text.toString().trim());
                    return;
                }
            }
        }
        toast("剪贴板是空的");
    }

    private void openTorrentPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/x-bittorrent", "application/octet-stream"});
        startActivityForResult(intent, REQ_OPEN_TORRENT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN_TORRENT && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            resetTaskUi();
            setMode("种子文件 · BitTorrent");
            startTorrentUri(data.getData());
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        if ("magnet".equals(uri.getScheme())) {
            input.setText(uri.toString());
            route(uri.toString());
        } else {
            resetTaskUi();
            setMode("种子文件 · BitTorrent");
            startTorrentUri(uri);
        }
    }

    // ---------- BitTorrent engine ----------

    private File saveDir() {
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        File dir = new File(base, "downloads");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private synchronized SessionManager ensureSession() {
        if (session == null) {
            session = new SessionManager();
            session.start();
            applyBoostSettings(session);
        }
        return session;
    }

    private void applyBoostSettings(SessionManager sm) {
        boolean boost = boostCheck == null || boostCheck.isChecked();
        try {
            SettingsPack pack = new SettingsPack();
            pack.setEnableDht(true);
            pack.setEnableLsd(true);
            pack.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true);
            pack.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true);
            pack.setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), true);
            pack.setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), true);
            pack.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true);
            pack.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true);
            pack.setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), boost);
            pack.setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), false);
            pack.setInteger(settings_pack.int_types.connections_limit.swigValue(), boost ? 800 : 200);
            pack.setInteger(settings_pack.int_types.active_downloads.swigValue(), 10);
            pack.setInteger(settings_pack.int_types.active_limit.swigValue(), 20);
            pack.setInteger(settings_pack.int_types.max_peerlist_size.swigValue(), boost ? 4000 : 1000);
            pack.setInteger(settings_pack.int_types.connection_speed.swigValue(), boost ? 200 : 50);
            pack.setInteger(settings_pack.int_types.peer_connect_timeout.swigValue(), 10);
            pack.setInteger(settings_pack.int_types.request_timeout.swigValue(), 30);
            pack.setInteger(settings_pack.int_types.torrent_connect_boost.swigValue(), boost ? 200 : 50);
            pack.setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), boost ? 4000 : 1500);
            pack.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), boost ? 32 : 8);
            pack.setInteger(settings_pack.int_types.send_buffer_watermark.swigValue(), 2 * 1024 * 1024);
            pack.setInteger(settings_pack.int_types.recv_socket_buffer_size.swigValue(), 2 * 1024 * 1024);
            pack.setInteger(settings_pack.int_types.send_socket_buffer_size.swigValue(), 2 * 1024 * 1024);
            pack.setString(settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                    "router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,dht.libtorrent.org:25401,router.bitcomet.com:6881,dht.aelitis.com:6881,router.silotis.us:6881,dht.openbittorrent.com:6881");
            sm.applySettings(pack);
            sm.maxConnections(boost ? 800 : 200);
            sm.maxActiveDownloads(10);
            sm.downloadRateLimit(0);
            sm.uploadRateLimit(boost ? 2 * 1024 * 1024 : 0);
            sm.startDht();
        } catch (Exception ignored) {
            // settings are best-effort; defaults still work
        }
    }

    private String enhanceMagnet(String magnet) {
        if (trackerCheck != null && !trackerCheck.isChecked()) return magnet;
        StringBuilder sb = new StringBuilder(magnet.trim());
        String lower = magnet.toLowerCase(Locale.US);
        for (String tracker : PUBLIC_TRACKERS) {
            if (lower.contains(tracker.toLowerCase(Locale.US))) continue;
            try {
                sb.append("&tr=").append(URLEncoder.encode(tracker, StandardCharsets.UTF_8.name()));
            } catch (Exception ignored) {
            }
        }
        return sb.toString();
    }

    private void startMagnet(String magnet) {
        setStatus("正在连接 Tracker 与 DHT 网络，寻找做种者…");
        worker.execute(() -> {
            try {
                SessionManager sm = ensureSession();
                applyBoostSettings(sm);
                String enhanced = enhanceMagnet(magnet);
                String hashCheck = extractInfoHash(magnet);
                if (hashCheck == null || hashCheck.length() != 40) {
                    // Base32 / v2 hashes: fetch metadata first, then add as torrent.
                    byte[] metadata = sm.fetchMagnet(enhanced, 600, saveDir());
                    if (metadata == null) {
                        setStatus("获取元数据超时：这个种子可能已经没人做种了。");
                        return;
                    }
                    startTorrentInfo(TorrentInfo.bdecode(metadata));
                    return;
                }
                sm.download(enhanced, saveDir(), TorrentFlags.SEQUENTIAL_DOWNLOAD);
                // Find the handle by polling session torrents via metadata wait:
                // parse info-hash from magnet for lookup.
                String hash = extractInfoHash(magnet);
                TorrentHandle th = waitForHandle(sm, hash);
                if (th == null) {
                    setStatus("任务添加失败：磁力链接格式可能不正确。");
                    return;
                }
                handle = th;
                waitForMetadataAndPlay(th);
            } catch (Exception e) {
                setStatus("磁力任务启动失败：" + e.getMessage());
            }
        });
    }

    private String extractInfoHash(String magnet) {
        String lower = magnet.toLowerCase(Locale.US);
        int idx = lower.indexOf("urn:btih:");
        if (idx < 0) return null;
        String rest = magnet.substring(idx + 9);
        int end = rest.indexOf('&');
        if (end >= 0) rest = rest.substring(0, end);
        return rest.trim();
    }

    private TorrentHandle waitForHandle(SessionManager sm, String hashHex) throws Exception {
        if (hashHex == null || hashHex.length() != 40) {
            // Fallback: give the session a moment; caller handles null.
            Thread.sleep(1000);
            return null;
        }
        org.libtorrent4j.Sha1Hash sha1 = org.libtorrent4j.Sha1Hash.parseHex(hashHex);
        for (int i = 0; i < 50; i++) {
            TorrentHandle th = sm.find(sha1);
            if (th != null && th.isValid()) return th;
            Thread.sleep(200);
        }
        return null;
    }

    private void waitForMetadataAndPlay(TorrentHandle th) throws Exception {
        long deadline = System.currentTimeMillis() + 600_000;
        long lastReport = 0;
        long lastAnnounce = 0;
        while (System.currentTimeMillis() < deadline) {
            TorrentStatus st = th.status();
            if (st != null && st.hasMetadata()) {
                TorrentInfo ti = th.torrentFile();
                if (ti != null && ti.isValid()) {
                    torrentInfo = ti;
                    setupTorrentStreaming(th, ti);
                    return;
                }
            }
            long now = System.currentTimeMillis();
            if (now - lastAnnounce > 15000) {
                lastAnnounce = now;
                try {
                    th.forceReannounce();
                    th.forceDHTAnnounce();
                } catch (Exception ignored) {
                }
            }
            if (now - lastReport > 2000) {
                lastReport = now;
                int peers = st != null ? st.numPeers() : 0;
                int seeds = st != null ? st.numSeeds() : 0;
                long dht = session != null ? session.dhtNodes() : 0;
                setStatus("正在获取种子元数据… 已连接节点 " + peers + " · 做种 " + seeds
                        + " · DHT 节点 " + dht + "\n（冷门种子可能需要几分钟；换 Wi-Fi 或开代理节点可能更快）");
                ui.post(() -> statsView.setText("找节点中 · 节点 " + peers + " · DHT " + dht));
            }
            Thread.sleep(500);
        }
        setStatus("获取元数据超时（10 分钟）：这个种子可能已经没人做种了，换一个热门的试试。");
    }

    private void startTorrentUrl(String url) {
        setStatus("正在下载种子文件…");
        worker.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                try (InputStream in = conn.getInputStream()) {
                    byte[] data = readAll(in);
                    TorrentInfo ti = new TorrentInfo(data);
                    startTorrentInfo(ti);
                } finally {
                    conn.disconnect();
                }
            } catch (Exception e) {
                setStatus("种子链接下载失败：" + e.getMessage());
            }
        });
    }

    private void startTorrentUri(Uri uri) {
        setStatus("正在读取种子文件…");
        worker.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IllegalStateException("无法打开文件");
                TorrentInfo ti = new TorrentInfo(readAll(in));
                startTorrentInfo(ti);
            } catch (Exception e) {
                setStatus("种子文件读取失败：" + e.getMessage());
            }
        });
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private void startTorrentInfo(TorrentInfo ti) throws Exception {
        SessionManager sm = ensureSession();
        applyBoostSettings(sm);
        torrentInfo = ti;
        sm.download(ti, saveDir());
        TorrentHandle th = null;
        for (int i = 0; i < 50 && th == null; i++) {
            th = sm.find(ti.infoHash());
            if (th == null) Thread.sleep(200);
        }
        if (th == null) {
            setStatus("任务添加失败，请重试。");
            return;
        }
        handle = th;
        // Add public trackers to torrent-file tasks too.
        if (trackerCheck == null || trackerCheck.isChecked()) {
            for (String tracker : PUBLIC_TRACKERS) {
                try {
                    th.addTracker(new org.libtorrent4j.AnnounceEntry(tracker));
                } catch (Exception ignored) {
                }
            }
            th.forceReannounce();
        }
        setupTorrentStreaming(th, ti);
    }

    private void setupTorrentStreaming(TorrentHandle th, TorrentInfo ti) throws Exception {
        FileStorage files = ti.files();
        int selected = pickVideoFile(files);
        String fileName = files.fileName(selected);
        long fileSize = files.fileSize(selected);
        showFileList(files, selected);
        setStatus("已获取元数据：" + ti.name() + "\n将播放：" + fileName
                + "（" + formatSize(fileSize) + "），正在高速连接做种者…");

        th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD);
        int firstPiece = files.pieceIndexAtFile(selected);
        int lastPiece = files.lastPieceIndexAtFile(selected);
        th.setSequentialRange(firstPiece, lastPiece);
        for (int i = 0; i < files.numFiles(); i++) {
            th.filePriority(i, i == selected ? Priority.TOP_PRIORITY : Priority.IGNORE);
        }
        for (int p = firstPiece; p <= Math.min(firstPiece + 31, lastPiece); p++) {
            th.piecePriority(p, Priority.TOP_PRIORITY);
            th.setPieceDeadline(p, 1000);
        }
        for (int p = Math.max(lastPiece - 7, firstPiece); p <= lastPiece; p++) {
            th.piecePriority(p, Priority.TOP_PRIORITY);
            th.setPieceDeadline(p, 2000);
        }
        th.resume();
        th.forceReannounce();
        th.forceDHTAnnounce();

        File target = new File(saveDir(), files.filePath(selected));
        final long fileOffset = files.fileOffset(selected);
        final int pieceLength = ti.pieceLength();
        StreamServer server = new StreamServer(target, fileSize, offset -> {
            TorrentHandle h = handle;
            if (h == null || !h.isValid()) return false;
            TorrentStatus st = h.status();
            if (st != null && st.isFinished()) return true;
            int piece = (int) ((fileOffset + offset) / pieceLength);
            return h.havePiece(piece);
        });
        int port = server.start();
        String streamUrl = "http://127.0.0.1:" + port + "/video";
        startTorrentStatusLoop(fileName, fileSize);

        worker.execute(() -> {
            long deadline = System.currentTimeMillis() + 600_000;
            while (System.currentTimeMillis() < deadline) {
                TorrentHandle h = handle;
                if (h != null && h.isValid()
                        && h.havePiece(firstPiece)
                        && (lastPiece <= firstPiece || h.havePiece(Math.min(firstPiece + 1, lastPiece)))) {
                    break;
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
            }
            ui.post(() -> startPlayback(streamUrl));
        });
    }

    private int pickVideoFile(FileStorage files) {
        int bestVideo = -1;
        long bestVideoSize = -1;
        int bestAny = 0;
        long bestAnySize = -1;
        for (int i = 0; i < files.numFiles(); i++) {
            if (files.padFileAt(i)) continue;
            long size = files.fileSize(i);
            if (size > bestAnySize) {
                bestAnySize = size;
                bestAny = i;
            }
            String name = files.fileName(i).toLowerCase(Locale.US);
            for (String ext : VIDEO_EXTS) {
                if (name.endsWith(ext) && size > bestVideoSize) {
                    bestVideoSize = size;
                    bestVideo = i;
                }
            }
        }
        return bestVideo >= 0 ? bestVideo : bestAny;
    }

    private void showFileList(FileStorage files, int selected) {
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (int i = 0; i < files.numFiles() && shown < 30; i++) {
            if (files.padFileAt(i)) continue;
            sb.append(i == selected ? "▶ " : "· ")
                    .append(files.fileName(i))
                    .append("  (").append(formatSize(files.fileSize(i))).append(")\n");
            shown++;
        }
        if (files.numFiles() > shown) {
            sb.append("… 共 ").append(files.numFiles()).append(" 个文件");
        }
        String text = sb.toString().trim();
        ui.post(() -> fileListView.setText(text));
    }

    // ---------- HTTP engine ----------

    private void startHttp(String url) {
        int threads = THREAD_CHOICES[threadChoiceIndex];
        setStatus("正在探测直链（" + threads + " 线程分段下载）…");
        HttpDownloader downloader = new HttpDownloader(url, saveDir(), threads,
                new HttpDownloader.Listener() {
                    @Override
                    public void onProbe(String fileName, long totalSize, boolean rangeSupported) {
                        ui.post(() -> {
                            fileListView.setText("▶ " + fileName + "  ("
                                    + (totalSize > 0 ? formatSize(totalSize) : "大小未知") + ")"
                                    + (rangeSupported ? "\n服务器支持分段，" + threads + " 线程并发加速中"
                                                      : "\n服务器不支持分段，单线程下载中"));
                            setStatus("正在下载：" + fileName);
                        });
                        worker.execute(() -> {
                            // Wait for first chunk(s), then play.
                            long deadline = System.currentTimeMillis() + 600_000;
                            while (System.currentTimeMillis() < deadline) {
                                HttpDownloader d = httpDownloader;
                                if (d == null) return;
                                if (d.isAvailable(0) && d.targetFile() != null) break;
                                try {
                                    Thread.sleep(500);
                                } catch (InterruptedException e) {
                                    return;
                                }
                            }
                            HttpDownloader d = httpDownloader;
                            if (d == null || d.targetFile() == null) return;
                            long size = d.totalSize() > 0 ? d.totalSize() : d.downloaded();
                            try {
                                StreamServer server = new StreamServer(
                                        d.targetFile(), size, d::isAvailable);
                                int port = server.start();
                                ui.post(() -> startPlayback("http://127.0.0.1:" + port + "/video"));
                            } catch (Exception e) {
                                setStatus("本地播放服务启动失败：" + e.getMessage());
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        setStatus(message);
                    }
                });
        httpDownloader = downloader;
        downloader.start();
        startHttpStatusLoop();
    }

    // ---------- public resource search (Internet Archive) ----------

    private void searchArchive() {
        String query = searchInput.getText().toString().trim();
        if (query.isEmpty()) {
            toast("先输入搜索关键词");
            return;
        }
        setMode("公开资源搜索");
        setStatus("正在搜索公开资源库：" + query);
        ui.post(() -> searchResults.removeAllViews());
        worker.execute(() -> {
            try {
                String q = URLEncoder.encode(
                        "(" + query + ") AND mediatype:(movies OR audio OR texts)", StandardCharsets.UTF_8.name());
                String url = "https://archive.org/advancedsearch.php?q=" + q
                        + "&fl[]=identifier&fl[]=title&fl[]=downloads&fl[]=year"
                        + "&sort[]=downloads+desc&rows=50&page=1&output=json";
                String json = httpGet(url);
                org.json.JSONObject root = new org.json.JSONObject(json);
                org.json.JSONArray docs = root.getJSONObject("response").getJSONArray("docs");
                if (docs.length() == 0) {
                    setStatus("没有搜到结果，换个关键词试试（英文名更容易搜到）。");
                    return;
                }
                setStatus("搜到 " + docs.length() + " 个结果，点任意一条直接下载。");
                for (int i = 0; i < docs.length(); i++) {
                    org.json.JSONObject doc = docs.getJSONObject(i);
                    String identifier = doc.optString("identifier");
                    String title = doc.optString("title", identifier);
                    long downloads = doc.optLong("downloads");
                    String year = doc.optString("year");
                    ui.post(() -> {
                        Button b = makeButton("🎬 " + title
                                + (year.isEmpty() ? "" : " (" + year + ")")
                                + "\n下载量 " + downloads);
                        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        b.setOnClickListener(v -> playArchiveItem(identifier, title));
                        searchResults.addView(b, matchWrap());
                    });
                }
                searchCommons(query);
                searchCustomSources(query);
            } catch (Exception e) {
                setStatus("搜索失败：" + e.getMessage());
            }
        });
    }

    private void searchCommons(String query) {
        try {
            String q = URLEncoder.encode("filetype:video " + query, StandardCharsets.UTF_8.name());
            String url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search"
                    + "&gsrsearch=" + q + "&gsrnamespace=6&gsrlimit=30"
                    + "&prop=imageinfo&iiprop=url|size|mime&format=json";
            String json = httpGet(url);
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONObject pages = root.optJSONObject("query") != null
                    ? root.getJSONObject("query").optJSONObject("pages") : null;
            if (pages == null) return;
            java.util.Iterator<String> keys = pages.keys();
            while (keys.hasNext()) {
                org.json.JSONObject page = pages.getJSONObject(keys.next());
                String title = page.optString("title").replace("File:", "");
                org.json.JSONArray infos = page.optJSONArray("imageinfo");
                if (infos == null || infos.length() == 0) continue;
                org.json.JSONObject info = infos.getJSONObject(0);
                final String fileUrl = info.optString("url");
                long size = info.optLong("size");
                if (fileUrl.isEmpty()) continue;
                ui.post(() -> {
                    Button b = makeButton("🌐 [Commons] " + title + "\n" + formatSize(size));
                    b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    b.setOnClickListener(v -> {
                        resetTaskUi();
                        setMode("Commons · HTTP 多线程");
                        input.setText(fileUrl);
                        startHttp(fileUrl);
                    });
                    searchResults.addView(b, matchWrap());
                });
            }
        } catch (Exception ignored) {
            // Commons is a bonus source; Archive results already shown.
        }
    }

    // ---------- custom index sources ----------

    private java.util.List<String[]> loadCustomSources() {
        java.util.List<String[]> list = new ArrayList<>();
        String raw = getSharedPreferences("sources", MODE_PRIVATE).getString("list", "");
        if (raw == null || raw.isEmpty()) return list;
        for (String line : raw.split("\n")) {
            String[] parts = line.split("\t", 2);
            if (parts.length == 2) list.add(parts);
        }
        return list;
    }

    private void saveCustomSources(java.util.List<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] item : list) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(item[0]).append("\t").append(item[1]);
        }
        getSharedPreferences("sources", MODE_PRIVATE).edit()
                .putString("list", sb.toString()).apply();
    }

    private void addCustomSource() {
        String name = sourceNameInput.getText().toString().trim();
        String url = sourceUrlInput.getText().toString().trim();
        if (name.isEmpty() || url.isEmpty()) {
            toast("索引名称和地址都要填");
            return;
        }
        if (!url.contains("{q}")) {
            toast("地址里要包含 {q} 作为关键词占位符");
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("地址要以 http:// 或 https:// 开头");
            return;
        }
        java.util.List<String[]> list = loadCustomSources();
        list.add(new String[]{name, url});
        saveCustomSources(list);
        sourceNameInput.setText("");
        sourceUrlInput.setText("");
        refreshSourceList();
        toast("已添加索引：" + name);
    }

    private void addPresetSource(String name, String url) {
        java.util.List<String[]> list = loadCustomSources();
        for (String[] item : list) {
            if (item[1].equals(url)) {
                toast("这个索引已经添加过了");
                return;
            }
        }
        list.add(new String[]{name, url});
        saveCustomSources(list);
        refreshSourceList();
        toast("已添加索引：" + name);
    }

    private void refreshSourceList() {
        if (sourceList == null) return;
        sourceList.removeAllViews();
        java.util.List<String[]> list = loadCustomSources();
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有自定义索引。添加后，搜索时会自动一起查。");
            empty.setTextColor(Color.parseColor("#5B6B7B"));
            empty.setTextSize(12);
            sourceList.addView(empty, matchWrap());
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            final int index = i;
            String[] item = list.get(i);
            Button b = makeButton("🗂 " + item[0] + "  （点此删除）\n" + item[1]);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setOnClickListener(v -> {
                java.util.List<String[]> current = loadCustomSources();
                if (index < current.size()) {
                    current.remove(index);
                    saveCustomSources(current);
                    refreshSourceList();
                    toast("已删除该索引");
                }
            });
            sourceList.addView(b, matchWrap());
        }
    }

    private void searchCustomSources(String query) {
        for (String[] source : loadCustomSources()) {
            String name = source[0];
            try {
                String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name());
                String url = source[1].replace("{q}", encoded);
                String json = httpGet(url);
                org.json.JSONArray array;
                String trimmed = json.trim();
                if (trimmed.startsWith("[")) {
                    array = new org.json.JSONArray(trimmed);
                } else {
                    org.json.JSONObject obj = new org.json.JSONObject(trimmed);
                    array = obj.optJSONArray("results");
                    if (array == null) array = obj.optJSONArray("data");
                    if (array == null) array = obj.optJSONArray("items");
                    if (array == null) continue;
                }
                for (int i = 0; i < Math.min(array.length(), 50); i++) {
                    org.json.JSONObject item = array.getJSONObject(i);
                    String title = item.optString("title", item.optString("name", "未命名"));
                    String link = item.optString("magnet", "");
                    if (link.isEmpty()) link = item.optString("url", "");
                    if (link.isEmpty()) link = item.optString("link", "");
                    if (link.isEmpty()) {
                        org.json.JSONObject formats = item.optJSONObject("formats");
                        if (formats != null) {
                            link = formats.optString("application/epub+zip", "");
                            if (link.isEmpty()) link = formats.optString("text/plain; charset=utf-8", "");
                            if (link.isEmpty()) link = formats.optString("application/pdf", "");
                        }
                    }
                    if (link.isEmpty()) continue;
                    long size = item.optLong("size");
                    long seeders = item.optLong("seeders", item.optLong("seeds"));
                    final String finalLink = link;
                    ui.post(() -> {
                        Button b = makeButton("🧩 [" + name + "] " + title
                                + (size > 0 ? "\n" + formatSize(size) : "")
                                + (seeders > 0 ? " · 做种 " + seeders : ""));
                        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        b.setOnClickListener(v -> {
                            input.setText(finalLink);
                            route(finalLink);
                        });
                        searchResults.addView(b, matchWrap());
                    });
                }
            } catch (Exception ignored) {
                // One bad custom source should not break the whole search.
            }
        }
    }

    private void playArchiveItem(String identifier, String title) {
        ui.post(() -> showPage(1));
        resetTaskUi();
        setMode("公开资源 · HTTP 多线程");
        setStatus("正在获取文件列表：" + title);
        worker.execute(() -> {
            try {
                String json = httpGet("https://archive.org/metadata/" + identifier);
                org.json.JSONObject root = new org.json.JSONObject(json);
                org.json.JSONArray files = root.optJSONArray("files");
                if (files == null) {
                    setStatus("这个资源没有可下载文件。");
                    return;
                }
                String bestName = null;
                long bestSize = -1;
                for (int i = 0; i < files.length(); i++) {
                    org.json.JSONObject f = files.getJSONObject(i);
                    String name = f.optString("name");
                    long size = f.optLong("size");
                    String lower = name.toLowerCase(Locale.US);
                    boolean video = lower.endsWith(".mp4") || lower.endsWith(".mkv")
                            || lower.endsWith(".avi") || lower.endsWith(".mov")
                            || lower.endsWith(".webm") || lower.endsWith(".ogv")
                            || lower.endsWith(".mp3") || lower.endsWith(".flac")
                            || lower.endsWith(".pdf") || lower.endsWith(".epub");
                    if (video && size > bestSize) {
                        bestSize = size;
                        bestName = name;
                    }
                }
                if (bestName == null) {
                    setStatus("这个资源里没有可下载的媒体文件，换一个结果试试。");
                    return;
                }
                String encoded = URLEncoder.encode(bestName, StandardCharsets.UTF_8.name())
                        .replace("+", "%20");
                String downloadUrl = "https://archive.org/download/" + identifier + "/" + encoded;
                ui.post(() -> {
                    input.setText(downloadUrl);
                    startHttp(downloadUrl);
                });
            } catch (Exception e) {
                setStatus("获取文件失败：" + e.getMessage());
            }
        });
    }

    private String httpGet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        try (InputStream in = conn.getInputStream()) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    // ---------- playback & status ----------

    private void startPlayback(String streamUrl) {
        // Playback removed: download-only mode.
        if (playing) return;
        playing = true;
        setStatus("正在下载中（已去掉播放功能），完成后文件保存在应用下载目录，可用任意播放器打开。");
    }

    private void startTorrentStatusLoop(String fileName, long fileSize) {
        ui.removeCallbacksAndMessages("status");
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                TorrentHandle h = handle;
                if (h != null && h.isValid()) {
                    TorrentStatus st = h.status();
                    if (st != null) {
                        float progress = st.progress();
                        progressBar.setProgress((int) (progress * 1000));
                        long speed = st.downloadRate();
                        speedGraph.addPoint(speed);
                        String state = paused ? "已暂停"
                                : st.isFinished() ? "下载完成（做种中）"
                                : st.state() != null ? st.state().name() : "";
                        long eta = speed > 0 && fileSize > 0
                                ? (long) ((1f - progress) * fileSize / speed) : -1;
                        statusView.setText(fileName);
                        statsView.setText(String.format(Locale.US,
                                "⬇ %s/s · 进度 %.1f%% · 做种 %d / 节点 %d · 剩余 %s · %s",
                                formatSize(speed), progress * 100f,
                                st.numSeeds(), st.numPeers(), formatEta(eta), state));
                    }
                }
                ui.postDelayed(this, 1000);
            }
        };
        ui.post(tick);
    }

    private void startHttpStatusLoop() {
        ui.removeCallbacksAndMessages("status");
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                HttpDownloader d = httpDownloader;
                if (d != null) {
                    long now = System.currentTimeMillis();
                    long downloaded = d.downloaded();
                    long speed = 0;
                    if (lastSpeedTime > 0 && now > lastSpeedTime) {
                        speed = (downloaded - lastDownloaded) * 1000 / (now - lastSpeedTime);
                    }
                    lastDownloaded = downloaded;
                    lastSpeedTime = now;
                    float progress = d.progress();
                    progressBar.setProgress((int) (progress * 1000));
                    speedGraph.addPoint(speed);
                    long eta = speed > 0 && d.totalSize() > downloaded
                            ? (d.totalSize() - downloaded) / speed : -1;
                    statsView.setText(String.format(Locale.US,
                            "⬇ %s/s · 进度 %.1f%% · %s / %s · %d 线程 · 剩余 %s%s",
                            formatSize(speed), progress * 100f,
                            formatSize(downloaded),
                            d.totalSize() > 0 ? formatSize(d.totalSize()) : "?",
                            d.activeThreads(), formatEta(eta),
                            d.isFinished() ? " · 已完成" : paused ? " · 已暂停" : ""));
                }
                ui.postDelayed(this, 1000);
            }
        };
        ui.post(tick);
    }

    private void togglePause() {
        if (httpDownloader != null) {
            paused = !paused;
            httpDownloader.setPaused(paused);
            pauseButton.setText(paused ? "▶ 继续" : "⏸ 暂停");
            return;
        }
        TorrentHandle h = handle;
        if (h == null || !h.isValid()) {
            toast("还没有正在下载的任务");
            return;
        }
        if (paused) {
            h.resume();
            paused = false;
            pauseButton.setText("⏸ 暂停");
        } else {
            h.unsetFlags(TorrentFlags.AUTO_MANAGED);
            h.pause();
            paused = true;
            pauseButton.setText("▶ 继续");
        }
    }

    private void setStatus(String text) {
        ui.post(() -> statusView.setText(text));
    }

    private void toast(String text) {
        ui.post(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    private static String formatEta(long seconds) {
        if (seconds < 0) return "—";
        if (seconds < 60) return seconds + " 秒";
        if (seconds < 3600) return (seconds / 60) + " 分 " + (seconds % 60) + " 秒";
        return (seconds / 3600) + " 小时 " + ((seconds % 3600) / 60) + " 分";
    }

    @Override
    protected void onDestroy() {
        if (videoView != null) videoView.stopPlayback();
        super.onDestroy();
    }
}
