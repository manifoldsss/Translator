package app.wordlens.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

/** Single saved ChatGPT connection. Only opaque session IDs and model names leave this store. */
final class ChatGpt {
    static final String AUTH = "https://auth.openai.com";
    static final String API = "https://api.openai.com/v1";
    static final String NAME = "ChatGPT";
    static final String USAGE = "https://chatgpt.com/settings/usage";
    private static final String KEY = "wordlens.chatgpt.v1";
    private static final String TOKEN = AUTH + "/api/accounts/oauth/token";
    private static final String REVOKE = AUTH + "/api/accounts/oauth/revoke";

    static final class Failure extends Exception {
        final int message;
        final JSONObject details;
        Failure(int message) { this(message, null); }
        Failure(int message, JSONObject details) { this.message = message; this.details = details; }
    }

    static boolean active(Context context) {
        return Boolean.TRUE.equals(Account.prefs(context).getAll().get("use_chatgpt"));
    }

    static boolean connected(Context context) {
        return Account.prefs(context).contains("chat_session");
    }

    private static JSONObject read(Context context) throws Exception {
        String sealed = Account.prefs(context).getString("chat_credentials", null);
        if (sealed == null) return new JSONObject();
        String[] fields = sealed.split(":");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, Account.key(KEY, false),
                new GCMParameterSpec(128, Base64.decode(fields[0], Base64.NO_WRAP)));
        byte[] clear = cipher.doFinal(Base64.decode(fields[1], Base64.NO_WRAP));
        return new JSONObject(new String(clear, StandardCharsets.UTF_8));
    }

    private static void write(SharedPreferences.Editor edit, JSONObject record) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, Account.key(KEY));
        byte[] sealed = cipher.doFinal(record.toString().getBytes(StandardCharsets.UTF_8));
        String value = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(sealed, Base64.NO_WRAP);
        if (!edit.putString("chat_credentials", value).commit()) throw new IOException();
    }

    static synchronized ChatGptLogin start(Context context, boolean newRegistration) throws Exception {
        SharedPreferences p = Account.prefs(context);
        String host = p.getString("chat_host", null);
        if (host == null) {
            host = "urn:uuid:" + UUID.randomUUID();
            if (!p.edit().putString("chat_host", host).commit()) throw new IOException();
        }
        String previous = newRegistration ? "" : read(context).optString("client", "");
        return new ChatGptLogin(host, previous);
    }

    static synchronized void connect(Context context, JSONObject record) throws Exception {
        JSONObject old = read(context);
        if (old.has("tokens") || (record.getString("client").equals(old.optString("client"))
                && !record.getString("sub").equals(old.getString("sub")))) throw new Failure(R.string.chat_identity);
        update(record, record.getJSONObject("tokens"));
        String email = record.optString("email", "");
        int at = email.indexOf('@');
        String hint = at > 0 ? email.substring(0, 1) + "•••" + email.substring(at) : "";
        write(Account.prefs(context).edit().putString("chat_session", UUID.randomUUID().toString())
                .putString("chat_hint", hint).remove("chat_model").remove("chat_label"), record);
    }

    static void update(JSONObject record, JSONObject tokens) throws Exception {
        List<String> scopes = Arrays.asList(tokens.getString("scope").split("\\s+"));
        if (!scopes.contains("chatgpt.tokens.use.direct") || !scopes.contains("resource.invoke")
                || tokens.optString("access_token").isEmpty() || tokens.isNull("access_token")
                || tokens.optString("refresh_token").isEmpty() || tokens.isNull("refresh_token")
                || !"Bearer".equalsIgnoreCase(tokens.optString("token_type", "Bearer"))
                || tokens.getLong("expires_in") <= 0) throw new Failure(R.string.chat_denied);
        record.put("tokens", tokens).put("expires", System.currentTimeMillis() / 1000 + tokens.getLong("expires_in"));
    }

    // Serialize rotating refresh tokens; never use a newly connected account for an old request.
    static synchronized String access(Context context, String session, String rejected) throws Exception {
        SharedPreferences p = Account.prefs(context);
        if (session == null || !session.equals(p.getString("chat_session", null)))
            throw new Failure(R.string.chat_reconnect);
        JSONObject record = read(context);
        JSONObject tokens = record.getJSONObject("tokens");
        String current = tokens.getString("access_token");
        if (!current.equals(rejected) && record.getLong("expires") > System.currentTimeMillis() / 1000 + 90)
            return current;
        JSONObject replacement = grant(record.getString("client"), "grant_type", "refresh_token",
                "refresh_token", tokens.getString("refresh_token"));
        for (String key : new String[]{"scope", "refresh_token"}) {
            if (!replacement.has(key)) replacement.put(key, tokens.getString(key));
        }
        update(record, replacement);
        write(p.edit(), record);
        return replacement.getString("access_token");
    }

    static synchronized boolean disconnect(Context context) throws Exception {
        SharedPreferences.Editor edit = Account.prefs(context).edit().remove("chat_session")
                .remove("chat_model").remove("chat_label").remove("chat_hint");
        JSONObject record;
        try {
            record = read(context);
            JSONObject registration = new JSONObject().put("client", record.getString("client"))
                    .put("sub", record.getString("sub"));
            write(edit, registration);
        } catch (Exception e) {
            edit.remove("chat_credentials").commit();
            return false;
        }
        // Keep the selected provider unchanged: never silently send the next query to a paid key.
        for (int i = 0; i < 2; i++) {
            try {
                http(REVOKE, null, form("token", record.getJSONObject("tokens").getString("refresh_token"),
                        "token_type_hint", "refresh_token", "client_id", record.getString("client")));
                return true;
            } catch (Failure e) { return false; }
            catch (IOException e) { if (i == 0) Thread.sleep(500); }
        }
        return false;
    }

    static LinkedHashMap<String, String> models(Context context, String session) throws Exception {
        String token = access(context, session, null);
        JSONObject response;
        try { response = get(API + "/models", token); }
        catch (Failure e) {
            if (e.message != R.string.chat_reconnect) throw e;
            response = get(API + "/models", access(context, session, token));
        }
        return catalog(response);
    }

    static LinkedHashMap<String, String> catalog(JSONObject response) throws Exception {
        JSONArray models = response.getJSONArray("models");
        LinkedHashMap<String, String> names = new LinkedHashMap<>();
        for (int i = 0; i < models.length(); i++) {
            JSONObject model = models.getJSONObject(i);
            if (!"list".equals(model.optString("visibility"))) continue;
            String slug = model.optString("slug");
            if (!slug.isEmpty()) names.put(slug, model.optString("display_name", slug));
        }
        if (names.isEmpty()) throw new Failure(R.string.chat_no_models);
        return names;
    }

    static JSONObject grant(String client, String... fields) throws Exception {
        return http(TOKEN, null, form("client_id", client, "resource", API) + "&" + form(fields));
    }

    private static String form(String... fields) throws Exception {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < fields.length; i += 2) {
            if (i > 0) body.append('&');
            body.append(fields[i]).append('=').append(URLEncoder.encode(fields[i + 1], "UTF-8"));
        }
        return body.toString();
    }

    static JSONObject get(String url, String token) throws Exception {
        return http(url, token, null);
    }

    private static JSONObject http(String url, String token, String body) throws Exception {
        if (!url.equals(AUTH + "/.well-known/jwks.json") && !url.equals(TOKEN)
                && !url.equals(REVOKE) && !url.equals(API + "/models")) throw new SecurityException();
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = c.getOutputStream()) { out.write(bytes); }
            }
            int status = c.getResponseCode();
            if (status >= 500) throw new IOException();
            if (status != 200) throw new Failure(status == 429 ? R.string.http_rate
                    : status == 403 ? R.string.chat_denied : R.string.chat_reconnect);
            if (url.equals(REVOKE)) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                for (int n; (n = in.read(chunk)) != -1;) {
                    if (data.size() + n > 1024 * 1024) throw new IOException();
                    data.write(chunk, 0, n);
                }
                return new JSONObject(data.toString("UTF-8"));
            }
        } finally { c.disconnect(); }
    }
}
