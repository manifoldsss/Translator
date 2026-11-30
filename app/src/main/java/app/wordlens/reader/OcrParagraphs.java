package app.wordlens.reader;

import java.util.regex.Pattern;

final class OcrParagraphs {
    private static final Pattern ITEM = Pattern.compile("^(?:[•●▪]|(?:[-*]|[0-9]{1,3}[.)])\\s).*");
    private final StringBuilder text = new StringBuilder();
    private int previousBottom;
    private int previousHeight;

    void append(String line, int top, int bottom, boolean newBlock) {
        int height = bottom - top;
        if (text.length() > 0) {
            boolean measured = height > 0 && previousHeight > 0;
            boolean gap = measured && top - previousBottom > 0.8 * Math.max(previousHeight, height);
            boolean movesBack = measured && bottom <= previousBottom;
            if (gap || (newBlock && (!measured || movesBack))) {
                text.append("\n\n");
            } else if (ITEM.matcher(line).matches()) {
                text.append('\n');
            } else {
                char last = text.charAt(text.length() - 1);
                if (last == '\u00ad') text.setLength(text.length() - 1);
                else if (last != '-' && ",.!?;:%)]}".indexOf(line.charAt(0)) < 0) text.append(' ');
            }
        }
        text.append(line);
        previousBottom = bottom;
        previousHeight = height;
    }

    @Override public String toString() { return text.toString(); }
}
