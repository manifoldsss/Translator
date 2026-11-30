package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.content.Context;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class PassageOcr {
    static final int SHORT_LIMIT = 500;
    private static final Pattern LIST_ITEM = Pattern.compile("^(?:[•●▪]|(?:[-*]|[0-9]{1,3}[.)])\\s).*");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?。！？][’”\")\\]]*$");
    private static final Pattern POST_METRICS = Pattern.compile(
            "(?i)[·•]\\s*[0-9]+\\s*[smhdw]"
                    + "|(?:[·•]\\s*)?[0-9]+\\s*[smhdw]\\s*[·•]\\s*[0-9.,]+[kmb]?\\s+views?"
                    + "|[·•]\\s*[0-9.,]+[kmb]?\\s+views?");
    interface Result {
        void accept(Passage passage, String error);
    }

    static final class Passage {
        final List<String> paragraphs;
        final int index;

        Passage(List<String> paragraphs, int index) {
            this.paragraphs = paragraphs;
            this.index = index;
        }
    }

    static void read(Context context, Bitmap pixels, int x, int y, String source, int tolerance, Result result) {
        OcrScripts script = OcrScripts.selected(context);
        String prerequisite = script.prerequisiteError(context);
        if (prerequisite != null) {
            pixels.recycle();
            result.accept(null, prerequisite);
            return;
        }
        TextRecognizer recognizer = script.recognizer();
        if (script != OcrScripts.LATIN) {
            ModuleInstall.getClient(context).areModulesAvailable(recognizer).addOnCompleteListener(task -> {
                if (task.isSuccessful() && task.getResult().areModulesAvailable()) {
                    recognize(context, recognizer, pixels, x, y, source, tolerance, result);
                } else {
                    recognizer.close();
                    pixels.recycle();
                    int message = task.isSuccessful() ? R.string.ocr_missing : R.string.ocr_module_check_failed;
                    result.accept(null, context.getString(message, context.getString(script.label)));
                }
            });
            return;
        }
        recognize(context, recognizer, pixels, x, y, source, tolerance, result);
    }

    private static void recognize(Context context, TextRecognizer recognizer, Bitmap pixels, int x, int y,
                                  String source, int tolerance, Result result) {
        try {
            recognizer.process(InputImage.fromBitmap(pixels, 0)).addOnCompleteListener(task -> {
                try {
                    if (!task.isSuccessful()) result.accept(null, context.getString(R.string.ocr_failed));
                    else {
                        Text page = task.getResult();
                        Text.TextBlock hit = blockAt(page, x, y, tolerance);
                        // Visible character count cannot tell whether the start of a post is offscreen.
                        result.accept(hit == null ? null
                                : paragraphAt(passageBlocks(page, hit, tolerance), hit, y, source), null);
                    }
                } finally {
                    recognizer.close();
                    pixels.recycle();
                }
            });
        } catch (RuntimeException e) {
            recognizer.close();
            pixels.recycle();
            result.accept(null, context.getString(R.string.ocr_failed));
        }
    }

    private static Passage paragraphAt(List<Text.TextBlock> nearby, Text.TextBlock hit, int y, String source) {
        List<Row> fragments = new ArrayList<>();
        Row tappedRow = null;
        int distance = Integer.MAX_VALUE;
        for (Text.TextBlock block : nearby) {
            for (Text.Line line : block.getLines()) {
                Rect b = line.getBoundingBox();
                if (b == null) continue;
                Row row = new Row(line.getText(), b, block);
                if (block == hit && Math.abs(b.centerY() - y) < distance) {
                    distance = Math.abs(b.centerY() - y);
                    tappedRow = row;
                }
                fragments.add(row);
            }
        }
        if (tappedRow == null) return null;
        fragments.sort(java.util.Comparator.comparingInt(row -> row.bounds.centerY()));
        List<Row> lines = new ArrayList<>();
        for (Row fragment : fragments) {
            Row last = lines.isEmpty() ? null : lines.get(lines.size() - 1);
            if (last != null && inlineNeighbors(last.bounds, fragment.bounds)) {
                String joined = last.bounds.left <= fragment.bounds.left
                        ? last.text + " " + fragment.text : fragment.text + " " + last.text;
                Rect bounds = new Rect(last.bounds);
                bounds.union(fragment.bounds);
                Text.TextBlock block = last.block.getLines().size() >= fragment.block.getLines().size()
                        ? last.block : fragment.block;
                lines.set(lines.size() - 1, new Row(joined, bounds, block));
            } else lines.add(fragment);
        }
        int target = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).bounds.contains(tappedRow.bounds)) {
                target = i;
                break;
            }
        }
        int linePitch = typicalLinePitch(lines);
        String original = originalParagraph(source, tappedRow.text);
        List<String> paragraphs = new ArrayList<>();
        int selected = -1;
        for (int start = 0; start < lines.size();) {
            int end = start + 1;
            int paragraphRight = lines.get(start).bounds.right;
            while (end < lines.size()
                    && sameParagraph(lines.get(end - 1), lines.get(end), paragraphRight, linePitch)) {
                paragraphRight = Math.max(paragraphRight, lines.get(end).bounds.right);
                end++;
            }
            boolean tapped = target >= start && target < end;
            String recognized = format(lines.subList(start, end));
            String text = tapped && original != null && original.length() >= recognized.length()
                    ? original : recognized;
            if (!text.isEmpty() && !isUiText(text) && text.length() <= 6000) {
                if (tapped) selected = paragraphs.size();
                paragraphs.add(text);
            }
            start = end;
        }
        return selected < 0 ? null : new Passage(paragraphs, selected);
    }

    private static final class Row {
        final String text;
        final Rect bounds;
        final Text.TextBlock block;

        Row(String text, Rect bounds, Text.TextBlock block) {
            this.text = text;
            this.bounds = bounds;
            this.block = block;
        }
    }

    private static boolean inlineNeighbors(Rect a, Rect b) {
        int height = Math.max(a.height(), b.height());
        int gap = Math.max(a.left, b.left) - Math.min(a.right, b.right);
        return gap >= 0 && gap <= height
                && Math.abs(a.centerY() - b.centerY()) <= height * .35
                && Math.min(a.height(), b.height()) * 2 >= height;
    }

    private static String format(List<Row> lines) {
        OcrParagraphs result = new OcrParagraphs();
        for (Row line : lines) {
            String words = line.text.trim();
            if (!words.isEmpty()) result.append(words);
        }
        return result.toString();
    }

    static String originalParagraph(String source, String anchor) {
        if (source == null || anchor.trim().length() < 6 || !source.contains("\n")) return null;
        String match = null;
        String needle = anchor.trim().replaceAll("\\s+", " ");
        for (String part : source.split("\\r?\\n+")) {
            if (!part.trim().replaceAll("\\s+", " ").contains(needle)) continue;
            if (match != null) return null;
            match = part.trim();
        }
        return match;
    }

    private static int typicalLinePitch(List<Row> lines) {
        List<Integer> pitches = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            Rect a = lines.get(i - 1).bounds, b = lines.get(i).bounds;
            int pitch = b.centerY() - a.centerY();
            int height = Math.max(a.height(), b.height());
            if (Math.abs(a.left - b.left) <= height && pitch >= height && pitch <= 2.4 * height)
                pitches.add(pitch);
        }
        pitches.sort(Integer::compare);
        return pitches.size() >= 3 ? pitches.get(pitches.size() / 2) : 0;
    }

    private static boolean sameParagraph(Row previous, Row current, int paragraphRight, int linePitch) {
        Rect a = previous.bounds, b = current.bounds;
        int height = Math.max(a.height(), b.height());
        if (b.top < a.centerY()) return false;
        // OCR box heights vary with glyphs. Use the page's line pitch for evenly spaced wraps.
        boolean regularSpacing = linePitch > 0 && b.centerY() - a.centerY() <= linePitch * 1.22;
        if (!regularSpacing && b.top - a.bottom > 0.8 * height) return false;
        if (LIST_ITEM.matcher(current.text.trim()).matches() || isUiText(current.text) || isUiText(previous.text))
            return false;
        if (b.left - a.left > height) return false;
        boolean terminal = SENTENCE_END.matcher(previous.text.trim()).find();
        // Measure the current paragraph without letting another block widen it.
        int shortGap = Math.max(2 * height, (paragraphRight - a.left) / 4);
        if (previous.block == current.block) return !terminal || paragraphRight - a.right <= shortGap;

        // Across OCR blocks, join only a likely wrapped line.
        return !terminal && Math.abs(a.left - b.left) <= height / 2
                && Math.min(a.height(), b.height()) * 3 >= 2 * height
                && a.width() >= 4 * height && Math.max(paragraphRight, b.right) - a.right <= shortGap;
    }

    private static boolean isUiText(String text) {
        return PassagePicker.isChrome(text) || POST_METRICS.matcher(text.trim()).matches();
    }

    private static List<Text.TextBlock> passageBlocks(Text page, Text.TextBlock hit, int tolerance) {
        List<Text.TextBlock> blocks = new ArrayList<>(page.getTextBlocks());
        blocks.removeIf(block -> block.getBoundingBox() == null);
        blocks.sort(java.util.Comparator.comparingInt(block -> block.getBoundingBox().top));
        int start = blocks.indexOf(hit), end = start;
        if (start < 0) return java.util.Collections.singletonList(hit);
        while (start > 0 && adjacent(blocks.get(start - 1), blocks.get(start), tolerance)) start--;
        while (end + 1 < blocks.size() && adjacent(blocks.get(end), blocks.get(end + 1), tolerance)) end++;
        return blocks.subList(start, end + 1);
    }

    private static boolean adjacent(Text.TextBlock a, Text.TextBlock b, int tolerance) {
        Rect first = a.getBoundingBox(), next = b.getBoundingBox();
        int h1 = first.height() / Math.max(1, a.getLines().size());
        int h2 = next.height() / Math.max(1, b.getLines().size());
        int gap = next.top - first.bottom;
        if (isUiText(a.getText()) || isUiText(b.getText())) return false;
        for (Text.Line line : a.getLines()) {
            Rect bounds = line.getBoundingBox();
            if (bounds == null || bounds.bottom < next.top || bounds.top > next.bottom) continue;
            for (Text.Line other : b.getLines()) {
                if (other.getBoundingBox() != null && inlineNeighbors(bounds, other.getBoundingBox())) return true;
            }
        }
        return Math.abs(first.left - next.left) <= 2 * tolerance
                && gap >= -tolerance && gap <= 2 * Math.max(h1, h2)
                && Math.min(h1, h2) * 3 >= 2 * Math.max(h1, h2);
    }

    private static Text.TextBlock blockAt(Text page, int x, int y, int tolerance) {
        Text.TextBlock selected = null;
        long best = Long.MAX_VALUE;
        for (Text.TextBlock block : page.getTextBlocks()) {
            if (isUiText(block.getText())) continue;
            for (Text.Line line : block.getLines()) {
                Rect bounds = line.getBoundingBox();
                if (bounds == null) continue;
                long dx = Math.max(0, Math.max(bounds.left - x, x - bounds.right));
                long dy = Math.max(0, Math.max(bounds.top - y, y - bounds.bottom));
                long distance = dx * dx + dy * dy;
                if (distance <= (long)tolerance * tolerance && distance < best) {
                    selected = block;
                    best = distance;
                }
            }
        }
        return selected;
    }
}
