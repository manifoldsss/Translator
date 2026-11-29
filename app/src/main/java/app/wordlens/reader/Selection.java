package app.wordlens.reader;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Selection {
    static final Pattern WORD = Pattern.compile("[A-Za-z]+(?:['’\\-][A-Za-z]+)*");
    final String text;
    final int singleWord;

    Selection(String text) {
        this.text = text;
        Matcher m = WORD.matcher(text);
        int start = -1;
        if (m.find() && onlyPunctuation(text.substring(0, m.start()))
                && onlyPunctuation(text.substring(m.end()))) start = m.start();
        singleWord = start;
    }

    private static boolean onlyPunctuation(String s) {
        return s.matches("[\\p{P}\\s]*");
    }

    String wordAt(int start) {
        if (start < 0 || start >= text.length()) return "";
        Matcher m = WORD.matcher(text);
        return m.find(start) && m.start() == start ? m.group() : "";
    }
}
