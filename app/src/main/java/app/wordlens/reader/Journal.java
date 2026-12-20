package app.wordlens.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.LruCache;
import java.util.List;

final class Journal extends SQLiteOpenHelper {
    static final int HISTORY_LIMIT = 100;
    private static final int RECENT_LIMIT = 5;
    private static Journal instance;
    private final LruCache<List<String>, String> recent = new LruCache<>(RECENT_LIMIT);
    private final LruCache<List<String>, OcrCandidates.Pick> recentSelections = new LruCache<>(RECENT_LIMIT);
    private final Object cacheLock = new Object();
    private int cacheRevision;

    String recentResult(List<String> key) { return recent.get(key); }

    OcrCandidates.Pick recentSelection(List<String> key) { return recentSelections.get(key); }

    int cacheRevision() {
        synchronized (cacheLock) { return cacheRevision; }
    }

    void rememberResult(List<String> key, String answer, int revision) {
        synchronized (cacheLock) {
            if (revision == cacheRevision) recent.put(key, answer);
        }
    }

    void rememberSelection(List<String> key, OcrCandidates.Pick selection, int revision) {
        synchronized (cacheLock) {
            if (revision == cacheRevision) recentSelections.put(key, selection);
        }
    }

    private void invalidateRecent() {
        synchronized (cacheLock) {
            cacheRevision++;
            recent.evictAll();
            recentSelections.evictAll();
        }
    }

    static synchronized Journal get(Context c) {
        if (instance == null) instance = new Journal(c.getApplicationContext());
        return instance;
    }
    private Journal(Context c) { this(c, "lookups.db"); }
    Journal(Context c, String name) { super(c, name, null, 3); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY, base TEXT, model TEXT, source TEXT, mode TEXT, answer TEXT, at INTEGER, UNIQUE(base,model,source,mode))");
        db.execSQL("CREATE TABLE usage(base TEXT,model TEXT,input INTEGER,output INTEGER,unknowns INTEGER,PRIMARY KEY(base,model))");
        createFavorites(db);
        addVersions(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int from,int to) {
        if (from < 2) createFavorites(db);
        if (from < 3) addVersions(db);
    }

    private void addVersions(SQLiteDatabase db) {
        // Existing rows have the empty version. Every subsequent replacement gets a new UUID.
        db.execSQL("ALTER TABLE history ADD COLUMN version TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE favorites ADD COLUMN version TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE INDEX favorite_order ON favorites(at DESC,id DESC)");
    }

    private void createFavorites(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE favorites(id INTEGER PRIMARY KEY, word TEXT NOT NULL, source TEXT NOT NULL,"
                + " offset INTEGER NOT NULL, answer TEXT NOT NULL, engine TEXT NOT NULL, target TEXT NOT NULL,"
                + " at INTEGER NOT NULL, UNIQUE(source,offset,engine,target))");
    }

    void favorite(String word, String source, int offset, String answer, String engine, String target) {
        ContentValues row = new ContentValues();
        row.put("word", word);
        row.put("version", java.util.UUID.randomUUID().toString());
        row.put("source", source);
        row.put("offset", offset);
        row.put("answer", answer);
        row.put("engine", engine);
        row.put("target", target);
        row.put("at", System.currentTimeMillis());
        getWritableDatabase().replaceOrThrow("favorites", null, row);
    }

    synchronized boolean remove(boolean favorite, long id, String version) {
        int removed = getWritableDatabase().delete(favorite ? "favorites" : "history",
                "id=? AND version=?", new String[]{Long.toString(id), version});
        if (!favorite && removed != 0) invalidateRecent();
        return removed != 0;
    }

    synchronized void clearHistory() {
        getWritableDatabase().delete("history", null, null);
        invalidateRecent();
    }
    String cached(String base,String model,String source,String mode) {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT answer FROM history WHERE base=? AND model=? AND source=? AND mode=?",new String[]{base,model,source,mode})) {
            return c.moveToFirst()?c.getString(0):null;
        }
    }
    synchronized void save(String base, String model, String source, String mode, String answer,
                           Completion request, boolean offline, int revision) throws java.io.IOException {
        request.checkCancelled();
        if (cacheRevision() != revision) return;
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v=new ContentValues();
            v.put("base",base); v.put("model",model); v.put("source",source);
            v.put("version", java.util.UUID.randomUUID().toString());
            v.put("mode",mode); v.put("answer",answer); v.put("at",System.currentTimeMillis());
            db.replaceOrThrow("history",null,v);
            db.execSQL("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY id DESC LIMIT " + HISTORY_LIMIT + ")");
            if (!offline) recordUsage(db, base, model, request);
            request.commit(db);
        } finally { db.endTransaction(); }
    }

    void recordUsage(String base, String model, Completion request) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            recordUsage(db, base, model, request);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    private void recordUsage(SQLiteDatabase db, String base, String model, Completion request) {
        long input = request.inputTokens, output = request.outputTokens;
        db.execSQL("INSERT OR IGNORE INTO usage VALUES(?,?,0,0,0)", new Object[]{base, model});
        db.execSQL("UPDATE usage SET input=input+?,output=output+?,unknowns=unknowns+? WHERE base=? AND model=?",
                new Object[]{Math.max(0, input), Math.max(0, output), input < 0 || output < 0 ? 1 : 0, base, model});
    }
}
