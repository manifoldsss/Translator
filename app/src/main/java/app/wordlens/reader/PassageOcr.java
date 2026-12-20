package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.android.gms.tasks.Tasks;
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
    private static final int LATIN_OCR_WIDTH = 800;
    private static final long SNAPSHOT_TTL_MS = 8000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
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
    private static final Pattern NOISY_HEADER = Pattern.compile(
            "(?iu).{0,55}\\h@[\\p{L}\\p{N}_.-]+(?:\\h+\\w{1,16})?[.:…·•⋅\\h]{2,}"
                    + "\\d{1,3}\\h*[smhdwy](?:\\h+(?:[0-9:⋮…]{1,4}|[\\p{L}\\p{S}]{1,2}))?");
    private static final Pattern NON_WORD = Pattern.compile("(?:[^\\p{L}\\p{M}\\p{N}]|[\\uFE0E\\uFE0F])+");
    interface Result {
        void accept(Passage passage, String error);
    }

    static final class Passage {
        final List<String> paragraphs;
        final int index;
        final OcrCandidates candidates;
        final OcrCorrection correction;

        Passage(List<String> paragraphs, int index) {
            this(paragraphs, index, null, null);
        }

        Passage(List<String> paragraphs, int index, OcrCandidates candidates, OcrCorrection correction) {
            this.paragraphs = paragraphs;
            this.index = index;
            this.candidates = candidates;
            this.correction = correction;
        }
    }

    // Bitmap work and model inference share one worker. Release is ordered after every in-flight read.
    private static final java.util.concurrent.ScheduledThreadPoolExecutor WORKER =
            new java.util.concurrent.ScheduledThreadPoolExecutor(1,
                    r -> new Thread(r, "wordlens-ocr"));
    private static TextRecognizer latin;
    private static java.util.concurrent.ScheduledFuture<?> release, expire;
    private static Snapshot lastSnapshot;
    private static final Passage BLOCKED = new Passage(java.util.Collections.emptyList(), -1);

    static {
        WORKER.setRemoveOnCancelPolicy(true);
    }

    static void read(Context context, Bitmap pixels, int x, int y, String source, int tolerance,
                     boolean collectCandidates, Result result) {
        OcrScripts script = OcrScripts.selected(context);
        WORKER.execute(() -> {
            Passage passage = null;
            String error = null;
            try {
                error = script.prerequisiteError(context);
                if (error == null && script == OcrScripts.LATIN) {
                    passage = latinPage(pixels, x, y, source, tolerance, collectCandidates);
                } else if (error == null) {
                    TextRecognizer reader = script.recognizer();
                    try {
                        boolean available;
                        try {
                            available = Tasks.await(ModuleInstall.getClient(context)
                                    .areModulesAvailable(reader)).areModulesAvailable();
                        } catch (java.util.concurrent.ExecutionException e) {
                            error = context.getString(R.string.ocr_module_check_failed, context.getString(script.label));
                            available = false;
                        }
                        if (available) {
                            passage = recognize(reader, pixels, x, y, source, tolerance, collectCandidates, false);
                        } else if (error == null) {
                            error = context.getString(R.string.ocr_missing, context.getString(script.label));
                        }
                    } finally {
                        reader.close();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                error = context.getString(R.string.ocr_failed);
            } catch (RuntimeException | java.util.concurrent.ExecutionException e) {
                error = context.getString(R.string.ocr_failed);
            } finally {
                pixels.recycle();
            }
            Passage selected = passage == BLOCKED ? null : passage;
            String failure = error;
            MAIN.post(() -> result.accept(selected, failure));
        });
    }

    private static Passage latinPage(Bitmap pixels, int x, int y, String source, int tolerance,
                                     boolean collect) throws InterruptedException, java.util.concurrent.ExecutionException {
        int width = pixels.getWidth();
        int limit = width > LATIN_OCR_WIDTH && densePrint(pixels, y) ? 1152 : LATIN_OCR_WIDTH;
        float scale = Math.min(1f, (float) limit / width);
        Bitmap small = scale == 1f ? pixels : Bitmap.createScaledBitmap(pixels, limit,
                Math.max(1, Math.round(pixels.getHeight() * scale)), true);
        try {
            if (release != null) release.cancel(false);
            if (latin == null) latin = OcrScripts.LATIN.recognizer();
            Passage result = recognize(latin, small, Math.round(x * scale), Math.round(y * scale), source,
                    Math.max(1, Math.round(tolerance * scale)), collect, true);
            if (result == null && small != pixels)
                return recognize(latin, pixels, x, y, source, tolerance, collect, false);
            return result;
        } finally {
            if (small != pixels) small.recycle();
            release = WORKER.schedule(() -> {
                if (latin != null) latin.close();
                latin = null;
            }, 30, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    // At 800px wide, lines on a pitch under 18px can lose entire words or rows.
    // Sample a strip near the tap for repeated bands of text separated by whitespace.
    private static boolean densePrint(Bitmap image, int y) {
        int width = image.getWidth(), pitch = width / 44;
        int start = Math.max(0, y - pitch * 5), end = Math.min(image.getHeight(), y + pitch * 5);
        int[] row = new int[width];
        int previous = -width, consecutive = 0;
        boolean ink = false;
        for (int line = start; line < end; line += 2) {
            image.getPixels(row, 0, width, 0, line, width, 1);
            int edges = 0;
            for (int x = width / 10; x < width * 9 / 10; x += 3) {
                if (Math.abs((row[x] & 0xff) - (row[x - 3] & 0xff)) > 45) edges++;
            }
            boolean printed = edges >= width / 30;
            if (printed && !ink && line - previous >= pitch / 2) {
                consecutive = line - previous <= pitch ? consecutive + 1 : 1;
                if (consecutive >= 5) return true;
                previous = line;
            }
            ink = printed;
        }
        return false;
    }

    private static Passage recognize(TextRecognizer reader, Bitmap pixels, int x, int y, String source,
                                     int tolerance, boolean collect, boolean reuse)
            throws InterruptedException, java.util.concurrent.ExecutionException {

        List<Integer> dividers = horizontalDividers(pixels);
        int top = 0, bottom = pixels.getHeight();
        // Only crop where the selector already enforces a physical boundary. Keep both
        // separators in the image and never crop through the tap's tolerance region.
        if (reuse && dividers.size() >= 2) {
            for (int line : dividers) {
                if (line < y - tolerance) top = Math.max(0, line - 6);
                else if (line > y + tolerance) { bottom = Math.min(bottom, line + 6); break; }
            }
            if (bottom - top < tolerance * 4 || bottom - top > pixels.getHeight() * .8) {
                top = 0;
                bottom = pixels.getHeight();
            }
        }
        Bitmap region = top == 0 && bottom == pixels.getHeight() ? pixels
                : Bitmap.createBitmap(pixels, 0, top, pixels.getWidth(), bottom - top);
        try {
            List<Integer> relative = new ArrayList<>(dividers.size());
            for (int line : dividers) relative.add(line - top);
            byte[] digest = reuse ? fingerprint(region) : null;
            Snapshot saved = lastSnapshot;
            if (digest != null && saved != null && saved.matches(pixels, digest, top, bottom, relative))
                return saved.pick(x, y, tolerance, source, collect);
            Text page = Tasks.await(reader.process(InputImage.fromBitmap(region, 0)));
            Set<Rect> metadata = CommentMetadata.find(page, region);
            Snapshot entry = new Snapshot(pixels, digest, page, metadata, relative, top, bottom);
            if (digest != null) {
                lastSnapshot = entry;
                if (expire != null) expire.cancel(false);
                expire = WORKER.schedule(() -> lastSnapshot = null,
                        SNAPSHOT_TTL_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            return entry.pick(x, y, tolerance, source, collect);
        } finally {
            if (region != pixels) region.recycle();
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
        final int width, height, top, bottom;
        final long created = SystemClock.elapsedRealtime();
        final byte[] digest;
        final Text page;
        final Set<Rect> metadata;
        final List<Integer> dividers;

        Snapshot(Bitmap image, byte[] digest, Text page, Set<Rect> metadata, List<Integer> dividers,
                 int top, int bottom) {
            width = image.getWidth();
            height = image.getHeight();
            this.top = top;
            this.bottom = bottom;
            this.digest = digest;
            this.page = page;
            this.metadata = metadata;
            this.dividers = dividers;
        }

        Passage pick(int x, int y, int tolerance, String source, boolean collect) {
            return select(page, x, y - top, tolerance, source, metadata, bottom - top, dividers, collect);
        }

        boolean matches(Bitmap image, byte[] candidate, int start, int end, List<Integer> lines) {
            return width == image.getWidth() && height == image.getHeight()
                    && top == start && bottom == end && dividers.equals(lines)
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
        if (tapped == OcrSegmenter.BLOCKED) return BLOCKED;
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
            List<List<OcrSegmenter.Box>> groups = new ArrayList<>();
            for (List<OcrSegmenter.Box> paragraph : item.paragraphs) {
                String text = format(paragraph);
                if (!isUiText(text)) {
                    parts.add(text);
                    groups.add(paragraph);
                }
                else if (paragraph.contains(anchor)) return BLOCKED;
            }
            if (item.index >= 0 && !parts.isEmpty()) {
                String text = android.text.TextUtils.join("\n\n", parts);
                if (parts.size() == 1 && sourceMatches(source, text)) text = source.trim();
                return new Passage(java.util.Collections.singletonList(text), 0, null,
                        OcrCorrection.create(visible, groups, text));
            }
        }

        Passage passage = paragraphAt(passageBlocks(page, hit.block, tolerance), hit, limited ? null : source,
                metadata, top, bottom, visible);
        if (passage == null || limited || passage.paragraphs.size() > 1 || !collectCandidates
                || (x >= anchor.left && x <= anchor.right
                && y >= anchor.top && y <= anchor.bottom)) return passage;
        return new Passage(passage.paragraphs, passage.index,
                OcrCandidates.around(page, hit.block, x, y, tolerance, metadata), passage.correction);
    }

    private static boolean sourceMatches(String source, String recognized) {
        if (source == null || source.length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH
                || source.indexOf('\n') >= 0 || source.indexOf('\r') >= 0 || isUiText(source)) return false;
        String words = NON_WORD.matcher(recognized).replaceAll(" ").trim();
        return !words.isEmpty() && words.equalsIgnoreCase(NON_WORD.matcher(source).replaceAll(" ").trim());
    }

    private static Passage paragraphAt(List<Text.TextBlock> nearby, Hit hit, String source,
                                        Set<Rect> commentMetadata, int top, int bottom,
                                        List<OcrSegmenter.Box> visible) {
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
        return selected < 0 ? null : new Passage(paragraphs, selected, null,
                OcrCorrection.create(visible, java.util.Collections.singletonList(
                        segmented.paragraphs.get(segmented.index)), paragraphs.get(selected)));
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
                || isCommentHeader(line);
    }

    static boolean isCommentHeader(String line) {
        return line.indexOf('@') >= 0 && (COMMENT_HEADER.matcher(line).matches()
                || NOISY_HEADER.matcher(line).matches());
    }

    private static List<Text.TextBlock> passageBlocks(Text page, Text.TextBlock hit, int tolerance) {
        List<Text.TextBlock> blocks = new ArrayList<>(page.getTextBlocks());
        for (int i = blocks.size() - 1; i >= 0; i--)
            if (blocks.get(i).getBoundingBox() == null) blocks.remove(i);
        java.util.Collections.sort(blocks, (a, b) -> Integer.compare(a.getBoundingBox().top, b.getBoundingBox().top));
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
