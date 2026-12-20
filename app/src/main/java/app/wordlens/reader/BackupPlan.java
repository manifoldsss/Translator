package app.wordlens.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/** Ordered, explicitly authorized backups. A null account represents on-device translation. */
final class BackupPlan {
    static final String ENABLED = "backup_enabled", RESTORE = "backup_restore", OFFLINE = "backup_offline";
    private static final String LIST = "backup_accounts", KEY = "wordlens.backup.v1";
    private static final String PAUSE = "backup_pause/";
    private static final long QUOTA_DELAY = 15 * 60_000L;

    static boolean enabled(Context context) {
        return Account.prefs(context).getBoolean(ENABLED, false);
    }

    static String label(Context context, Account account) {
        if (account == null) return context.getString(R.string.offline_engine);
        if (account.chatSession != null) return "ChatGPT · " + account.model;
        return account.model + " · " + URI.create(account.base).getHost();
    }

    static boolean same(Account a, Account b) {
        return a != null && b != null && a.base.equals(b.base) && a.model.equals(b.model);
    }

    static List<Account> accounts(Context context) throws Exception {
        List<Account> entries = new ArrayList<>();
        String sealed = Account.prefs(context).getString(LIST, null);
        if (sealed == null) return entries;
        String[] parts = sealed.split(":");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, Account.key(KEY, false),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        JSONArray list = new JSONArray(new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)),
                StandardCharsets.UTF_8));
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            entries.add(new Account(Account.normalizeBase(item.getString("base")),
                    item.getString("model"), item.getString("token")));
        }
        return entries;
    }

    static void save(Context context, List<Account> entries) throws Exception {
        JSONArray list = new JSONArray();
        for (Account account : entries) {
            if (account.chatSession != null || account.token.isEmpty() || account.model.isEmpty())
                throw new IllegalArgumentException();
            list.put(new JSONObject().put("base", Account.normalizeBase(account.base))
                    .put("model", account.model).put("token", account.token));
        }
        SharedPreferences.Editor edit = Account.prefs(context).edit();
        if (entries.isEmpty()) edit.remove(LIST);
        else {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, Account.key(KEY));
            byte[] encrypted = cipher.doFinal(list.toString().getBytes(StandardCharsets.UTF_8));
            edit.putString(LIST, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(encrypted, Base64.NO_WRAP));
        }
        if (!edit.commit()) throw new IOException();
    }

    private static String pauseKey(Account a) {
        return PAUSE + (a.chatSession != null ? a.chatSession : a.base + "\n" + a.model);
    }

    static long pausedUntil(Context context, Account account) {
        if (account == null || !enabled(context)) return 0;
        SharedPreferences p = Account.prefs(context);
        long until = p.getLong(pauseKey(account), 0);
        if (until == 0) return 0;
        if (until > System.currentTimeMillis()) return until;
        if (p.getBoolean(RESTORE, true)) return 0;
        return Long.MAX_VALUE;
    }

    static void resume(Context context) {
        SharedPreferences p = Account.prefs(context);
        SharedPreferences.Editor edit = p.edit();
        for (String key : p.getAll().keySet()) if (key.startsWith(PAUSE)) edit.remove(key);
        edit.apply();
    }

    // Retry-After can be seconds or an HTTP date. A missing reset is a local retry delay only.
    static long retryAt(long now, String header, JSONObject error, boolean quota) {
        if (header != null) {
            try {
                long seconds = Long.parseLong(header.trim());
                if (seconds > 0 && seconds <= 31 * 86400L) return now + seconds * 1000;
            } catch (NumberFormatException ignored) {
                try {
                    Date date = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(header);
                    if (date != null && date.getTime() > now) return date.getTime();
                } catch (java.text.ParseException ignoredDate) { }
            }
        }
        if (error != null) {
            long reset = error.optLong("resets_at", error.optLong("reset_at", 0));
            if (reset > 0 && reset < 10_000_000_000L) reset *= 1000;
            if (reset > now) return reset;
            long seconds = error.optLong("resets_in_seconds", 0);
            if (seconds > 0 && seconds <= 31 * 86400L) return now + seconds * 1000;
        }
        return now + (quota ? QUOTA_DELAY : 60_000L);
    }

    static void pause(Context context, Account account, Completion.Unavailable failure) {
        if (enabled(context) && account != null) {
            Account.prefs(context).edit().putLong(pauseKey(account), failure.retryAt).apply();
        }
    }

    interface Attempt {
        // A paused provider can still serve cached results without spending any quota.
        String run(Account account, boolean backup, boolean cacheOnly) throws Exception;
    }

    static final class Result {
        final String text, backupLabel;
        final boolean google; // Existing offline path, including a local fallback.
        final boolean bundled;

        Result(String text, String backupLabel, boolean google) {
            this(text, backupLabel, google, false);
        }

        Result(String text, String backupLabel, boolean google, boolean bundled) {
            this.bundled = bundled;
            this.text = text;
            this.backupLabel = backupLabel;
            this.google = google;
        }
    }

    static Result resolve(Context context, Account primary, Completion request, boolean study,
                          Attempt attempt) throws Exception {
        if (primary == null || !enabled(context))
            return new Result(attempt.run(primary, false, false), null, primary == null);
        SharedPreferences p = Account.prefs(context);
        String snapshot = p.getString(LIST, null);
        Exception last = null;
        List<Account> alternatives = null;
        for (int i = -1; ; i++) {
            boolean backup = i >= 0;
            Account current = primary;
            if (backup) {
                if (!enabled(context) || !java.util.Objects.equals(snapshot, p.getString(LIST, null))) break;
                if (alternatives == null) {
                    alternatives = accounts(context);
                    if (!study && p.getBoolean(OFFLINE, true)) alternatives.add(null);
                }
                if (i >= alternatives.size()) break;
                current = alternatives.get(i);
                if (same(current, primary)) continue;
                if (current == null && !p.getBoolean(OFFLINE, true)) continue;
            }
            request.checkCancelled();
            boolean paused = pausedUntil(context, current) != 0;
            if (!paused && current != null && p.contains(pauseKey(current)))
                p.edit().remove(pauseKey(current)).apply();
            try {
                String text = attempt.run(current, backup, paused);
                if (text == null && paused) continue;
                return new Result(text, backup ? label(context, current) : null, current == null);
            } catch (Completion.Unavailable failure) {
                request.checkCancelled();
                pause(context, current, failure);
                last = failure;
            } catch (Completion.ServiceError failure) {
                if (!backup || current == null || !failure.rejected) throw failure;
                last = failure;
            }
        }
        if (last != null) throw last;
        throw new Completion.ServiceError(context.getString(study
                ? R.string.backup_study_unavailable : R.string.backup_paused));
    }
}
