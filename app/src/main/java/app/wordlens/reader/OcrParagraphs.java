package app.wordlens.reader;

import java.util.regex.Pattern;

final class OcrParagraphs {
    private static final Pattern ITEM = Pattern.compile("^(?:[•●▪]|(?:[-*]|[0-9]{1,3}[.)])\\s).*");
    private final StringBuilder text = new StringBuilder();

    void append(String line) {
        if (text.length() > 0) {
            if (ITEM.matcher(line).matches()) {
                text.append('\n');
            } else {
                char last = text.charAt(text.length() - 1);
                if (last == '\u00ad') text.setLength(text.length() - 1);
                else if (needsSpace(last, line.charAt(0))) text.append(' ');
            }
        }
        text.append(line);
    }

    static boolean needsSpace(char last, char first) {
        if ("-‑([{（【「『《“‘".indexOf(last) >= 0 || ",.!?;:%)]}，。！？；：、）】」』》”’".indexOf(first) >= 0)
            return false;
        return !(compact(last) && compact(first));
    }

    private static boolean compact(char ch) {
        return (ch >= 0x3000 && ch <= 0x30ff) || (ch >= 0x3400 && ch <= 0x9fff)
                || "，。！？；：」』".indexOf(ch) >= 0;
    }

    @Override public String toString() { return text.toString(); }
}
