package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

final class PassageOcr {
    static final int SHORT_LIMIT = 500;
    private static final int LATIN_OCR_WIDTH = 864;
    private static final long SNAPSHOT_TTL_MS = 8000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Snapshot lastSnapshot;
    private static final Runnable EXPIRE_SNAPSHOT = () -> lastSnapshot = null;
    private static final Pattern POST_METRICS = Pattern.compile(
            "(?i)[·•]\\s*[0-9]+\\s*[smhdw]"
                    + "|(?:[·•]\\s*)?[0-9]+\\s*[smhdw]\\s*[·•]\\s*[0-9.,]+[kmb]?\\s+views?"
                    + "|[·•]\\s*[0-9.,]+[kmb]?\\s+views?");
    // In X, OCR can lose the separator after a truncated handle and read menu glyphs as digits.
    private static final Pattern COMMENT_HEADER = Pattern.compile(
            "(?iu).{0,64}?@[\\p{L}\\p{M}\\p{N}_][\\p{L}\\p{M}\\p{N}_.-]{0,30}"
                    + "(?:\\h*[·•⋅]\\h*|(?:\\h+[\\p{L}\\p{M}\\p{N}_]{1,16})?"
                    + "\\h*(?:\\.{2,}|…)\\h*[·•⋅]?\\h*)"
                    + "[0-9]{1,3}\\h*[smhdwy](?:\\h+[0-9:⋮…]{1,4}){0,2}\\h*[⋮…:]?");
    private static final Pattern NON_WORD = Pattern.compile("(?:[^\\p{L}\\p{M}\\p{N}]|[\\uFE0E\\uFE0F])+");
    interface Result {
        void accept(Passage passage, String error);
    }

    static final class Passage {
        final List<String> paragraphs;
        final int index;
        final OcrCandidates candidates;

        Passage(List<String> paragraphs, int index) {
            this(paragraphs, index, null);
        }

        Passage(List<String> paragraphs, int index, OcrCandidates candidates) {
            this.paragraphs = paragraphs;
            this.index = index;
            this.candidates = candidates;
        }
    }

    static void read(Context context, Bitmap pixels, int x, int y, String source, int tolerance,
                     boolean collectCandidates, Result result) {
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
                        recognize(context, recognizer, pixels, x, y, source, tolerance, collectCandidates, false, result);
                } else {
                    recognizer.close();
                    pixels.recycle();
                    int message = task.isSuccessful() ? R.string.ocr_missing : R.string.ocr_module_check_failed;
                    result.accept(null, context.getString(message, context.getString(script.label)));
                }
            });
            return;
        }
        if (pixels.getWidth() <= LATIN_OCR_WIDTH) {
            recognize(context, recognizer, pixels, x, y, source, tolerance, collectCandidates, true, result);
            return;
        }
        float scale = (float) LATIN_OCR_WIDTH / pixels.getWidth();
        Bitmap smaller = Bitmap.createScaledBitmap(pixels, LATIN_OCR_WIDTH,
                Math.max(1, Math.round(pixels.getHeight() * scale)), true);
        recognize(context, recognizer, smaller, Math.round(x * scale), Math.round(y * scale),
                source, Math.max(1, Math.round(tolerance * scale)), collectCandidates, true, (passage, error) -> {
                    if (passage == null && error == null) {
                        recognize(context, script.recognizer(), pixels, x, y, source, tolerance,
                                collectCandidates, false, result);
                    } else {
                        pixels.recycle();
                        result.accept(passage, error);
                    }
                });
    }

    private static void recognize(Context context, TextRecognizer recognizer, Bitmap pixels, int x, int y,
                                  String source, int tolerance, boolean collectCandidates, boolean reuse, Result result) {
        try {
            byte[] digest = reuse ? fingerprint(pixels) : null;
            Snapshot saved = lastSnapshot;
            if (digest != null && saved != null && saved.matches(pixels, digest)) {
                Passage passage = select(saved.page, x, y, tolerance, source, saved.metadata,
                        saved.height, saved.dividers, collectCandidates);
                recognizer.close();
                pixels.recycle();
                result.accept(passage, null);
                return;
            }
            recognizer.process(InputImage.fromBitmap(pixels, 0)).addOnCompleteListener(task -> {
                try {
                    if (!task.isSuccessful()) result.accept(null, context.getString(R.string.ocr_failed));
                    else {
                        Text page = task.getResult();
                        Set<Rect> commentMetadata = CommentMetadata.find(page, pixels);
                        List<Integer> dividers = horizontalDividers(pixels);
                        if (digest != null) {
                            lastSnapshot = new Snapshot(pixels, digest, page, commentMetadata, dividers);
                            MAIN.removeCallbacks(EXPIRE_SNAPSHOT);
                            MAIN.postDelayed(EXPIRE_SNAPSHOT, SNAPSHOT_TTL_MS);
                        }
                        Passage passage = select(page, x, y, tolerance, source, commentMetadata,
                                pixels.getHeight(), dividers, collectCandidates);
                        result.accept(passage, null);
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

    private static byte[] fingerprint(Bitmap image) {
        if (image.getConfig() != Bitmap.Config.ARGB_8888) return null;
        try {
            ByteBuffer bytes = ByteBuffer.allocate(image.getByteCount());
            image.copyPixelsToBuffer(bytes);
            return MessageDigest.getInstance("SHA-256").digest(bytes.array());
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static final class Snapshot {
        final int width, height;
        final long created = SystemClock.elapsedRealtime();
        final byte[] digest;
        final Text page;
        final Set<Rect> metadata;
        final List<Integer> dividers;

        Snapshot(Bitmap image, byte[] digest, Text page, Set<Rect> metadata, List<Integer> dividers) {
            width = image.getWidth();
            height = image.getHeight();
            this.digest = digest;
            this.page = page;
            this.metadata = metadata;
            this.dividers = dividers;
        }

        boolean matches(Bitmap image, byte[] candidate) {
            return width == image.getWidth() && height == image.getHeight()
                    && SystemClock.elapsedRealtime() - created < SNAPSHOT_TTL_MS
                    && Arrays.equals(digest, candidate);
        }
    }

    private static List<Integer> horizontalDividers(Bitmap image) {
        List<Integer> dividers = new ArrayList<>();
        int width = image.getWidth(), height = image.getHeight();
        if (width < 240 || height < 140) return dividers;
        int samples = 20;
        int[][] luma = new int[9][samples];
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getPixels(row, 0, width, 0, y, width, 1);
            for (int i = 0; i < samples; i++) {
                int color = row[(i + 1) * width / (samples + 1)];
                luma[y % 9][i] = (77 * (color >> 16 & 255) + 150 * (color >> 8 & 255) + 29 * (color & 255)) >> 8;
            }
            if (y < 8) continue;
            int center = y - 4;
            int[] before = luma[(y - 8) % 9], middle = luma[center % 9], after = luma[y % 9];
            int support = 0, min = 255, max = 0;
            for (int i = 0; i < samples; i++) {
                int upper = before[i] - middle[i], lower = after[i] - middle[i];
                if (Integer.signum(upper) == Integer.signum(lower) && Math.abs(upper) >= 7
                        && Math.abs(lower) >= 7 && Math.abs(before[i] - after[i]) <= 8) {
                    support++;
                    min = Math.min(min, middle[i]);
                    max = Math.max(max, middle[i]);
                }
            }
            if (support >= samples - 2 && max - min <= 12
                    && (dividers.isEmpty() || center - dividers.get(dividers.size() - 1) > 6)) dividers.add(center);
        }
        return dividers;
    }

    private static Passage select(Text page, int x, int y, int tolerance, String source,
                                  Set<Rect> metadata, int imageHeight, List<Integer> dividers, boolean collectCandidates) {
        List<Hit> hits = new ArrayList<>();
        List<OcrSegmenter.Box> boxes = new ArrayList<>();
        collectLines(page, metadata, hits, boxes);
        int tapped = OcrSegmenter.lineAt(boxes, x, y, tolerance);
        if (tapped < 0) return null;
        OcrSegmenter.Box anchor = boxes.get(tapped);
        Hit hit = hits.get(tapped);
        int top = 0, bottom = imageHeight;
        boolean feed = !dividers.isEmpty() && OcrItem.hasFeedEvidence(boxes);
        if (feed || dividers.size() >= 2) {
            for (int divider : dividers) {
                if (divider <= anchor.top) top = divider;
                else if (divider >= anchor.bottom) { bottom = divider; break; }
            }
        }
        boolean limited = top > 0 || bottom < imageHeight;
        List<OcrSegmenter.Box> visible = boxes;
        if (limited) {
            visible = new ArrayList<>();
            for (OcrSegmenter.Box box : boxes) if (box.centerY() > top && box.centerY() < bottom) visible.add(box);
        }
        boolean boundedCard = top > 0 && bottom < imageHeight
                && (feed || OcrItem.hasLeadingAuthor(visible, anchor, top));
        List<OcrSegmenter.Box> body = OcrItem.at(visible, anchor, top, bottom, boundedCard);
        if (body != null) {
            OcrSegmenter.Result item = OcrSegmenter.segment(body, body.indexOf(anchor), true);
            List<String> parts = new ArrayList<>();
            for (List<OcrSegmenter.Box> paragraph : item.paragraphs) {
                String text = format(paragraph);
                if (!isUiText(text)) parts.add(text);
            }
            if (item.index >= 0 && !parts.isEmpty()) {
                String text = android.text.TextUtils.join("\n\n", parts);
                if (parts.size() == 1 && sourceMatches(source, text)) text = source.trim();
                return new Passage(java.util.Collections.singletonList(text), 0);
            }
        }

        Passage passage = paragraphAt(passageBlocks(page, hit.block, tolerance), hit, limited ? null : source,
                metadata, top, bottom);
        if (passage == null || limited || passage.paragraphs.size() > 1 || !collectCandidates
                || (x >= anchor.left && x <= anchor.right
                && y >= anchor.top && y <= anchor.bottom)) return passage;
        return new Passage(passage.paragraphs, passage.index,
                OcrCandidates.around(page, hit.block, x, y, tolerance, metadata));
    }

    private static boolean sourceMatches(String source, String recognized) {
        if (source == null || source.length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH
                || source.indexOf('\n') >= 0 || source.indexOf('\r') >= 0 || isUiText(source)) return false;
        String words = NON_WORD.matcher(recognized).replaceAll(" ").trim();
        return !words.isEmpty() && words.equalsIgnoreCase(NON_WORD.matcher(source).replaceAll(" ").trim());
    }

    private static Passage paragraphAt(List<Text.TextBlock> nearby, Hit hit, String source,
                                        Set<Rect> commentMetadata, int top, int bottom) {
        List<OcrSegmenter.Box> boxes = new ArrayList<>();
        int clickedLine = -1;
        for (int blockIndex = 0; blockIndex < nearby.size(); blockIndex++) {
            Text.TextBlock block = nearby.get(blockIndex);
            List<Text.Line> lines = block.getLines();
            for (int i = 0; i < lines.size(); i++) {
                Text.Line line = lines.get(i);
                Rect bounds = line.getBoundingBox();
                if (bounds == null || bounds.centerY() <= top || bounds.centerY() >= bottom) continue;
                String text = line.getText();
                if (block == hit.block && i == hit.lineIndex) clickedLine = boxes.size();
                boxes.add(box(text, bounds, blockIndex,
                        excluded(text, bounds, commentMetadata)));
            }
        }

        OcrSegmenter.Result segmented = OcrSegmenter.segment(boxes, clickedLine);
        if (segmented.index < 0) return null;
        String original = originalParagraph(source, boxes.get(clickedLine).text);
        List<String> paragraphs = new ArrayList<>();
        int selected = -1;
        for (int i = 0; i < segmented.paragraphs.size(); i++) {
            String recognized = format(segmented.paragraphs.get(i));
            boolean tapped = i == segmented.index;
            String text = recognized;
            if (tapped) {
                if (sourceMatches(source, recognized)) text = source.trim();
                else if (original != null && original.length() >= recognized.length()
                        && original.length() <= OcrSegmenter.MAX_PARAGRAPH_LENGTH && !isUiText(original)) text = original;
            }
            if (text.isEmpty() || isUiText(text) || text.length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH) continue;
            if (tapped) selected = paragraphs.size();
            paragraphs.add(text);
        }
        return selected < 0 ? null : new Passage(paragraphs, selected);
    }

    private static OcrSegmenter.Box box(String text, Rect bounds, int block, boolean excluded) {
        return new OcrSegmenter.Box(text, bounds.left, bounds.top, bounds.right, bounds.bottom, block, excluded);
    }

    private static String format(List<OcrSegmenter.Box> lines) {
        OcrParagraphs result = new OcrParagraphs();
        for (OcrSegmenter.Box line : lines) result.append(line.text);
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

    static boolean isUiText(String text) {
        String line = text.trim();
        return PassagePicker.isChrome(line) || POST_METRICS.matcher(line).matches()
                || COMMENT_HEADER.matcher(line).matches();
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
                Rect nextBounds = other.getBoundingBox();
                if (nextBounds != null && OcrSegmenter.sameVisualLine(
                        box("", bounds, 0, false), box("", nextBounds, 1, false))) return true;
            }
        }
        return Math.abs(first.left - next.left) <= 2 * tolerance
                && gap >= -tolerance && gap <= 2 * Math.max(h1, h2)
                && Math.min(h1, h2) * 3 >= 2 * Math.max(h1, h2);
    }

    private static final class Hit {
        final Text.TextBlock block;
        final int lineIndex;

        Hit(Text.TextBlock block, int lineIndex) {
            this.block = block;
            this.lineIndex = lineIndex;
        }
    }

    private static boolean excluded(String text, Rect bounds, Set<Rect> metadata) {
        return metadata.contains(bounds) || isUiText(text) || OcrItem.isSocialMarker(text.trim());
    }

    private static void collectLines(Text page, Set<Rect> commentMetadata, List<Hit> hits,
                                     List<OcrSegmenter.Box> boxes) {
        int blockIndex = 0;
        for (Text.TextBlock block : page.getTextBlocks()) {
            List<Text.Line> lines = block.getLines();
            for (int i = 0; i < lines.size(); i++) {
                Text.Line line = lines.get(i);
                Rect bounds = line.getBoundingBox();
                if (bounds == null) continue;
                String text = line.getText();
                boxes.add(box(text, bounds, blockIndex, excluded(text, bounds, commentMetadata)));
                hits.add(new Hit(block, i));
            }
            blockIndex++;
        }
    }
}
