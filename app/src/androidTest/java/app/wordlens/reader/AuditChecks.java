package app.wordlens.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.FutureTask;

/** Runs with synthetic accounts, local streams and a separate disposable database. */
public final class AuditChecks extends Instrumentation {
    private int passed;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        int code = Activity.RESULT_CANCELED;
        Bundle result = new Bundle();
        String name = "audit-" + UUID.randomUUID();
        Context context = new ContextWrapper(getTargetContext()) {
            @Override public SharedPreferences getSharedPreferences(String key, int mode) {
                return super.getSharedPreferences(name, mode);
            }
        };
        try {
            streams(context);
            accounts(context);
            check("hi".equals(GoogleOffline.translate(context, "hi", "en", "en", new Completion())));
            rejects(Completion.ServiceError.class, () -> GoogleOffline.translate(context, "hi", "en", "zz", new Completion()));
            rejects(Completion.ServiceError.class, () -> GoogleOffline.translate(context, "hi", "zz", "en", new Completion()));
            Completion stopped = new Completion();
            stopped.cancel();
            rejects(IOException.class, () -> GoogleOffline.translate(context, "hi", "en", "en", stopped));
            records(context, name);
            windowFailure();
            navigate();
            check(BubbleService.fraction(Float.NaN, .4f) == .4f);
            check(BubbleService.fraction("bad", 1f) == 1f);
            check(BubbleService.fraction(.2f, 1f) == .2f);
            result.putString("stream", "PASS " + passed + " audit checks\n");
            code = Activity.RESULT_OK;
        } catch (Throwable error) {
            result.putString("stream", android.util.Log.getStackTraceString(error));
        } finally {
            Account.prefs(context).edit().clear().commit();
            context.deleteDatabase(name);
            finish(code, result);
        }
    }

    private void check(boolean value) {
        if (!value) throw new AssertionError("Audit check " + (passed + 1));
        passed++;
    }

    private interface Operation { void run() throws Exception; }
    private void rejects(Class<? extends Exception> expected, Operation operation) throws Exception {
        try { operation.run(); }
        catch (Exception failure) {
            if (!expected.isInstance(failure)) throw failure;
            passed++;
            return;
        }
        throw new AssertionError("Expected " + expected.getSimpleName());
    }

    private static ByteArrayInputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    private void streams(Context c) throws Exception {
        byte[] buffer = new byte[32];
        BoundedEvents exact = new BoundedEvents(bytes("甲\n乙"), 7, 3, new IOException());
        check(exact.read(buffer) == 7 && exact.read() == -1);
        rejects(IOException.class, () -> new BoundedEvents(bytes("甲\n乙!"), 7, 8, new IOException()).read(buffer));
        rejects(IOException.class, () -> new BoundedEvents(bytes("12345"), 8, 4, new IOException()).read(buffer));
        Completion job = new Completion();
        String delta = "\uFEFFdata: {choices:[{delta:{content:'yes'}}],usage:{prompt_tokens:7}}\n";
        String done = "data: [DONE]\n";
        String usage = "data: {choices:[],usage:{completion_tokens:2}}\n";
        check(job.readStream(c, bytes(delta + usage + done), null).equals("yes"));
        check(job.inputTokens == 7 && job.outputTokens == 2);
        check(job.readStream(c, bytes(delta + "data: {choices:[{finish_reason:'stop'}]}\n"), null).equals("yes"));
        rejects(IOException.class, () -> job.readStream(c, bytes(delta), null));
        rejects(Completion.ServiceError.class, () -> job.readStream(c, bytes(delta + "data: {error:{}}\n" + done), null));
        for (String reason : new String[]{"content_filter", "tool_calls", "unknown", "length"}) {
            String tail = "data: {choices:[{finish_reason:'" + reason + "'}]}\n";
            rejects(reason.equals("length") ? Completion.TruncatedResponse.class : Completion.ServiceError.class,
                    () -> job.readStream(c, bytes(delta + tail + done), null));
        }
        rejects(Completion.ServiceError.class, () -> job.readStream(c, bytes(delta.replace("yes","　") + done), null));
        byte[] line = new byte[512 * 1024 + 1];
        rejects(Completion.ServiceError.class, () -> job.readStream(c, new ByteArrayInputStream(line), null));
        rejects(Completion.ServiceError.class, () -> job.readResponses(c, new ByteArrayInputStream(line), null));
        job.cancel();
        rejects(IOException.class, () -> job.readStream(c, bytes(delta + done), null));
    }

    private static void field(Object target, String name, Object value) throws Exception {
        java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void windowFailure() throws Exception {
        FutureTask<Void> run = new FutureTask<>(() -> {
            BubbleService service = new BubbleService();
            android.widget.TextView ball = new android.widget.TextView(getTargetContext());
            int[] calls = new int[2];
            Object windows = java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class[]{android.view.WindowManager.class}, (proxy, method, args) -> {
                        if (method.getName().equals("updateViewLayout") && ++calls[0] == 2)
                            throw new IllegalArgumentException("simulated removal");
                        if (method.getName().equals("removeViewImmediate")) calls[1]++;
                        return null;
                    });
            field(service, "windows", windows);
            field(service, "ball", ball);
            field(service, "added", true);
            field(service, "active", service);
            Object a = new Object(), b = new Object();
            try {
                BubbleService.showBall(a, false);
                BubbleService.showBall(b, false);
                BubbleService.showBall(a, true);
                check(ball.getVisibility() == android.view.View.INVISIBLE);
                BubbleService.showBall(b, true);
                check(ball.getVisibility() == android.view.View.VISIBLE);
                java.lang.reflect.Method update = BubbleService.class.getDeclaredMethod("updateWindow");
                update.setAccessible(true);
                check((boolean) update.invoke(service));
                check(!(boolean) update.invoke(service));
                check(!(boolean) update.invoke(service));
                check(calls[0] == 2 && calls[1] == 1 && !BubbleService.running());
            } finally {
                field(service, "active", null);
                BubbleService.showBall(a, true);
                BubbleService.showBall(b, true);
            }
            return null;
        });
        runOnMainSync(run);
        run.get();
    }

    private void navigate() {
        Activity host = startActivitySync(new android.content.Intent(getTargetContext(), SettingsActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            for (int id : new int[]{R.string.nav_history, R.string.nav_favorites, R.string.nav_history,
                    R.string.nav_settings, R.string.nav_favorites, R.string.nav_home}) {
                boolean[] clicked = {false};
                runOnMainSync(() -> clicked[0] = click(host.getWindow().getDecorView(), host.getText(id)));
                waitForIdleSync();
                check(clicked[0]);
            }
        } finally { runOnMainSync(host::finish); }
    }

    private static boolean click(android.view.View view, CharSequence label) {
        if (label.equals(view.getContentDescription()) && view.isClickable()) return view.performClick();
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup views = (android.view.ViewGroup) view;
            for (int i = 0; i < views.getChildCount(); i++)
                if (click(views.getChildAt(i), label)) return true;
        }
        return false;
    }

    private void accounts(Context c) throws Exception {
        SharedPreferences p = Account.prefs(c);
        check(Account.loadApi(c) == null);
        p.edit().putInt("app_appearance", 12).putString("base", "bad").commit();
        check(AppAppearance.selected(c) == AppAppearance.SYSTEM && p.contains("base"));
        rejects(IOException.class, () -> Account.loadApi(c));
        Account a = new Account("https://a.invalid", "first", "one");
        Account b = new Account("https://b.invalid", "second", "two");
        a.save(c);
        FutureTask<Void> writing = new FutureTask<>(() -> {
            for (int i = 0; i < 20; i++) (i % 2 == 0 ? b : a).save(c);
            return null;
        });
        new Thread(writing).start();
        for (int i = 0; i < 40; i++) {
            Account read = Account.loadApi(c);
            Account expected = read.base.equals(a.base) ? a : b;
            check(read.base.equals(expected.base) && read.token.equals(expected.token) && read.model.equals(expected.model));
        }
        writing.get();
        p.edit().putString("iv", "AA==").commit();
        rejects(IOException.class, () -> Account.loadApi(c));
        p.edit().putInt("model", 10).commit();
        rejects(IOException.class, () -> Account.loadApi(c));
        check(Account.text(p, "model", "fallback").equals("fallback"));
    }

    private void records(Context context, String name) throws Exception {
        try (SQLiteDatabase old = context.openOrCreateDatabase(name, 0, null)) {
            old.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY,base TEXT,model TEXT,source TEXT,mode TEXT,answer TEXT,at INTEGER,UNIQUE(base,model,source,mode))");
            old.execSQL("CREATE TABLE favorites(id INTEGER PRIMARY KEY,word TEXT,source TEXT,offset INTEGER,answer TEXT,engine TEXT,target TEXT,at INTEGER,UNIQUE(source,offset,engine,target))");
            old.execSQL("INSERT INTO history VALUES(1,'a','b','c','d','old',0)");
            old.setVersion(2);
        }
        try (Journal db = new Journal(context, name)) {
            check("old".equals(db.cached("a","b","c","d")));
            check(db.remove(false, 1, ""));
            db.save("a","b","c","d","new", new Completion(), true, db.cacheRevision());
            check(!db.remove(false, 1, "") && "new".equals(db.cached("a","b","c","d")));
            int revision = db.cacheRevision();
            db.clearHistory();
            db.save("a","b","c","d","stale", new Completion(), true, revision);
            check(db.cached("a","b","c","d") == null);
            Completion cancelled = new Completion();
            cancelled.cancel();
            rejects(IOException.class, () -> db.save("a","b","c","d","stale",cancelled,true,db.cacheRevision()));
            String answer = "义项：\n此处义：测试\n" + new String(new char[10000]).replace('\0', '文');
            for (int i = 0; i < 65; i++) db.favorite("word","source" + i,0,answer,"LLM","zh");
            List<HistoryPage.Entry> page = FavoritesPage.read(db, 0);
            check(page.size() == 30 && page.get(0).detail.equals("zh · 测试"));
            check(FavoritesPage.read(db, 30).get(0).id != page.get(29).id && FavoritesPage.read(db, 60).size() == 5);
            HistoryPage.Entry item = page.get(0);
            check(!db.remove(true,item.id,"") && db.remove(true,item.id,item.version));
            check("test".equals(FavoritesPage.summary("IPA: /abc/\nMeaning: test")));
            String sample = new String(new char[71]).replace('\0','a') + "🌎b";
            check(HistoryPage.shorten(sample).endsWith("🌎…"));
        }
    }
}
