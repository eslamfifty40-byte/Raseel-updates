package com.raseel.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.webkit.JavascriptInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String HOME = "https://raseel.pages.dev/";
    private static final String VERSION = "1.0.8";
    private static final String UPDATE_API =
        "https://api.github.com/repos/eslamfifty40-byte/Raseel-updates/releases/latest";
    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingPermission;
    private AlertDialog updateDialog;
    private String suppressUrl; // https fallback we load ourselves: don't re-intercept
    private boolean installLaunched; // avoid double-launching the installer on resume
    private LinearLayout loadingOverlay;
    private TextView loadingText;
    private Button retryButton;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean firstContentLoaded; // home content painted at least once
    private boolean sessionChecked;     // native session mirror reconciled
    private int blankRetries;
    private int autoRetries;
    private static int rendererCrashes;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // No splash/icon/blank screen on open (owner order): icon+name are
        // launcher-only; dismiss the system splash instantly, straight to home.
        if (Build.VERSION.SDK_INT >= 31) {
            getSplashScreen().setOnExitAnimationListener(
                new android.window.SplashScreen.OnExitAnimationListener() {
                    @Override public void onSplashScreenExit(
                            android.window.SplashScreenView view) { view.remove(); }
                });
        }
        getWindow().setStatusBarColor(0xFF061711);
        getWindow().setNavigationBarColor(0xFF061711);
        // targetSdk 35 draws edge-to-edge (behind status/nav bars), so the
        // real system insets must be applied as padding exactly once.
        if (Build.VERSION.SDK_INT >= 30)
            getWindow().setDecorFitsSystemWindows(false);

        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF061711);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int left, top, right, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    left = bars.left; top = bars.top; right = bars.right;
                    bottom = Math.max(bars.bottom, ime.bottom);
                } else {
                    left = insets.getSystemWindowInsetLeft();
                    top = insets.getSystemWindowInsetTop();
                    right = insets.getSystemWindowInsetRight();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                // WebView fills everything between the bars; the version bar
                // sits fully above the navigation/gesture bar (and keyboard).
                v.setPadding(left, top, right, bottom);
                return insets.consumeSystemWindowInsets(); // CONSUMED needs API 30; minSdk is 24
            }
        });

        // Light paper background (the site's own colour): the first frame
        // must never be a blank dark screen while the page loads.
        root.setBackgroundColor(0xFFF4EFE7);
        FrameLayout stage = new FrameLayout(this);
        webView = new WebView(this);
        webView.setBackgroundColor(0xFFF4EFE7);
        stage.addView(webView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        // Native loading/error overlay: visible until home content paints,
        // with a real retry button if the load fails — never a dead blank.
        loadingOverlay = new LinearLayout(this);
        loadingOverlay.setOrientation(LinearLayout.VERTICAL);
        loadingOverlay.setGravity(Gravity.CENTER);
        loadingOverlay.setBackgroundColor(0xFFF4EFE7);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        loadingOverlay.setPadding(pad, pad, pad, pad);
        ProgressBar spinner = new ProgressBar(this);
        LinearLayout.LayoutParams spinLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        spinLp.gravity = Gravity.CENTER_HORIZONTAL;
        spinLp.topMargin = pad;
        loadingOverlay.addView(spinner, spinLp);
        loadingText = new TextView(this);
        loadingText.setText("بيفتح Raseel…");
        loadingText.setTextColor(0xFF6F5A52);
        loadingText.setTextSize(16);
        loadingText.setGravity(Gravity.CENTER);
        loadingOverlay.addView(loadingText);
        retryButton = new Button(this);
        retryButton.setText("حاول تاني");
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                autoRetries = 0; blankRetries = 0;
                showLoading("بيفتح Raseel…", false);
                webView.loadUrl(HOME);
                armWatchdog();
            }
        });
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        retryLp.gravity = Gravity.CENTER_HORIZONTAL;
        retryLp.topMargin = pad;
        loadingOverlay.addView(retryButton, retryLp);
        stage.addView(loadingOverlay, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(stage, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView versionBar = new TextView(this);
        versionBar.setText("Raseel  v" + VERSION + "   •   تحديث التطبيق");
        versionBar.setTextColor(0xFFD4AF37);
        versionBar.setTextSize(12);
        versionBar.setGravity(Gravity.CENTER);
        int padV = Math.round(8 * getResources().getDisplayMetrics().density);
        versionBar.setPadding(0, padV, 0, padV);
        versionBar.setBackgroundColor(0xFF061711);
        versionBar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkUpdate(true); }
        });
        root.addView(versionBar, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        root.requestApplyInsets();

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true); // localStorage holds the session: keep it
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT); // never no-cache/incognito
        s.setLoadsImagesAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true); // window.open -> onCreateWindow -> handleUrl
        String ua = s.getUserAgentString();
        if (ua != null) s.setUserAgentString(ua.replace("; wv", "") + " RaseelApp/" + VERSION);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void downloadUpdate(final String url) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    if (url != null && url.endsWith(".apk")) downloadAndInstall(url);
                    else MainActivity.this.checkUpdate(true);
                }});
            }
            @JavascriptInterface
            public void saveSession(final String json) {
                // Native mirror of the site's raseel_* localStorage keys.
                // Runs on a bridge thread; SharedPreferences commit() is
                // synchronous so the session survives an immediate kill.
                saveSessionMirror(json);
            }
            @JavascriptInterface
            public void clearSession() {
                // Explicit logout ONLY (site calls this from its logout
                // button). No other path may erase the session mirror.
                getSharedPreferences(SESSION_PREFS, MODE_PRIVATE)
                    .edit().remove("keys").commit();
            }
            @JavascriptInterface
            public void checkUpdate() {
                runOnUiThread(new Runnable() { @Override public void run() { MainActivity.this.checkUpdate(true); }});
            }
        }, "RaseelNative");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (!firstContentLoaded) showLoading("بيفتح Raseel…", false);
                if (!sessionChecked && isRaseelHost(url)) {
                    // Put the mirrored session back BEFORE the page's own
                    // restore logic runs, so reopening lands straight in
                    // the account with no sign-in flash or re-login.
                    String backup = getSharedPreferences(SESSION_PREFS, MODE_PRIVATE)
                        .getString("keys", null);
                    if (backup != null && backup.length() > 2)
                        injectSessionKeys(view, backup);
                }
            }
            @Override
            public void onPageCommitVisible(WebView view, String url) {
                // First real paint: drop the loading overlay now instead
                // of waiting for fonts/deferred scripts (hang on reopen).
                firstContentLoaded = true;
                hideLoading();
            }
            @Override
            public void onPageFinished(WebView view, String url) {
                CookieManager.getInstance().flush();
                if (!isRaseelHost(url)) { hideLoading(); return; }
                reconcileSessionAndContent(view);
            }
            @Override
            public void onReceivedError(WebView view, WebResourceRequest req,
                                        WebResourceError error) {
                if (req == null || !req.isForMainFrame()) return;
                onMainFrameLoadFailed();
            }
            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest req,
                                            WebResourceResponse response) {
                if (req == null || !req.isForMainFrame() || response == null) return;
                if (response.getStatusCode() >= 500) onMainFrameLoadFailed();
            }
            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // Renderer died = blank screen forever unless we recover.
                if (++rendererCrashes <= 2) { recreate(); return true; }
                showLoading("حصلت مشكلة في العرض، دوس حاول تاني", true);
                return true;
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return handleUrl(req.getUrl().toString());
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                // window.open()/target=_blank (e.g. "ابعتها تيليجرام" share):
                // route the first URL through the same deep-link handler
                // instead of silently dropping it.
                WebView popup = new WebView(MainActivity.this);
                popup.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        String u = req.getUrl().toString();
                        if (!handleUrl(u)) webView.loadUrl(u);
                        return true;
                    }
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, String u) {
                        if (!handleUrl(u)) webView.loadUrl(u);
                        return true;
                    }
                });
                WebView.WebViewTransport transport =
                    (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                String[] need = new String[request.getResources().length];
                int n = 0;
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)
                        && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                        need[n++] = Manifest.permission.RECORD_AUDIO;
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)
                        && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                        need[n++] = Manifest.permission.CAMERA;
                }
                if (n == 0) { request.grant(request.getResources()); return; }
                pendingPermission = request;
                String[] ask = new String[n];
                System.arraycopy(need, 0, ask, 0, n);
                requestPermissions(ask, 2);
            }
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = params.createIntent();
                try {
                    startActivityForResult(intent, 3);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
        webView.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String ua, String disp, String mime, long len) {
                if (url != null && (url.toLowerCase().contains(".apk")
                        || "application/vnd.android.package-archive".equals(mime)))
                    downloadAndInstall(url);
                else openExternal(url);
            }
        });

        // Always load home explicitly. The old restoreState() path left a
        // blank dark screen whenever state restore failed (nothing was
        // ever loaded); the site itself restores the session/workspace
        // from localStorage on every fresh load.
        webView.loadUrl(HOME);
        armWatchdog();
        checkUpdate(false);
    }


    // ---- Blank-screen guard + session persistence (owner bug v1.0.6) ----
    // The site keeps the whole login in localStorage (raseel_verified,
    // raseel_e164, raseel_session). Chromium flushes DOM storage lazily,
    // so closing/killing the app could lose it and "log him out". Fix:
    // mirror every raseel_* key into SharedPreferences (commit, not
    // apply) the moment the page writes it, and restore it into
    // localStorage on open if the WebView storage came back empty.
    // Explicit logout removes the keys in-page, the hook below mirrors
    // that removal immediately, so logout stays logout.
    private static final String SESSION_PREFS = "raseel_session_mirror";
    private static final String SNAPSHOT_JS =
        "(function(){try{var o={};for(var i=0;i<localStorage.length;i++){" +
        "var k=localStorage.key(i);if(k&&k.indexOf('raseel_')===0)" +
        "o[k]=localStorage.getItem(k);}return JSON.stringify(o);}catch(e){return '{}';}})()";
    private static final String HOOK_JS =
        "(function(){if(window.__raseelHook)return;window.__raseelHook=1;" +
        "var t=null;function snap(){clearTimeout(t);t=setTimeout(function(){" +
        "try{var o={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);" +
        "if(k&&k.indexOf('raseel_')===0)o[k]=localStorage.getItem(k);}" +
        "if(window.RaseelNative&&RaseelNative.saveSession)" +
        "RaseelNative.saveSession(JSON.stringify(o));}catch(e){}},250);}" +
        "var si=Storage.prototype.setItem,ri=Storage.prototype.removeItem," +
        "cl=Storage.prototype.clear;" +
        "Storage.prototype.setItem=function(k,v){si.call(this,k,v);" +
        "if(this===window.localStorage&&String(k).indexOf('raseel_')===0)snap();};" +
        "Storage.prototype.removeItem=function(k){ri.call(this,k);" +
        "if(this===window.localStorage&&String(k).indexOf('raseel_')===0)snap();};" +
        "Storage.prototype.clear=function(){cl.call(this);" +
        "if(this===window.localStorage)snap();};" +
        "document.addEventListener('visibilitychange',function(){" +
        "if(document.hidden)snap();});snap();})()";

    private boolean isRaseelHost(String url) {
        if (url == null) return false;
        try {
            String host = Uri.parse(url).getHost();
            return host != null && (host.equals("raseel.pages.dev")
                || host.equals("raseel-app.pages.dev"));
        } catch (Exception e) { return false; }
    }

    private void saveSessionMirror(String json) {
        if (json == null) return;
        try {
            JSONObject o = new JSONObject(json);
            boolean loggedIn = "1".equals(o.optString("raseel_verified", ""))
                || o.optString("raseel_session", "").length() > 0;
            // NEVER erase the mirror on a signed-out snapshot: a sign-in
            // or OTP screen, a wiped WebView storage, or a transient
            // empty read must not destroy the saved session (owner bug
            // 2026-12-14: reopen asked for a new login). Only the
            // explicit clearSession() bridge (logout button) erases it.
            if (!loggedIn) return;
            // Drop oversized values (e.g. avatar data URL) so the
            // synchronous commit can never fail on size.
            JSONObject clean = new JSONObject();
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                String v = o.optString(k, "");
                if (k.startsWith("raseel_") && v.length() <= 100000)
                    clean.put(k, v);
            }
            // Merge over the previous mirror for the same account so a
            // snapshot missing one key (e.g. session token) cannot lose it.
            String prev = getSharedPreferences(SESSION_PREFS, MODE_PRIVATE)
                .getString("keys", null);
            if (prev != null) {
                JSONObject old = new JSONObject(prev);
                boolean sameAccount =
                    clean.optString("raseel_own_code", "").length() == 0
                    || clean.optString("raseel_own_code", "")
                        .equals(old.optString("raseel_own_code", ""));
                if (sameAccount) {
                    java.util.Iterator<String> oi = old.keys();
                    while (oi.hasNext()) {
                        String k = oi.next();
                        if (!clean.has(k)) clean.put(k, old.optString(k, ""));
                    }
                }
            }
            getSharedPreferences(SESSION_PREFS, MODE_PRIVATE).edit()
                .putString("keys", clean.toString()).commit();
        } catch (Exception e) { /* never crash on mirror */ }
    }

    private void injectSessionKeys(WebView view, String backupJson) {
        try {
            JSONObject o = new JSONObject(backupJson);
            StringBuilder js = new StringBuilder("(function(){try{");
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!k.startsWith("raseel_")) continue;
                // Only fill gaps: never overwrite fresher page values.
                js.append("if(!localStorage.getItem(").append(JSONObject.quote(k))
                  .append("))localStorage.setItem(").append(JSONObject.quote(k))
                  .append(",").append(JSONObject.quote(o.optString(k, "")))
                  .append(");");
            }
            js.append("}catch(e){}})()");
            view.evaluateJavascript(js.toString(), null);
        } catch (Exception e) { /* reconcile path still covers it */ }
    }

    private void reconcileSessionAndContent(final WebView view) {
        view.evaluateJavascript(SNAPSHOT_JS, new ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                String json = "{}";
                try {
                    if (value != null && !"null".equals(value))
                        json = new org.json.JSONTokener(value).nextValue().toString();
                } catch (Exception e) { json = "{}"; }
                boolean pageLoggedIn = false;
                try {
                    JSONObject o = new JSONObject(json);
                    pageLoggedIn = "1".equals(o.optString("raseel_verified", ""))
                        || o.optString("raseel_session", "").length() > 0;
                } catch (Exception e) { /* treat as signed out */ }
                if (!sessionChecked) {
                    sessionChecked = true;
                    String backup = getSharedPreferences(SESSION_PREFS, MODE_PRIVATE)
                        .getString("keys", null);
                    if (!pageLoggedIn && backup != null && backup.length() > 2) {
                        // WebView storage came back empty but we hold the
                        // session: put it back and reload once so the site
                        // opens straight into the account, no re-login.
                        restoreSessionKeys(view, backup);
                        return;
                    }
                }
                saveSessionMirror(json);
                view.evaluateJavascript(HOOK_JS, null);
                checkContentPainted(view);
            }
        });
    }

    private void restoreSessionKeys(final WebView view, String backupJson) {
        try {
            JSONObject o = new JSONObject(backupJson);
            StringBuilder js = new StringBuilder("(function(){try{");
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!k.startsWith("raseel_")) continue;
                js.append("localStorage.setItem(").append(JSONObject.quote(k))
                  .append(",").append(JSONObject.quote(o.optString(k, "")))
                  .append(");");
            }
            js.append("}catch(e){}})()");
            view.evaluateJavascript(js.toString(), new ValueCallback<String>() {
                @Override public void onReceiveValue(String v) {
                    showLoading("بيفتح Raseel…", false);
                    view.loadUrl(HOME);
                    armWatchdog();
                }
            });
        } catch (Exception e) {
            checkContentPainted(view);
        }
    }

    private void checkContentPainted(final WebView view) {
        view.evaluateJavascript(
            "(function(){try{var t=(document.body&&document.body.innerText)||'';" +
            "return t.replace(/\\s+/g,'').length;}catch(e){return -1;}})()",
            new ValueCallback<String>() {
                @Override public void onReceiveValue(String value) {
                    int len = -1;
                    try { len = Integer.parseInt(value.trim()); }
                    catch (Exception e) { len = -1; }
                    if (len >= 5) {
                        firstContentLoaded = true;
                        autoRetries = 0; blankRetries = 0;
                        hideLoading();
                    } else if (blankRetries < 2) {
                        // Page "finished" but painted nothing: reload.
                        blankRetries++;
                        showLoading("بيفتح Raseel…", false);
                        uiHandler.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (webView != null) webView.loadUrl(HOME);
                            }
                        }, 800);
                        armWatchdog();
                    } else {
                        showLoading("الصفحة ما ظهرتش، دوس حاول تاني", true);
                    }
                }
            });
    }

    private void onMainFrameLoadFailed() {
        if (firstContentLoaded) return; // keep showing current content
        if (autoRetries < 3) {
            autoRetries++;
            showLoading("الاتصال بيحاول تاني…", false);
            uiHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (webView != null && !firstContentLoaded) {
                        webView.loadUrl(HOME);
                        armWatchdog();
                    }
                }
            }, 2000L * autoRetries);
        } else {
            showLoading("مش قادر يوصل لـ Raseel، اتأكد من النت ودوس حاول تاني", true);
        }
    }

    private void armWatchdog() {
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!firstContentLoaded && loadingOverlay != null
                        && loadingOverlay.getVisibility() == View.VISIBLE
                        && retryButton.getVisibility() != View.VISIBLE) {
                    // Still loading after 8s: offer retry instead of a
                    // silent blank; the load itself keeps going.
                    showLoading("التحميل بياخد وقت، استنى أو دوس حاول تاني", true);
                }
            }
        }, 8000);
    }

    private void showLoading(String text, boolean showRetry) {
        if (loadingOverlay == null) return;
        loadingText.setText(text);
        retryButton.setVisibility(showRetry ? View.VISIBLE : View.GONE);
        loadingOverlay.setVisibility(View.VISIBLE);
        loadingOverlay.bringToFront();
    }

    private void hideLoading() {
        if (loadingOverlay != null) loadingOverlay.setVisibility(View.GONE);
    }

    // Deep links (owner bug 2026-12-14, v1.0.5): "ابعتها تيليجرام" toasted
    // "التطبيق المطلوب مش موجود" because tg:/intent: URLs were fired as-is
    // and any failure was a dead-end toast. Now: try the target app first,
    // always fall back to the https equivalent (browser/WebView) when one
    // exists, and only toast when there is truly no fallback.
    private boolean handleUrl(String url) {
        if (url == null) return false;
        if (url.equals(suppressUrl)) { suppressUrl = null; return false; }
        String u = url.toLowerCase();
        if ((u.startsWith("http://") || u.startsWith("https://")) && u.contains(".apk")) {
            downloadAndInstall(url); return true;
        }
        Uri uri;
        try { uri = Uri.parse(url); } catch (Exception e) { return false; }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();

        if (scheme.equals("tg") || scheme.equals("telegram")) {
            if (tryStart(viewIntent(url))) return true;      // Telegram app
            String https = telegramHttpsFallback(uri);        // else https
            if (https != null) { openHttpsFallback(https); return true; }
            toastNoApp(); return true;
        }
        if (scheme.equals("intent")) {
            openIntentUri(url); return true;
        }
        if (scheme.equals("whatsapp")) {
            if (tryStart(viewIntent(url))) return true;
            String https = whatsappHttpsFallback(uri);
            if (https != null) { openHttpsFallback(https); return true; }
            toastNoApp(); return true;
        }
        if (scheme.equals("market")) {
            if (tryStart(viewIntent(url))) return true;
            String https = marketHttpsFallback(uri);
            if (https != null) { openHttpsFallback(https); return true; }
            toastNoApp(); return true;
        }
        if (scheme.equals("tel") || scheme.equals("mailto") || scheme.equals("sms")
                || scheme.equals("smsto") || scheme.equals("geo")) {
            if (!tryStart(viewIntent(url))) toastNoApp(); // no https equivalent
            return true;
        }
        if (scheme.equals("http") || scheme.equals("https")) {
            if (host.equals("t.me") || host.equals("telegram.me")
                    || host.equals("telegram.dog") || host.endsWith(".t.me")) {
                String tg = telegramDeepLink(uri);
                if (tg != null && tryStart(viewIntent(tg))) return true;
                return false; // no Telegram app: load the https page in WebView
            }
            if (host.equals("wa.me") || host.equals("api.whatsapp.com")
                    || host.equals("chat.whatsapp.com")) {
                String wa = whatsappDeepLink(uri);
                if (wa != null && tryStart(viewIntent(wa))) return true;
                return false; // load wa.me page in WebView as fallback
            }
            if (host.equals("m.me") || host.endsWith("messenger.com")
                    || (host.endsWith("facebook.com")
                        && (u.contains("/sharer") || u.contains("/dialog")))) {
                if (tryStart(viewIntent(url))) return true;
                return false; // fallback: load in WebView, never toast
            }
            return false; // normal web navigation stays in the WebView
        }
        if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob")
                || scheme.equals("javascript") || scheme.equals("file")
                || scheme.equals("content")) {
            return false;
        }
        // Unknown app scheme: try it, toast only if nothing handles it.
        if (!tryStart(viewIntent(url))) toastNoApp();
        return true;
    }

    private Intent viewIntent(String url) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url));
    }

    private boolean tryStart(Intent i) {
        try { startActivity(i); return true; }
        catch (ActivityNotFoundException e) { return false; }
        catch (Exception e) { return false; }
    }

    private void toastNoApp() {
        Toast.makeText(this, "التطبيق المطلوب مش موجود على الموبايل",
            Toast.LENGTH_LONG).show();
    }

    // https fallback: browser first (its t.me/wa.me page works and offers
    // the app), WebView if no browser handles it. Never a dead-end toast.
    private void openHttpsFallback(String https) {
        if (tryStart(viewIntent(https))) return;
        suppressUrl = https;
        webView.loadUrl(https);
    }

    private void openExternal(String url) { // download listener fallback
        if (url == null) return;
        if (!handleUrl(url)) { suppressUrl = url; webView.loadUrl(url); }
    }

    // intent://...#Intent;scheme=tg;package=org.telegram.messenger;
    //   S.browser_fallback_url=https%3A%2F%2Ft.me%2F...;end
    private void openIntentUri(String url) {
        Intent intent = null;
        try { intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME); }
        catch (Exception e) { /* fall through */ }
        if (intent != null) {
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.setComponent(null);
            if (tryStart(intent)) return;
            String fallback = intent.getStringExtra("browser_fallback_url");
            if (fallback != null && (fallback.startsWith("https://")
                    || fallback.startsWith("http://"))) {
                // The fallback may itself be a t.me link: route it through
                // handleUrl so Telegram still gets first try via tg://.
                if (!handleUrl(fallback)) { suppressUrl = fallback; webView.loadUrl(fallback); }
                return;
            }
            if (intent.getPackage() != null) { // app missing: retry unpinned
                intent.setPackage(null);
                if (tryStart(intent)) return;
            }
            Uri data = intent.getData();
            if (data != null && ("https".equals(data.getScheme())
                    || "http".equals(data.getScheme()))) {
                if (!handleUrl(data.toString())) {
                    suppressUrl = data.toString(); webView.loadUrl(data.toString());
                }
                return;
            }
            if (data != null && ("tg".equals(data.getScheme())
                    || "telegram".equals(data.getScheme()))) {
                String https = telegramHttpsFallback(data);
                if (https != null) { openHttpsFallback(https); return; }
            }
        }
        toastNoApp();
    }

    private String queryExcept(Uri uri, String... skip) {
        StringBuilder sb = new StringBuilder();
        try {
            for (String name : uri.getQueryParameterNames()) {
                boolean drop = false;
                for (String k : skip) if (k.equals(name)) drop = true;
                if (drop) continue;
                String v = uri.getQueryParameter(name);
                sb.append(sb.length() == 0 ? '?' : '&')
                  .append(Uri.encode(name)).append('=')
                  .append(Uri.encode(v == null ? "" : v));
            }
        } catch (Exception e) { /* opaque uri */ }
        return sb.toString();
    }

    // tg://resolve?domain=X&start=Y -> https://t.me/X?start=Y, etc.
    private String telegramHttpsFallback(Uri uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        try {
            if (host.equals("resolve")) {
                String domain = uri.getQueryParameter("domain");
                if (domain == null || domain.length() == 0) return null;
                if (domain.startsWith("@")) domain = domain.substring(1);
                if (domain.equals("share")) // tg://resolve?domain=share&url=&text=
                    return "https://t.me/share/url" + queryExcept(uri, "domain");
                return "https://t.me/" + Uri.encode(domain) + queryExcept(uri, "domain");
            }
            if (host.equals("join")) {
                String invite = uri.getQueryParameter("invite");
                if (invite != null) return "https://t.me/+" + Uri.encode(invite);
            }
            if (host.equals("msg_url") || host.equals("share")) {
                return "https://t.me/share/url" + queryExcept(uri);
            }
            if (host.equals("msg")) {
                String text = uri.getQueryParameter("text");
                return "https://t.me/share/url?text="
                    + Uri.encode(text == null ? "" : text);
            }
            if (host.equals("privatepost")) {
                String channel = uri.getQueryParameter("channel");
                String post = uri.getQueryParameter("post");
                if (channel != null && post != null)
                    return "https://t.me/c/" + Uri.encode(channel) + "/" + Uri.encode(post);
            }
            if (host.equals("addstickers") || host.equals("addtheme")
                    || host.equals("addemoji") || host.equals("addlist")) {
                String set = uri.getQueryParameter("set");
                if (set == null) set = uri.getQueryParameter("slug");
                if (set != null) return "https://t.me/" + host + "/" + Uri.encode(set);
            }
            if (host.equals("socks") || host.equals("proxy")) {
                return "https://t.me/" + host + queryExcept(uri);
            }
        } catch (Exception e) { /* no fallback */ }
        return null;
    }

    // https://t.me/X?start=Y -> tg://resolve?domain=X&start=Y, etc.
    private String telegramDeepLink(Uri uri) {
        java.util.List<String> seg = uri.getPathSegments();
        if (seg == null || seg.isEmpty()) return null;
        String first = seg.get(0);
        try {
            if (first.startsWith("+"))
                return "tg://join?invite=" + Uri.encode(first.substring(1));
            if (first.equals("joinchat") && seg.size() > 1)
                return "tg://join?invite=" + Uri.encode(seg.get(1));
            if (first.equals("share"))
                return "tg://msg_url" + queryExcept(uri);
            if (first.equals("c") && seg.size() > 2)
                return "tg://privatepost?channel=" + Uri.encode(seg.get(1))
                    + "&post=" + Uri.encode(seg.get(2));
            if ((first.equals("addstickers") || first.equals("addtheme")
                    || first.equals("addemoji") || first.equals("addlist"))
                    && seg.size() > 1)
                return "tg://" + first + "?set=" + Uri.encode(seg.get(1));
            if (first.equals("s") && seg.size() > 1) first = seg.get(1); // /s/channel preview
            String q = queryExcept(uri);
            if (seg.size() > 1 && seg.get(seg.size() - 1).matches("[0-9]+")
                    && !first.equals(seg.get(seg.size() - 1))) {
                String post = seg.get(seg.size() - 1);
                q = (q.length() == 0 ? "?" : q + "&") + "post=" + post;
            }
            return "tg://resolve?domain=" + Uri.encode(first)
                + q.replaceFirst("^\\?", "&");
        } catch (Exception e) { return null; }
    }

    private String whatsappHttpsFallback(Uri uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        try {
            if (host.equals("send")) {
                String phone = uri.getQueryParameter("phone");
                String text = uri.getQueryParameter("text");
                String base = "https://wa.me/"
                    + (phone == null ? "" : phone.replaceAll("[^0-9]", ""));
                return text == null ? base : base + "?text=" + Uri.encode(text);
            }
            if (host.equals("chat")) {
                String code = uri.getQueryParameter("code");
                if (code != null) return "https://chat.whatsapp.com/" + Uri.encode(code);
            }
        } catch (Exception e) { /* no fallback */ }
        return null;
    }

    private String whatsappDeepLink(Uri uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        try {
            if (host.equals("chat.whatsapp.com")) {
                java.util.List<String> seg = uri.getPathSegments();
                if (seg != null && !seg.isEmpty())
                    return "whatsapp://chat?code=" + Uri.encode(seg.get(0));
                return null;
            }
            String phone = uri.getQueryParameter("phone");
            if (phone == null && host.equals("wa.me")) {
                java.util.List<String> seg = uri.getPathSegments();
                if (seg != null && !seg.isEmpty()) phone = seg.get(0);
            }
            String text = uri.getQueryParameter("text");
            StringBuilder sb = new StringBuilder("whatsapp://send?");
            if (phone != null) sb.append("phone=")
                .append(Uri.encode(phone.replaceAll("[^0-9+]", ""))).append('&');
            if (text != null) sb.append("text=").append(Uri.encode(text));
            return sb.toString();
        } catch (Exception e) { return null; }
    }

    private String marketHttpsFallback(Uri uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        try {
            if (host.equals("details")) {
                String id = uri.getQueryParameter("id");
                if (id != null)
                    return "https://play.google.com/store/apps/details?id=" + Uri.encode(id);
            }
            if (host.equals("search")) {
                String q = uri.getQueryParameter("q");
                if (q != null)
                    return "https://play.google.com/store/search?q=" + Uri.encode(q) + "&c=apps";
            }
        } catch (Exception e) { /* no fallback */ }
        return null;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 2 && pendingPermission != null) {
            boolean ok = true;
            for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) pendingPermission.grant(pendingPermission.getResources());
            else pendingPermission.deny();
            pendingPermission = null;
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 3 && fileCallback != null) {
            Uri[] uris = null;
            if (result == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    uris = new Uri[n];
                    for (int i = 0; i < n; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    uris = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(uris);
            fileCallback = null;
        }
    }

    private void checkUpdate(final boolean manual) {
        getSharedPreferences("raseel_update", MODE_PRIVATE).edit()
            .putLong("last_update_check", System.currentTimeMillis()).apply();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(UPDATE_API).openConnection();
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    c.setConnectTimeout(8000); c.setReadTimeout(8000);
                    BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder(); String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    JSONObject rel = new JSONObject(sb.toString());
                    final String tag = rel.optString("tag_name", "").replace("v", "");
                    String apk = null;
                    JSONArray assets = rel.optJSONArray("assets");
                    if (assets != null) for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        if (a.optString("name", "").endsWith(".apk"))
                            apk = a.optString("browser_download_url", null);
                    }
                    final String apkUrl = apk;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (downloading || installLaunched) return;
                            if (apkUrl != null && newer(tag, VERSION)) {
                                // Mandatory update gate (owner order): newer version
                                // blocks the app until updated; latest = no popup.
                                if (updateDialog != null && updateDialog.isShowing()) return;
                                updateDialog = new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("تحديث إجباري")
                                    .setMessage("في نسخة جديدة من Raseel: v" + tag + "\nلازم تحدّث التطبيق عشان تكمل استخدام البرنامج.")
                                    .setCancelable(false)
                                    .setPositiveButton("تحديث دلوقتي", null)
                                    .create();
                                updateDialog.setCanceledOnTouchOutside(false);
                                updateDialog.show();
                                updateDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                    .setOnClickListener(new View.OnClickListener() {
                                        @Override public void onClick(View v) {
                                            downloadAndInstall(apkUrl);
                                        }
                                    });
                            } else if (manual) {
                                Toast.makeText(MainActivity.this,
                                    "انت على آخر نسخة v" + VERSION, Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } catch (Exception e) {
                    if (manual) runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this,
                        "مش قادر يتحقق من التحديث دلوقتي", Toast.LENGTH_LONG).show(); } });
                }
            }
        }).start();
    }


    private boolean downloading = false;

    // In-app update (owner order 2026-12-14): download the APK inside the
    // program with progress, then prompt install. Never redirect to a
    // browser/link.
    private void downloadAndInstall(final String apkUrl) {
        if (downloading) return;
        downloading = true;
        if (updateDialog != null && updateDialog.isShowing()) updateDialog.dismiss();
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100); bar.setProgress(0);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        final TextView label = new TextView(this);
        label.setText("بيتحمّل التحديث جوه البرنامج… 0%");
        box.addView(label);
        box.addView(bar);
        final AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("تحديث Raseel")
            .setView(box)
            .setCancelable(false)
            .create();
        dlg.setCanceledOnTouchOutside(false);
        dlg.show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    File dir = new File(getCacheDir(), "update");
                    if (!dir.exists()) dir.mkdirs();
                    File out = new File(dir, "Raseel.apk");
                    String url = apkUrl;
                    HttpURLConnection c = null;
                    for (int hop = 0; hop < 6; hop++) {
                        c = (HttpURLConnection) new URL(url).openConnection();
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(15000); c.setReadTimeout(30000);
                        c.setRequestProperty("User-Agent", "RaseelApp/" + VERSION);
                        int code = c.getResponseCode();
                        if (code >= 300 && code < 400) {
                            url = c.getHeaderField("Location");
                            c.disconnect();
                            continue;
                        }
                        if (code != 200) throw new Exception("HTTP " + code);
                        break;
                    }
                    long total = c.getContentLengthLong();
                    InputStream in = c.getInputStream();
                    FileOutputStream fos = new FileOutputStream(out);
                    byte[] buf = new byte[65536];
                    long done = 0; int n; int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            final int pct = (int) (done * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                runOnUiThread(new Runnable() { @Override public void run() {
                                    bar.setProgress(pct);
                                    label.setText("بيتحمّل التحديث جوه البرنامج… " + pct + "%");
                                }});
                            }
                        }
                    }
                    fos.close(); in.close(); c.disconnect();
                    if (out.length() < 100000) throw new Exception("apk too small");
                    runOnUiThread(new Runnable() { @Override public void run() {
                        downloading = false;
                        dlg.dismiss();
                        launchInstall();
                    }});
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() { @Override public void run() {
                        downloading = false;
                        dlg.dismiss();
                        Toast.makeText(MainActivity.this,
                            "التحميل ما كملش، جرّب تاني", Toast.LENGTH_LONG).show();
                    }});
                }
            }
        }).start();
    }

    private File updateApkFile() {
        return new File(new File(getCacheDir(), "update"), "Raseel.apk");
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26
            || getPackageManager().canRequestPackageInstalls();
    }

    // Tap update -> download inside the program -> install immediately.
    // No extra "اسمح" dialog of ours: the one-time install-unknown-apps
    // permission is an Android OS requirement, so we go straight to that
    // system screen once, remember the pending install, and onResume
    // launches the installer by itself the moment permission is granted.
    private void launchInstall() {
        File apk = updateApkFile();
        if (!apk.exists() || apk.length() < 100000) return;
        if (!canInstall()) {
            getSharedPreferences("raseel_update", MODE_PRIVATE).edit()
                .putBoolean("pending_install", true).apply();
            Toast.makeText(this,
                "اسمح مرة واحدة بتثبيت التطبيقات من Raseel، والتثبيت هيكمل لوحده",
                Toast.LENGTH_LONG).show();
            Intent settings = new Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName()));
            if (!tryStart(settings)
                    && !tryStart(new Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))) {
                tryStart(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS));
            }
            return;
        }
        getSharedPreferences("raseel_update", MODE_PRIVATE).edit()
            .putBoolean("pending_install", false).apply();
        try {
            Uri uri = Uri.parse("content://com.raseel.app.updateprovider/Raseel.apk");
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            installLaunched = true;
            startActivity(i);
        } catch (Exception e) {
            installLaunched = false;
            Toast.makeText(this, "مش قادر يفتح التثبيت", Toast.LENGTH_LONG).show();
        }
    }

    private boolean newer(String a, String b) {
        try {
            String[] x = a.split("\\."), y = b.split("\\.");
            for (int i = 0; i < Math.max(x.length, y.length); i++) {
                int xi = i < x.length ? Integer.parseInt(x[i].replaceAll("[^0-9]", "")) : 0;
                int yi = i < y.length ? Integer.parseInt(y[i].replaceAll("[^0-9]", "")) : 0;
                if (xi != yi) return xi > yi;
            }
        } catch (Exception e) { return false; }
        return false;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // No WebView state bundle: home always loads fresh and the site
        // restores session/workspace from localStorage itself.
    }
    @Override protected void onPause() {
        // Persist session before anything else: snapshot localStorage into
        // the native mirror (only after the open-time reconcile, so an
        // empty wiped storage can never erase the backup) and flush
        // cookies. Nothing here clears cache/storage/history: closing the
        // app must never log the user out.
        if (webView != null && sessionChecked && isRaseelHost(webView.getUrl())) {
            webView.evaluateJavascript(SNAPSHOT_JS, new ValueCallback<String>() {
                @Override public void onReceiveValue(String value) {
                    try {
                        if (value != null && !"null".equals(value))
                            saveSessionMirror(
                                new org.json.JSONTokener(value).nextValue().toString());
                    } catch (Exception e) { /* mirror already saved by hook */ }
                }
            });
        }
        CookieManager.getInstance().flush();
        if (webView != null) webView.onPause();
        super.onPause();
    }
    @Override protected void onStop() {
        CookieManager.getInstance().flush();
        super.onStop();
    }
    @Override protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        // Auto-resume: permission just granted in system settings ->
        // launch the installer immediately, no extra tap or dialog.
        SharedPreferences prefs = getSharedPreferences("raseel_update", MODE_PRIVATE);
        if (prefs.getBoolean("pending_install", false) && canInstall()
                && updateApkFile().exists() && updateApkFile().length() >= 100000) {
            launchInstall();
            return; // installer is opening; mandatory check runs on next resume
        }
        if (!installLaunched) {
            long last = prefs.getLong("last_update_check", 0);
            if (System.currentTimeMillis() - last > 30 * 60 * 1000L)
                checkUpdate(false);
        }
        installLaunched = false;
    }
    @Override protected void onDestroy() {
        if (webView != null) {
            // Detach then destroy the view only — WebView data (cookies,
            // DOM storage, cache) is deliberately left untouched so the
            // session survives close/reopen.
            android.view.ViewParent parent = webView.getParent();
            if (parent instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) parent).removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
