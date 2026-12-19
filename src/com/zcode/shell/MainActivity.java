package com.zcode.shell;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * 主界面：多标签 WebView + 工具栏 + 锁屏验证 + 离线遮罩。
 * 不内置任何地址/凭证，地址全部来自 Store（用户自己配置）。
 */
public class MainActivity extends Activity {

    private static final int REQ_CONFIG = 1000;
    private static final int REQ_UNLOCK = 1001;
    private static final int REQ_FILE = 1002;
    private static final int REQ_SETTINGS = 1003;
    private static final int REQ_WEB_PERM = 1004;
    private static final String EXTRA_OPEN_URL = "open_url";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private Store store;
    private LinearLayout webContainer, tabStrip;
    private TextView btnUrl;
    private TextView btnUpdate;
    private ProgressBar progress;
    private View lockOverlay, offline;
    private TextView offlineMsg;

    private final List<WebView> tabs = new ArrayList<>();
    private final List<String> tabTitles = new ArrayList<>();
    private int activeTab = 0;

    // 锁屏状态
    private boolean unlocked = false;
    private boolean authing = false;
    private boolean authAttempted = false;
    private long pauseAt = 0;
    private long lastBack = 0;

    private boolean configOpening = false;
    private int lastAppliedEntry = -1;
    private boolean lastUA = true;
    private String defaultUA = "";

    private android.webkit.ValueCallback<Uri[]> fileCb;
    private android.webkit.PermissionRequest pendingWebPerm;
    private String[] pendingAllow;

    private final Executor mainExec = new Executor() {
        @Override
        public void execute(Runnable r) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
        }
    };

    private final BiometricPrompt.AuthenticationCallback bioCb =
            new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            authing = false;
                            unlocked = true;
                            lockOverlay.setVisibility(View.GONE);
                        }
                    });
                }

                @Override
                public void onAuthenticationError(int code, CharSequence msg) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            authing = false;
                            if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                    && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }

                @Override
                public void onAuthenticationFailed() {
                    // 单次不匹配，系统会继续提示
                }
            };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        CrashLogger.install(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 状态栏自适应：若窗口画到状态栏背后，按实测给根布局顶部留白，
        // 保证工具栏（含最左侧设置齿轮）永不被状态栏遮挡（幂等，可反复调用）
        try {
            final View rootV = findViewById(R.id.root);
            if (rootV != null) {
                rootV.post(new Runnable() {
                    @Override
                    public void run() {
                        applyRootTopPadding(rootV);
                    }
                });
            }
        } catch (Throwable ignored) {
        }

        store = new Store(this);
        webContainer = findViewById(R.id.webContainer);
        tabStrip = findViewById(R.id.tabStrip);
        btnUrl = findViewById(R.id.btnUrl);
        btnUpdate = findViewById(R.id.btnUpdate);
        progress = findViewById(R.id.progress);
        lockOverlay = findViewById(R.id.lockOverlay);
        offline = findViewById(R.id.offline);
        offlineMsg = findViewById(R.id.offlineMsg);

        CookieManager.getInstance().setAcceptCookie(true);
        defaultUA = WebSettings.getDefaultUserAgent(this);

        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 100);
        }

        wireToolbar();
        restoreTabs();
        handleOpenIntent(getIntent());
        checkForUpdates();
    }

    private void wireToolbar() {
        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                WebView w = activeWeb();
                if (w != null && w.canGoBack()) w.goBack();
            }
        });
        findViewById(R.id.btnForward).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                WebView w = activeWeb();
                if (w != null && w.canGoForward()) w.goForward();
            }
        });
        findViewById(R.id.btnRefresh).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                offline.setVisibility(View.GONE);
                WebView w = activeWeb();
                if (w != null) w.reload();
            }
        });
        btnUrl.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEntryPicker();
            }
        });
        findViewById(R.id.btnSettings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivityForResult(new Intent(MainActivity.this, ConfigActivity.class), REQ_SETTINGS);
            }
        });
        findViewById(R.id.btnRetry).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (store.list().isEmpty()) {
                    openConfig(); // 未配置时按钮语义变为「去添加」
                    return;
                }
                offline.setVisibility(View.GONE);
                WebView w = activeWeb();
                if (w != null) w.reload();
            }
        });
        findViewById(R.id.btnUnlock).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                authAttempted = false;
                startAuth();
            }
        });
        findViewById(R.id.btnExitLock).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
    }

    // ---------- 标签页 ----------

    private WebView activeWeb() {
        if (activeTab >= 0 && activeTab < tabs.size()) return tabs.get(activeTab);
        return null;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createWeb() {
        final WebView w = new WebView(this);
        w.setBackgroundColor(0xFF000000);

        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        applyUA(s);
        if (Build.VERSION.SDK_INT >= 29) {
            s.setForceDark(WebSettings.FORCE_DARK_AUTO);
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false; // 全部在本页打开
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                try { view.evaluateJavascript(CHROME_SHIM, null); } catch (Throwable ignored) {}
                int i = tabs.indexOf(view);
                if (i >= 0) tabTitles.set(i, url);
                if (view == activeWeb()) {
                    offline.setVisibility(View.GONE);
                    progress.setVisibility(View.VISIBLE);
                    progress.setProgress(0);
                    updateStrips();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view == activeWeb()) {
                    progress.setVisibility(View.GONE);
                    updateStrips();
                    updateUrlLabel();
                    try { android.webkit.CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request.isForMainFrame() && view == activeWeb()) {
                    offlineMsg.setText("无法访问：" + request.getUrl().getHost()
                            + "\n" + error.getDescription());
                    offline.setVisibility(View.VISIBLE);
                    progress.setVisibility(View.GONE);
                }
            }
        });

        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (view == activeWeb()) {
                    progress.setProgress(newProgress);
                    progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                try { view.evaluateJavascript(CHROME_SHIM, null); } catch (Throwable ignored) {}
                int i = tabs.indexOf(view);
                if (i >= 0 && title != null && !title.isEmpty()) {
                    tabTitles.set(i, title);
                    if (view == activeWeb()) updateStrips();
                }
            }
            @Override
            public void onPermissionRequest(final android.webkit.PermissionRequest request) {
                // 网页申请摄像头/麦克风（谷歌人脸·视频验证）→ 缺运行时权限就先弹系统授权，拿到后放行
                final String[] res = request.getResources();
                boolean needCam = false, needMic = false;
                for (String r : res) {
                    if (android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) needCam = true;
                    else if (android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) needMic = true;
                }
                // 只放行摄像头/麦克风，其余（受保护媒体等）拒绝
                if (!needCam && !needMic) { request.deny(); return; }
                java.util.List<String> ask = new java.util.ArrayList<>();
                if (needCam && Build.VERSION.SDK_INT >= 23
                        && checkSelfPermission(android.Manifest.permission.CAMERA)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    ask.add(android.Manifest.permission.CAMERA);
                }
                if (needMic && Build.VERSION.SDK_INT >= 23
                        && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    ask.add(android.Manifest.permission.RECORD_AUDIO);
                }
                if (ask.isEmpty()) { request.grant(res); return; }
                // 暂存网页请求 → 弹系统权限框 → onRequestPermissionsResult 里补放行
                pendingWebPerm = request;
                pendingAllow = res;
                try {
                    requestPermissions(ask.toArray(new String[0]), REQ_WEB_PERM);
                } catch (Throwable e) {
                    pendingWebPerm = null;
                    request.deny();
                }
            }

            public boolean onShowFileChooser(WebView webView,
                                             android.webkit.ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = filePathCallback;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });

        w.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                try {
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null) req.addRequestHeader("Cookie", cookie);
                    if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
                    if (mimeType != null) req.setMimeType(mimeType);
                    String name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType);
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    req.setTitle(name);
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    dm.enqueue(req);
                    Toast.makeText(MainActivity.this, "开始下载：" + name, Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "下载失败：" + e.getMessage(),
                            Toast.LENGTH_SHORT).show();
                }
            }
        });

        return w;
    }

    private void applyUA(WebSettings s) {
        if (store.desktopUA()) {
            s.setUserAgentString(buildDesktopUA());
        } else {
            s.setUserAgentString(buildMobileUA());
        }
    }

    /** 移动版：真 Chrome UA，剥掉 WebView 身份（; wv / Version/4.0），Google 不再识别为 WebView */
    private String buildMobileUA() {
        String ua = defaultUA;
        if (ua == null || ua.isEmpty()) {
            ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
        }
        return ua.replace("; wv", "").replace("Version/4.0 ", "");
    }

    /** 桌面版：用设备真实 Chrome 版本（跟随系统 WebView），避免旧版本被 Google 判不安全 */
    private String buildDesktopUA() {
        String v = "131.0.0.0";
        String ua = defaultUA == null ? "" : defaultUA;
        int i = ua.indexOf("Chrome/");
        if (i >= 0) {
            int j = ua.indexOf(" ", i);
            if (j > i + 7) v = ua.substring(i + 7, j);
        }
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + v + " Safari/537.36";
    }

    /** window.chrome 垫片：真 Chrome 才有该对象，WebView 缺失会被 Google 判为不安全浏览器 */
    private static final String CHROME_SHIM =
            "(function(){try{if(!window.chrome){window.chrome={runtime:{},loadTimes:function(){return{}},"
            + "csi:function(){return{}}};}}catch(e){}})();";


    private void addTab(String url, boolean select) {
        WebView w = createWeb();
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        webContainer.addView(w, lp);
        tabs.add(w);
        tabTitles.add(url == null ? "新标签" : url);
        if (url != null && !url.isEmpty() && !"about:blank".equals(url)) {
            w.loadUrl(url);
        }
        if (select) selectTab(tabs.size() - 1);
        else updateStrips();
    }

    private void selectTab(int i) {
        if (i < 0 || i >= tabs.size()) return;
        activeTab = i;
        for (int k = 0; k < tabs.size(); k++) {
            tabs.get(k).setVisibility(k == i ? View.VISIBLE : View.GONE);
        }
        store.setActiveTab(i);
        updateStrips();
        updateUrlLabel();
        WebView w = activeWeb();
        if (w != null) w.requestFocus();
    }

    private void closeTab(int i) {
        if (i < 0 || i >= tabs.size()) return;
        WebView w = tabs.remove(i);
        tabTitles.remove(i);
        webContainer.removeView(w);
        w.destroy();
        if (tabs.isEmpty()) {
            addTab(defaultUrl(), true);
            return;
        }
        selectTab(Math.min(i, tabs.size() - 1));
    }

    private void updateStrips() {
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int idx = i;
            final TextView t = new TextView(this);
            String title = tabTitles.get(i);
            if (title != null && title.startsWith("http")) {
                try {
                    title = Uri.parse(title).getHost();
                } catch (Exception ignored) {
                }
            }
            if (title == null || title.isEmpty()) title = "标签 " + (i + 1);
            if (title.length() > 14) title = title.substring(0, 13) + "…";
            t.setText(title);
            t.setSingleLine(true);
            t.setMaxWidth(dp(130));
            t.setPadding(dp(12), dp(6), dp(12), dp(6));
            t.setTextSize(13);
            t.setTextColor(i == activeTab ? 0xFFFFFFFF : 0xFF8A8A8A);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(6));
            bg.setColor(i == activeTab ? 0xFF1C1C1C : 0x00000000);
            t.setBackground(bg);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(idx);
                }
            });
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("关闭标签")
                            .setMessage("关闭「" + t.getText() + "」？")
                            .setPositiveButton("关闭", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    closeTab(idx);
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                    return true;
                }
            });
            tabStrip.addView(t);
        }

        TextView plus = new TextView(this);
        plus.setText("＋");
        plus.setPadding(dp(12), dp(6), dp(12), dp(6));
        plus.setTextSize(15);
        plus.setTextColor(0xFFFFFFFF);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addTab(defaultUrl(), true);
            }
        });
        tabStrip.addView(plus);

        tabStrip.post(new Runnable() {
            @Override
            public void run() {
                if (activeTab < tabStrip.getChildCount()) {
                    View c = tabStrip.getChildAt(activeTab);
                    tabStrip.requestChildFocus(c, c);
                }
            }
        });
    }

    private void updateUrlLabel() {
        List<Store.Entry> list = store.list();
        int ae = store.activeEntry();
        if (ae >= 0 && ae < list.size()) {
            btnUrl.setText(list.get(ae).name + " ▾");
        } else {
            btnUrl.setText("选择地址 ▾");
        }
    }

    private String defaultUrl() {
        List<Store.Entry> list = store.list();
        int ae = store.activeEntry();
        if (ae >= 0 && ae < list.size()) return list.get(ae).url;
        return "about:blank";
    }

    // ---------- 地址选择 ----------

    private void showEntryPicker() {
        final List<Store.Entry> list = store.list();
        if (list.isEmpty()) {
            openConfig();
            return;
        }
        String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) names[i] = list.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("选择远程地址")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        store.setActiveEntry(which);
                        lastAppliedEntry = which;
                        updateUrlLabel();
                        WebView w = activeWeb();
                        if (w != null) {
                            w.loadUrl(list.get(which).url);
                            offline.setVisibility(View.GONE);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 标签页持久化 ----------

    private void restoreTabs() {
        try {
            JSONArray arr = new JSONArray(store.tabsJson());
            for (int i = 0; i < arr.length(); i++) {
                addTab(arr.getString(i), false);
            }
        } catch (JSONException ignored) {
        }
        if (tabs.isEmpty()) addTab(defaultUrl(), false);
        int active = Math.min(Math.max(store.activeTab(), 0), tabs.size() - 1);
        selectTab(active);
    }

    private void persistTabs() {
        JSONArray arr = new JSONArray();
        for (WebView w : tabs) {
            String u = w.getUrl();
            arr.put(u == null ? "about:blank" : u);
        }
        store.setTabsJson(arr.toString());
        store.setActiveTab(activeTab);
    }

    // ---------- 锁屏验证 ----------

    private void startAuth() {
        authing = true;
        authAttempted = true;
        lockOverlay.setVisibility(View.VISIBLE);

        KeyguardManager kg = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        boolean secure = kg != null && kg.isDeviceSecure();

        if (Build.VERSION.SDK_INT >= 30 && secure) {
            try {
                BiometricPrompt bp = new BiometricPrompt.Builder(this)
                        .setTitle("验证身份")
                        .setDescription("进入远程Agent链接中心前需要验证")
                        .setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_STRONG
                                        | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                        .build();
                bp.authenticate(new CancellationSignal(), mainExec, bioCb);
                return;
            } catch (Throwable ignored) {
                // 落回锁屏密码
            }
        }
        if (secure) {
            try {
                Intent i = kg.createConfirmDeviceCredentialIntent("验证身份", "进入远程Agent链接中心前需要验证");
                if (i != null) {
                    startActivityForResult(i, REQ_UNLOCK);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        // 设备未设置任何锁屏凭证：无法验证，放行
        authing = false;
        unlocked = true;
        authAttempted = false;
        lockOverlay.setVisibility(View.GONE);
        Toast.makeText(this, "设备未设置锁屏，已跳过验证", Toast.LENGTH_SHORT).show();
    }

    private void handleLock() {
        if (!store.lockEnabled()) {
            lockOverlay.setVisibility(View.GONE);
            unlocked = true;
            pauseAt = 0;
            return;
        }
        if (unlocked) {
            if (!authing && pauseAt > 0
                    && SystemClock.elapsedRealtime() - pauseAt > 3000) {
                // 从后台离开超过 3 秒，回来强制重新验证
                unlocked = false;
                authAttempted = false;
                startAuth();
            }
        } else {
            lockOverlay.setVisibility(View.VISIBLE);
            if (!authing && !authAttempted) startAuth();
        }
    }

    // ---------- 生命周期 ----------

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive();

        if (store.list().isEmpty()) {
            // 列表为空：打开（或重新打开）配置页引导添加，绝不再直接退出 App
            if (!configOpening) {
                configOpening = true;
                openConfig();
            } else {
                // 用户从配置页返回但未添加：显示引导遮罩而非黑屏
                offlineMsg.setText("尚未配置远程地址\n点下方按钮添加，或点右上角「设置」");
                offline.setVisibility(View.VISIBLE);
                ((TextView) findViewById(R.id.btnRetry)).setText("去添加地址");
            }
            return;
        }
        configOpening = false;
        ((TextView) findViewById(R.id.btnRetry)).setText("重新加载");
        offline.setVisibility(View.GONE);

        // 后台保持
        Intent svc = new Intent(this, KeepAliveService.class);
        if (store.keepAlive()) startService(svc); else stopService(svc);

        // 设置可能已变化：地址 / UA / 锁
        List<Store.Entry> list = store.list();
        int ae = Math.min(Math.max(store.activeEntry(), 0), list.size() - 1);
        if (ae != lastAppliedEntry) {
            lastAppliedEntry = ae;
            store.setActiveEntry(ae);
            WebView w = activeWeb();
            if (w != null && !list.isEmpty()) {
                w.loadUrl(list.get(ae).url);
                offline.setVisibility(View.GONE);
            }
        }
        updateUrlLabel();

        if (lastUA != store.desktopUA()) {
            lastUA = store.desktopUA();
            for (WebView w : tabs) applyUA(w.getSettings());
            Toast.makeText(this, "UA 已更新，刷新后生效", Toast.LENGTH_SHORT).show();
        }

        handleLock();
    }

    @Override
    protected void onPause() {
        super.onPause();
        persistTabs();
        CookieManager.getInstance().flush();
        if (authing) pauseAt = 0;
        else pauseAt = SystemClock.elapsedRealtime();
    }

    @Override
    protected void onDestroy() {
        for (WebView w : tabs) {
            try {
                w.destroy();
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenIntent(intent);
    }

    private void handleOpenIntent(Intent intent) {
        if (intent == null) return;
        String u = intent.getStringExtra(EXTRA_OPEN_URL);
        if (u != null && !u.isEmpty()) {
            addTab(u, true);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        switch (requestCode) {
            case REQ_FILE: {
                Uri[] result = null;
                if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
                if (fileCb != null) {
                    fileCb.onReceiveValue(result);
                    fileCb = null;
                }
                break;
            }
            case REQ_UNLOCK: {
                authing = false;
                if (resultCode == RESULT_OK) {
                    unlocked = true;
                    lockOverlay.setVisibility(View.GONE);
                }
                break;
            }
            case REQ_CONFIG:
            case REQ_SETTINGS: {
                // onResume 统一处理配置变化
                break;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (store.lockEnabled() && !unlocked) {
            return; // 锁定中只能验证或点「退出」
        }
        WebView w = activeWeb();
        if (w != null && w.canGoBack()) {
            w.goBack();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastBack < 2000) {
            finish();
        } else {
            lastBack = now;
            Toast.makeText(this, "再按一次退出", Toast.LENGTH_SHORT).show();
        }
    }

        // 顶部状态栏常驻（时间/电量可见），仅隐藏底部导航条
    /** 根布局顶部状态栏留白（实测兜底）：窗口画到状态栏背后时补足差值，幂等可反复调用 */
    private void applyRootTopPadding(final View rootV) {
        try {
            int sbId = getResources().getIdentifier("status_bar_height", "dimen", "android");
            final int sbH = sbId > 0 ? getResources().getDimensionPixelSize(sbId) : 0;
            if (sbH <= 0 || rootV == null) return;
            rootV.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        int[] loc = new int[2];
                        rootV.getLocationOnScreen(loc);
                        // 实测：根布局顶部在状态栏高度之内 = 被状态栏盖住 → 补足差值
                        if (loc[1] < sbH) {
                            int need = sbH - loc[1];
                            if (rootV.getPaddingTop() != need) {
                                rootV.setPadding(rootV.getPaddingLeft(), need,
                                        rootV.getPaddingRight(), rootV.getPaddingBottom());
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
        applyRootTopPadding(findViewById(R.id.root));
    }

    private void openConfig() {
        startActivityForResult(new Intent(this, ConfigActivity.class), REQ_CONFIG);
    }
    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_WEB_PERM && pendingWebPerm != null) {
            boolean allOk = results != null && results.length > 0;
            for (int r : results) {
                if (r != android.content.pm.PackageManager.PERMISSION_GRANTED) allOk = false;
            }
            try {
                if (allOk) pendingWebPerm.grant(pendingAllow);
                else pendingWebPerm.deny();
            } catch (Throwable ignored) {
            }
            pendingWebPerm = null;
            pendingAllow = null;
        }
    }

    private void checkForUpdates() {
        UpdateChecker.check(this, new UpdateChecker.Callback() {
            @Override
            public void onResult(final boolean hasUpdate, final String ver,
                                 final String url, final String notes) {
                if (!hasUpdate || isFinishing() || btnUpdate == null) return;
                btnUpdate.setVisibility(View.VISIBLE);
                btnUpdate.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showUpdateDialog(ver, url, notes);
                    }
                });
                Toast.makeText(MainActivity.this, "发现新版本 v" + ver + "，点顶栏「有更新」查看",
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showUpdateDialog(String ver, String url, String notes) {
        String cur = "";
        try {
            cur = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        StringBuilder sb = new StringBuilder();
        sb.append("当前版本：v").append(cur).append("\n");
        sb.append("最新版本：v").append(ver).append("\n");
        if (notes != null && !notes.isEmpty()) {
            sb.append("\n---- 更新说明 ----\n").append(notes);
        }
        new AlertDialog.Builder(this)
                .setTitle("发现新版本")
                .setMessage(sb.toString())
                .setPositiveButton("前往下载", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this, "无法打开浏览器",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("稍后", null)
                .show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
