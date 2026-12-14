package com.raseel.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String HOME = "https://raseel.pages.dev/";
    private static final String VERSION = "1.0.4";
    private static final String UPDATE_API =
        "https://api.github.com/repos/eslamfifty40-byte/Raseel-updates/releases/latest";
    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingPermission;
    private AlertDialog updateDialog;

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

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF061711);
        root.addView(webView, new LinearLayout.LayoutParams(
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
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        String ua = s.getUserAgentString();
        if (ua != null) s.setUserAgentString(ua.replace("; wv", "") + " RaseelApp/" + VERSION);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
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
                openExternal(url);
            }
        });

        if (savedInstanceState != null) webView.restoreState(savedInstanceState);
        else webView.loadUrl(HOME);
        checkUpdate(false);
    }

    private boolean handleUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        boolean external = u.startsWith("tg:") || u.startsWith("whatsapp:")
            || u.startsWith("tel:") || u.startsWith("mailto:") || u.startsWith("sms:")
            || u.startsWith("intent:") || u.startsWith("market:")
            || u.contains("://t.me/") || u.contains("://telegram.me/")
            || u.contains("wa.me/") || u.contains("api.whatsapp.com")
            || u.contains("://m.me/") || u.contains("messenger.com")
            || u.contains("facebook.com/sharer") || u.contains("facebook.com/dialog");
        if (external) { openExternal(url); return true; }
        return false;
    }

    private void openExternal(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "التطبيق المطلوب مش موجود على الموبايل", Toast.LENGTH_LONG).show();
        }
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
                                            openExternal(apkUrl);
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
        if (webView != null) webView.saveState(out);
    }
    @Override protected void onPause() {
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }
    @Override protected void onResume() { super.onResume(); if (webView != null) webView.onResume(); checkUpdate(false); }
    @Override protected void onDestroy() { if (webView != null) webView.destroy(); super.onDestroy(); }
}
