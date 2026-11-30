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

final class PassageOcr {
    static final int SHORT_LIMIT = 500;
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
        TextRecognizer recognizer = script.recognizer();
        if (script != OcrScripts.LATIN) {
            ModuleInstall.getClient(context).areModulesAvailable(recognizer).addOnCompleteListener(task -> {
                if (task.isSuccessful() && task.getResult().areModulesAvailable()) {
                    recognize(context, recognizer, pixels, x, y, source, tolerance, result);
                } else {
                    recognizer.close();
                    pixels.recycle();
                    result.accept(null, context.getString(R.string.ocr_missing, context.getString(script.label)));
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
        List<Text.Line> lines = new ArrayList<>();
        int target = 0, distance = Integer.MAX_VALUE;
        int columnRight = 0;
        for (Text.TextBlock block : nearby) {
            for (Text.Line line : block.getLines()) {
                Rect b = line.getBoundingBox();
                if (b == null) continue;
                if (block == hit && Math.abs(b.centerY() - y) < distance) {
                    distance = Math.abs(b.centerY() - y);
                    target = lines.size();
                }
                lines.add(line);
                columnRight = Math.max(columnRight, b.right);
            }
        }
        if (lines.isEmpty()) return null;
        int linePitch = typicalLinePitch(lines);
        String original = originalParagraph(source, lines.get(target).getText());
        List<String> paragraphs = new ArrayList<>();
        int selected = -1;
        for (int start = 0; start < lines.size();) {
            int end = start + 1;
            while (end < lines.size()
                    && sameParagraph(lines.get(end - 1), lines.get(end), columnRight, linePitch)) end++;
            boolean tapped = target >= start && target < end;
            String text = tapped && original != null ? original : format(lines.subList(start, end));
            if (!text.isEmpty() && !PassagePicker.isChrome(text) && text.length() <= 6000) {
                if (tapped) selected = paragraphs.size();
                paragraphs.add(text);
            }
            start = end;
        }
        return selected < 0 ? null : new Passage(paragraphs, selected);
    }

    private static String format(List<Text.Line> lines) {
        OcrParagraphs result = new OcrParagraphs();
        for (Text.Line line : lines) {
            String words = line.getText().trim();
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

    private static int typicalLinePitch(List<Text.Line> lines) {
        List<Integer> pitches = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            Rect a = lines.get(i - 1).getBoundingBox(), b = lines.get(i).getBoundingBox();
            int pitch = b.centerY() - a.centerY();
            int height = Math.max(a.height(), b.height());
            if (Math.abs(a.left - b.left) <= height && pitch >= height && pitch <= 2.4 * height)
                pitches.add(pitch);
        }
        pitches.sort(Integer::compare);
        return pitches.size() >= 3 ? pitches.get(pitches.size() / 2) : 0;
    }

    private static boolean sameParagraph(Text.Line previous, Text.Line current, int columnRight, int linePitch) {
        Rect a = previous.getBoundingBox(), b = current.getBoundingBox();
        int height = Math.max(a.height(), b.height());
        if (b.top < a.centerY()) return false;
        // OCR box heights vary with glyphs. Use the page's line pitch for evenly spaced wraps.
        boolean regularSpacing = linePitch > 0 && b.centerY() - a.centerY() <= linePitch * 1.22;
        if (!regularSpacing && b.top - a.bottom > 0.8 * height) return false;
        if (current.getText().trim().matches("^(?:[•●▪]|(?:[-*]|[0-9]{1,3}[.)])\\s).*")) return false;
        if (b.left - a.left > height) return false;
        boolean shortLastLine = columnRight - a.right > Math.max(2 * height, (columnRight - a.left) / 4);
        return !shortLastLine || !previous.getText().trim().matches(".*[.!?。！？][’”\\\")\\]]*$");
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
        return Math.abs(first.left - next.left) <= 2 * tolerance
                && gap >= -tolerance && gap <= 2 * Math.max(h1, h2)
                && Math.min(h1, h2) * 3 >= 2 * Math.max(h1, h2)
                && !PassagePicker.isChrome(a.getText()) && !PassagePicker.isChrome(b.getText());
    }

    private static Text.TextBlock blockAt(Text page, int x, int y, int tolerance) {
        Text.TextBlock selected = null;
        long best = Long.MAX_VALUE;
        for (Text.TextBlock block : page.getTextBlocks()) {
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
