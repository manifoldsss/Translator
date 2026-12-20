package app.wordlens.reader;

import android.database.Cursor;
import java.util.ArrayList;
import java.util.List;

final class FavoritesPage {
    static final int PAGE = 30;

    static List<HistoryPage.Entry> read(Journal journal, int offset) {
        List<HistoryPage.Entry> result = new ArrayList<>();
        String sql = "SELECT id,word,substr(answer,1,1024),target,version FROM favorites "
                + "ORDER BY at DESC,id DESC LIMIT ? OFFSET ?";
        try (Cursor rows = journal.getReadableDatabase().rawQuery(sql,
                new String[]{String.valueOf(PAGE), String.valueOf(offset)})) {
            while (rows.moveToNext()) {
                result.add(new HistoryPage.Entry(rows.getLong(0), rows.getString(1),
                        rows.getString(3) + " · " + summary(rows.getString(2)), rows.getString(4)));
            }
        }
        return result;
    }

    static String summary(String answer) {
        String first = "", meaning = "";
        for (String line : answer.split("\\R")) {
            String text = line.trim();
            if (text.isEmpty() || text.matches("(?i)^(音标|词性|美|英|IPA|pronunciation|part of speech)\\s*[:：/].*")
                    || (text.startsWith("/") && text.endsWith("/"))) continue;
            int split = text.indexOf('：');
            if (split < 0) split = text.indexOf(':');
            if (split >= 0) {
                String field = text.substring(0, split).trim();
                String value = text.substring(split + 1).trim();
                if (value.isEmpty()) continue;
                if (field.matches("(?i)此处义|此处|语境义|此处含义|in context|meaning in context")) return HistoryPage.shorten(value);
                if (field.matches("(?i)义项|释义|meaning|definition") && meaning.isEmpty()) meaning = value;
            }
            if (first.isEmpty()) first = text;
        }
        return HistoryPage.shorten(meaning.isEmpty() ? first : meaning);
    }
}
