package app.wordlens.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;

/** Run on a fresh, disconnected emulator before downloading any Google packs. */
public final class BundledChecks extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Context context = getTargetContext();
        int status = Activity.RESULT_CANCELED;
        Bundle output = new Bundle();
        StringBuilder log = new StringBuilder();
        String store = "bundled-" + java.util.UUID.randomUUID();
        Context sandbox = new android.content.ContextWrapper(context) {
            @Override public Context getApplicationContext() { return this; }
            @Override public java.io.File getDatabasePath(String name) {
                return super.getDatabasePath("lookups.db".equals(name) ? store : name);
            }
            @Override public android.content.SharedPreferences getSharedPreferences(String key, int mode) {
                return super.getSharedPreferences("provider".equals(key) ? store : key, mode);
            }
        };
        try {
            check(BundledTranslator.enabled(sandbox));
            check(BundledTranslator.supports("en","zh") && BundledTranslator.supports("zh","en"));
            check(!BundledTranslator.supports("de","zh") && !BundledTranslator.supports("zh","zh"));
            String source = "The cat is sleeping on the sofa.\n\nCan we meet at the library tomorrow?";
            String first = card(sandbox, source, "en", "zh", log);
            check(first.equals(card(sandbox, source, "en", "zh", log)));
            check(Journal.get(sandbox).cached(BundledTranslator.CACHE_ID, BundledTranslator.NAME, source,
                    LookupContent.Session.key(-1, false, true, source) + "/en/zh") != null);
            check(first.contains("猫") && first.contains("\n\n") && first.contains("图书馆"));
            check(test(context, "future", "en", log).contains("未来"));
            String reverse = test(context, "这只猫在沙发上睡觉。\n明天在图书馆见面好吗？", "zh", log);
            check(reverse.contains("cat") && reverse.contains("\n") && reverse.contains("library"));
            check(test(context, "未来", "zh", log).toLowerCase(java.util.Locale.ROOT).contains("future"));
            check(test(context, "This is a book.", "en", log).contains("书"));
            check(card(sandbox, "This is a lovely little cat.", "auto", "zh", log).contains("猫"));
            check(card(sandbox, "我在图书馆等你。", "zh", "en", log).contains("library"));
            Account.prefs(sandbox).edit().putBoolean(BundledTranslator.ENABLED, false).commit();
            check(!BundledTranslator.enabled(sandbox));
            // Both engines must be able to cache different answers for the same input.
            Journal journal = Journal.get(sandbox);
            String key = LookupContent.Session.key(-1, false, true, source) + "/en/zh";
            journal.save(GoogleOffline.CACHE_ID, GoogleOffline.NAME, source, key,
                    "Google cache", new Completion(), true, journal.cacheRevision());
            check("Google cache".equals(card(sandbox, source, "en", "zh", log)));
            Account.prefs(sandbox).edit().putBoolean(BundledTranslator.ENABLED, true).commit();
            check(first.equals(card(sandbox, source, "en", "zh", log)));
            Completion cancelled = new Completion();
            cancelled.cancel();
            try {
                BundledTranslator.translate(context, "Never start", "en", cancelled);
                throw new AssertionError("cancel ignored");
            } catch (java.io.InterruptedIOException expected) { }
            log.append("PASS\n");
            status = Activity.RESULT_OK;
        } catch (Throwable e) {
            log.append(android.util.Log.getStackTraceString(e));
        }
        Account.prefs(sandbox).edit().clear().commit();
        Journal.get(sandbox).close();
        context.deleteDatabase(store);
        output.putString("stream", log.toString());
        finish(status, output);
    }

    private String card(Context context, String text, String source, String target, StringBuilder log) throws Exception {
        Account.prefs(context).edit().putString(TranslationLanguages.SOURCE, source)
                .putString(TranslationLanguages.TARGET, target).putBoolean("google_offline", true).commit();
        boolean bundled = BundledTranslator.enabled(context);
        long start = android.os.SystemClock.elapsedRealtime();
        java.util.concurrent.FutureTask<LookupContent> begin = new java.util.concurrent.FutureTask<>(() -> {
            LookupCard card = new LookupCard(context, () -> {});
            LookupContent content = new LookupContent(card.panel, () -> {}, null);
            content.begin(text, false);
            return content;
        });
        runOnMainSync(begin);
        LookupContent content = begin.get();
        try {
            for (int i = 0; i < 650; i++) {
                java.util.concurrent.FutureTask<String> inspect = new java.util.concurrent.FutureTask<>(() -> {
                    LookupContent.Session session = content.session;
                    if (session.error != null) throw new AssertionError(session.error);
                    if (session.pending != null) return null;
                    BackupPlan.Result result = session.results.get(session.resultKey());
                    check(result != null && result.google && result.bundled == bundled);
                    return result.text;
                });
                runOnMainSync(inspect);
                String answer = inspect.get();
                if (answer != null) {
                    log.append("Card ").append(android.os.SystemClock.elapsedRealtime() - start)
                            .append(" ms: ").append(answer).append("\n");
                    return answer;
                }
                Thread.sleep(100);
            }
            throw new AssertionError("card timeout");
        } finally { runOnMainSync(() -> content.detach(true)); }
    }

    private static String test(Context context, String text, String source, StringBuilder log) throws Exception {
        long start = android.os.SystemClock.elapsedRealtime();
        String result = BundledTranslator.translate(context, text, source, new Completion());
        log.append(android.os.SystemClock.elapsedRealtime() - start).append(" ms: ").append(result).append("\n");
        return result;
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
