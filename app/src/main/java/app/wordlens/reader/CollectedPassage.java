package app.wordlens.reader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CollectedPassage {
    private static final Pattern WORD = Pattern.compile("\\S+");

    static String merge(String previous, String page) {
        if (previous.isEmpty()) return page;
        List<String> old = new ArrayList<>(), added = new ArrayList<>();
        Matcher words = WORD.matcher(previous);
        while (words.find()) old.add(words.group());
        words = WORD.matcher(page);
        List<Integer> ends = new ArrayList<>();
        while (words.find()) {
            added.add(words.group());
            ends.add(words.end());
        }
        if (java.util.Collections.indexOfSubList(old, added) >= 0) return previous;
        for (int n = Math.min(old.size(), added.size()); n >= 2; n--) {
            if (old.subList(old.size() - n, old.size()).equals(added.subList(0, n))) {
                return previous + page.substring(ends.get(n - 1));
            }
        }
        return previous + "\n\n" + page;
    }
}
