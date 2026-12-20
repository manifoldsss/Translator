package app.wordlens.reader;

import app.wordlens.reader.OcrSegmenter.Box;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Local alternatives for one selection. Never holds the screenshot or recognizer. */
final class OcrCorrection {
    private static final int NEIGHBORS = 3;
    final String[] lines;
    final boolean[] included, breaks;
    final boolean suggest;

    OcrCorrection(String[] lines, boolean[] included, boolean[] breaks, boolean suggest) {
        this.lines = lines;
        this.included = included;
        this.breaks = breaks;
        this.suggest = suggest;
    }

    String text(boolean[] checked) {
        StringBuilder result = new StringBuilder();
        OcrParagraphs part = new OcrParagraphs();
        for (int i = 0; i < lines.length; i++) {
            if (breaks[i]) {
                append(result, part);
                part = new OcrParagraphs();
            }
            if (checked[i]) part.append(lines[i]);
        }
        append(result, part);
        return result.toString();
    }

    private static void append(StringBuilder result, OcrParagraphs paragraph) {
        String text = paragraph.toString();
        if (text.isEmpty()) return;
        if (result.length() > 0) result.append("\n\n");
        result.append(text);
    }

    OcrCorrection applied(boolean[] checked) {
        return new OcrCorrection(lines, checked.clone(), breaks, false);
    }

    private static final class Row {
        final Box box;
        final boolean selected, newParagraph;

        Row(Box box, boolean selected, boolean newParagraph) {
            this.box = box;
            this.selected = selected;
            this.newParagraph = newParagraph;
        }
    }

    // The page has already been bounded by physical dividers. Work from the original
    // geometry, including lines omitted by the paragraph/column heuristics.
    static OcrCorrection create(List<Box> page, List<List<Box>> groups, String original) {
        List<Row> rows = new ArrayList<>();
        for (List<Box> group : groups) {
            for (Box box : group) rows.add(new Row(box, true, box == group.get(0) && !rows.isEmpty()));
        }
        if (rows.isEmpty() || rows.size() > 100) return null;
        Box first = rows.get(0).box, last = rows.get(rows.size() - 1).box;
        int height = first.height();
        int left = first.left;
        for (Row row : rows) left = Math.min(left, row.box.left);
        int selectedCount = rows.size();
        for (Box box : page) {
            if (box.text.isEmpty() || Math.abs(box.left - left) > height * 1.6
                    || box.bottom < first.top - height * 9 || box.top > last.bottom + height * 9) continue;
            boolean covered = false;
            for (int i = 0; i < selectedCount; i++) {
                if (Math.abs(box.centerY() - rows.get(i).box.centerY()) < rows.get(i).box.height() * .6) {
                    covered = true;
                    break;
                }
            }
            if (!covered) rows.add(new Row(box, false, false));
        }
        java.util.Collections.sort(rows, (a, b) -> Integer.compare(a.box.centerY(), b.box.centerY()));
        int start = 0, end = rows.size() - 1;
        while (!rows.get(start).selected) start++;
        while (!rows.get(end).selected) end--;
        int low = start, high = end;
        while (low > 0 && start - low < NEIGHBORS && nearby(rows.get(low - 1).box, rows.get(low).box)) low--;
        while (high + 1 < rows.size() && high - end < NEIGHBORS
                && nearby(rows.get(high + 1).box, rows.get(high).box)) high++;
        List<Row> options = new ArrayList<>();
        for (int i = low; i <= high; i++) {
            Row row = rows.get(i);
            if (row.selected || eligible(row.box)) options.add(row);
        }
        if (options.size() < 2 || options.size() > 100) return null;
        String[] lines = new String[options.size()];
        boolean[] included = new boolean[lines.length], breaks = new boolean[lines.length];
        boolean suggest = false;
        int extra = 0;
        for (int i = 0; i < lines.length; i++) {
            Row row = options.get(i);
            lines[i] = row.box.text;
            included[i] = row.selected;
            if (!row.selected && (extra += lines[i].length()) > 3000) return null;
            breaks[i] = row.newParagraph;
            if (i == 0) continue;
            Row prev = options.get(i - 1);
            if (row.selected && prev.selected) continue;
            Box a = prev.box, b = row.box;
            int h = Math.max(a.height(), b.height());
            int gap = b.top - a.bottom;
            // Don't introduce a break in a previously selected paragraph across an unchecked row.
            if (a.centerY() < first.centerY() || b.centerY() > last.centerY())
                breaks[i] = gap > h;
            boolean aligned = Math.abs(a.left - b.left) <= h * .65;
            if (row.selected != prev.selected && !breaks[i] && gap >= -h * .2 && gap <= h * .6
                    && (aligned || Character.isLowerCase(b.text.codePointAt(0))) && a.width() >= 7 * h
                    && !a.text.matches(".*[.!?。！？][”’\"]?$")) suggest = true;
        }
        OcrCorrection correction = new OcrCorrection(lines, included, breaks, suggest);
        // An accessibility correction can contain words OCR never saw. Keep that text intact.
        if (!original.equals(correction.text(included))) {
            int from = 0, to = lines.length - 1;
            while (!included[from]) from++;
            while (!included[to]) to--;
            int count = lines.length - (to - from);
            if (count == 1) return null;
            String[] compact = new String[count];
            System.arraycopy(lines, 0, compact, 0, from);
            compact[from] = original;
            System.arraycopy(lines, to + 1, compact, from + 1, lines.length - to - 1);
            boolean[] selected = new boolean[count], gaps = Arrays.copyOf(breaks, count);
            selected[from] = true;
            System.arraycopy(breaks, to + 1, gaps, from + 1, lines.length - to - 1);
            return new OcrCorrection(compact, selected, gaps, false);
        }
        return correction;
    }

    private static boolean eligible(Box box) {
        return !box.excluded && !OcrItem.metricRow(box.text) && !OcrItem.timedName(box.text);
    }

    private static boolean nearby(Box candidate, Box edge) {
        int h = Math.max(edge.height(), candidate.height());
        return Math.min(edge.height(), candidate.height()) >= .6 * h
                && Math.max(candidate.top, edge.top) - Math.min(candidate.bottom, edge.bottom) <= 2 * h
                && eligible(candidate);
    }
}
