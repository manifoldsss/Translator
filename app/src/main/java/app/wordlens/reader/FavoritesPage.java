package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.Cursor;
import android.widget.LinearLayout;

final class FavoritesPage {
    private final Activity host;
    private final Panel panel;
    private final Journal journal;

    FavoritesPage(Activity host, Panel panel) {
        this.host = host;
        this.panel = panel;
        journal = Journal.get(host);
    }

    void render() {
        panel.body.removeAllViews();
        try (Cursor rows = journal.getReadableDatabase().rawQuery(
                "SELECT id,word,source,answer,engine FROM favorites ORDER BY at DESC,id DESC", null)) {
            if (rows.getCount() == 0) panel.app.emptyState(panel.body, R.drawable.app_book,
                    R.string.words_empty_title, R.string.favorite_help);
            while (rows.moveToNext()) {
                long id = rows.getLong(0);
                String word = rows.getString(1), source = rows.getString(2), answer = rows.getString(3);
                String engine = rows.getString(4);
                panel.app.row(panel.body, word, summary(answer),
                        v -> showWord(id, word, source, answer, engine));
            }
        }
    }

    private static String summary(String answer) {
        String firstMeaning = "";
        for (String line : answer.split("\\R")) {
            String text = line.trim();
            if (text.startsWith("义项：")) return text.substring(3).trim();
            if (firstMeaning.isEmpty() && !text.isEmpty() && !text.startsWith("音标：")
                    && !text.startsWith("词性：") && !(text.startsWith("/") && text.endsWith("/"))) {
                firstMeaning = text;
            }
        }
        return firstMeaning.isEmpty() ? answer.trim() : firstMeaning;
    }

    private void showWord(long id, String word, String source, String answer, String engine) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(host).setTitle(word)
                .setMessage(source + "\n\n" + answer)
                .setNegativeButton(R.string.favorite_remove, (d, which) -> { journal.removeFavorite(id); render(); })
                .setPositiveButton(R.string.close, null);
        if (GoogleOffline.NAME.equals(engine)) {
            LinearLayout attribution = new LinearLayout(host);
            attribution.setPadding(panel.dp(24), 0, panel.dp(24), 0);
            GoogleOffline.showAttribution(attribution);
            dialog.setView(attribution);
        }
        dialog.show();
    }
}
