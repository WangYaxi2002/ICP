package io.icp.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Displays only the bundled uni-app build. No external pages have access to the bridge. */
public final class MainActivity extends Activity {
    private static final String LOCAL = "https://icp.localhost";
    private static final int SAVE_CSV = 32;
    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private WebView browser;
    private SharedPreferences prefs;
    private CookieVault vault;
    private volatile String origin;
    private int exportId;
    private String exportPath;
    private boolean paused;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("icp", MODE_PRIVATE);
        origin = prefs.getString("server", "");
        vault = new CookieVault(prefs);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow()
                .getDecorView()
                .setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        browser = new WebView(this);
        browser.setBackgroundColor(Color.WHITE);
        WebSettings settings = browser.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        browser.setWebViewClient(new Assets());
        browser.addJavascriptInterface(new Bridge(), "IcpNative");
        FrameLayout container = new FrameLayout(this);
        container.addView(browser);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            container.setOnApplyWindowInsetsListener(
                    (v, insets) -> {
                        android.graphics.Insets padding =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.displayCutout()
                                                | WindowInsets.Type.ime());
                        v.setPadding(padding.left, padding.top, padding.right, padding.bottom);
                        return WindowInsets.CONSUMED;
                    });
        }
        setContentView(container);
        browser.loadUrl(LOCAL + "/");
    }

    private final class Assets extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri uri = req.getUrl();
            String path = uri.getPath();
            if ("https".equals(uri.getScheme())
                    && "icp.localhost".equals(uri.getAuthority())
                    && "GET".equals(req.getMethod())
                    && path != null
                    && (path.equals("/") || path.matches("/assets/[a-zA-Z0-9_.-]+"))) {
                String name = path.equals("/") ? "index.html" : path.substring(1);
                String type =
                        name.endsWith(".js")
                                ? "text/javascript"
                                : name.endsWith(".css")
                                        ? "text/css"
                                        : name.endsWith(".svg")
                                                ? "image/svg+xml"
                                                : name.endsWith(".png") ? "image/png" : "text/html";
                try {
                    Map<String, String> headers = new HashMap<>();
                    headers.put(
                            "Content-Security-Policy",
                            "default-src 'none'; script-src 'self'; style-src 'self'"
                                + " 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'"
                                + " data:; base-uri 'none'; form-action 'none'; frame-src 'none'");
                    headers.put("Cache-Control", "no-store");
                    return new WebResourceResponse(
                            type, "UTF-8", 200, "OK", headers, getAssets().open(name));
                } catch (IOException ignored) {
                }
            }
            return new WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    404,
                    "Not Found",
                    new HashMap<>(),
                    new ByteArrayInputStream(new byte[0]));
        }
    }

    private final class Bridge {
        @JavascriptInterface
        public String server() {
            return origin;
        }

        @JavascriptInterface
        public void invoke(int id, String payload) {
            if (queue.isShutdown()) return;
            queue.execute(
                    () -> {
                        try {
                            JSONObject data = new JSONObject(payload);
                            String action = data.getString("action");
                            if ("connect".equals(action)) {
                                IcpClient probe = new IcpClient(data.getString("address"), null);
                                IcpClient.Response response = probe.get("/health");
                                if (response.status != 200
                                        || !"UP"
                                                .equals(
                                                        new JSONObject(response.text)
                                                                .optString("status"))) {
                                    fail(id, "BAD_SERVER");
                                    return;
                                }
                                vault.clear();
                                origin = probe.origin;
                                prefs.edit().putString("server", origin).commit();
                                reply(id, 200, new JSONObject().put("address", origin).toString());
                            } else if ("forget".equals(action)) {
                                vault.clear();
                                reply(id, 204, "");
                            } else if ("export".equals(action)) {
                                String path = data.getString("path");
                                String file =
                                        data.optString("filename", "ICP.csv")
                                                .replaceAll("[/\\\\\\p{Cntrl}]", "_");
                                runOnUiThread(() -> chooseFile(id, path, file));
                            } else if ("request".equals(action)) {
                                Map<String, String> headers = new HashMap<>();
                                JSONObject h = data.optJSONObject("headers");
                                if (h != null) {
                                    for (Iterator<String> keys = h.keys(); keys.hasNext(); ) {
                                        String key = keys.next();
                                        headers.put(key, h.getString(key));
                                    }
                                }
                                IcpClient.Response response =
                                        new IcpClient(origin, vault)
                                                .call(
                                                        data.getString("method"),
                                                        data.getString("path"),
                                                        data.optString("body", ""),
                                                        headers,
                                                        null);
                                reply(id, response.status, response.text);
                            } else fail(id, "BAD_ADDRESS");
                        } catch (IcpClient.Failure failure) {
                            fail(id, failure.code);
                        } catch (IOException offline) {
                            fail(id, "NETWORK_ERROR");
                        } catch (Exception invalid) {
                            fail(id, "BAD_SERVER");
                        }
                    });
        }
    }

    private void chooseFile(int id, String path, String filename) {
        if (isDestroyed() || isFinishing() || exportPath != null) {
            fail(id, "EXPORT_FAILED");
            return;
        }
        exportId = id;
        exportPath = path;
        try {
            Intent save =
                    new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("text/csv")
                            .putExtra(Intent.EXTRA_TITLE, filename);
            startActivityForResult(save, SAVE_CSV);
        } catch (RuntimeException unavailable) {
            exportPath = null;
            fail(id, "EXPORT_FAILED");
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent intent) {
        super.onActivityResult(code, result, intent);
        if (code != SAVE_CSV || exportPath == null) return;
        final int id = exportId;
        final String path = exportPath;
        exportPath = null;
        if (result != RESULT_OK || intent == null || intent.getData() == null) {
            fail(id, "EXPORT_CANCELLED");
            return;
        }
        Uri file = intent.getData();
        queue.execute(
                () -> {
                    try {
                        IcpClient.Response response;
                        try (OutputStream out = getContentResolver().openOutputStream(file, "w")) {
                            if (out == null) throw new IOException();
                            response =
                                    new IcpClient(origin, vault)
                                            .call("GET", path, "", new HashMap<>(), out);
                        }
                        reply(id, response.status, response.text);
                    } catch (Exception error) {
                        fail(id, "EXPORT_FAILED");
                    }
                });
    }

    private void fail(int id, String code) {
        reply(id, 0, "{\"code\":" + JSONObject.quote(code) + "}");
    }

    private void reply(int id, int status, String data) {
        String quoted =
                JSONObject.quote(data).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        runOnUiThread(
                () -> {
                    if (!isFinishing() && !isDestroyed())
                        browser.evaluateJavascript(
                                "window.icpResult(" + id + "," + status + "," + quoted + ")", null);
                });
    }

    @Override
    protected void onPause() {
        paused = true;
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (paused && browser != null)
            browser.evaluateJavascript("window.dispatchEvent(new Event('icp:resume'))", null);
        paused = false;
    }

    @Override
    public void onBackPressed() {
        browser.evaluateJavascript(
                "window.dispatchEvent(new Event('icp:back',{cancelable:true}))",
                allowed -> {
                    if ("true".equals(allowed)) moveTaskToBack(true);
                });
    }

    @Override
    protected void onDestroy() {
        queue.shutdownNow();
        browser.removeJavascriptInterface("IcpNative");
        browser.destroy();
        super.onDestroy();
    }
}
