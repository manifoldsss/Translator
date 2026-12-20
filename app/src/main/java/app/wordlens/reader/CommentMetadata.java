package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.mlkit.vision.text.Text;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

final class CommentMetadata {
    private static final Pattern TITLE = Pattern.compile(
            "(?iu)[0-9][0-9,.\\h]*\\h+comments?[^\\p{L}\\p{N}]*|[0-9][0-9,.\\h]*\\h*条评论");
    private static final Pattern REPLY = Pattern.compile(
            "(?iu)(?:[0-9]{1,2}[-/][0-9]{1,2}|[0-9]{1,3}\\h*[smhdw])\\h+(?:reply|回复)");
    private static final Pattern NAME = Pattern.compile("(?iu)[\\p{L}\\p{N}_@][\\p{L}\\p{M}\\p{N}_.@'’\\h-]{1,47}");

    private static final Pattern TIME = Pattern.compile(
            "(?iu)\\d{1,3}\\h*(?:[smhdwy]|mins?|hours?|days?|weeks?)\\h+ago");
    private static final Pattern ACTION_HEADER = Pattern.compile(
            "(?iu).{1,60}\\d{1,3}\\h*(?:[smhdwy]|mins?|hours?|days?|weeks?)\\h+ago\\h+reply\\b.*");
    private static final Pattern DATE = Pattern.compile(
            "(?iu)[·•⋅]?\\h*(?:[0-9]{1,2}\\h+\\p{L}{3,9}|\\p{L}{3,9}\\h+[0-9]{1,2})");

    static Set<Rect> find(Text page, Bitmap image) {
        List<Text.Line> lines = new ArrayList<>();
        List<Rect> headers = new ArrayList<>();
        Set<Rect> metadata = new HashSet<>();
        List<Rect> threadMarkers = new ArrayList<>();
        boolean comments = false, social = false;
        for (Text.TextBlock block : page.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect bounds = line.getBoundingBox();
                if (bounds == null) continue;
                String text = line.getText().trim();
                boolean control = TITLE.matcher(text).matches() || REPLY.matcher(text).matches()
                        || OcrItem.isCommentControl(text);
                boolean user = OcrItem.isAuthor(text) || PassageOcr.isCommentHeader(text)
                        || ACTION_HEADER.matcher(text).matches();
                if (control || user || OcrItem.isSocialMarker(text)) {
                    metadata.add(bounds);
                    boolean thread = control && !text.equalsIgnoreCase("reply") && !text.equals("回复");
                    if (thread || user) threadMarkers.add(bounds);
                    comments |= thread;
                    social |= thread || user;
                    if (user || (thread && text.toLowerCase(java.util.Locale.ROOT).contains("reply")))
                        headers.add(bounds);
                }
                lines.add(line);
            }
        }
        // A date to the right of a handle often arrives as a separate OCR block.
        for (Text.Line line : lines) {
            if (!OcrItem.handle(line.getText().trim())) continue;
            Rect handle = line.getBoundingBox();
            for (Text.Line other : lines) {
                Rect b = other.getBoundingBox();
                if (b.left < handle.right || !sameRow(handle, b)) continue;
                String text = other.getText().trim();
                if (TIME.matcher(text).matches() || DATE.matcher(text).matches()) {
                    headers.add(handle);
                    social = true;
                    break;
                }
            }
        }
        if (!social) return metadata;
        // An unprefixed name and age are only evidence inside a comment thread.
        if (comments) {
            for (Text.Line line : lines) {
                if (OcrItem.timedName(line.getText().trim())) headers.add(line.getBoundingBox());
            }
        }
        for (Text.Line line : lines) {
            Rect a = line.getBoundingBox();
            String text = line.getText().trim();
            if (OcrItem.metricRow(text) || TIME.matcher(text).matches()) metadata.add(a);
            // A split username, timestamp and reply count may be far apart horizontally.
            for (Rect row : headers) {
                if (sameRow(a, row)) { metadata.add(a); break; }
            }
        }
        if (!comments) return metadata;
        java.util.Collections.sort(lines, (a, b) -> Integer.compare(a.getBoundingBox().top, b.getBoundingBox().top));
        java.util.Map<Rect, Integer> contrasts = new java.util.HashMap<>();
        for (int i = 0; i < lines.size() - 1; i++) {
            Text.Line header = lines.get(i);
            Rect a = header.getBoundingBox();
            if (a.height() <= 0 || metadata.contains(a) || !NAME.matcher(header.getText().trim()).matches()) continue;
            boolean nearby = false;
            for (Rect marker : threadMarkers) {
                if (Math.abs(marker.centerY() - a.centerY()) < 16 * a.height()) { nearby = true; break; }
            }
            if (!nearby) continue;
            for (int j = i + 1; j < lines.size(); j++) {
                Text.Line body = lines.get(j);
                Rect b = body.getBoundingBox();
                if (b.top - a.bottom > 1.5 * a.height()) break;
                if (b.top < a.centerY() || Math.abs(b.left - a.left) > .65 * Math.max(a.height(), b.height())) continue;
                if (b.height() < .85 * a.height()) continue;
                if (!metadata.contains(b) && contrast(image, a, contrasts) + 45 <= contrast(image, b, contrasts))
                    metadata.add(a);
                break;
            }
        }
        return metadata;
    }

    private static boolean sameRow(Rect a, Rect b) {
        return Math.abs(a.centerY() - b.centerY()) <= .45 * Math.min(a.height(), b.height());
    }

    private static int contrast(Bitmap image, Rect bounds, java.util.Map<Rect, Integer> cache) {
        Integer previous = cache.get(bounds);
        if (previous != null) return previous;
        int value = sample(image, bounds);
        cache.put(bounds, value);
        return value;
    }

    private static int sample(Bitmap image, Rect bounds) {
        Rect area = new Rect(bounds);
        if (!area.intersect(0, 0, image.getWidth(), image.getHeight())) return 0;
        // Use the median as the background and sample the strongest tenth for the text.
        int[] histogram = new int[256];
        int count = 0;
        for (int y = area.top; y < area.bottom; y += Math.max(1, area.height() / 16)) {
            for (int x = area.left; x < area.right; x += Math.max(1, area.width() / 48)) {
                int pixel = image.getPixel(x, y);
                int intensity = (77 * ((pixel >> 16) & 255) + 150 * ((pixel >> 8) & 255)
                        + 29 * (pixel & 255)) >> 8;
                histogram[intensity]++;
                count++;
            }
        }
        int mid = 0;
        for (int seen = histogram[0]; seen * 2 < count && mid < 255; seen += histogram[++mid]) { }
        int tail = 0;
        for (int distance = 255; distance > 0; distance--) {
            if (mid - distance >= 0) tail += histogram[mid - distance];
            if (mid + distance <= 255) tail += histogram[mid + distance];
            if (tail * 10 >= count) return distance;
        }
        return 0;
    }
}
