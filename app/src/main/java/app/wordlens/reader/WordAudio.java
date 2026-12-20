package app.wordlens.reader;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.FileInputStream;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** One player per visible lookup. All playback and view changes are owned by the main thread. */
final class WordAudio {
    private static final ExecutorService WORK = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private TextView note;
    private CharSequence status;
    private String word;
    private boolean offline;
    private int generation;
    private MediaPlayer player;
    private TextToSpeech tts;
    private static final class Recording {
        Future<?> task;
        CommonsAudio clip;
        boolean ready;
    }
    private final Handler downloads = new Handler(Looper.getMainLooper());
    private final Recording[] recordings = new Recording[2];
    private Recording waiting;
    private boolean localTried;
    private boolean expanded;
    private boolean selectedUK;
    private final java.util.ArrayDeque<String> engines = new java.util.ArrayDeque<>();

    WordAudio(Context context) { this.context = context; }

    void bind(Panel panel, String text, boolean localOnly) {
        if (!text.equals(word) || offline != localOnly) stop();
        word = text;
        offline = localOnly;
        prepare(false);
        prepare(true);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText(text);
        title.setTextSize(23);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        panel.bindLookupColors(colors -> title.setTextColor(colors.ink));
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(button(panel, false));
        header.addView(button(panel, true));
        android.widget.ImageButton help = new android.widget.ImageButton(context);
        help.setImageResource(R.drawable.voice_help);
        help.setContentDescription(context.getString(R.string.voice_about));
        panel.bindLookupColors(colors -> {
            help.setBackground(colors.interactive(android.graphics.Color.TRANSPARENT, 18));
            help.setImageTintList(android.content.res.ColorStateList.valueOf(colors.muted));
            help.setImageAlpha(145);
        });
        help.setOnClickListener(v -> {
            expanded = !expanded;
            renderNote();
        });
        header.addView(help, new LinearLayout.LayoutParams(panel.dp(38), panel.dp(48)));
        panel.body.addView(header, new LinearLayout.LayoutParams(-1, -2));
        TextView info = panel.text("", 12, false);
        info.setMovementMethod(LinkMovementMethod.getInstance());
        info.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.bindLookupColors(colors -> {
            info.setTextColor(colors.muted);
            info.setLinkTextColor(colors.primary);
        });
        note = info;
        renderNote();
    }

    private TextView button(Panel panel, boolean british) {
        TextView button = new TextView(context);
        button.setText(british ? R.string.voice_uk : R.string.voice_us);
        button.setContentDescription(context.getText(british ? R.string.voice_play_uk : R.string.voice_play_us));
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(panel.dp(48));
        button.setMinWidth(panel.dp(48));
        button.setCompoundDrawablePadding(panel.dp(3));
        button.setFocusable(true);
        button.setOnClickListener(v -> play(british));
        panel.bindLookupColors(colors -> {
            Drawable speaker = context.getDrawable(R.drawable.word_speaker).mutate();
            speaker.setTint(colors.primary);
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, speaker, null);
            button.setTextColor(colors.primary);
            button.setBackground(colors.interactive(android.graphics.Color.TRANSPARENT, 18));
            button.setPaddingRelative(panel.dp(7), 0, panel.dp(7), 0);
        });
        return button;
    }

    private void show(CharSequence text) {
        status = text;
        renderNote();
    }

    private void renderNote() {
        if (note == null) return;
        if (!expanded) {
            note.setText(status);
            note.setVisibility(status == null ? View.GONE : View.VISIBLE);
            return;
        }
        SpannableStringBuilder description = new SpannableStringBuilder(context.getText(R.string.voice_explanation));
        for (int i = 0; i < recordings.length; i++) {
            CommonsAudio clip = recordings[i] == null ? null : recordings[i].clip;
            if (clip == null) continue;
            description.append("\n").append(context.getString(i == 1 ? R.string.voice_uk : R.string.voice_us)).append(" · ");
            link(description, context.getString(R.string.voice_credit), clip.page);
            if (!clip.author.isEmpty()) description.append(" · ").append(clip.author);
            if (!clip.license.isEmpty()) {
                description.append(" · ");
                link(description, clip.license, clip.licenseUrl);
            }
        }
        if (status != null) description.append("\n").append(status);
        note.setText(description);
        note.setVisibility(View.VISIBLE);
    }

    // A redraw (including the first streaming delta) shares both in-flight lookups.
    // Only the currently requested accent can start playback.
    private void prepare(boolean british) {
        int index = british ? 1 : 0;
        if (recordings[index] != null) return;
        Recording rec = new Recording();
        recordings[index] = rec;
        String selected = word;
        boolean online = !offline;
        rec.task = WORK.submit(() -> {
            CommonsAudio found;
            try { found = CommonsAudio.find(context, selected, british, online); }
            catch (Exception unavailable) { found = null; }
            CommonsAudio clip = found;
            downloads.post(() -> {
                if (rec != recordings[index]) return;
                rec.ready = true;
                rec.clip = clip;
                if (expanded) renderNote();
                if (waiting == rec && (clip != null || tts == null)) {
                    release();
                    startReady(rec, british);
                }
            });
        });
    }

    private void play(boolean british) {
        release();
        localTried = false;
        selectedUK = british;
        int id = generation;
        show(context.getText(R.string.voice_loading));
        prepare(british);
        Recording rec = recordings[british ? 1 : 0];
        if (rec.ready) {
            startReady(rec, british);
        } else {
            waiting = rec;
            main.postDelayed(() -> {
                if (id == generation && waiting == rec) synthesize(british);
            }, 3200);
        }
    }

    private void startReady(Recording rec, boolean british) {
        waiting = null;
        if (rec.clip != null) playClip(rec.clip, british);
        else if (!localTried) synthesize(british);
        else unavailable();
    }

    private void playClip(CommonsAudio clip, boolean british) {
        int id = generation;
        try (FileInputStream file = new FileInputStream(clip.file)) {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            player.setOnErrorListener((mp, what, extra) -> {
                if (id == generation) {
                    if (extra == MediaPlayer.MEDIA_ERROR_MALFORMED) clip.file.delete();
                    synthesize(british);
                }
                return true;
            });
            player.setOnCompletionListener(mp -> {
                if (id == generation) release();
            });
            player.setOnPreparedListener(mp -> {
                if (id != generation) return;
                try {
                    if (mp.getDuration() > 10000) { synthesize(british); return; }
                    mp.start();
                    show(null);
                } catch (RuntimeException e) { synthesize(british); }
            });
            player.setDataSource(file.getFD(), clip.offset, clip.file.length() - clip.offset);
            player.prepareAsync();
        } catch (Exception error) {
            android.util.Log.w("WordAudio", "Playback unavailable: " + error.getClass().getSimpleName());
            synthesize(british);
        }
    }

    private void link(SpannableStringBuilder line, String label, String url) {
        int from = line.length();
        line.append(label);
        line.setSpan(new ClickableSpan() {
            @Override public void onClick(View view) {
                try {
                    context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                    show(url);
                }
            }
        }, from, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static Voice bestVoice(Set<Voice> voices, Locale accent) {
        Voice best = null;
        if (voices == null) return null;
        for (Voice voice : voices) {
            Locale locale = voice.getLocale();
            if (!accent.getLanguage().equals(locale.getLanguage()) || !accent.getCountry().equals(locale.getCountry())
                    || voice.isNetworkConnectionRequired() || (voice.getFeatures() != null
                    && voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))) continue;
            if (best == null || voice.getQuality() > best.getQuality()
                    || (voice.getQuality() == best.getQuality() && voice.getLatency() < best.getLatency())) best = voice;
        }
        return best;
    }

    private void synthesize(boolean british) {
        release();
        if (localTried) { unavailable(); return; }
        localTried = true;
        selectedUK = british;
        engines.clear();
        // Try the user's default first. Only consider preinstalled services as alternatives.
        android.content.pm.PackageManager pm = context.getPackageManager();
        Intent query = new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
        for (android.content.pm.ResolveInfo match : pm.queryIntentServices(query, 0)) {
            android.content.pm.ServiceInfo service = match.serviceInfo;
            if (service != null && service.exported && service.applicationInfo != null
                    && (service.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    && !engines.contains(service.packageName)) engines.add(service.packageName);
        }
        startEngine(null);
    }

    private void startEngine(String engine) {
        release();
        boolean british = selectedUK;
        Recording rec = recordings[british ? 1 : 0];
        // A slow download can still win until a local voice starts.
        if (!rec.ready) waiting = rec;
        int id = generation;
        try {
            tts = new TextToSpeech(context.getApplicationContext(), result -> main.post(() -> {
                if (id != generation) return;
                try {
                    if (result != TextToSpeech.SUCCESS) { nextEngine(); return; }
                    if (engine == null) engines.remove(tts.getDefaultEngine());
                    Voice voice = bestVoice(tts.getVoices(), british ? Locale.UK : Locale.US);
                    if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) { nextEngine(); return; }
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String utterance) {}
                        @Override public void onDone(String utterance) {
                            main.post(() -> { if (id == generation) release(); });
                        }
                        @Override public void onError(String utterance) {
                            main.post(() -> { if (id == generation) nextEngine(); });
                        }
                    });
                    if (tts.speak(word, TextToSpeech.QUEUE_FLUSH, null, "word-" + id) == TextToSpeech.ERROR) {
                        nextEngine();
                        return;
                    }
                    waiting = null;
                    show(context.getString(R.string.voice_synthetic,
                            context.getString(british ? R.string.voice_uk : R.string.voice_us)));
                } catch (RuntimeException e) { nextEngine(); }
            }), engine);
            main.postDelayed(() -> { if (id == generation) nextEngine(); }, 5000);
        } catch (RuntimeException e) { nextEngine(); }
    }

    private void nextEngine() {
        if (!engines.isEmpty()) { startEngine(engines.removeFirst()); return; }
        release();
        Recording rec = recordings[selectedUK ? 1 : 0];
        if (!rec.ready) {
            waiting = rec;
            main.postDelayed(() -> { if (waiting == rec) unavailable(); }, 3000);
        } else unavailable();
    }

    private void unavailable() {
        release();
        SpannableStringBuilder message = new SpannableStringBuilder(context.getText(R.string.voice_unavailable));
        if (!offline) {
            message.append(" ");
            link(message, context.getString(R.string.voice_dictionary),
                    "https://dictionary.cambridge.org/pronunciation/english/" + Uri.encode(CommonsAudio.normalize(word)));
        }
        show(message);
    }

    private void release() {
        generation++;
        main.removeCallbacksAndMessages(null);
        waiting = null;
        if (player != null) player.release();
        player = null;
        if (tts != null) { tts.stop(); tts.shutdown(); }
        tts = null;
    }

    void pause() {
        release();
        engines.clear();
        expanded = false;
        show(null);
        for (int i = 0; i < recordings.length; i++) {
            if (recordings[i] != null) recordings[i].task.cancel(true);
            recordings[i] = null;
        }
        downloads.removeCallbacksAndMessages(null);
    }

    void stop() {
        pause();
        note = null;
        word = null;
    }
}
