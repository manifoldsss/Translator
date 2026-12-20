package app.wordlens.reader;

import android.content.Context;
import android.content.res.AssetManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** One local Bergamot worker, with at most one translation direction resident at a time. */
final class BundledTranslator {
    static final String NAME = "Bergamot";
    static final String CACHE_ID = "bergamot:enzh3.0-zhen3.1";
    static final String ENABLED = "use_bundled_en_zh";
    private static final String ORIGIN = "https://wordlens.invalid";
    private static final String PAGE = ORIGIN + "/index.html";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // The active request and the queued idle release keep the worker alive while needed.
    private static WeakReference<BundledTranslator> cached = new WeakReference<>(null);

    private static BundledTranslator worker() {
        BundledTranslator engine = cached.get();
        if (engine == null) {
            engine = new BundledTranslator();
            cached = new WeakReference<>(engine);
        }
        return engine;
    }

    private final Runnable release = this::dispose;
    // Everything below except the request latch is confined to the main looper.
    private WebView browser;
    private WebMessagePort port;
    private Request active;

    static boolean enabled(Context context) {
        return Account.prefs(context).getBoolean(ENABLED, true);
    }

    static boolean supports(String from, String to) {
        return ("en".equals(from) && "zh".equals(to)) || ("zh".equals(from) && "en".equals(to));
    }

    private static final class Request {
        final CountDownLatch done = new CountDownLatch(1);
        final String input;
        String answer;
        Request(String input) { this.input = input; }
    }

    // Call only on the translation thread. No script, text or model comes from the network.
    static synchronized String translate(Context context, String text, String from, Completion job) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Background only");
        job.checkCancelled();
        Context app = context.getApplicationContext();
        Request request = new Request(new JSONObject().put("text", text).put("from", from).toString());
        BundledTranslator engine = worker();
        MAIN.post(() -> engine.start(app, request));
        try {
            for (int i = 0; i < 300; i++) {
                job.checkCancelled();
                if (!request.done.await(200, TimeUnit.MILLISECONDS)) continue;
                job.checkCancelled();
                if (request.answer == null || Completion.blank(request.answer))
                    throw new Completion.ServiceError(context.getString(R.string.bundled_failed));
                return request.answer;
            }
            throw new Completion.ServiceError(context.getString(R.string.translation_timeout));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            MAIN.post(() -> { if (engine.active == request) engine.finish(null); });
        }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void start(Context app, Request request) {
        MAIN.removeCallbacks(release);
        active = request;
        try {
            if (port != null) { send(); return; }
            browser = new WebView(app);
            WebSettings settings = browser.getSettings();
            settings.setAllowContentAccess(false);
            settings.setAllowFileAccess(false);
            settings.setBlockNetworkLoads(true);
            settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
            settings.setJavaScriptEnabled(true);
            browser.setWebViewClient(new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    return resource(app.getAssets(), request.getUrl());
                }

                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return true; }

                @Override public void onPageFinished(WebView view, String url) {
                    if (view != browser || port != null || !PAGE.equals(url)) return;
                    try {
                        WebMessagePort[] pair = view.createWebMessageChannel();
                        port = pair[0];
                        port.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
                            @Override public void onMessage(WebMessagePort source, WebMessage message) {
                                if (source != port || active == null) return;
                                try { finish(new JSONObject(message.getData()).optString("answer", null)); }
                                catch (org.json.JSONException e) { finish(null); }
                            }
                        });
                        view.postWebMessage(new WebMessage("start", new WebMessagePort[]{pair[1]}), Uri.parse(ORIGIN));
                        send();
                    } catch (RuntimeException e) { finish(null); }
                }

                @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    if (view == browser) finish(null);
                    return true;
                }
            });
            browser.loadUrl(PAGE);
        } catch (RuntimeException | LinkageError e) { finish(null); }
    }

    private void send() { port.postMessage(new WebMessage(active.input)); }

    private void finish(String answer) {
        Request request = active;
        active = null;
        if (request != null) {
            request.answer = answer;
            request.done.countDown();
        }
        if (answer == null) dispose();
        else MAIN.postDelayed(release, 60_000);
    }

    private void dispose() {
        MAIN.removeCallbacks(release);
        WebView old = browser;
        WebMessagePort previous = port;
        browser = null;
        port = null;
        if (previous != null) try { previous.close(); } catch (RuntimeException ignored) { }
        if (old != null) old.destroy();
    }

    private static WebResourceResponse resource(AssetManager assets, Uri uri) {
        String path = uri.getPath();
        if (path != null && (ORIGIN + path).equals(uri.toString()) && path.matches("/[A-Za-z0-9._-]+")) {
            String file = "bergamot" + path;
            String type;
            switch (path) {
                case "/index.html": type = "text/html"; break;
                case "/offline.js":
                case "/translator-worker.js":
                case "/bergamot-translator-worker.js": type = "application/javascript"; break;
                case "/bergamot-translator-worker.wasm": type = "application/wasm"; break;
                default: type = "application/octet-stream";
            }
            try {
                // Android Gradle Plugin expands .gz sources and removes that suffix at mergeAssets.
                InputStream data = assets.open(file, AssetManager.ACCESS_STREAMING);
                return new WebResourceResponse(type, null, data);
            } catch (IOException ignored) { }
        }
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not found", null,
                new ByteArrayInputStream(new byte[0]));
    }
}
