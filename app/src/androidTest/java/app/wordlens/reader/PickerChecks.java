package app.wordlens.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import app.wordlens.reader.OcrSegmenter.Box;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** On-device tests. Exercises the real bundled Latin recognizer without any translation requests. */
public final class PickerChecks extends Instrumentation {
    private final StringBuilder log = new StringBuilder();
    private final List<Long> fresh = new ArrayList<>(), repeats = new ArrayList<>();
    private final List<Long> mainTimes = new ArrayList<>();
    private Context sandbox;
    private boolean pages;
    private int total, failed;
    private Bitmap page;
    private OcrCorrection lastCorrection;
    private String path = "";

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        pages = arguments != null && "true".equals(arguments.getString("pages"));
        start();
    }

    @Override public void onStart() {
        Bundle output = new Bundle();
        int code = Activity.RESULT_CANCELED;
        sandbox = new ContextWrapper(getTargetContext()) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return super.getSharedPreferences("picker-instrumentation", MODE_PRIVATE);
            }
        };
        try {
            List<String> errors = SegmentationCases.failures();
            log.append("Geometry ").append(SegmentationCases.count() - errors.size())
                    .append('/').append(SegmentationCases.count()).append(' ').append(errors).append('\n');
            synthetic();
            log.append("Generated ").append(total - failed).append('/').append(total).append('\n');
            int previous = total, failures = failed;
            denseComments();
            log.append("Comments ").append(total - previous - failed + failures).append('/').append(total - previous).append('\n');
            verifyPageChange();
            log.append("Cache 2/2\n");
            if (pages) {
                int before = failed, n = total;
                try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                        getContext().getAssets().open("cases.tsv"), "UTF-8"))) {
                    String line;
                    while ((line = lines.readLine()) != null) {
                        if (line.trim().isEmpty() || line.startsWith("#")) continue;
                        String[] parts = line.split("\\|");
                        if (!path.equals(parts[0])) {
                            path = parts[0];
                            try (InputStream in = getContext().getAssets().open(path)) {
                                if (page != null) page.recycle();
                                page = BitmapFactory.decodeStream(in);
                            }
                        }
                        for (String point : parts[4].split(" ")) {
                            String[] pair = point.split(",");
                            check(path, read(page, 3 * Integer.parseInt(pair[0]), 3 * Integer.parseInt(pair[1])),
                                    parts[1], parts[2], parts[3], point);
                        }
                    }
                }
                log.append("Screens ").append(total - n - failed + before).append('/').append(total - n).append('\n');
            }
            benchmark(true, 15);
            benchmark(false, 8);
            WebPassageChecks.run(this);
            log.append("WebView 6/6\n");
            checkCardActions();
            log.append("Selection correction OK\n");
            if (failed == 0 && errors.isEmpty()) code = Activity.RESULT_OK;
        } catch (Throwable t) {
            log.append(android.util.Log.getStackTraceString(t));
        } finally {
            if (page != null) page.recycle();
            output.putString("stream", log.toString());
            finish(code, output);
        }
    }

    private String read(Bitmap original, int x, int y) throws Exception {
        Bitmap copy = original.copy(Bitmap.Config.ARGB_8888, false);
        CountDownLatch done = new CountDownLatch(1);
        String[] result = {"", null};
        runOnMainSync(() -> {
            long start = SystemClock.elapsedRealtimeNanos();
            PassageOcr.read(sandbox, copy, x, y, null, 42, false, (passage, error) -> {
                lastCorrection = passage == null ? null : passage.correction;
                if (passage != null) result[0] = passage.paragraphs.get(passage.index);
                result[1] = error;
                done.countDown();
            });
            if (measuring) mainTimes.add(SystemClock.elapsedRealtimeNanos() - start);
        });
        if (!done.await(20, TimeUnit.SECONDS)) throw new AssertionError("timeout");
        if (result[1] != null) throw new AssertionError(result[1]);
        return result[0];
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private void check(String name, String result, String start, String end, String contains, String point) {
        total++;
        String text = norm(result);
        boolean ok = "-".equals(start) ? result.isEmpty() : text.startsWith(norm(start))
                && text.endsWith(norm(end)) && text.contains(norm(contains))
                && (!contains.contains("\n") || result.contains("\n\n"));
        if (!ok) {
            failed++;
            log.append(name).append('@').append(point).append(" failed, length=").append(result.length());
            log.append('\n');
        }
    }

    private Bitmap scene(int variant, boolean separators) {
        Bitmap image = Bitmap.createBitmap(1080, 2260, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        canvas.drawColor(0xffffffff);
        paint.setTextSize(37);
        paint.setColor(0xff707070);
        canvas.drawText("Reader   @reader42  ·  14 Nov", 140, 240, paint);
        paint.setTextSize(43);
        paint.setColor(0xff111111);
        canvas.drawText("The morning train was late again.", 140, 310, paint);
        canvas.drawText("We walked to the next station", 140, 431, paint);
        canvas.drawText("before the rain started.", 140, 491, paint);
        paint.setTextSize(36);
        paint.setColor(0xff777777);
        canvas.drawText("31          147          3.8K          " + (25 + variant) + "K", 170, 584, paint);
        if (separators) canvas.drawRect(0, 621, 1080, 624, paint);
        canvas.drawText("Jo    @journal    ·    12 Nov", 140, 720, paint);
        paint.setColor(0xff111111);
        paint.setTextSize(43);
        canvas.drawText("The coast is clear.", 140, 785, paint);
        canvas.drawText("Send the map to @Alex today.", 140, 909, paint);
        paint.setColor(0xff777777);
        paint.setTextSize(36);
        canvas.drawText("14          102          5.4K          67K", 170, 1001, paint);
        if (separators) canvas.drawRect(0, 1040, 1080, 1043, paint);
        canvas.drawText("Comments", 48, 1190, paint);
        canvas.drawText("@riverside  ·  3w ago", 148, 1310, paint);
        paint.setColor(0xff111111);
        paint.setTextSize(43);
        canvas.drawText("Only the first part is visible", 148, 1371, paint);
        canvas.drawText("when I open the document.", 148, 1431, paint);
        paint.setColor(0xff777777);
        paint.setTextSize(34);
        canvas.drawText("13K", 174, 1524, paint);
        canvas.drawText("View 12 replies", 150, 1628, paint);
        canvas.drawText("Paperboat", 150, 1760, paint);
        paint.setTextSize(44);
        paint.setColor(0xff111111);
        canvas.drawText("Agreed", 150, 1824, paint);
        canvas.drawText("Page " + variant, 125, 2100, paint);
        return image;
    }

    private void synthetic() throws Exception {
        Bitmap sample = scene(0, true);
        for (int y : new int[]{293, 414, 480})
            check("post", read(sample, 400, y), "the morning", "started", "again.\n\nWe walked", "" + y);
        for (int y : new int[]{770, 890})
            check("mention", read(sample, 399, y), "the coast", "today", "clear.\n\nSend", "" + y);
        for (int y : new int[]{1350, 1415})
            check("reply", read(sample, 270, y), "only the", "document", "visible when", "" + y);
        check("short", read(sample, 220, 1803), "agreed", "agreed", "", "1803");
        for (int y : new int[]{568, 985, 1515, 1616, 1745})
            check("metadata", read(sample, 204, y), "-", "", "", "" + y);
        sample.recycle();
    }

    private void denseComments() throws Exception {
        Bitmap sample = Bitmap.createBitmap(1080, 1190, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(sample);
            canvas.drawColor(0xff222327);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(36);
            paint.setColor(0xffb6b6bb);
            canvas.drawText("View 76 more replies", 285, 114, paint);
            canvas.drawText("cloud.reader 7w", 195, 205, paint);
            canvas.drawText("113K", 957, 308, paint);
            canvas.drawText("Reply", 195, 422, paint);
            canvas.drawText("View 40 more replies", 285, 505, paint);
            canvas.drawText("bluebird 2d", 195, 593, paint);
            canvas.drawText("52K", 960, 700, paint);
            canvas.drawText("Reply", 195, 760, paint);
            canvas.drawText("View 5 more replies", 285, 841, paint);
            paint.setColor(0xfffafafa);
            paint.setTextSize(42);
            canvas.drawText("I always take the longer way", 195, 267, paint);
            canvas.drawText("home so I can see the little", 195, 317, paint);
            canvas.drawText("kitten.", 195, 367, paint);
            canvas.drawText("What a lovely way to end", 195, 657, paint);
            canvas.drawText("the day!", 208, 707, paint);
            for (int y : new int[]{252, 302, 352}) {
                String result = read(sample, 243, y);
                // The bundled recognizer can read an isolated capital I as lowercase l.
                // Require all three lines in order, without a paragraph break or metadata.
                total++;
                if (!result.matches("[Il] always take the longer way home so [Il] can see the little kitten\\.")) {
                    failed++;
                    log.append("unexpected dense comment at ").append(y).append('\n');
                }
            }
            for (int y : new int[]{640, 690}) {
                String result = read(sample, 256, y);
                check("second", result, "What a lovely", "the day", "to end", "" + y);
                if (result.contains("\n")) throw new AssertionError("unexpected break in reply");
            }
            for (int y : new int[]{192, 406, 581, 745})
                check("control", read(sample, 241, y), "-", "", "", "" + y);
            check("expand", read(sample, 415, 490), "-", "", "", "490");
            check("likes", read(sample, 988, 292), "-", "", "", "292");
            // A continuation indented past the automatic comment column is still recoverable.
            paint.setColor(0xff222327);
            canvas.drawRect(175, 327, 630, 382, paint);
            paint.setColor(0xfffafafa);
            canvas.drawText("kitten.", 239, 367, paint);
            String original = read(sample, 243, 252);
            OcrCorrection lines = lastCorrection;
            if (lines == null || !original.equals(lines.text(lines.included)))
                throw new AssertionError("cannot restore original comment");
            boolean[] all = new boolean[lines.lines.length];
            Arrays.fill(all, true);
            // In this image ML Kit may merge the initial I with "always". Compare
            // with the actual recognized prefix, so we also detect any rewriting.
            boolean complete = original.endsWith("see the little kitten.");
            if (lines.lines.length != 3 || (complete ? !lines.text(all).equals(original)
                    : !original.endsWith("see the little") || !lines.text(all).equals(original + " kitten.") || !lines.suggest))
                throw new AssertionError("bad alternatives " + Arrays.toString(lines.lines));
            log.append(complete ? "Indented comment complete\n" : "Indented comment recovered\n");
            List<Box> selected = Arrays.asList(new Box("I always take the longer way", 195, 232, 800, 267, 0),
                    new Box("home so I can see the little", 195, 282, 800, 317, 0));
            List<Box> boxes = new ArrayList<>(selected);
            boxes.add(new Box("kitten.", 239, 332, 389, 367, 1));
            List<List<Box>> groups = Collections.singletonList(selected);
            long[] times = new long[101];
            for (int i = 0; i < times.length; i++) {
                long start = SystemClock.elapsedRealtimeNanos();
                OcrCorrection alternative = OcrCorrection.create(boxes, groups,
                        "I always take the longer way home so I can see the little");
                times[i] = SystemClock.elapsedRealtimeNanos() - start;
                if (alternative == null || !alternative.suggest) throw new AssertionError("no continuation hint");
            }
            Arrays.sort(times);
            log.append("Local correction (3 boxes) median ").append(times[50] / 1000).append(" us\n");
        } finally {
            sample.recycle();
        }
    }

    private static OcrCorrection correctionSample() {
        Box author = new Box("user 7w", 100, 0, 280, 30, 0, true);
        Box a = new Box("We have to check the cat", 100, 42, 550, 72, 1);
        Box count = new Box("113K", 750, 75, 850, 105, 2);
        Box b = new Box("because I want to pet the", 100, 84, 550, 114, 3);
        Box c = new Box("kitty.", 100, 126, 190, 156, 4);
        Box reply = new Box("Reply", 100, 168, 190, 198, 5, true);
        Box other = new Box("Other comment", 100, 210, 310, 240, 6);
        List<Box> page = Arrays.asList(author, a, count, b, c, reply, other);
        OcrCorrection lines = OcrCorrection.create(page, Collections.singletonList(Arrays.asList(a, c)),
                a.text + " " + c.text);
        if (lines == null || !lines.suggest || !Arrays.equals(lines.included, new boolean[]{true, false, true})
                || !lines.text(new boolean[]{true, true, true}).equals(a.text + " " + b.text + " " + c.text))
            throw new AssertionError("missing middle line or leaked controls");
        OcrCorrection tail = OcrCorrection.create(page, Collections.singletonList(Arrays.asList(a, b)),
                a.text + " " + b.text);
        if (tail == null || !tail.suggest || !Arrays.equals(tail.included, new boolean[]{true, true, false}))
            throw new AssertionError("short last line");
        OcrCorrection intro = OcrCorrection.create(page, Collections.singletonList(Arrays.asList(b, c)),
                b.text + " " + c.text);
        if (intro == null || !Arrays.equals(intro.included, new boolean[]{false, true, true}))
            throw new AssertionError("first line");
        OcrCorrection multi = OcrCorrection.create(page, Arrays.asList(Arrays.asList(a, b), Collections.singletonList(c)),
                a.text + " " + b.text + "\n\n" + c.text);
        if (multi == null || !multi.text(new boolean[]{true, false, true}).equals(a.text + "\n\n" + c.text))
            throw new AssertionError("lost paragraph");
        OcrCorrection source = OcrCorrection.create(page, Collections.singletonList(Arrays.asList(a, b)), "Exact source!");
        if (source == null || !source.text(source.included).equals("Exact source!"))
            throw new AssertionError("lost accessibility text");
        return lines;
    }

    private android.widget.TextView find(android.view.View view, String label) {
        if (view instanceof android.widget.TextView && label.contentEquals(((android.widget.TextView) view).getText()))
            return (android.widget.TextView) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.TextView match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void checkCardActions() {
        // No network request. Simulate the same redraws as a retained session.
        java.util.concurrent.FutureTask<Void> test = new java.util.concurrent.FutureTask<>(() -> {
            LookupCard card = new LookupCard(sandbox, () -> {});
            int[] calls = {0};
            LookupContent content = new LookupContent(card.panel, () -> {}, () -> calls[0]++);
            OcrCorrection lines = correctionSample();
            List<String> text = Collections.singletonList(lines.text(lines.included));
            content.beginPicked(text, 0, false, true, null);
            android.widget.TextView action = card.panel.readingBack;
            String label = sandbox.getString(R.string.reselect_text);
            if (action.getVisibility() != android.view.View.VISIBLE || !label.contentEquals(action.getText()))
                throw new AssertionError("missing reselect before confirmation");
            LookupContent.Session session = content.session;
            session.awaitingConfirmation = false;
            session.offset = 0;
            session.error = "Offline";
            content.reattach(session);
            if (!sandbox.getString(R.string.back_source).contentEquals(action.getContentDescription()))
                throw new AssertionError("word navigation replaced");
            session.offset = -1;
            session.error = null;
            session.requesting = true;
            session.pending = new Object();
            content.reattach(session);
            Object pending = session.pending;
            if (!label.contentEquals(action.getText()) || !action.performClick() || session.draft == null
                    || calls[0] != 0 || session.pending != pending) throw new AssertionError("edit fallback");
            content.backToReading();
            session.correction = lines;
            content.reattach(session);
            action.performClick();
            find(card.panel.body, lines.lines[1]).performClick();
            if (!session.checked[1] || session.pending != pending) throw new AssertionError("opening canceled request");
            session.requesting = false;
            session.pending = null;
            session.results.put(session.resultKey(), new BackupPlan.Result("Original result", null, false));
            content.reattach(session);
            if (!((android.widget.CheckBox) find(card.panel.body, lines.lines[1])).isChecked())
                throw new AssertionError("rotation lost selection");
            find(card.panel.body, sandbox.getString(R.string.edit_original)).performClick();
            if (!session.draft.endsWith("pet the kitty.")) throw new AssertionError("edited stale text");
            content.backToReading();
            if (action.getVisibility() != android.view.View.VISIBLE) throw new AssertionError("missing cancel");
            action.performClick();
            if (session.checked != null || find(card.panel.body, "Original result") == null)
                throw new AssertionError("cancel lost original translation");
            action.performClick();
            String apply = sandbox.getString(R.string.apply_translate);
            find(card.panel.body, apply).performClick();
            if (find(card.panel.body, "Original result") == null) throw new AssertionError("unchanged text retranslated");
            action.performClick();
            find(card.panel.body, lines.lines[1]).performClick();
            // No account is configured in the isolated test preferences.
            session.google = false;
            find(card.panel.body, apply).performClick();
            if (!session.selection.text.endsWith("pet the kitty.") || !session.results.isEmpty()
                    || calls[0] != 0 || session.checked != null) throw new AssertionError("correction not applied");
            action.performClick();
            find(card.panel.body, sandbox.getString(R.string.pick_elsewhere)).performClick();
            if (calls[0] != 1) throw new AssertionError("cannot pick elsewhere");
            LookupCard external = new LookupCard(sandbox, () -> {});
            new LookupContent(external.panel, () -> {}, null).beginExternal(text.get(0));
            if (external.panel.readingBack.getVisibility() != android.view.View.GONE)
                throw new AssertionError("unexpected reselect on shared text");
            return null;
        });
        runOnMainSync(test);
        try { test.get(); } catch (Exception e) { throw new AssertionError(e); }
    }

    private void verifyPageChange() throws Exception {
        Bitmap sample = scene(0, true);
        try {
            if (!norm(read(sample, 400, 293)).startsWith("themorning")) throw new AssertionError("wrong card");
            Canvas canvas = new Canvas(sample);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(0xffffffff);
            canvas.drawRect(0, 265, 1080, 335, paint);
            paint.setTextSize(43);
            paint.setColor(0xff111111);
            canvas.drawText("The evening train was late again.", 140, 310, paint);
            if (!norm(read(sample, 400, 293)).startsWith("theevening")) throw new AssertionError("stale card");
            if (!norm(read(sample, 400, 770)).startsWith("thecoast")) throw new AssertionError("stale region");
        } finally {
            sample.recycle();
        }
    }

    private boolean measuring;
    private void benchmark(boolean separators, int iterations) throws Exception {
        fresh.clear();
        repeats.clear();
        mainTimes.clear();
        log.append(separators ? "Dividers\n" : "Full frame\n");
        measuring = true;
        for (int i = 1; i <= iterations; i++) {
            Bitmap image = scene(i, separators);
            for (int j = 0; j < 3; j++) {
                long start = SystemClock.elapsedRealtimeNanos();
                String answer = read(image, 400, j == 0 ? 293 : 413);
                long elapsed = SystemClock.elapsedRealtimeNanos() - start;
                if (answer.isEmpty()) throw new AssertionError("miss in timing loop");
                (j == 0 ? fresh : repeats).add(elapsed);
            }
            image.recycle();
        }
        timing("changed", fresh);
        timing("same", repeats);
        timing("synchronous read", mainTimes);
    }

    private void timing(String name, List<Long> data) {
        Collections.sort(data);
        log.append(String.format(Locale.ROOT, "%s n=%d p50=%.1f p90=%.1f ms%n", name, data.size(),
                data.get(data.size()/2) / 1e6, data.get((int) Math.ceil(data.size() * .9) - 1) / 1e6));
    }
}
