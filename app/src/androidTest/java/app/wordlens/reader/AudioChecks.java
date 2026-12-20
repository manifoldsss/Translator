package app.wordlens.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.FutureTask;

/** Use -e live true only to test the public recordings on a networked device. */
public final class AudioChecks extends Instrumentation {
    private boolean live;
    private final StringBuilder log = new StringBuilder();
    private WordAudio audio;
    private Panel panel;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        live = arguments != null && "true".equals(arguments.getString("live"));
        start();
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    @Override public void onStart() {
        int code = Activity.RESULT_CANCELED;
        Bundle output = new Bundle();
        try {
            check("can't".equals(CommonsAudio.normalize("Can’t")), "normalize");
            check(CommonsAudio.normalize("a whole paragraph").isEmpty()
                    && CommonsAudio.normalize("cat|dog").isEmpty(), "send only a word");
            Voice us = new Voice("us", Locale.US, 400, 200, false, Collections.emptySet());
            Voice basic = new Voice("basic", Locale.US, 200, 100, false, Collections.emptySet());
            Voice network = new Voice("cloud", Locale.US, 500, 100, true, Collections.emptySet());
            Voice missing = new Voice("missing", Locale.US, 500, 100, false,
                    Collections.singleton(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
            HashSet<Voice> voices = new HashSet<>(Arrays.asList(basic, network, us, missing));
            check(WordAudio.bestVoice(voices, Locale.US) == us && WordAudio.bestVoice(voices, Locale.UK) == null,
                    "quality, local availability and accent");
            Context context = new android.content.ContextWrapper(getTargetContext()) {
                final File isolated = new File(super.getCacheDir(), "audio-test-" + SystemClock.elapsedRealtime());
                @Override public File getCacheDir() { return isolated; }
            };
            Context cache = context;
            check(CommonsAudio.find(cache, "no-such-sample-xyz", false, false) == null, "offline miss");
            log.append("Input, accent, quality and offline miss OK\n");
            if (live) {
                wordCard(context);
                recording(cache, "comparative", false);
                recording(cache, "hello", true);
                recording(cache, "accept", true);
                recording(cache, "abeyant", true);
                recording(cache, "airhead", true);
                recording(cache, "absolute", true);
            }
            onUi(() -> {
                panel = new LookupCard(context, () -> {}).panel;
                audio = new WordAudio(context);
                bindAndClick("comparative", false);
                audio.stop();
                panel.clearLookupContent();
                audio.bind(panel, "hello", true);
            });
            SystemClock.sleep(400);
            check(status().isEmpty(), "stale request after changing word");
            log.append("Cancel on word change OK\n");
            if (live) {
                check(CommonsAudio.find(cache, "comparative", false, false) != null, "cache lost after cancel");
                playback("comparative", false);
                playback("hello", true);
                playback("airhead", true);
                playback("abeyant", true);
            }
            for (boolean british : new boolean[] {false, true}) {
                onUi(() -> bindAndClick("example", british));
                String fallback = waitForResult();
                String accent = context.getString(british ? R.string.voice_uk : R.string.voice_us);
                check(fallback.equals(context.getString(R.string.voice_unavailable))
                        || fallback.equals(context.getString(R.string.voice_synthetic, accent)),
                        "unexpected fallback " + fallback);
                log.append(accent).append(" offline fallback: ").append(fallback).append('\n');
                if (british && live && fallback.equals(context.getString(R.string.voice_unavailable))) {
                    // Simulate a clip arriving after the local voice timeout on a device without UK TTS.
                    Context slow = new android.content.ContextWrapper(context) {
                        @Override public File getCacheDir() {
                            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) SystemClock.sleep(3800);
                            return super.getCacheDir();
                        }
                    };
                    onUi(() -> { audio.stop(); audio = new WordAudio(slow); });
                    playback("hello", true);
                    log.append("Late UK recording without UK voice OK\n");
                }
            }
            code = Activity.RESULT_OK;
        } catch (Throwable e) {
            log.append(android.util.Log.getStackTraceString(e));
        } finally {
            runOnMainSync(() -> { if (audio != null) audio.stop(); });
            output.putString("stream", log.toString());
            finish(code, output);
        }
    }

    private void wordCard(Context context) throws Exception {
        LookupContent[] card = new LookupContent[1];
        long start = SystemClock.elapsedRealtime();
        onUi(() -> {
            panel = new LookupCard(context, () -> {}).panel;
            card[0] = new LookupContent(panel, () -> {}, null);
            card[0].beginPicked(Collections.singletonList("A small test."), 0, false, true, null);
            LookupContent.Session s = card[0].session;
            s.awaitingConfirmation = false;
            s.google = false;
            s.offset = 8;
            s.results.put(s.resultKey(), new BackupPlan.Result("n. 测试", null, false));
            card[0].reattach(s);
            LinearLayout header = (LinearLayout) panel.body.getChildAt(0);
            check("test".contentEquals(((TextView) header.getChildAt(0)).getText()), "selected word");
            card[0].reattach(s); // Redraw while the recording is being loaded.
        });
        try {
            while (CommonsAudio.find(context, "test", false, false) == null) {
                check(SystemClock.elapsedRealtime() - start < 9000, "prefetch timeout");
                SystemClock.sleep(60);
            }
            log.append("Ready before tap in ").append(SystemClock.elapsedRealtime() - start).append(" ms\n");
            long tapped = SystemClock.elapsedRealtime();
            onUi(() -> {
                LinearLayout header = (LinearLayout) panel.body.getChildAt(0);
                check(header.getChildAt(1).performClick(), "US button");
            });
            check(waitForResult().isEmpty(), "credits visible by default or fallback");
            log.append("Playback after tap within ").append(SystemClock.elapsedRealtime() - tapped).append(" ms\n");
            onUi(() -> ((LinearLayout) panel.body.getChildAt(0)).getChildAt(3).performClick());
            check(status().contains("Wikimedia Commons") && status().contains(context.getString(R.string.voice_credit)),
                    "missing license link");
            onUi(() -> ((LinearLayout) panel.body.getChildAt(0)).getChildAt(3).performClick());
            check(status().isEmpty(), "help did not close");
        } finally { onUi(() -> card[0].detach(true)); }
    }

    private void recording(Context cache, String word, boolean uk) throws Exception {
        CommonsAudio clip = CommonsAudio.find(cache, word, uk, true);
        check(clip != null, "missing recording: " + word);
        CommonsAudio replay = CommonsAudio.find(cache, word, uk, false);
        check(replay != null && replay.author.equals(clip.author) && replay.file.equals(clip.file)
                && replay.page.startsWith("https://commons.wikimedia.org/wiki/File:"), "cache or credit mismatch");
        log.append(word).append(" ").append(clip.page).append('\n');
    }

    private void playback(String word, boolean british) throws Exception {
        long started = SystemClock.elapsedRealtime();
        onUi(() -> bindAndClick(word, british));
        String result = waitForResult();
        long elapsed = SystemClock.elapsedRealtime() - started;
        check(result.isEmpty(), "playback failed: " + result);
        SystemClock.sleep(1800);
        check(status().equals(result), "playback error after prepare");
        log.append(word).append(" offline playback OK within ").append(elapsed).append(" ms\n");
    }

    private void bindAndClick(String word, boolean british) {
        panel.clearLookupContent();
        audio.bind(panel, word, true);
        LinearLayout header = (LinearLayout) panel.body.getChildAt(0);
        View button = header.getChildAt(british ? 2 : 1);
        check(button.performClick(), "missing audio button");
    }

    private String waitForResult() throws Exception {
        String result;
        long deadline = SystemClock.elapsedRealtime() + 12000;
        do {
            SystemClock.sleep(100);
            result = status();
        } while (result.equals(getTargetContext().getString(R.string.voice_loading))
                && SystemClock.elapsedRealtime() < deadline);
        return result;
    }

    private String status() throws Exception {
        String[] result = new String[1];
        onUi(() -> result[0] = ((TextView) panel.body.getChildAt(1)).getText().toString());
        return result[0];
    }

    private void onUi(Runnable block) throws Exception {
        FutureTask<Void> task = new FutureTask<>(block, null);
        runOnMainSync(task);
        task.get();
    }
}
