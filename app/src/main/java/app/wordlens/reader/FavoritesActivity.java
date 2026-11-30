package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.Cursor;
import android.os.Bundle;
import android.widget.LinearLayout;

public final class FavoritesActivity extends Activity {
    private Panel panel;
    private Journal journal;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        panel = new Panel(this, "生词收藏");
        journal = Journal.get(this);
        render();
    }

    private void render() {
        panel.body.removeAllViews();
        try (Cursor rows = journal.getReadableDatabase().rawQuery(
                "SELECT id,word,source,answer,engine,target FROM favorites ORDER BY at DESC,id DESC", null)) {
            if (rows.getCount() == 0) panel.text("在单词翻译卡上点「收藏生词」即可保存。", 16, false);
            while (rows.moveToNext()) {
                long id = rows.getLong(0);
                String word = rows.getString(1), source = rows.getString(2), answer = rows.getString(3);
                String engine = rows.getString(4), target = TranslationLanguages.name(rows.getString(5));
                panel.action(word + " · " + target + " · " + engine,
                        v -> showWord(id, word, source, answer, engine));
            }
        }
    }

    private void showWord(long id, String word, String source, String answer, String engine) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(word)
                .setMessage(source + "\n\n" + answer)
                .setNegativeButton("移除收藏", (d, which) -> { journal.removeFavorite(id); render(); })
                .setPositiveButton("关闭", null);
        if (GoogleOffline.NAME.equals(engine)) {
            LinearLayout attribution = new LinearLayout(this);
            attribution.setPadding(panel.dp(24), 0, panel.dp(24), 0);
            GoogleOffline.showAttribution(attribution);
            dialog.setView(attribution);
        }
        dialog.show();
    }
}
