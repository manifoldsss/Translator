package app.wordlens.reader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import app.wordlens.reader.OcrSegmenter.Box;

/** Finds the visible bounds of a single social item before paragraph formatting. */
final class OcrItem {
    private static final Pattern COMMENT_COUNT = Pattern.compile(
            "(?iu)comments|[0-9][0-9,.]*\\h*(?:comments?\\p{L}?|条评论)");
    private static final Pattern AUTHOR = Pattern.compile(
            "(?iu)^.{0,55}?@[\\p{L}\\p{N}_.-]+(?:…|\\.{2,})?\\h*[·•⋅]?\\h*"
                    + "(?:[0-9]{1,3}\\h*[smhdwy](?:\\h+ago)?"
                    + "|[0-9]{1,2}\\h+[\\p{L}]{1,12}|[\\p{L}]{3,9}\\h+[0-9]{1,2})\\h*[⋮…]?$");
    private static final Pattern TIMED_NAME = Pattern.compile(
            "(?iu)@?[\\p{L}\\p{N}_.-]{1,40}\\h+(?:[·•]\\h*)?\\d{1,3}[smhdwy]");
    private static final Pattern MORE_REPLIES = Pattern.compile(
            "(?iu)(?:view\\h+)?[0-9,.]+\\h+more\\h+replies[^\\p{L}]*[vV]?");
    private static final Pattern REPLIES = Pattern.compile(
            "(?iu)(?:(?:view|more)\\h+)?(?:[0-9,.]+\\h+)?repl(?:y|ies)[^\\p{L}]*[vV]?"
                    + "|(?:[0-9]{1,2}[-/][0-9]{1,2}|[0-9]{1,3}\\h*[smhdw])\\h+(?:reply|回复).*"
                    + "|(?:add\\h+)?comment\\h*(?:\\.{2,}|…)");
    private static final Pattern SINGLE_COUNTER = Pattern.compile(
            "(?iu)[\\p{S}oqbutli]?\\h*[0-9][0-9.,]{0,8}[kmb万千]?\\h*");
    private static final Pattern RATING = Pattern.compile(
            "^\\d[.,]\\d\\h*[^\\p{L}\\p{N}]{0,5}\\h*\\([0-9,.]+\\).*");
    private static final Pattern ABOUT_TABS = Pattern.compile("(?iu).*\\bepisodes\\s+about\\s+more like this\\b.*");
    private static final Pattern EXPAND = Pattern.compile("(?iu)(?:show|see|read)\\h+more|展开全文|显示更多");
    // A bare handle can be a split author row. A mention inside a sentence is not a card boundary.
    private static final Pattern HANDLE = Pattern.compile(
            "(?iu)(?:[\\p{L}\\p{M}\\p{N}_.'’-]+\\h+){0,4}@[\\p{L}\\p{N}_.-]{2,}…?");
    private static final Pattern FORUM_HEADER = Pattern.compile(
            "(?iu)(?:.\\h)?[\\w.-]{1,40} on \\p{L}{3,9} \\d{1,2},? \\d{4}\\h*[|I].*\\b(?:parent|prev|next|root)\\b.*");
    private static final Pattern METRIC_ROW = Pattern.compile(
            "(?iu)[\\p{S}\\h0-9.,kmb万千oqbutlia]{1,44}");
    private static final Pattern DATE = Pattern.compile(
            "(?iu)[·•⋅]?\\h*(?:[0-9]{1,3}[smhdwy]|[0-9]{1,2}\\h+\\p{L}{2,12}|\\p{L}{3,9}\\h+[0-9]{1,2})");
    private static final Pattern NAME_FRAGMENT = Pattern.compile("[\\p{L}\\p{M}\\p{N}_]{2,24}");

    static boolean isAuthor(String text) {
        return text.indexOf('@') >= 0 && AUTHOR.matcher(text).matches();
    }

    static boolean handle(String text) {
        return text.indexOf('@') >= 0 && HANDLE.matcher(text).matches();
    }

    static boolean metricRow(String text) {
        if (text.isEmpty() || !METRIC_ROW.matcher(text).matches()) return false;
        int groups = 0;
        boolean digit = false;
        for (int i = 0; i < text.length(); i++) {
            boolean next = Character.isDigit(text.charAt(i));
            if (next && !digit) groups++;
            digit = next;
        }
        return groups >= 2 || (groups == 1 && SINGLE_COUNTER.matcher(text).matches());
    }

    static boolean isCommentControl(String text) {
        return COMMENT_COUNT.matcher(text).matches() || REPLIES.matcher(text).matches()
                || MORE_REPLIES.matcher(text).matches();
    }

    static boolean timedName(String text) {
        return TIMED_NAME.matcher(text).matches();
    }

    static boolean isSocialMarker(String text) {
        return isAuthor(text) || isCommentControl(text) || FORUM_HEADER.matcher(text).matches()
                || ABOUT_TABS.matcher(text).matches();
    }

    static List<Box> at(List<Box> boxes, Box anchor, int imageHeight) {
        return at(boxes, anchor, 0, imageHeight, false);
    }

    static List<Box> at(List<Box> boxes, Box anchor, int top, int bottom, boolean boundedCard) {
        List<Box> ordered = new ArrayList<>(boxes);
        java.util.Collections.sort(ordered, (a, b) -> a.centerY() == b.centerY()
                ? Integer.compare(a.left, b.left) : Integer.compare(a.centerY(), b.centerY()));
        boolean comments = false;
        Box author = null, tabs = null;
        int height = anchor.height();
        for (Box box : ordered) {
            if (box.centerY() >= anchor.centerY()) break;
            if (COMMENT_COUNT.matcher(box.text).matches() || MORE_REPLIES.matcher(box.text).matches()
                    || (box.excluded && timedName(box.text))
                    || (isAuthor(box.text) && box.text.toLowerCase(java.util.Locale.ROOT).endsWith(" ago"))) {
                comments = true;
            }
            if (ABOUT_TABS.matcher(box.text).matches()) tabs = box;
            if (isAuthor(box.text) || (boundedCard && handle(box.text)
                    && (box.excluded || (author == null && box.top - top <= 1.6 * height)))
                    || (comments && box.excluded && !isCommentControl(box.text)
                    && closeColumn(box, anchor))) author = box;
        }
        if (comments) return commentAt(ordered, anchor, author);
        if (author == null && tabs == null && !boundedCard) return null;
        Box start = author != null ? author : tabs;
        int startY = start == null ? top : start.centerY();
        if (start == null && hasLeadingAuthor(ordered, anchor, top)) {
            for (Box box : ordered) {
                if (leadingName(box, anchor, top)) {
                    startY = box.centerY();
                    break;
                }
            }
        }
        int imageHeight = bottom - top;
        if (!boundedCard && anchor.centerY() - startY > imageHeight * .65) return null;
        for (Box box : ordered) {
            if (box.centerY() > startY + height / 2 && box.centerY() < anchor.centerY()
                    && (isCounter(box) || EXPAND.matcher(box.text).matches()
                        || (tabs != null && RATING.matcher(box.text).matches()))) return null;
        }

        Box end = null;
        for (Box box : ordered) {
            if (box.centerY() <= anchor.centerY() + height / 2) continue;
            if (isAuthor(box.text) || isCounter(box) || (boundedCard && handle(box.text) && box.excluded)
                    || (tabs != null && RATING.matcher(box.text).matches())) {
                end = box;
                break;
            }
            if (EXPAND.matcher(box.text).matches()) return null;
        }
        if ((end == null && !boundedCard)
                || (!boundedCard && end.centerY() - startY > imageHeight * .72)) return null;
        List<Box> body = bodyBetween(ordered, anchor, startY,
                end == null ? bottom + height : end.centerY(), boundedCard);
        int length = 0;
        Box previous = null;
        for (Box box : body) {
            if (previous != null && box.top - previous.bottom > 2.5 * Math.max(box.height(), previous.height())) {
                return null;
            }
            length += box.text.length() + 1;
            previous = box;
        }
        return body.contains(anchor) && length <= 700 && body.size() <= 18 ? body : null;
    }

    static boolean hasFeedEvidence(List<Box> boxes) {
        int headers = 0, counters = 0;
        for (Box box : boxes) {
            if (isAuthor(box.text) || handle(box.text)) headers++;
            if (isCounter(box) && (box.text.length() > 1 && !box.text.matches("\\d{1,2}"))) counters++;
        }
        return headers >= 2 || (headers == 1 && counters >= 2);
    }

    static boolean hasLeadingAuthor(List<Box> boxes, Box anchor, int top) {
        for (Box box : boxes) if (leadingName(box, anchor, top)) return true;
        return false;
    }

    private static boolean leadingName(Box box, Box anchor, int top) {
        int height = anchor.height();
        return box != anchor && box.centerY() < anchor.centerY() && closeColumn(box, anchor)
                && box.top - top <= 1.6 * height && box.width() <= 3.5 * height
                && NAME_FRAGMENT.matcher(box.text).matches();
    }

    private static List<Box> commentAt(List<Box> ordered, Box anchor, Box author) {
        int index = ordered.indexOf(anchor);
        List<Box> body = new ArrayList<>();
        body.add(anchor);
        Box previous = anchor;
        for (int i = index - 1; i >= 0; i--) {
            Box box = ordered.get(i);
            if (author != null && box.centerY() <= author.centerY() + anchor.height() / 2) break;
            // Side counters can sort between any two lines, even inside a single comment.
            if (!closeColumn(box, anchor)) continue;
            if (commentBoundary(box, previous)) break;
            body.add(0, box);
            previous = box;
        }
        previous = anchor;
        for (int i = index + 1; i < ordered.size(); i++) {
            Box box = ordered.get(i);
            if (!closeColumn(box, anchor)) continue;
            if (commentBoundary(previous, box)) break;
            body.add(box);
            previous = box;
        }
        return body;
    }

    private static boolean commentBoundary(Box a, Box b) {
        return a.excluded || b.excluded || isCounter(a) || isCounter(b)
                || b.top - a.bottom > Math.max(a.height(), b.height()) * 1.25;
    }

    private static List<Box> bodyBetween(List<Box> ordered, Box anchor, int startY, int endY, boolean boundedCard) {
        List<Box> body = new ArrayList<>();
        for (Box box : ordered) {
            if (box.centerY() <= startY + anchor.height() / 2
                    || box.centerY() >= endY - anchor.height() / 2) continue;
            if (!box.excluded && !isCounter(box) && closeColumn(box, anchor)
                    && (!boundedCard || box == anchor || box.top > startY + 2 * anchor.height()
                        || !DATE.matcher(box.text).matches())) body.add(box);
        }
        return body;
    }

    private static boolean closeColumn(Box box, Box anchor) {
        return Math.abs(box.left - anchor.left) <= .85 * Math.max(box.height(), anchor.height());
    }

    private static boolean isCounter(Box box) {
        return metricRow(box.text);
    }
}
