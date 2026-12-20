package app.wordlens.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.net.Uri;
import android.util.Base64;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.Socket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

/** Run with: adb shell am instrument -w app.wordlens.reader.test/app.wordlens.reader.ChatGptChecks */
public final class ChatGptChecks extends Instrumentation {
    private int passed, refreshes, revoked, responses, apiRequests;
    private JSONObject lastRequest;
    private JSONObject authResponse, keys;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    private void check(boolean valid, String label) {
        if (!valid) throw new AssertionError(label);
        passed++;
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int code = Activity.RESULT_CANCELED;
        String file = "test-" + UUID.randomUUID();
        Context sandbox = new ContextWrapper(getTargetContext()) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return super.getSharedPreferences(file, mode);
            }
        };
        try {
            // Only this instrumented process receives fake HTTPS responses. No live credentials.
            URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
                @Override protected HttpsURLConnection openConnection(URL url) { return new Fake(url); }
            } : null);
            runChecks(sandbox);
            result.putString("stream", "PASS " + passed + " ChatGPT integration checks\n");
            code = Activity.RESULT_OK;
        } catch (Throwable e) {
            result.putString("stream", android.util.Log.getStackTraceString(e));
        } finally {
            Account.prefs(sandbox).edit().clear().commit();
            finish(code, result);
        }
    }

    private interface Call { void run() throws Exception; }

    private void rejects(Class<? extends Exception> expected, Call operation) throws Exception {
        try { operation.run(); }
        catch (Exception e) {
            if (!expected.isInstance(e)) throw e;
            passed++;
            return;
        }
        throw new AssertionError("Expected " + expected.getName());
    }

    private static String encode(byte[] data) {
        return Base64.encodeToString(data, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static void callback(Uri url, String query) throws Exception {
        Uri r = Uri.parse(url.getQueryParameter("redirect_uri"));
        try (Socket socket = new Socket("127.0.0.1", r.getPort())) {
            socket.setSoTimeout(3000);
            String request = "GET " + r.getPath() + "?" + query + " HTTP/1.1\r\nHost: " + r.getAuthority() + "\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            while (socket.getInputStream().read() != -1) { }
        }
    }

    private JSONObject authenticate(Context context) throws Exception {
        try (ChatGptLogin login = ChatGpt.start(context, true)) {
            Uri url = login.url;
            check(url.getHost().equals("auth.openai.com") && url.getQueryParameter("code_challenge").length() == 43
                    && url.getQueryParameter("client_id").equals("dynamic_agent_client"), "PKCE registration");
            FutureTask<Uri> result = new FutureTask<>(() -> login.awaitCallback("Return"));
            new Thread(result).start();
            callback(url, "state=unrelated&code=oops");
            callback(url, "state=" + url.getQueryParameter("state") + "&code=ok&client_id=test-client");
            Uri response = result.get(4, TimeUnit.SECONDS);
            check("ok".equals(response.getQueryParameter("code")), "ignore unrelated callback");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            RSAPublicKey pub = (RSAPublicKey) pair.getPublic();
            JSONArray jwks = new JSONArray().put(new JSONObject().put("kid", "test").put("kty", "RSA")
                    .put("n", encode(pub.getModulus().toByteArray())).put("e", encode(pub.getPublicExponent().toByteArray())));
            keys = new JSONObject().put("keys", jwks);
            long now = System.currentTimeMillis() / 1000;
            String nonce = url.getQueryParameter("nonce");
            JSONObject claims = new JSONObject().put("iss", ChatGpt.AUTH).put("sub", "test-user")
                    .put("email", "test@example.invalid").put("aud", "test-client")
                    .put("iat", now).put("exp", now + 900).put("nonce", nonce);
            String input = encode("{\"alg\":\"RS256\",\"kid\":\"test\"}".getBytes(StandardCharsets.UTF_8))
                    + "." + encode(claims.toString().getBytes(StandardCharsets.UTF_8));
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(pair.getPrivate());
            sig.update(input.getBytes(StandardCharsets.US_ASCII));
            String jwt = input + "." + encode(sig.sign());
            rejects(SecurityException.class, () -> ChatGptLogin.verify(jwt, jwks, "test-client", "wrong"));
            rejects(SecurityException.class, () -> ChatGptLogin.verify(jwt, jwks, "wrong", nonce));
            rejects(SecurityException.class, () -> ChatGptLogin.verify(input + "." + encode(new byte[256]),
                    jwks, "test-client", nonce));
            authResponse = new JSONObject().put("access_token", "access-test").put("refresh_token", "renew-test")
                    .put("expires_in", 10).put("scope", "openid").put("id_token", jwt);
            rejects(ChatGpt.Failure.class, () -> ChatGpt.update(new JSONObject(), authResponse));
            authResponse.put("scope", "resource.invoke chatgpt.tokens.use.direct");
            return login.exchange(response);
        }
    }

    private void checkModelRows(Context context) {
        String[] ids = {"gpt-6.1-terra", "gpt-6.2-sol", "gpt-6-luna", "gpt-6.3-astra", "gpt-6.2-astra", "unknown"};
        String[] labels = {"GPT-6.1 Terra", "GPT-6.2 Sol", "GPT-6 Luna", "GPT-6.3 Astra",
                "GPT-6.2-Astra", "A longer model name that should wrap on narrow screens"};
        int[] hints = {R.string.chat_hint_terra, R.string.chat_hint_sol, R.string.chat_hint_luna,
                R.string.chat_hint_astra};
        for (boolean dark : new boolean[]{false, true}) {
            Context themed = new android.view.ContextThemeWrapper(AppAppearance.withNightMode(context, dark),
                    dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
            for (int width : new int[]{310, 256}) {
                android.content.res.Configuration config = new android.content.res.Configuration();
                config.fontScale = width == 310 ? 1f : 1.4f;
                config.setLocale(width == 310 ? java.util.Locale.SIMPLIFIED_CHINESE : java.util.Locale.ENGLISH);
                Context device = new android.view.ContextThemeWrapper(themed.createConfigurationContext(config),
                        dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
                android.widget.ListView list = new android.widget.ListView(device);
                android.widget.ArrayAdapter<String> rows = ChatGptSettings.modelRows(device, ids, labels);
                ChatGptSettings.ModelRow row = null;
                float density = device.getResources().getDisplayMetrics().density;
                int spec = View.MeasureSpec.makeMeasureSpec(Math.round(width * density), View.MeasureSpec.EXACTLY);
                int[] heights = new int[ids.length];
                // ListView reuses rows repeatedly when measuring a long dialog and when scrolling.
                for (int pass = 0; pass < 6; pass++) {
                    for (int i = 0; i < ids.length; i++) {
                        row = (ChatGptSettings.ModelRow) rows.getView(i, row, list);
                        row.setChecked(i == 1);
                        row.measure(spec, View.MeasureSpec.UNSPECIFIED);
                        row.layout(0, 0, row.getMeasuredWidth(), row.getMeasuredHeight());
                        if (pass == 0) heights[i] = row.getHeight();
                        check(row.getHeight() == heights[i] && row.name.getWidth() >= width * density * 0.55f,
                                "reused row keeps a stable height and text width");
                        if (pass != 0) continue;
                        check(row.isChecked() == (i == 1), "single-choice indicator");
                        check(labels[i].equals(rows.getItem(i)) && labels[i].contentEquals(row.name.getText()),
                                "display hint must not change model name");
                        check(i < hints.length ? row.hint.getVisibility() == View.VISIBLE
                                && device.getString(hints[i]).contentEquals(row.hint.getText())
                                : row.hint.getVisibility() == View.GONE, "model hint and recycled row");
                        if (width == 310 && i < 5) {
                            check(row.name.getLineCount() == 1 && row.getHeight() <= 88 * density,
                                    "no oversized rows at phone width");
                        }
                    }
                }
            }
        }
    }

    private void runChecks(Context context) throws Exception {
        runOnMainSync(() -> checkModelRows(context));
        SharedPreferences prefs = Account.prefs(context);
        Account api = new Account("https://example.invalid", "api-model", "api-test");
        api.save(context);
        ChatGpt.connect(context, authenticate(context));
        check(Account.load(context).base.equals(api.base), "login alone must not switch providers");
        check(!prefs.getAll().toString().contains("renew-test"), "encrypted refresh token");
        String session = prefs.getString("chat_session", null);
        check("Example".equals(ChatGpt.models(context, session).get("example")), "account model catalog");
        check(refreshes == 1, "near-expiry refresh");
        prefs.edit().putBoolean("use_chatgpt", true).putString("chat_model", "example").apply();
        Account plan = Account.load(context);
        check(plan.token == null && plan.chatSession.equals(session), "API key isolation");
        Selection selection = new Selection("It is raining.");
        Completion job = new Completion();
        for (int mode = 0; mode < 3; mode++) {
            StringBuilder preview = new StringBuilder();
            String value = job.run(context, plan, selection, mode == 0 ? -1 : 6, mode == 2,
                    "en", "zh", false, TranslationPreference.DEFAULT, preview::append);
            check("result".equals(value), "translation / dictionary / examples");
            check(value.contentEquals(preview), "streamed preview for mode " + mode);
        }
        check(job.inputTokens == 3 && job.outputTokens == 1, "usage");
        job.selectPassage(context, plan, "{}", TranslationLanguages.load(context), false);
        check(responses == 4 && refreshes == 1, "OCR and token reuse");
        check(!lastRequest.has("reasoning"), "unknown model retains its default");
        checkWordLookup(context, plan);
        for (String source : new String[]{"de", "en"}) {
            prefs.edit().putString(TranslationLanguages.SOURCE, source).apply();
            job.selectPassage(context, plan, "{}", TranslationLanguages.load(context), true);
            check(lastRequest.getString("instructions").contains(TranslationLanguages.promptName(source)),
                    "selection must honor " + source);
        }
        prefs.edit().remove(TranslationLanguages.SOURCE).apply();
        for (String slug : new String[]{"gpt-6.1-terra", "gpt-6-luna", "gpt-6.2-sol", "gpt-6.3-astra"}) {
            prefs.edit().putString("chat_model", slug).apply();
            Account chosen = Account.load(context);
            for (int mode = 0; mode < 3; mode++) {
                job.run(context, chosen, selection, mode == 0 ? -1 : 6, mode == 2,
                        "en", "zh", false, TranslationPreference.DEFAULT, null);
                boolean fast = slug.endsWith("terra") || slug.endsWith("luna");
                String expected = fast && mode < 2 ? "none" : "low";
                check(expected.equals(lastRequest.getJSONObject("reasoning").getString("effort")),
                        "effort for " + slug + " mode " + mode);
                check(slug.equals(lastRequest.getString("model")), "preserve chosen model");
            }
            job.selectPassage(context, chosen, "{}", TranslationLanguages.load(context), true);
            check("low".equals(lastRequest.getJSONObject("reasoning").getString("effort")), "OCR effort");
        }
        check(ChatGptModel.forSlug("gpt-6.1-terra-pro").effort(false) == null, "unrecognized variant");
        check("none".equals(ChatGptModel.forSlug("gpt-6.1-terra-2026-11-01").effort(false)), "dated snapshot");
        checkBackups(context, plan, selection);
        check(ChatGpt.disconnect(context) && revoked == 1, "revoke latest refresh token");
        check(Account.load(context) == null, "sign-out must not silently select a paid API");
        check(!ChatGpt.connected(context), "no persistent session");
        try (ChatGptLogin login = ChatGpt.start(context, false)) {
            check("test-client".equals(login.url.getQueryParameter("client_id")), "retain client registration");
            rejects(SecurityException.class, () -> login.exchange(Uri.parse("/auth/callback?client_id=other&code=ok")));
            FutureTask<Uri> result = new FutureTask<>(() -> login.awaitCallback("Return"));
            new Thread(result).start();
            callback(login.url, "state=" + login.url.getQueryParameter("state") + "&error=access_denied");
            try { result.get(4, TimeUnit.SECONDS); throw new AssertionError("Denied grant"); }
            catch (java.util.concurrent.ExecutionException e) {
                check(e.getCause() instanceof ChatGpt.Failure, "access denied");
            }
        }
        String partial = "data: {type:'response.output_text.delta',delta:'partial'}\n\n";
        String limit = "data: {type:'response.failed',response:{error:{code:'subscription_sharing_usage_limit_exceeded'}}}\n\n";
        rejects(java.io.IOException.class, () -> job.readResponses(context,
                new ByteArrayInputStream(partial.getBytes(StandardCharsets.UTF_8)), null));
        rejects(ChatGpt.Failure.class, () -> job.readResponses(context,
                new ByteArrayInputStream((partial + limit).getBytes(StandardCharsets.UTF_8)), null));
        try {
            ChatGpt.access(context, session, null);
            throw new AssertionError("stale session");
        } catch (ChatGpt.Failure expected) { passed++; }
        Account.loadApi(context).save(context);
        check("api-test".equals(Account.load(context).token), "restore saved API");
        String value = job.run(context, Account.load(context), selection, -1, false,
                "en", "zh", false, TranslationPreference.DEFAULT, null);
        check("api".equals(value) && apiRequests == 1, "Chat Completions still works");
        streamApi = true;
        for (boolean examples : new boolean[]{false, true}) {
            StringBuilder first = new StringBuilder();
            String answer = job.run(context, api, selection, 6, examples, "en", "zh", false,
                    TranslationPreference.DEFAULT, text -> { if (first.length() == 0) first.append(text); });
            check("ear".contentEquals(first) && "early".equals(answer), "preview before final word result");
            check(lastRequest.optBoolean("stream"), "custom API word streaming");
            JSONArray messages = lastRequest.getJSONArray("messages");
            check(messages.getJSONObject(0).getString("content").contains(examples ? "双语用例" : "双语词典卡")
                    && messages.getJSONObject(1).getString("content").contains("⟦raining⟧"), "API word prompt");
        }
        for (String parameter : new String[]{"stream_options", "stream"}) {
            rejectParam = parameter;
            String answer = job.run(context, api, selection, 6, false, "en", "zh", false,
                    TranslationPreference.DEFAULT, text -> {});
            boolean options = parameter.equals("stream_options");
            check(!lastRequest.has("stream_options") && lastRequest.optBoolean("stream") == options
                    && (options ? "early" : "api").equals(answer), "fallback on rejected " + parameter);
        }
        streamApi = false;
        rejectParam = null;
    }

    private boolean limit, streamApi;
    private String rejectParam;

    private void checkWordLookup(Context context, Account plan) throws Exception {
        Selection text = new Selection("We read a comparative study.");
        int offset = text.text.indexOf("comparative");
        Completion job = new Completion();
        job.run(context, plan, text, offset, false, "en", "zh", false, TranslationPreference.DEFAULT, null);
        String dictionary = lastRequest.getString("instructions");
        check(dictionary.contains("此处义") && dictionary.contains("美式和英式 IPA")
                && dictionary.contains("按词性分行") && dictionary.contains("搭配")
                && !dictionary.contains("为什么是这个意思"), "dictionary prompt");
        check(lastRequest.getJSONArray("input").getJSONObject(0).getString("content")
                .contains("a ⟦comparative⟧ study"), "scope selected word");
        job.run(context, plan, text, offset, true, "en", "zh", false, TranslationPreference.DEFAULT, null);
        String examples = lastRequest.getString("instructions");
        check(examples.contains("双语用例") && examples.contains("首组演示原句中的用法")
                && !examples.contains("双语词典卡"), "usage examples only");
        job.run(context, plan, new Selection("livre"), 0, false, "fr", "en", false,
                TranslationPreference.DEFAULT, null);
        String standalone = lastRequest.getString("instructions");
        check(standalone.contains("没有原句") && standalone.contains("English")
                && !standalone.contains("美式和英式") && !standalone.contains("单列"), "standalone word");
        check("-1/brief/v7".equals(LookupContent.Session.key(-1, false, false, "a"))
                && "-1/brief/v8".equals(LookupContent.Session.key(-1, false, false, "a\nb"))
                && "0/brief/v4".equals(LookupContent.Session.key(0, false, true, "a")), "language-aware translation keys and stable offline key");
        int before = responses;
        FutureTask<Void> ui = new FutureTask<>(() -> {
            LookupCard card = new LookupCard(context, () -> {});
            LookupContent content = new LookupContent(card.panel, () -> {}, null);
            content.beginPicked(java.util.Collections.singletonList(text.text), 0, false, true, null);
            LookupContent.Session s = content.session;
            s.awaitingConfirmation = false;
            s.google = false;
            s.offset = offset;
            String entry = "美 /kəmˈperətɪv/    英 /kəmˈpærətɪv/\n此处义：adj. 比较的\nadj. 比较的、相对的\nn. 比较级";
            String usage = "1. comparative advantage — 比较优势\nThey have a comparative advantage.\n他们具有比较优势。";
            check(s.resultKey().contains("/dictionary/"), "invalidate prior word lookup");
            s.results.put(s.resultKey(), new BackupPlan.Result(entry, null, false));
            s.study = true;
            check(s.resultKey().contains("/examples/"), "separate example cache");
            s.results.put(s.resultKey(), new BackupPlan.Result(usage, null, false));
            s.study = false;
            content.reattach(s);
            android.widget.TextView button = findText(card.panel.body, context.getString(R.string.study));
            check(button != null && button.performClick() && s.study && findText(card.panel.body, usage) != null,
                    "open cached examples");
            check(s.favoriteText(usage).equals(entry + "\n\n" + usage), "save definitions with examples");
            check(card.panel.readingBack.performClick() && !s.study && s.offset == offset
                    && findText(card.panel.body, entry) != null, "return to dictionary");
            s.study = true;
            s.pending = new Object();
            check(content.backToReading() && s.pending == null && !s.study && s.offset == offset,
                    "cancel examples and restore dictionary");
            content.detach(true);
            return null;
        });
        runOnMainSync(ui);
        ui.get();
        check(responses == before, "no new request on cached navigation");
    }

    private static android.widget.TextView findText(View view, String label) {
        if (view instanceof android.widget.TextView && label.contentEquals(((android.widget.TextView) view).getText()))
            return (android.widget.TextView) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.TextView child = findText(group.getChildAt(i), label);
                if (child != null) return child;
            }
        }
        return null;
    }

    private void checkBackups(Context context, Account main, Selection selection) throws Exception {
        SharedPreferences prefs = Account.prefs(context);
        Account one = new Account("https://one.example/v1", "a", "backup-test-key");
        Account two = new Account("https://two.example/v1", "b", "second-test-key");
        BackupPlan.save(context, java.util.Arrays.asList(one, two));
        check(!prefs.getAll().toString().contains(one.token), "backup encrypted");
        check(BackupPlan.accounts(context).get(1).token.equals(two.token), "backup round trip");
        Completion job = new Completion();
        BackupPlan.Attempt limited = (a, backup, cached) -> {
            if (cached) return null;
            if (!backup) return job.run(context, main, selection, -1, false, "en", "zh",
                    false, TranslationPreference.DEFAULT, null);
            return a == null ? "offline" : a.model;
        };
        limit = true;
        rejects(Completion.Unavailable.class, () -> BackupPlan.resolve(context, main, job, false, limited));
        check(!BackupPlan.enabled(context), "opt in only");
        prefs.edit().putBoolean(BackupPlan.ENABLED, true).apply();
        rejects(Completion.ServiceError.class, () -> BackupPlan.resolve(context, main, job, false,
                (a,b,c) -> {
                    check(!b, "login errors stay on primary");
                    throw new Completion.ServiceError("login required");
                }));
        rejects(Completion.Unavailable.class, () -> BackupPlan.resolve(context, main, job, false,
                (a,b,c) -> {
                    check(!b, "disable during request blocks backups");
                    prefs.edit().putBoolean(BackupPlan.ENABLED, false).apply();
                    throw new Completion.Unavailable("busy", null, null, false);
                }));
        prefs.edit().putBoolean(BackupPlan.ENABLED, true).apply();
        check(BackupPlan.resolve(context, null, job, false, (a,b,c) -> {
            check(a == null && !b, "explicit offline never uses network");
            return "offline";
        }).google, "offline primary preserved");
        long now = System.currentTimeMillis();
        BackupPlan.Result result = BackupPlan.resolve(context, main, job, false, limited);
        limit = false;
        check("a".equals(result.text) && result.backupLabel.contains("one.example"), "429 first backup");
        check(BackupPlan.pausedUntil(context, main) >= now + 120000, "server retry delay");
        check(BackupPlan.resolve(context, main, job, false, (a,b,c) -> {
            check(c && !b, "cache only during pause");
            return "cached";
        }).backupLabel == null, "cached main");
        check("b".equals(BackupPlan.resolve(context, main, job, true, (a,b,c) -> {
            if (c) return null;
            if (a.model.equals("a")) throw new Completion.Unavailable("busy", null, null, false);
            return a.model;
        }).text), "ordered failover");
        BackupPlan.save(context, java.util.Collections.emptyList());
        check(BackupPlan.resolve(context, main, job, false, limited).google, "offline fallback");
        rejects(Completion.ServiceError.class, () -> BackupPlan.resolve(context, main, job, true, limited));
        prefs.edit().putBoolean(BackupPlan.OFFLINE, false).apply();
        rejects(Completion.ServiceError.class, () -> BackupPlan.resolve(context, main, job, false, limited));
        prefs.edit().putLong("backup_pause/" + main.chatSession, now - 1)
                .putBoolean(BackupPlan.RESTORE, false).apply();
        check(BackupPlan.pausedUntil(context, main) != 0, "manual mode");
        prefs.edit().putBoolean(BackupPlan.RESTORE, true).apply();
        check(BackupPlan.pausedUntil(context, main) == 0, "auto restore");
        check(BackupPlan.retryAt(now, null, null, true) == now + 900000, "local retry");
        check(BackupPlan.retryAt(now, null, new JSONObject().put("resets_in_seconds", 7), true)
                == now + 7000, "reset seconds");
        job.cancel();
        rejects(java.io.IOException.class, () -> BackupPlan.resolve(context, main, job, false, limited));
        BackupPlan.resume(context);
        prefs.edit().remove(BackupPlan.ENABLED).remove(BackupPlan.OFFLINE).apply();
    }

    private final class Fake extends HttpsURLConnection {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        Fake(URL url) { super(url); }
        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public String getCipherSuite() { return ""; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() { return null; }
        @Override public String getContentType() {
            return streamApi && url.getHost().equals("example.invalid") && out.toString().contains("\"stream\":true")
                    ? "text/event-stream; charset=UTF-8" : "application/json";
        }
        @Override public InputStream getErrorStream() {
            if (rejectParam == null) return null;
            return new ByteArrayInputStream(("{error:{param:'" + rejectParam + "'}}").getBytes(StandardCharsets.UTF_8));
        }
        @Override public OutputStream getOutputStream() { return out; }
        @Override public String getHeaderField(String name) {
            return limit && "Retry-After".equalsIgnoreCase(name) ? "120" : null;
        }
        @Override public int getResponseCode() {
            if (rejectParam != null && url.getHost().equals("example.invalid")
                    && out.toString().contains("\"" + rejectParam + "\":")) return 400;
            if (url.getHost().endsWith(".wikimedia.org")) return 503;
            if (limit && url.getPath().endsWith("/responses")) return 429;
            if (url.toString().equals(ChatGpt.AUTH + "/api/accounts/oauth/revoke")) {
                check(out.toString().contains("token=renew-next"), "rotated token");
                revoked++;
            }
            return 200;
        }
        @Override public InputStream getInputStream() {
            String data;
            String auth = getRequestProperty("Authorization");
            if (url.toString().equals(ChatGpt.AUTH + "/.well-known/jwks.json")) {
                data = keys.toString();
            } else if (url.toString().equals(ChatGpt.AUTH + "/api/accounts/oauth/token")
                    && out.toString().contains("grant_type=authorization_code")) {
                check(out.toString().contains("client_id=test-client") && out.toString().contains("code_verifier="),
                        "exchange with issued client ID and PKCE verifier");
                data = authResponse.toString();
            } else if (url.toString().equals(ChatGpt.AUTH + "/api/accounts/oauth/token")) {
                check(out.toString().contains("refresh_token=renew-test"), "refresh form");
                refreshes++;
                data = "{access_token:'access-next',refresh_token:'renew-next',expires_in:3600}";
            } else if (url.toString().equals("https://example.invalid/chat/completions")) {
                check("Bearer api-test".equals(auth), "only API key sent to custom endpoint");
                check(!out.toString().contains("\"reasoning\""), "no plan effort on custom API");
                try { lastRequest = new JSONObject(out.toString()); }
                catch (org.json.JSONException e) { throw new AssertionError(e); }
                apiRequests++;
                data = getContentType().startsWith("text/event-stream")
                        ? "data: {choices:[{delta:{content:'ear'}}]}\n\ndata: {choices:[{delta:{content:'ly'}}]}\n\ndata: [DONE]\n\n"
                        : "{choices:[{message:{content:'api'}}]}";
            } else {
                check("Bearer access-next".equals(auth), "OAuth access token");
                if (url.toString().equals(ChatGpt.API + "/models")) {
                    data = "{models:[{slug:'example',display_name:'Example',visibility:'list'}]}";
                } else {
                    check(url.toString().equals(ChatGpt.API + "/responses"), "Responses endpoint");
                    try { lastRequest = new JSONObject(out.toString()); }
                    catch (org.json.JSONException e) { throw new AssertionError(e); }
                    check(out.toString().contains("\"store\":false") && out.toString().contains("\"stream\":true"),
                            "no storage, streaming");
                    responses++;
                    data = "data: {type:'response.output_text.delta',delta:'result'}\n\n"
                            + "data: {type:'response.completed',response:{usage:{input_tokens:3,output_tokens:1}}}\n\n";
                }
            }
            return new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
        }
    }
}
