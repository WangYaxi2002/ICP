package io.icp.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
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

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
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
    private final ExecutorService localQueue = Executors.newSingleThreadExecutor();
    private WebView browser;
    private SharedPreferences prefs;
    private CookieVault vault;
    private OfflineDatabase offline;
    private ConnectivityManager connectivity;
    private volatile String origin;
    private CsvExport pendingExport;
    private boolean paused;

    private final ConnectivityManager.NetworkCallback networks =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    connectivityChanged();
                }

                @Override
                public void onLost(Network network) {
                    connectivityChanged();
                }
            };

    private void connectivityChanged() {
        if (!isDestroyed() && !isFinishing()) {
            browser.evaluateJavascript("window.dispatchEvent(new Event('icp:connectivity'))", null);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("icp", MODE_PRIVATE);
        origin = prefs.getString("server", "");
        vault = new CookieVault(prefs);
        offline = new OfflineDatabase(getApplicationContext());
        connectivity = getSystemService(ConnectivityManager.class);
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
        connectivity.registerDefaultNetworkCallback(networks, new Handler(getMainLooper()));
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
        public int storageVersion() {
            return 1;
        }

        @JavascriptInterface
        public boolean online() {
            return connectivity.getActiveNetwork() != null;
        }

        @JavascriptInterface
        public String server() {
            return origin;
        }

        @JavascriptInterface
        public void invoke(int id, String payload) {
            JSONObject data;
            try {
                data = new JSONObject(payload);
            } catch (JSONException | RuntimeException invalid) {
                fail(id, "BAD_SERVER");
                return;
            }
            String action = data.optString("action");
            boolean local = "localRead".equals(action)
                    || "localWrite".equals(action)
                    || "localExport".equals(action);
            // Offline work must never wait behind a stalled request to the server.
            enqueue(
                    local ? localQueue : queue,
                    () -> {
                        try {
                            if (local && !allowedAddress(data.opt("address"))) {
                                fail(id, "LOCAL_STORAGE_ERROR");
                                return;
                            }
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
                            } else if ("localRead".equals(action) || "localWrite".equals(action)) {
                                localStorage(id, action, data);
                            } else if ("export".equals(action) || "localExport".equals(action)) {
                                String address = local ? data.getString("address") : origin;
                                CsvExport csv = new CsvExport(id, address, data, local);
                                runOnUiThread(() -> chooseFile(csv));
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
                            fail(id, local ? "LOCAL_STORAGE_ERROR" : "BAD_SERVER");
                        }
                    });
        }
    }

    private void enqueue(ExecutorService worker, Runnable work) {
        synchronized (worker) {
            if (!worker.isShutdown()) worker.execute(work);
        }
    }

    private boolean allowedAddress(Object address) {
        // Only an explicit empty string selects the device's independent offline workspace.
        return "".equals(address) || origin.equals(address);
    }

    private void localStorage(int id, String action, JSONObject data) {
        try {
            String address = data.getString("address");
            if ("localRead".equals(action)) {
                String value = offline.read(address, (String) data.get("key"));
                JSONObject result =
                        new JSONObject().put("value", value == null ? JSONObject.NULL : value);
                reply(id, 200, result.toString());
            } else {
                offline.write(address, data.getJSONObject("values"));
                reply(id, 204, "");
            }
        } catch (Exception error) {
            fail(id, "LOCAL_STORAGE_ERROR");
        }
    }

    private static final class CsvExport {
        final int id;
        final String address;
        final String filename;
        final String path;
        final String body;

        CsvExport(int id, String address, JSONObject data, boolean local) throws JSONException {
            this.id = id;
            this.address = address;
            filename = data.optString("filename", "ICP.csv").replaceAll("[/\\\\\\p{Cntrl}]", "_");
            path = local ? null : data.getString("path");
            body = local ? (String) data.get("body") : null;
        }
    }

    private void chooseFile(CsvExport csv) {
        if (isDestroyed() || isFinishing() || pendingExport != null || !allowedAddress(csv.address)) {
            fail(csv.id, "EXPORT_FAILED");
            return;
        }
        pendingExport = csv;
        try {
            Intent save =
                    new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("text/csv")
                            .putExtra(Intent.EXTRA_TITLE, csv.filename);
            startActivityForResult(save, SAVE_CSV);
        } catch (RuntimeException unavailable) {
            pendingExport = null;
            fail(csv.id, "EXPORT_FAILED");
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent intent) {
        super.onActivityResult(code, result, intent);
        if (code != SAVE_CSV || pendingExport == null) return;
        final CsvExport csv = pendingExport;
        pendingExport = null;
        if (result != RESULT_OK || intent == null || intent.getData() == null) {
            fail(csv.id, "EXPORT_CANCELLED");
            return;
        }
        Uri file = intent.getData();
        enqueue(
                csv.body != null ? localQueue : queue,
                () -> {
                    try {
                        if (!"content".equals(file.getScheme()) || !allowedAddress(csv.address)) {
                            throw new IOException();
                        }
                        IcpClient.Response response;
                        try (OutputStream out = getContentResolver().openOutputStream(file, "w")) {
                            if (out == null) throw new IOException();
                            if (csv.body != null) {
                                out.write(csv.body.getBytes(StandardCharsets.UTF_8));
                                response = new IcpClient.Response(204, "");
                            } else {
                                response = new IcpClient(origin, vault)
                                        .call("GET", csv.path, "", new HashMap<>(), out);
                            }
                        }
                        reply(csv.id, response.status, response.text);
                    } catch (Exception error) {
                        fail(csv.id, "EXPORT_FAILED");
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
        connectivity.unregisterNetworkCallback(networks);
        browser.removeJavascriptInterface("IcpNative");
        pendingExport = null;
        synchronized (queue) {
            queue.shutdownNow();
        }
        synchronized (localQueue) {
            // Close only after all previously accepted transactions have finished.
            localQueue.execute(offline::close);
            localQueue.shutdown();
        }
        browser.destroy();
        super.onDestroy();
    }
}
