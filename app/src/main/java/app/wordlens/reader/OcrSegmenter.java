package app.wordlens.reader;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class OcrSegmenter {
    static final int MAX_PARAGRAPH_LENGTH = 6000;
    static final int BLOCKED = -2;

    private static final Pattern SENTENCE_END = Pattern.compile("[.!?。！？][’”\")\\]]*$");
    private static final Comparator<Box> READING_ORDER = (a, b) ->
            a.top == b.top ? Integer.compare(a.left, b.left) : Integer.compare(a.top, b.top);

    static final class Box {
        final String text;
        final int left, top, right, bottom, block;
        final boolean excluded;

        Box(String text, int left, int top, int right, int bottom, int block) {
            this(text, left, top, right, bottom, block, false);
        }

        Box(String text, int left, int top, int right, int bottom, int block, boolean excluded) {
            this.text = text.trim();
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.block = block;
            this.excluded = excluded;
        }

        int height() { return Math.max(1, bottom - top); }
        int width() { return right - left; }
        int centerY() { return top + (bottom - top) / 2; }
    }

    static final class Result {
        final List<List<Box>> paragraphs;
        final int index;

        Result(List<List<Box>> paragraphs, int index) {
            this.paragraphs = paragraphs;
            this.index = index;
        }
    }

    static Result segment(List<Box> boxes, int clickedLine) {
        return segment(boxes, clickedLine, false);
    }

    static Result segment(List<Box> boxes, int clickedLine, boolean boundedItem) {
        Box anchor = clickedLine >= 0 && clickedLine < boxes.size() ? boxes.get(clickedLine) : null;
        Map<Integer, List<Box>> blocks = new LinkedHashMap<>();
        for (Box box : boxes) {
            if (box.text.isEmpty()) continue;
            List<Box> group = blocks.get(box.block);
            if (group == null) blocks.put(box.block, group = new ArrayList<>());
            group.add(box);
        }

        List<List<Box>> paragraphs = new ArrayList<>();
        for (List<Box> block : blocks.values()) splitBlock(block, paragraphs);
        java.util.Collections.sort(paragraphs, (a, b) -> READING_ORDER.compare(a.get(0), b.get(0)));
        joinInlineFragments(paragraphs);
        joinWrappedBlocks(paragraphs, boxes, boundedItem);

        List<List<Box>> bounded = new ArrayList<>();
        for (List<Box> paragraph : paragraphs) addBounded(paragraph, bounded);
        int index = indexOf(bounded, anchor);
        index = expandShortSelection(bounded, boxes, index);
        return new Result(bounded, index);
    }

    static int lineAt(List<Box> boxes, int x, int y, int tolerance) {
        int closest = -1;
        long best = Long.MAX_VALUE;
        for (int i = 0; i < boxes.size(); i++) {
            Box box = boxes.get(i);
            if (box.excluded) {
                // An explicit hit on a control must not fall through to a nearby paragraph.
                if (x >= box.left && x <= box.right && y >= box.top && y <= box.bottom) return BLOCKED;
                continue;
            }
            if (box.text.isEmpty()) continue;
            long dx = Math.max(0, Math.max(box.left - x, x - box.right));
            long dy = Math.max(0, Math.max(box.top - y, y - box.bottom));
            long distance = dx * dx + dy * dy;
            if (distance < best && distance <= (long) tolerance * tolerance) {
                best = distance;
                closest = i;
            }
        }
        if (closest >= 0 && best == 0) return closest;

        // A tap in the leading between two aligned lines is still inside the text.
        for (int i = 1; i < boxes.size(); i++) {
            Box a = boxes.get(i - 1), b = boxes.get(i);
            int height = Math.max(a.height(), b.height());
            if (a.excluded || b.excluded || a.text.isEmpty() || b.text.isEmpty()
                    || a.block != b.block || y <= a.bottom || y >= b.top || b.top - a.bottom > .8 * height
                    || x < Math.max(a.left, b.left) || x > Math.min(a.right, b.right)) continue;
            int above = y - a.bottom, below = b.top - y;
            long distance = (long) Math.min(above, below) * Math.min(above, below);
            if (distance < best) {
                best = distance;
                closest = above <= below ? i - 1 : i;
            }
        }
        return closest;
    }

    private static void splitBlock(List<Box> block, List<List<Box>> paragraphs) {
        java.util.Collections.sort(block, READING_ORDER);
        int pitch = typicalPitch(block);
        List<Box> paragraph = null;
        Box previous = null;
        for (Box box : block) {
            if (box.excluded) {
                paragraph = null;
                previous = null;
                continue;
            }
            if (previous == null || verticalBreak(previous, box, pitch)) {
                paragraph = new ArrayList<>();
                paragraphs.add(paragraph);
            }
            paragraph.add(box);
            previous = box;
        }
    }

    private static int typicalPitch(List<Box> block) {
        List<Integer> pitches = new ArrayList<>();
        for (int i = 1; i < block.size(); i++) {
            Box a = block.get(i - 1), b = block.get(i);
            if (a.excluded || b.excluded) continue;
            int height = Math.max(a.height(), b.height());
            int pitch = b.centerY() - a.centerY();
            if (pitch >= height && pitch <= 2.4 * height) pitches.add(pitch);
        }
        java.util.Collections.sort(pitches);
        return pitches.size() >= 3 ? pitches.get((pitches.size() - 1) / 2) : 0;
    }

    private static boolean verticalBreak(Box a, Box b, int pitch) {
        // Overlapping rows in different horizontal lanes cannot establish a vertical continuation.
        if (b.top < a.bottom && (a.right <= b.left || b.right <= a.left)) return !sameVisualLine(a, b);
        int height = Math.max(a.height(), b.height());
        boolean regular = pitch > 0 && b.centerY() - a.centerY() <= pitch * 1.22;
        return !regular && b.top - a.bottom > .8 * height;
    }

    static boolean sameVisualLine(Box a, Box b) {
        int overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        int gap = Math.max(a.left, b.left) - Math.min(a.right, b.right);
        int height = Math.max(a.height(), b.height());
        return overlap >= .5 * Math.min(a.height(), b.height())
                && Math.min(a.height(), b.height()) >= .6 * height
                && gap >= 0 && gap <= .45 * height;
    }

    private static void joinInlineFragments(List<List<Box>> paragraphs) {
        for (int i = paragraphs.size() - 1; i >= 0; i--) {
            List<Box> fragment = paragraphs.get(i);
            if (fragment.size() != 1) continue;
            Box box = fragment.get(0);
            if (box.width() > 9 * box.height()) continue;
            List<Box> match = null;
            int insertion = -1;
            int matches = 0;
            for (List<Box> paragraph : paragraphs) {
                if (paragraph == fragment) continue;
                for (int j = 0; j < paragraph.size(); j++) {
                    Box other = paragraph.get(j);
                    if (other.block == box.block || !sameVisualLine(box, other)) continue;
                    boolean before = box.left < other.left;
                    Box left = before ? box : other;
                    if (endsSentence(left)) continue;
                    matches++;
                    match = paragraph;
                    insertion = before ? j : j + 1;
                }
            }
            if (matches == 1) {
                match.add(insertion, box);
                paragraphs.remove(i);
            }
        }
        java.util.Collections.sort(paragraphs, (a, b) -> READING_ORDER.compare(a.get(0), b.get(0)));
    }

    private static void joinWrappedBlocks(List<List<Box>> paragraphs, List<Box> boxes, boolean boundedItem) {
        for (int i = 1; i < paragraphs.size();) {
            List<Box> before = paragraphs.get(i - 1), after = paragraphs.get(i);
            Box a = before.get(before.size() - 1), b = after.get(0);
            int height = Math.max(a.height(), b.height());
            // Once the item is isolated, two tightly spaced lines can be a wrap even
            // when ML Kit puts each in its own block and there is no third line.
            if (boundedItem && a.block != b.block && b.top >= a.bottom
                    && b.top - a.bottom <= .5 * height && Math.abs(a.left - b.left) <= .65 * height
                    && a.width() >= 7 * height && Math.min(a.height(), b.height()) >= .60 * height
                    && !endsSentence(a)) {
                before.addAll(paragraphs.remove(i));
                continue;
            }
            if (!alignedContinuation(before, after, boxes)) {
                i++;
                continue;
            }
            int pitch = b.centerY() - a.centerY();
            boolean previousWrap = before.size() >= 2
                    && sameRhythm(before.get(before.size() - 2), a, pitch, height);
            boolean nextWrap = after.size() >= 2 && sameRhythm(b, after.get(1), pitch, height);
            if (a.width() < (boundedItem ? 5 : 8) * height
                    || (!boundedItem && b.right - a.right > height) || (!previousWrap && !nextWrap)) {
                i++;
                continue;
            }
            before.addAll(paragraphs.remove(i));
        }
    }

    private static boolean sameRhythm(Box a, Box b, int pitch, int height) {
        return a.block == b.block && Math.abs(a.left - b.left) <= .35 * height
                && Math.abs(b.centerY() - a.centerY() - pitch) <= .25 * height;
    }

    private static void addBounded(List<Box> paragraph, List<List<Box>> bounded) {
        List<Box> chunk = new ArrayList<>();
        int length = 0;
        for (Box line : paragraph) {
            int next = length + line.text.length() + 1;
            if (!chunk.isEmpty() && next - 1 > MAX_PARAGRAPH_LENGTH) {
                bounded.add(chunk);
                chunk = new ArrayList<>();
                length = 0;
            }
            chunk.add(line);
            length += line.text.length() + 1;
        }
        if (!chunk.isEmpty()) bounded.add(chunk);
    }

    private static int indexOf(List<List<Box>> paragraphs, Box anchor) {
        if (anchor == null) return -1;
        for (int i = 0; i < paragraphs.size(); i++) {
            if (paragraphs.get(i).contains(anchor)) return i;
        }
        return -1;
    }

    private static int expandShortSelection(List<List<Box>> paragraphs, List<Box> boxes, int index) {
        if (index < 0) return index;
        List<Box> selected = paragraphs.get(index);
        if (selected.size() != 1) return index;
        Box line = selected.get(0);
        if (line.text.length() > 24 || line.width() > 5 * line.height()) return index;

        if (index > 0 && isContinuation(paragraphs.get(index - 1), selected, boxes)) {
            paragraphs.get(index - 1).addAll(paragraphs.remove(index));
            return index - 1;
        }
        if (index + 1 < paragraphs.size() && isContinuation(selected, paragraphs.get(index + 1), boxes)) {
            selected.addAll(paragraphs.remove(index + 1));
        }
        return index;
    }

    private static boolean isContinuation(List<Box> before, List<Box> after, List<Box> boxes) {
        if (!alignedContinuation(before, after, boxes)) return false;
        int length = 0;
        for (Box box : before) length += box.text.length() + 1;
        for (Box box : after) length += box.text.length() + 1;
        return length - 1 <= MAX_PARAGRAPH_LENGTH;
    }

    private static boolean alignedContinuation(List<Box> before, List<Box> after, List<Box> boxes) {
        Box a = before.get(before.size() - 1), b = after.get(0);
        int height = Math.max(a.height(), b.height());
        int gap = b.top - a.bottom;
        if (a.block == b.block || before.size() + after.size() < 3 || gap < 0 || gap > .75 * height
                || Math.abs(a.left - b.left) > .35 * height
                || Math.min(a.height(), b.height()) < .8 * height
                || endsSentence(a)) return false;
        // A final proper noun can wrap into its own OCR block. Require an established
        // line rhythm and a full preceding line; never pull in an arbitrary heading.
        boolean tail = before.size() >= 2 && after.size() == 1 && b.width() <= 5 * height
                && a.width() >= 10 * height && b.text.indexOf(' ') < 0
                && Character.isUpperCase(b.text.codePointAt(0))
                && sameRhythm(before.get(before.size() - 2), a, b.centerY() - a.centerY(), height);
        if (!tail && (gap > .65 * height || !Character.isLowerCase(b.text.codePointAt(0)))) return false;
        for (Box box : boxes) {
            if (box.excluded && box.centerY() > a.centerY() && box.centerY() < b.centerY()) return false;
        }
        return true;
    }

    private static boolean endsSentence(Box box) {
        return SENTENCE_END.matcher(box.text).find();
    }
}
