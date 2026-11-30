package app.wordlens.reader;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Selection {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}]+(?:['’\\-][\\p{L}\\p{M}]+)*");
    private static final Pattern EAST_ASIAN = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]+");
    private static final Pattern KANA = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}]");
    final String text;
    final int singleWord;
    final List<int[]> words = new ArrayList<>();

    Selection(String text) {
        this.text = text;
        Matcher runs = EAST_ASIAN.matcher(text);
        Locale eastAsianLocale = KANA.matcher(text).find() ? Locale.JAPANESE : Locale.CHINESE;
        int cursor = 0;
        while (runs.find()) {
            addSpacedWords(cursor, runs.start());
            BreakIterator breaker = BreakIterator.getWordInstance(eastAsianLocale);
            breaker.setText(runs.group());
            for (int start = breaker.first(), end = breaker.next(); end != BreakIterator.DONE;
                 start = end, end = breaker.next()) {
                words.add(new int[]{runs.start() + start, runs.start() + end});
            }
            cursor = runs.end();
        }
        addSpacedWords(cursor, text.length());
        singleWord = words.size() == 1 && onlyPunctuation(text.substring(0, words.get(0)[0]))
                && onlyPunctuation(text.substring(words.get(0)[1])) ? words.get(0)[0] : -1;
    }

    private void addSpacedWords(int start, int end) {
        Matcher matcher = WORD.matcher(text).region(start, end);
        while (matcher.find()) words.add(new int[]{matcher.start(), matcher.end()});
    }
    private static boolean onlyPunctuation(String s) {
        return s.matches("[\\p{P}\\s]*");
    }

    String wordAt(int start) {
        if (start < 0 || start >= text.length()) return "";
        for (int[] word : words) if (word[0] == start) return text.substring(start, word[1]);
        return "";
    }
}
