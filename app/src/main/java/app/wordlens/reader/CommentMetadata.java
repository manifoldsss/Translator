package app.wordlens.reader;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.mlkit.vision.text.Text;
import java.util.ArrayList;
import java.util.Comparator;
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

    static Set<Rect> find(Text page, Bitmap image) {
        List<Text.Line> lines = new ArrayList<>();
        Set<Rect> metadata = new HashSet<>();
        for (Text.TextBlock block : page.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (line.getBoundingBox() == null) continue;
                String text = line.getText().trim();
                if (TITLE.matcher(text).matches() || REPLY.matcher(text).matches()
                        || OcrItem.isCommentControl(text))
                    metadata.add(new Rect(line.getBoundingBox()));
                else lines.add(line);
            }
        }
        // Only apply visual author detection when a comment counter or dated Reply row is present.
        if (metadata.isEmpty()) return metadata;
        lines.sort(Comparator.comparingInt(line -> line.getBoundingBox().centerY()));
        for (int i = 0; i < lines.size() - 1; i++) {
            Text.Line header = lines.get(i);
            if (!NAME.matcher(header.getText().trim()).matches()) continue;
            Rect a = header.getBoundingBox();
            if (a.height() <= 0) continue;
            for (int j = i + 1; j < lines.size(); j++) {
                Text.Line body = lines.get(j);
                Rect b = body.getBoundingBox();
                if (b.top - a.bottom > 1.5 * a.height()) break;
                if (b.top < a.centerY() || Math.abs(b.left - a.left) > .65 * Math.max(a.height(), b.height())
                        || PassageOcr.isUiText(body.getText())) continue;
                if (b.height() >= a.height() && contrast(image, a) + 45 <= contrast(image, b)) {
                    metadata.add(new Rect(a));
                }
                break;
            }
        }
        return metadata;
    }

    private static int contrast(Bitmap image, Rect bounds) {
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
