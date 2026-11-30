package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.ArrayList;
import java.util.List;

final class PassageOcr {
    static final int SHORT_LIMIT = 500;
    interface Result {
        void accept(String text, String error);
    }

    static void read(Bitmap pixels, int x, int y, boolean longPost, int tolerance, Result result) {
        TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            recognizer.process(InputImage.fromBitmap(pixels, 0)).addOnCompleteListener(task -> {
                try {
                    if (!task.isSuccessful()) result.accept(null, "本机文字识别失败，请重试。");
                    else {
                        Text page = task.getResult();
                        Text.TextBlock hit = blockAt(page, x, y, tolerance);
                        String text = "";
                        if (hit != null) {
                            List<Text.TextBlock> nearby = passageBlocks(page, hit, tolerance);
                            text = format(nearby);
                            if (longPost || text.length() > SHORT_LIMIT) text = paragraphAt(hit, y);
                        }
                        result.accept(text.trim(), null);
                    }
                } finally {
                    recognizer.close();
                    pixels.recycle();
                }
            });
        } catch (RuntimeException e) {
            recognizer.close();
            pixels.recycle();
            throw e;
        }
    }

    private static String paragraphAt(Text.TextBlock hit, int y) {
        List<Text.Line> lines = hit.getLines();
        int target = 0, distance = Integer.MAX_VALUE;
        for (int i = 0; i < lines.size(); i++) {
            Rect b = lines.get(i).getBoundingBox();
            if (b == null) continue;
            int d = Math.abs(b.centerY() - y);
            if (d < distance) { distance = d; target = i; }
        }
        int start = target, end = target;
        while (start > 0 && sameParagraph(lines.get(start - 1), lines.get(start))) start--;
        while (end + 1 < lines.size() && sameParagraph(lines.get(end), lines.get(end + 1))) end++;
        OcrParagraphs result = new OcrParagraphs();
        for (Text.Line line : lines.subList(start, end + 1)) {
            Rect b = line.getBoundingBox();
            String words = line.getText().trim();
            if (!words.isEmpty()) result.append(words, b == null ? 0 : b.top, b == null ? 0 : b.bottom, false);
        }
        return result.toString();
    }

    private static boolean sameParagraph(Text.Line previous, Text.Line current) {
        Rect a = previous.getBoundingBox(), b = current.getBoundingBox();
        return a != null && b != null && b.top - a.bottom <= 0.8 * Math.max(a.height(), b.height());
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

    private static String format(List<Text.TextBlock> blocks) {
        OcrParagraphs paragraphs = new OcrParagraphs();
        for (Text.TextBlock block : blocks) {
            boolean first = true;
            for (Text.Line line : block.getLines()) {
                String words = line.getText().trim();
                if (words.isEmpty()) continue;
                Rect b = line.getBoundingBox();
                paragraphs.append(words, b == null ? 0 : b.top, b == null ? 0 : b.bottom, first);
                first = false;
            }
        }
        return paragraphs.toString();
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
