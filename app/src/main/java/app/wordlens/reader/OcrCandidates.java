package app.wordlens.reader;

import android.graphics.Rect;
import com.google.mlkit.vision.text.Text;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class OcrCandidates {
    static final String ENABLED = "picker_llm_filter";
    private final List<Text.Line> lines;
    private final int anchor;
    private final int paragraphStart;

    private OcrCandidates(List<Text.Line> lines, int anchor, int paragraphStart) {
        this.lines = lines;
        this.anchor = anchor;
        this.paragraphStart = paragraphStart;
    }

    static OcrCandidates around(Text page, Text.TextBlock hit, int x, int y, int tolerance,
                                Set<Rect> commentMetadata) {
        List<Text.Line> lines = new ArrayList<>();
        Text.Line closest = null;
        Text.Line aboveLine = null, belowLine = null;
        Text.TextBlock above = null, below = null;
        int aboveGap = Integer.MAX_VALUE, belowGap = Integer.MAX_VALUE;
        long best = Long.MAX_VALUE;
        for (Text.TextBlock block : page.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect bounds = line.getBoundingBox();
                if (bounds == null || commentMetadata.contains(bounds)
                        || line.getText().trim().isEmpty() || PassageOcr.isUiText(line.getText())) continue;
                lines.add(line);
                if (x >= bounds.left - tolerance && x <= bounds.right + tolerance) {
                    if (bounds.top <= y && y <= bounds.bottom) return null;
                    int gap = y - bounds.bottom;
                    if (gap >= 0 && gap < aboveGap) {
                        aboveGap = gap;
                        above = block;
                        aboveLine = line;
                    }
                    gap = bounds.top - y;
                    if (gap >= 0 && gap < belowGap) {
                        belowGap = gap;
                        below = block;
                        belowLine = line;
                    }
                }
                if (block != hit) continue;
                long dx = Math.max(0, Math.max(bounds.left - x, x - bounds.right));
                long dy = Math.max(0, Math.max(bounds.top - y, y - bounds.bottom));
                long distance = dx * dx + dy * dy;
                if (distance < best) {
                    best = distance;
                    closest = line;
                }
            }
        }
        if (closest == null || above == null || below == null || above == below
                || aboveGap > 2 * tolerance || belowGap > 2 * tolerance) return null;
        java.util.Collections.sort(lines, (a, b) -> {
            int order = Integer.compare(a.getBoundingBox().centerY(), b.getBoundingBox().centerY());
            return order != 0 ? order : Integer.compare(a.getBoundingBox().left, b.getBoundingBox().left);
        });
        int index = lines.indexOf(closest);
        int height = Math.max(1, closest.getBoundingBox().height());
        int start = index, end = index + 1;
        while (start > Math.max(0, index - 5)
                && y - lines.get(start - 1).getBoundingBox().bottom <= height * 10) start--;
        while (end < Math.min(lines.size(), index + 7)
                && lines.get(end).getBoundingBox().top - y <= height * 10) end++;
        int chars = 0;
        for (Text.Line line : lines.subList(start, end)) chars += line.getText().length();
        if (chars > 3200) return null;
        int boundary = lines.indexOf(belowLine);
        int adjacentHeight = Math.max(aboveLine.getBoundingBox().height(), belowLine.getBoundingBox().height());
        int paragraphStart = boundary > start && boundary < end && aboveGap + belowGap > adjacentHeight * 1.1
                ? boundary - start + 1 : 0;
        return new OcrCandidates(lines.subList(start, end), index - start, paragraphStart);
    }

    List<String> cacheKey(Account account, TranslationLanguages languages) {
        List<String> key = new ArrayList<>(lines.size() + 6);
        key.add(account.base);
        key.add(account.model);
        key.add(languages.source);
        key.add(languages.target);
        key.add(Integer.toString(anchor));
        key.add(Integer.toString(paragraphStart));
        for (Text.Line line : lines) key.add(LookupContent.normalizeCacheText(line.getText()));
        return key;
    }

    JSONObject input() throws JSONException {
        JSONArray rows = new JSONArray();
        Rect origin = lines.get(anchor).getBoundingBox();
        for (int i = 0; i < lines.size(); i++) {
            Text.Line line = lines.get(i);
            Rect b = line.getBoundingBox();
            rows.put(new JSONObject().put("id", i + 1).put("text", line.getText())
                    .put("box", new JSONArray().put(b.left - origin.left).put(b.top - origin.top)
                            .put(b.right - origin.left).put(b.bottom - origin.top)));
        }
        JSONObject input = new JSONObject().put("anchor_id", anchor + 1).put("lines", rows);
        if (paragraphStart > 0) input.put("paragraph_start_id", paragraphStart);
        return input;
    }

    Pick parse(String answer, boolean includeTranslation) throws JSONException {
        if (answer.startsWith("```") && answer.endsWith("```")) {
            int newline = answer.indexOf('\n');
            if (newline >= 0) answer = answer.substring(newline + 1, answer.length() - 3).trim();
        }
        JSONObject result = new JSONObject(answer);
        JSONArray groups = result.getJSONArray("paragraphs");
        StringBuilder text = new StringBuilder();
        StringBuilder translation = new StringBuilder();
        int[] selectedGroups = new int[lines.size()];
        boolean containsAnchor = false;
        int last = 0;
        for (int p = 0; p < groups.length(); p++) {
            JSONObject group = groups.getJSONObject(p);
            JSONArray ids = group.getJSONArray("line_ids");
            Object translated = group.opt("translation");
            if (ids.length() == 0 || (includeTranslation
                    && (!(translated instanceof String) || ((String) translated).trim().isEmpty())))
                throw new JSONException("Empty paragraph");
            OcrParagraphs selected = new OcrParagraphs();
            for (int i = 0; i < ids.length(); i++) {
                Object value = ids.get(i);
                if (!(value instanceof Integer)) throw new JSONException("Expected an integer line ID");
                int id = (Integer) value;
                if (id <= last || id > lines.size()) throw new JSONException("Invalid line ID");
                if (i > 0 && last < paragraphStart && id >= paragraphStart)
                    throw new JSONException("A paragraph crosses a visible break");
                last = id;
                containsAnchor |= id == anchor + 1;
                selectedGroups[id - 1] = p + 1;
                selected.append(lines.get(id - 1).getText().trim());
            }
            if (p > 0) text.append("\n\n");
            text.append(selected);
            if (includeTranslation) {
                if (p > 0) translation.append("\n\n");
                translation.append(((String) translated).trim());
            }
        }
        if (!containsAnchor || translation.length() > 12000) throw new JSONException("Invalid selection result");
        return new Pick(text.toString(), includeTranslation ? translation.toString() : null, selectedGroups);
    }

    // Reuse the line IDs from the existing response. Only the current page supplies geometry.
    OcrCorrection correctionFor(Pick pick) {
        List<OcrSegmenter.Box> boxes = new ArrayList<>();
        List<List<OcrSegmenter.Box>> groups = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Text.Line line = lines.get(i);
            Rect b = line.getBoundingBox();
            String text = line.getText().trim();
            OcrSegmenter.Box box = new OcrSegmenter.Box(text, b.left, b.top, b.right, b.bottom, i,
                    OcrItem.isSocialMarker(text));
            boxes.add(box);
            int group = pick.selectedGroups[i];
            if (group == 0) continue;
            if (group > groups.size()) groups.add(new ArrayList<>());
            groups.get(group - 1).add(box);
        }
        return OcrCorrection.create(boxes, groups, pick.text);
    }

    static final class Pick {
        final String text, translation;
        final int[] selectedGroups;
        Pick(String text, String translation, int[] selectedGroups) {
            this.text = text;
            this.translation = translation;
            this.selectedGroups = selectedGroups;
        }
    }
}
