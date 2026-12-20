package app.wordlens.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.util.Map;
import java.util.Arrays;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Account {
    static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor();
    static final String DEFAULT_BASE = "https://api.deepseek.com";
    static final String CHAT_PATH = "/chat/completions";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final String ALIAS = "wordlens.api.v1";
    final String base, model, token;
    final String chatSession;

    Account(String base, String model, String token) {
        this(base, model, token, null);
    }

    private Account(String base, String model, String token, String chatSession) {
        this.base = base;
        this.model = model;
        this.token = token;
        this.chatSession = chatSession;
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("provider", Context.MODE_PRIVATE);
    }

    static String text(SharedPreferences prefs, String key, String fallback) {
        Object value = prefs.getAll().get(key);
        return value instanceof String ? (String) value : fallback;
    }

    static String normalizeBase(String input) {
        URI uri = URI.create(input.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null) {
            throw new IllegalArgumentException("请填写 HTTPS API 根地址。");
        }
        String base = uri.toASCIIString().replaceAll("/+$", "");
        if (base.endsWith(CHAT_PATH)) {
            base = base.substring(0, base.length() - CHAT_PATH.length());
        }
        return base;
    }

    static SecretKey key(String alias) throws Exception { return key(alias, true); }

    static synchronized SecretKey key(String alias, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
        if (!create) throw new java.security.UnrecoverableKeyException();
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    static Account load(Context context) throws Exception {
        Map<String, ?> snapshot = prefs(context).getAll();
        Object provider = snapshot.get("use_chatgpt");
        if (provider == null || Boolean.FALSE.equals(provider)) return decode(snapshot);
        if (!Boolean.TRUE.equals(provider)) throw new java.io.IOException("Invalid provider");
        Object id = snapshot.get("chat_session"), model = snapshot.get("chat_model");
        if (!(id instanceof String) || !(model instanceof String)
                || ((String) id).isEmpty() || ((String) model).isEmpty()) return null;
        return new Account(ChatGpt.NAME, (String) model, null, (String) id);
    }

    static Account loadApi(Context context) throws Exception {
        return decode(prefs(context).getAll());
    }

    private static String required(Map<String, ?> fields, String name) throws java.io.IOException {
        Object value = fields.get(name);
        if (!(value instanceof String) || ((String) value).trim().isEmpty())
            throw new java.io.IOException("Incomplete API account");
        return (String) value;
    }

    private static Account decode(Map<String, ?> fields) throws Exception {
        if (!fields.containsKey("secret") && !fields.containsKey("iv")
                && !fields.containsKey("base") && !fields.containsKey("model")) return null;
        String address = required(fields, "base"), model = required(fields, "model");
        String nonce = required(fields, "iv"), secret = required(fields, "secret");
        String base = normalizeBase(address);
        byte[] iv = Base64.decode(nonce, Base64.NO_WRAP);
        byte[] encrypted = Base64.decode(secret, Base64.NO_WRAP);
        if (iv.length != 12 || encrypted.length <= 16) throw new java.io.IOException("Invalid API record");
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE, key(ALIAS, false), new GCMParameterSpec(128, iv));
        byte[] clear = cipher.doFinal(encrypted);
        try { return new Account(base, model, new String(clear, StandardCharsets.UTF_8)); }
        finally { Arrays.fill(clear, (byte) 0); }
    }

    void save(Context context) throws Exception {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key(ALIAS));
        byte[] clear = token.getBytes(StandardCharsets.UTF_8);
        byte[] encrypted;
        try { encrypted = cipher.doFinal(clear); }
        finally { Arrays.fill(clear, (byte) 0); }
        if (!prefs(context).edit().putString("base", base).putString("model", model)
                .putBoolean("use_chatgpt", false)
                .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .putString("secret", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            throw new java.io.IOException();
        }
    }
}
