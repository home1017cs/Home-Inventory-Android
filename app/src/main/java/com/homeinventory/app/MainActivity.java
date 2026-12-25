package com.homeinventory.app;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import com.homeinventory.app.core.ApiResponse;
import com.homeinventory.app.core.InventoryApi;
import com.homeinventory.app.core.InventoryStore;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Single-screen Android shell for the local-first Home Inventory app. */
public class MainActivity extends Activity {
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + APP_HOST + "/index.html";
    private static final int REQUEST_IMPORT = 1001;
    private static final int REQUEST_EXPORT = 1002;
    private static final int REQUEST_SCAN = 1003;
    private static final String TAG = "HomeInventory";

    private WebView webView;
    private InventoryApi api;
    private Bridge bridge;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean scanInFlight;

    private byte[] pendingExportBytes;
    private String pendingExportMime;
    private String pendingExportName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        webView = findViewById(R.id.webview);
        webView.setBackgroundColor(Color.parseColor("#F3F0E8"));
        configureWebView();

        InventoryStore store = new InventoryStore(new AndroidSqlDb(this));
        api = new InventoryApi(store);
        bridge = new Bridge();
        webView.addJavascriptInterface(bridge, "AndroidInventory");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            EdgeToEdge.apply(this, findViewById(R.id.root));
        }

        if (savedInstanceState == null) {
            webView.loadUrl(START_URL);
        } else {
            webView.restoreState(savedInstanceState);
        }
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setGeolocationEnabled(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            settings.setAlgorithmicDarkeningAllowed(false);
        }

        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        webView.setWebViewClient(new LocalClient());
        webView.setWebChromeClient(new LocalChromeClient());
    }

    // ------------------------------------------------------------------ asset + local API routing
    private class LocalClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (!APP_HOST.equals(uri.getHost())) {
                return notFound();
            }
            if (!"GET".equalsIgnoreCase(request.getMethod()) && !"HEAD".equalsIgnoreCase(request.getMethod())) {
                return new WebResourceResponse("application/json", "utf-8", 404, "Not Found",
                        noStoreHeaders(), new ByteArrayInputStream(new byte[0]));
            }
            String path = uri.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                path = "/index.html";
            }
            if ("/favicon.ico".equals(path)) {
                path = "/static/favicon.svg";
            }
            if (path.startsWith("/api/")) {
                return notFound();
            }
            return serveAsset(path);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (!APP_HOST.equals(uri.getHost())) {
                return true;
            }
            String path = uri.getPath();
            if (path != null && path.startsWith("/api/export")) {
                bridge.download(path);
                return true;
            }
            return false;
        }
    }

    private static Map<String, String> noStoreHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("X-Content-Type-Options", "nosniff");
        return headers;
    }

    private static WebResourceResponse notFound() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers,
                new ByteArrayInputStream("Not found".getBytes(StandardCharsets.UTF_8)));
    }

    private WebResourceResponse serveAsset(String path) {
        if (path.contains("..") || path.contains("\\")) {
            return notFound();
        }
        String assetPath = "www" + path;
        try {
            InputStream input = getAssets().open(assetPath);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            input.close();
            byte[] bytes = buffer.toByteArray();
            String mime = mimeTypeFor(path);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-cache");
            headers.put("X-Content-Type-Options", "nosniff");
            return new WebResourceResponse(mime, "utf-8", 200, "OK", headers, new ByteArrayInputStream(bytes));
        } catch (IOException exc) {
            return notFound();
        }
    }

    private static String mimeTypeFor(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html")) return "text/html";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".js")) return "text/javascript";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".webmanifest")) return "application/manifest+json";
        return "application/octet-stream";
    }

    private class LocalChromeClient extends WebChromeClient {
        @Override
        public boolean onConsoleMessage(ConsoleMessage message) {
            Log.d(TAG, message.message() + " (" + message.sourceId() + ":" + message.lineNumber() + ")");
            return true;
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(null);
            }
            filePathCallback = callback;
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                startActivityForResult(intent, REQUEST_IMPORT);
                return true;
            } catch (Exception exc) {
                filePathCallback = null;
                callback.onReceiveValue(null);
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_IMPORT) {
            ValueCallback<Uri[]> callback = filePathCallback;
            filePathCallback = null;
            if (callback == null) return;
            Uri uri = resultCode == RESULT_OK && data != null ? data.getData() : null;
            if (uri != null) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                    // The temporary grant is still enough to read the file.
                }
                callback.onReceiveValue(new Uri[]{uri});
            } else {
                callback.onReceiveValue(null);
            }
        } else if (requestCode == REQUEST_EXPORT) {
            byte[] bytes = pendingExportBytes;
            String name = pendingExportName;
            pendingExportBytes = null;
            pendingExportMime = null;
            pendingExportName = null;
            if (resultCode != RESULT_OK || data == null || data.getData() == null || bytes == null) {
                return;
            }
            Uri uri = data.getData();
            OutputStream output = null;
            try {
                try {
                    output = getContentResolver().openOutputStream(uri, "wt");
                } catch (Exception exc) {
                    output = getContentResolver().openOutputStream(uri, "w");
                }
                if (output == null) output = getContentResolver().openOutputStream(uri, "w");
                if (output == null) throw new IOException("No output stream");
                try (OutputStream stream = output) {
                    stream.write(bytes);
                    stream.flush();
                }
                Toast.makeText(this, "Saved " + (name == null ? "file" : name), Toast.LENGTH_SHORT).show();
            } catch (Exception exc) {
                Log.e(TAG, "Export failed", exc);
                if (output != null) {
                    try {
                        output.close();
                    } catch (Exception ignored) {
                    }
                }
                Toast.makeText(this, "Could not save the file.", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQUEST_SCAN) {
            scanInFlight = false;
            String code = resultCode == RESULT_OK && data != null
                    ? data.getStringExtra(ScannerActivity.EXTRA_CODE) : null;
            if (code != null && !code.isEmpty()) {
                String format = data.getStringExtra(ScannerActivity.EXTRA_FORMAT);
                notifyBarcodeResult(code, format == null ? "" : format);
            } else {
                notifyScanCancelled();
            }
        }
    }

    private void notifyBarcodeResult(String code, String format) {
        if (webView == null) return;
        String script = "(function(){if(typeof window.__homeInventoryBarcodeResult==='function'){"
                + "window.__homeInventoryBarcodeResult("
                + JSONObject.quote(code) + "," + JSONObject.quote(format) + ");}})();";
        webView.evaluateJavascript(script, null);
    }

    private void notifyScanCancelled() {
        if (webView == null) return;
        webView.evaluateJavascript(
                "(function(){if(typeof window.__homeInventoryBarcodeCancelled==='function'){"
                        + "window.__homeInventoryBarcodeCancelled();}})();", null);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    // ------------------------------------------------------------------ bridge
    private final class Bridge {
        @JavascriptInterface
        public String request(String method, String path, String body) {
            ApiResponse response = api.handle(method, path, body);
            try {
                JSONObject envelope = new JSONObject();
                envelope.put("status", response.status);
                envelope.put("body", response.bodyText());
                return envelope.toString();
            } catch (Exception exc) {
                return "{\"status\":500,\"body\":\"{\\\"error\\\":\\\"Something went wrong.\\\"}\"}";
            }
        }

        @JavascriptInterface
        public void download(String path) {
            if (path == null || (!"/api/export".equals(path) && !"/api/export.csv".equals(path))) return;
            final ApiResponse response = api.handle("GET", path, null);
            if (response.status != 200) return;
            runOnUiThread(() -> {
                pendingExportBytes = response.body;
                pendingExportMime = path.endsWith(".csv") ? "text/csv" : "application/json";
                pendingExportName = response.filename;
                try {
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType(pendingExportMime);
                    intent.putExtra(Intent.EXTRA_TITLE, pendingExportName);
                    startActivityForResult(intent, REQUEST_EXPORT);
                } catch (Exception exc) {
                    pendingExportBytes = null;
                    Toast.makeText(MainActivity.this, "Could not open the file picker.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public boolean copyText(String text) {
            if (text == null) return false;
            final boolean[] copied = {false};
            final CountDownLatch latch = new CountDownLatch(1);
            runOnUiThread(() -> {
                try {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("Home Inventory", text));
                        copied[0] = true;
                    }
                } catch (Exception exc) {
                    Log.e(TAG, "Clipboard copy failed", exc);
                } finally {
                    latch.countDown();
                }
            });
            try {
                latch.await(1500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException exc) {
                Thread.currentThread().interrupt();
            }
            return copied[0];
        }

        @JavascriptInterface
        public void scanBarcode() {
            runOnUiThread(() -> {
                if (scanInFlight || isFinishing()) return;
                scanInFlight = true;
                try {
                    Intent intent = new Intent(MainActivity.this, ScannerActivity.class);
                    startActivityForResult(intent, REQUEST_SCAN);
                } catch (Exception exc) {
                    scanInFlight = false;
                    Log.e(TAG, "Could not start camera scanner", exc);
                    Toast.makeText(MainActivity.this,
                            "Could not open the camera scanner.", Toast.LENGTH_SHORT).show();
                    notifyScanCancelled();
                }
            });
        }
    }

    // ------------------------------------------------------------------ lifecycle/back
    @Override
    public void onBackPressed() {
        webView.evaluateJavascript(
                "(function(){var m=document.getElementById('modal');"
                        + "if(m&&m.open){var f=m.querySelector('.inline-add:not([hidden])');"
                        + "if(f){document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true,cancelable:true}));return true;}"
                        + "var b=m.querySelector('[data-action=\"close-modal\"]');"
                        + "if(b){b.click();}else{m.close();}return true;}return false;})()",
                value -> {
                    if ("true".equals(value)) return;
                    if (webView.canGoBack()) {
                        webView.goBack();
                    } else {
                        MainActivity.super.onBackPressed();
                    }
                });
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidInventory");
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        if (api != null) {
            try {
                api.getStore().getDb().close();
            } catch (Exception ignored) {
            }
            api = null;
        }
        super.onDestroy();
    }

    @TargetApi(Build.VERSION_CODES.R)
    private static class EdgeToEdge {
        static void apply(Activity activity, View root) {
            Window window = activity.getWindow();
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.getInsetsController().setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout()
                                | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }
    }
}
