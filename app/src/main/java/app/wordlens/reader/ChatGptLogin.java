package app.wordlens.reader;

import android.net.Uri;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.concurrent.TimeUnit;

/** One public-client PKCE attempt. No exported callback component or permanent listener. */
final class ChatGptLogin implements Closeable {
    private static final String REGISTER = "dynamic_agent_client";
    private static final int B64 = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;
    private final String state = random(), nonce = random(), verifier = random();
    private final ServerSocket listener;
    private final String redirect, previous;
    final Uri url;

    ChatGptLogin(String host, String previous) throws Exception {
        this.previous = previous;
        String challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII)), B64);
        listener = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        redirect = "http://127.0.0.1:" + listener.getLocalPort() + "/auth/callback";
        Uri.Builder b = Uri.parse(ChatGpt.AUTH + "/api/accounts/authorize").buildUpon()
                .appendQueryParameter("client_id", previous.isEmpty() ? REGISTER : previous)
                .appendQueryParameter("ext_agent_host_id", host)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("redirect_uri", redirect)
                .appendQueryParameter("scope", "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct")
                .appendQueryParameter("resource", ChatGpt.API)
                .appendQueryParameter("state", state)
                .appendQueryParameter("nonce", nonce)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("code_challenge", challenge);
        if (previous.isEmpty()) b.appendQueryParameter("agent_name_hint", "WordLens");
        url = b.build();
    }

    private static String random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.encodeToString(bytes, B64);
    }

    @Override public void close() {
        try { listener.close(); } catch (IOException ignored) { }
    }

    private static String requestLine(InputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 16384) {
            int c = input.read();
            if (c < 0) break;
            if (c == '\n') return line.toString().trim();
            line.append((char)c);
        }
        throw new IOException();
    }

    // Ignore unrelated browser requests (including speculative connections and favicons).
    Uri awaitCallback(String message) throws Exception {
        long end = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
        try {
            while (true) {
                long remaining = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
                if (remaining <= 0) throw new SocketTimeoutException();
                listener.setSoTimeout((int)remaining);
                try (Socket socket = listener.accept()) {
                    socket.setSoTimeout(2500);
                    InputStream input = new java.io.BufferedInputStream(socket.getInputStream());
                    String line = requestLine(input);
                    if (!line.startsWith("GET /auth/callback?") || !line.endsWith(" HTTP/1.1")) continue;
                    boolean local = false;
                    for (int i = 0; i < 100; i++) {
                        String header = requestLine(input);
                        if (header.isEmpty()) break;
                        if (header.equalsIgnoreCase("Host: 127.0.0.1:" + listener.getLocalPort())) local = true;
                    }
                    if (!local) continue;
                    Uri callback = Uri.parse(line.substring(4, line.length() - 9));
                    if (!callback.getQueryParameters("state").equals(java.util.Collections.singletonList(state))) continue;
                    boolean denied = callback.getQueryParameter("error") != null;
                    String response = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n"
                            + "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n"
                            + "Connection: close\r\n\r\n" + message;
                    socket.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                    if (denied) throw new ChatGpt.Failure(R.string.chat_denied);
                    return callback;
                } catch (IOException ignored) {
                    if (listener.isClosed()) throw ignored;
                }
            }
        } finally { close(); }
    }

    JSONObject exchange(Uri callback) throws Exception {
        String client = callback.getQueryParameter("client_id");
        if (client == null) client = previous;
        if (client.isEmpty() || REGISTER.equals(client) || (!previous.isEmpty() && !previous.equals(client))
                || callback.getQueryParameters("client_id").size() > 1
                || callback.getQueryParameters("code").size() != 1
                || callback.getQueryParameter("code").isEmpty()) throw new SecurityException();
        JSONObject tokens = ChatGpt.grant(client, "grant_type", "authorization_code",
                "code", callback.getQueryParameter("code"), "redirect_uri", redirect, "code_verifier", verifier);
        JSONObject keys = ChatGpt.get(ChatGpt.AUTH + "/.well-known/jwks.json", null);
        JSONObject claims = verify(tokens.getString("id_token"), keys.getJSONArray("keys"), client, nonce);
        return new JSONObject().put("client", client).put("sub", claims.getString("sub"))
                .put("email", claims.optString("email", "")).put("tokens", tokens);
    }

    private static JSONObject decode(String value) throws Exception {
        return new JSONObject(new String(Base64.decode(value, B64), StandardCharsets.UTF_8));
    }

    static JSONObject verify(String jwt, JSONArray keys, String client, String nonce) throws Exception {
        String[] parts = jwt.split("\\.", -1);
        if (parts.length != 3) throw new SecurityException();
        JSONObject header = decode(parts[0]);
        if (!"RS256".equals(header.getString("alg")) || header.has("crit")) throw new SecurityException();
        String kid = header.getString("kid");
        for (int i = 0; i < keys.length(); i++) {
            JSONObject key = keys.getJSONObject(i);
            if (!kid.equals(key.optString("kid")) || !"RSA".equals(key.optString("kty"))
                    || !"sig".equals(key.optString("use", "sig"))
                    || !"RS256".equals(key.optString("alg", "RS256"))) continue;
            RSAPublicKeySpec spec = new RSAPublicKeySpec(
                    new BigInteger(1, Base64.decode(key.getString("n"), B64)),
                    new BigInteger(1, Base64.decode(key.getString("e"), B64)));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec));
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(Base64.decode(parts[2], B64))) throw new SecurityException();
            JSONObject claims = decode(parts[1]);
            JSONArray aud = claims.optJSONArray("aud");
            boolean audience = client.equals(claims.opt("aud"));
            if (aud != null) {
                for (int j = 0; j < aud.length(); j++) audience |= client.equals(aud.get(j));
                if (aud.length() > 1 && !claims.has("azp")) throw new SecurityException();
            }
            long now = System.currentTimeMillis() / 1000;
            if (!audience || !client.equals(claims.optString("azp", client))
                    || !ChatGpt.AUTH.equals(claims.getString("iss")) || !nonce.equals(claims.get("nonce"))
                    || claims.getLong("exp") <= now || claims.optLong("nbf", 0) > now + 60
                    || claims.getLong("iat") > now + 60 || !(claims.opt("sub") instanceof String)
                    || claims.getString("sub").isEmpty()) throw new SecurityException();
            return claims;
        }
        throw new SecurityException();
    }
}
