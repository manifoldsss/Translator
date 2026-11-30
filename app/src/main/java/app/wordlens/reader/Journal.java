package app.wordlens.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

final class Journal extends SQLiteOpenHelper {
    private static Journal instance;
    static synchronized Journal get(Context c) {
        if (instance == null) instance = new Journal(c.getApplicationContext());
        return instance;
    }
    private Journal(Context c) { super(c, "lookups.db", null, 1); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY, base TEXT, model TEXT, source TEXT, mode TEXT, answer TEXT, at INTEGER, UNIQUE(base,model,source,mode))");
        db.execSQL("CREATE TABLE usage(base TEXT,model TEXT,input INTEGER,output INTEGER,unknowns INTEGER,PRIMARY KEY(base,model))");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int from,int to) { }
    String cached(String base,String model,String source,String mode) {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT answer FROM history WHERE base=? AND model=? AND source=? AND mode=?",new String[]{base,model,source,mode})) {
            return c.moveToFirst()?c.getString(0):null;
        }
    }
    void save(String base,String model,String source,String mode,String answer,Completion request) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v=new ContentValues();
            v.put("base",base); v.put("model",model); v.put("source",source);
            v.put("mode",mode); v.put("answer",answer); v.put("at",System.currentTimeMillis());
            db.replaceOrThrow("history",null,v);
            db.execSQL("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY id DESC LIMIT 100)");
            if (request != null) {
                long input = request.inputTokens, output = request.outputTokens;
                db.execSQL("INSERT OR IGNORE INTO usage VALUES(?,?,0,0,0)",new Object[]{base,model});
                db.execSQL("UPDATE usage SET input=input+?,output=output+?,unknowns=unknowns+? WHERE base=? AND model=?",
                        new Object[]{Math.max(0,input),Math.max(0,output),input<0||output<0?1:0,base,model});
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
