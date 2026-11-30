package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.Collections;
import java.util.List;

final class PassageOcr {
    interface Result {
        void accept(String text, String error);
    }

    static void read(Bitmap pixels, int x, int y, boolean manual, int tolerance, Result result) {
        TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            recognizer.process(InputImage.fromBitmap(pixels, 0)).addOnCompleteListener(task -> {
                try {
                    if (!task.isSuccessful()) result.accept(null, "本机文字识别失败，请重试。");
                    else {
                        Text page = task.getResult();
                        Text.TextBlock hit = manual ? null : blockAt(page, x, y, tolerance);
                        String text = manual ? format(page.getTextBlocks())
                                : hit == null ? "" : format(Collections.singletonList(hit));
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
