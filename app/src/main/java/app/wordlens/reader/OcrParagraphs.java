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
                else if (last != '-' && ",.!?;:%)]}".indexOf(line.charAt(0)) < 0) text.append(' ');
            }
        }
        text.append(line);
    }

    @Override public String toString() { return text.toString(); }
}
