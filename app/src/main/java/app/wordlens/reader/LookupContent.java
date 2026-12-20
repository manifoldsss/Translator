package app.wordlens.reader;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;

final class LookupContent {
    private static final Pattern HORIZONTAL_SPACE = Pattern.compile("[\\p{Zs}\\t]+");
    private static final Pattern WORD_LABEL = Pattern.compile(
            "(?m)^(?:[\\p{L}\\p{M} ]{1,24}[:：]|(?:n|v|vt|vi|adj|adv|prep|conj|pron|det|int|interj|aux|num|art)\\.(?=\\h))");
    private static final Pattern EXAMPLE_LABEL = Pattern.compile("(?m)^\\d+[.)、]\\h*[^\\n]+");
    private final Panel panel;
    private final Runnable openSettings;
    private final Runnable reselect;
    private final WordAudio audio;
    Session session;

    LookupContent(Panel panel, Runnable openSettings, Runnable reselect) {
        this.panel = panel;
        audio = new WordAudio(panel.host);
        this.openSettings = openSettings;
        this.reselect = reselect;
    }

    static String normalizeCacheText(String text) {
        return HORIZONTAL_SPACE.matcher(text.replace("\r\n", "\n")).replaceAll(" ").trim();
    }

    static List<String> recentKey(String base, String model, TranslationLanguages languages,
                                  String text, int offset, boolean study, boolean google,
                                  TranslationPreference preference) {
        String normalizedText = normalizeCacheText(text);
        int normalizedOffset = offset < 0 ? offset : normalizeCacheText(text.substring(0, offset)).length();
        return Arrays.asList(base, model, languages.source, languages.target, normalizedText,
                Session.key(normalizedOffset, study, google, normalizedText) + preference.cacheSuffix);
    }

    // Keep only this popup's results in memory. Rotation reattaches the view to the same request.
    static final class Session {
        Selection selection;
        final List<String> paragraphs;
        final HashMap<String, BackupPlan.Result> results = new HashMap<>();
        final Handler main = new Handler(Looper.getMainLooper());
        LookupContent view;
        Object pending;
        boolean requesting;
        String preview;
        TextView previewView;
        boolean google;
        boolean awaitingConfirmation;
        boolean singleWordPassage;
        boolean retryAfterTruncation;
        boolean useDefaultPreference;
        TranslationPreference preference = TranslationPreference.DEFAULT;
        TranslationLanguages languages;
        String detectedSource;
        String error;
        int offset;
        boolean study;
        int readingPosition;
        int paragraph;
        String draft;
        OcrCorrection correction;
        int correctionIndex;
        boolean[] checked;

        OcrCorrection currentLines() {
            return paragraph == correctionIndex ? correction : null;
        }

        Session(List<String> paragraphs, int paragraph) {
            this.paragraphs = new ArrayList<>(paragraphs);
            this.paragraph = paragraph;
            selection = new Selection(paragraphs.get(paragraph));
            offset = selection.singleWord;
        }

        // 末尾带提示词版本：改 prompt 后旧的缓存结果自动失效
        static String key(int offset, boolean study, boolean google, String text) {
            if (!google && offset >= 0) return offset + (study ? "/examples/v1" : "/dictionary/v1");
            String version = google ? "/v4" : offset < 0 && text.indexOf('\n') >= 0 ? "/v8" : "/v7";
            return offset + "/" + (study ? "study" : "brief") + version;
        }
        TranslationPreference effectivePreference() {
            return offset < 0 && !google && !useDefaultPreference ? preference : TranslationPreference.DEFAULT;
        }

        String key() { return key(offset, study, google, selection.text) + effectivePreference().cacheSuffix; }
        String resultKey() { return (google ? "google/" : "llm/") + key(); }

        String favoriteText(String output) {
            if (google || offset < 0) return output;
            BackupPlan.Result dictionary = results.get("llm/" + key(offset, false, false, selection.text));
            BackupPlan.Result examples = results.get("llm/" + key(offset, true, false, selection.text));
            if (dictionary == null || dictionary.google || examples == null) return output;
            return dictionary.text + "\n\n" + examples.text;
        }

        void cancel() {
            if (pending instanceof Completion) ((Completion) pending).cancel();
            pending = null;
            requesting = false;
            preview = null;
            previewView = null;
        }

        String backupLabel;
        boolean backupOffline;

        boolean resumeAccount;

        void loadAccount() {
            cancel();
            Object ticket = new Object();
            pending = ticket;
            error = null;
            Context app = view.panel.host.getApplicationContext();
            view.draw();
            Account.IO.execute(() -> {
                Account loaded = null;
                int reason = R.string.configure_llm;
                try { loaded = Account.load(app); }
                catch (Exception e) { reason = R.string.config_unreadable; }
                Account account = loaded;
                int message = reason;
                main.post(() -> {
                    if (pending != ticket) return;
                    pending = null;
                    if (view == null) { resumeAccount = true; return; }
                    if (account != null) fetch(account);
                    else {
                        error = view.panel.host.getString(message);
                        view.draw();
                    }
                });
            });
        }

        void fetch(Account account) {
            cancel();
            error = null;
            backupLabel = null;
            backupOffline = false;
            String resultKey = resultKey();
            if (results.containsKey(resultKey)) { view.draw(); return; }
            int start = offset;
            Selection selection = this.selection;
            boolean detailed = study;
            boolean retryLonger = retryAfterTruncation;
            TranslationLanguages languagePair = languages;
            TranslationPreference selectedPreference = effectivePreference();
            Context context = AppLanguage.context(view.panel.host.getApplicationContext());
            Journal journal = Journal.get(context);
            boolean allowBundled = BundledTranslator.enabled(context);
            boolean local = google && allowBundled && BundledTranslator.supports(languagePair.source, languagePair.target);
            // With auto-detect, resolve the pair before looking in either offline engine's cache.
            String recent = google && TranslationLanguages.AUTO.equals(languagePair.source) ? null
                    : journal.recentResult(recentKey(local ? BundledTranslator.CACHE_ID : google ? GoogleOffline.CACHE_ID : account.base,
                            local ? BundledTranslator.NAME : google ? GoogleOffline.NAME : account.model,
                            languagePair, selection.text, start, detailed, google, selectedPreference));
            if (recent != null) {
                results.put(resultKey, new BackupPlan.Result(recent, null, google, local));
                view.draw();
                // Memory hits skip language identification. Resolve only for the word controls.
                if (start >= 0 && TranslationLanguages.AUTO.equals(languagePair.source) && detectedSource == null) {
                    new Thread(() -> {
                        try {
                            String code = languagePair.identifySource(context, selection.text);
                            main.post(() -> {
                                if (this.selection != selection || languages != languagePair) return;
                                detectedSource = code;
                                if (view != null && offset == start && "en".equals(code)) view.draw();
                            });
                        } catch (Exception ignored) { }
                    }, "wordlens-voice-language").start();
                }
                return;
            }
            int revision = journal.cacheRevision();
            Completion job = new Completion();
            pending = job;
            java.util.concurrent.atomic.AtomicReference<String> latest = new java.util.concurrent.atomic.AtomicReference<>();
            Completion.Preview progress = google ? null : value -> {
                if (latest.getAndSet(value) != null) return;
                main.post(() -> {
                    String text = latest.getAndSet(null);
                    if (pending != job) return;
                    preview = text;
                    if (view == null || draft != null) return;
                    if (previewView == null) view.draw();
                    else previewView.setText(text);
                });
            };
            view.draw();
            new Thread(() -> {
                BackupPlan.Result result = null;
                String problem = null;
                boolean truncated = false;
                try {
                    String source = languagePair.identifySource(context, selection.text);
                    if (TranslationLanguages.AUTO.equals(languagePair.source)) main.post(() -> {
                        if (pending == job) detectedSource = source;
                    });
                    String target = languagePair.target;
                    boolean useBundled = allowBundled && BundledTranslator.supports(source, target);
                    result = BackupPlan.resolve(context, account, job, detailed, (current, backup, cacheOnly) -> {
                        boolean offline = current == null;
                        boolean bundled = offline && useBundled;
                        String base = bundled ? BundledTranslator.CACHE_ID : offline ? GoogleOffline.CACHE_ID : current.base;
                        String model = bundled ? BundledTranslator.NAME : offline ? GoogleOffline.NAME : current.model;
                        TranslationPreference style = offline ? TranslationPreference.DEFAULT : selectedPreference;
                        List<String> memoryKey = recentKey(base, model, languagePair, selection.text, start,
                                detailed, offline, style);
                        String cacheKey = key(start, detailed, offline, selection.text) + style.cacheSuffix
                                + "/" + source + "/" + target;
                        String answer = journal.recentResult(memoryKey);
                        if (answer == null) answer = journal.cached(base, model, selection.text, cacheKey);
                        if (answer == null) {
                            if (cacheOnly) return null;
                            job.checkCancelled();
                            main.post(() -> {
                                if (pending != job) return;
                                requesting = true;
                                preview = null;
                                backupLabel = backup ? BackupPlan.label(context, current) : null;
                                backupOffline = backup && offline;
                                if (view != null && draft == null) view.draw();
                            });
                            if (offline) {
                                try {
                                    String text = start < 0 ? selection.text : selection.wordAt(start);
                                    answer = bundled ? BundledTranslator.translate(context, text, source, job)
                                            : GoogleOffline.translate(context, text, source, target, job);
                                } catch (Completion.ServiceError e) { throw e; }
                                catch (Exception e) { throw new Completion.ServiceError(context.getString(bundled ? R.string.bundled_failed : R.string.offline_failed), e); }
                            } else {
                                try {
                                    try {
                                        answer = job.run(context, current, selection, start, detailed, source, target,
                                                retryLonger, style, progress);
                                    } catch (Completion.TruncatedResponse first) {
                                        if (start < 0 || retryLonger) throw first;
                                        recordTruncatedUsage(journal, base, model, job);
                                        main.post(() -> {
                                            if (pending != job) return;
                                            preview = null;
                                            if (view != null) view.draw();
                                        });
                                        answer = job.run(context, current, selection, start, detailed, source, target,
                                                true, style, progress);
                                    }
                                } catch (Completion.TruncatedResponse e) {
                                    recordTruncatedUsage(journal, base, model, job);
                                    throw e;
                                }
                            }
                            if (answer == null || answer.trim().isEmpty())
                                throw new Completion.ServiceError(context.getString(R.string.empty_result));
                            journal.save(base, model, selection.text, cacheKey, answer, job, offline, revision);
                        }
                        job.checkCancelled();
                        journal.rememberResult(memoryKey, answer, revision);
                        return answer;
                    });
                    if (result.google && useBundled) result = new BackupPlan.Result(result.text, result.backupLabel, true, true);
                } catch (Completion.TruncatedResponse e) {
                    truncated = true;
                    problem = e.getMessage();
                }
                catch (Completion.ServiceError e) { problem = e.getMessage(); }
                catch (org.json.JSONException e) { problem = context.getString(R.string.incompatible_response); }
                catch (Exception e) { problem = context.getString(R.string.network_failed); }
                final BackupPlan.Result value = result;
                final String failure = problem;
                final boolean wasTruncated = truncated;
                main.post(() -> {
                    if (pending != job) return;
                    pending = null;
                    requesting = false;
                    preview = null;
                    previewView = null;
                    if (value != null) results.put(resultKey, value);
                    error = failure;
                    retryAfterTruncation = wasTruncated;
                    if (view != null && draft == null) view.draw();
                });
            }, "wordlens-translation").start();
        }

        private static void recordTruncatedUsage(Journal journal, String base, String model, Completion request) {
            try { journal.recordUsage(base, model, request); }
            catch (android.database.SQLException ignored) { }
        }
    }

    final void showMessage(String message) {
        panel.clearLookupContent();
        panel.text(message, 16, false);
    }

    void showPickerHelp(int reason, Runnable openSettings) {
        showMessage(panel.host.getString(R.string.picker_card_disabled));
        TextView link = panel.text(panel.host.getString(R.string.picker_enable), 15, true);
        link.setMinHeight(panel.dp(48));
        link.setGravity(Gravity.CENTER_VERTICAL);
        link.setPaintFlags(link.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        link.setOnClickListener(v -> openSettings.run());
        link.setFocusable(true);
        panel.bindLookupColors(colors -> {
            link.setTextColor(colors.primary);
            link.setBackground(colors.interactive(android.graphics.Color.TRANSPARENT, 12));
        });
        int fallbackMessage = reason == R.string.clipboard_empty || reason == R.string.clipboard_no_text
                ? R.string.picker_card_copy_option : reason;
        TextView fallback = panel.text(panel.host.getString(fallbackMessage), 14, false);
        panel.bindLookupColors(colors -> fallback.setTextColor(colors.muted));
    }

    final void begin(CharSequence selected, boolean interrupted) {
        String text = selected == null ? "" : selected.toString().trim();
        begin(Collections.singletonList(text), 0, interrupted);
    }

    void beginExternal(CharSequence selected) {
        String text = selected == null ? "" : selected.toString().trim();
        begin(Collections.singletonList(text), 0, false, true);
    }

    void begin(List<String> paragraphs, int position, boolean interrupted) {
        begin(paragraphs, position, interrupted, false);
    }

    private void begin(List<String> paragraphs, int position, boolean interrupted, boolean confirm) {
        beginPicked(paragraphs, position, interrupted, confirm, null);
    }

    void beginPicked(List<String> paragraphs, int position, boolean interrupted, boolean confirm, String translation) {
        beginPicked(paragraphs, position, interrupted, confirm, translation, null);
    }

    void beginPicked(List<String> paragraphs, int position, boolean interrupted, boolean confirm, String translation,
                     OcrCorrection correction) {
        String text = paragraphs.get(position);
        if (Completion.blank(text) || text.length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH) {
            showMessage(Completion.blank(text) ? panel.host.getString(R.string.select_text_first) : panel.host.getString(R.string.selection_long));
            return;
        }
        session = new Session(paragraphs, position);
        session.correction = correction;
        session.correctionIndex = position;
        session.google = GoogleOffline.selected(panel.host);
        session.languages = TranslationLanguages.load(panel.host);
        session.preference = TranslationPreference.load(panel.host);
        session.view = this;
        session.awaitingConfirmation = confirm;
        if (translation != null && !session.google && session.preference.isDefault()) {
            session.singleWordPassage = session.selection.singleWord >= 0;
            session.offset = -1;
            session.results.put(session.resultKey(), new BackupPlan.Result(translation, null, false));
            draw();
        } else if (confirm) draw();
        else if (!interrupted) fetch();
        else {
            session.error = panel.host.getString(R.string.interrupted);
            draw();
        }
    }

    private void fetch() {
        if (session.awaitingConfirmation) return;
        TranslationLanguages languages = TranslationLanguages.load(panel.host);
        if (!session.languages.source.equals(languages.source)
                || !session.languages.target.equals(languages.target)) {
            session.results.clear();
            session.detectedSource = null;
            session.study = false;
        }
        session.languages = languages;
        if (!session.google && session.offset < 0) session.preference = TranslationPreference.load(panel.host);
        if (session.google) {
            session.fetch(null);
            return;
        }
        session.loadAccount();
    }

    private void select(int offset, boolean study) {
        if (session.offset < 0 && offset >= 0) session.readingPosition = panel.scroll.getScrollY();
        session.offset = offset;
        session.study = study;
        session.retryAfterTruncation = false;
        fetch();
    }

    private void showHeaderAction(boolean readingBack) {
        TextView button = panel.readingBack;
        if (!readingBack && !session.study && reselect == null) {
            button.setVisibility(View.GONE);
            return;
        }
        button.setVisibility(View.VISIBLE);
        if (session.study) {
            button.setContentDescription(panel.host.getString(R.string.back_dictionary));
            button.setText(R.string.back_dictionary);
            button.setOnClickListener(v -> backToReading());
        } else if (readingBack) {
            button.setContentDescription(panel.host.getString(R.string.back_source));
            button.setText(button.getLayoutParams().width >= panel.dp(90)
                    ? panel.host.getString(R.string.back_source_arrow) : "←");
            button.setOnClickListener(v -> backToReading());
        } else {
            OcrCorrection lines = session.currentLines();
            int label = lines != null && lines.suggest ? R.string.adjust_suggest : R.string.reselect_text;
            button.setContentDescription(panel.host.getString(label));
            button.setText(label);
            button.setOnClickListener(v -> {
                if (lines != null) {
                    session.checked = lines.included.clone();
                    drawCorrection();
                } else {
                    session.draft = session.selection.text;
                    drawEditor();
                }
            });
        }
    }

    private void draw() {
        // Streaming updates still populate the session while the user adjusts the selection.
        if (session.checked != null || session.draft != null) return;
        panel.clearLookupContent();
        session.previewView = null;
        Selection sel = session.selection;
        showHeaderAction(!session.awaitingConfirmation && session.offset >= 0
                && (sel.singleWord < 0 || session.singleWordPassage));
        if (session.awaitingConfirmation) {
            panel.text(panel.host.getString(session.google ? R.string.confirm_offline : R.string.confirm_llm), 14, true);
            panel.action(panel.host.getString(R.string.translate), v -> {
                session.awaitingConfirmation = false;
                fetch();
            });
            panel.text(sel.text, 18, false);
            return;
        }
        BackupPlan.Result result = session.results.get(session.resultKey());
        boolean offline = result == null ? session.google || session.backupOffline : result.google;
        String backup = result == null ? session.backupLabel : result.backupLabel;
        if (backup != null) {
            TextView note = panel.text(panel.host.getString(R.string.backup_using, backup), 13, false);
            panel.bindLookupColors(colors -> note.setTextColor(colors.muted));
        }
        if (session.offset < 0) {
            audio.stop();
            accentLabel(panel.host.getString(offline ? R.string.original_translate_word : R.string.original_lookup_word), 13);
            TextView sentence = panel.text("", 18, false);
            SpannableString linked = new SpannableString(sel.text);
            for (int[] word : sel.words) {
                final int start = word[0];
                linked.setSpan(new ClickableSpan() {
                    @Override public void onClick(View v) { select(start, false); }
                    @Override public void updateDrawState(TextPaint paint) {
                        AppUi colors = panel.lookupColors();
                        paint.setColor(start == session.offset ? colors.primary : colors.ink);
                        paint.setFakeBoldText(start == session.offset);
                        paint.setUnderlineText(start == session.offset);
                    }
                }, start, word[1], 0);
            }
            sentence.setText(linked);
            sentence.setMovementMethod(LinkMovementMethod.getInstance());
            panel.bindLookupColors(colors -> sentence.setHighlightColor(colors.primaryContainer));
            panel.lookupDivider();
            accentLabel(panel.host.getString(R.string.translation_heading), 14);
        } else {
            String word = sel.wordAt(session.offset);
            String source = TranslationLanguages.AUTO.equals(session.languages.source)
                    ? session.detectedSource : session.languages.source;
            if ("en".equals(source) && !CommonsAudio.normalize(word).isEmpty()) {
                audio.bind(panel, word, offline);
            } else {
                audio.stop();
                panel.text(word, 23, true);
            }
        }
        if (sel.singleWord >= 0 && !offline && !session.study && session.offset >= 0) {
            TextView hint = panel.text(panel.host.getString(R.string.word_without_context), 12, false);
            panel.bindLookupColors(colors -> hint.setTextColor(colors.muted));
        }
        if (session.study) panel.text(panel.host.getString(R.string.study), 16, true);
        String output = result == null ? null : result.text;
        boolean detecting = session.pending != null && !session.requesting
                && TranslationLanguages.AUTO.equals(session.languages.source);
        if (output == null && session.error == null && session.preview != null) {
            session.previewView = panel.text(session.preview, 16, false);
        } else if (output == null && session.error == null && (session.requesting || detecting)) {
            int message = detecting ? R.string.detecting_source
                    : offline ? R.string.offline_working
                    : session.study ? R.string.study_working : R.string.looking_up;
            LinearLayout waiting = new LinearLayout(panel.host);
            waiting.setGravity(Gravity.CENTER_VERTICAL);
            waiting.setPadding(0, panel.dp(6), 0, panel.dp(5));
            ProgressBar progress = new ProgressBar(panel.host, null, android.R.attr.progressBarStyleSmall);
            progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            panel.bindLookupColors(colors -> progress.setIndeterminateTintList(ColorStateList.valueOf(colors.primary)));
            waiting.addView(progress, new LinearLayout.LayoutParams(panel.dp(18), panel.dp(18)));
            TextView status = new TextView(panel.host);
            status.setText(message);
            status.setTextSize(16);
            panel.bindLookupColors(colors -> status.setTextColor(colors.ink));
            status.setPaddingRelative(panel.dp(8), 0, 0, 0);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            waiting.addView(status);
            panel.body.addView(waiting);
        } else if (output != null && !offline && session.offset >= 0) {
            wordEntry(output, session.study);
        } else if (output != null || session.error != null) {
            panel.text(output != null ? output : session.error, 16, false);
        }
        if (result != null && result.bundled) {
            TextView credit = panel.text(panel.host.getString(R.string.bundled_credit), 13, false);
            panel.bindLookupColors(colors -> credit.setTextColor(colors.muted));
        } else if (offline && output != null) {
            android.widget.ImageView badge = GoogleOffline.showAttribution(panel.body);
            badge.setBackgroundColor(android.graphics.Color.WHITE);
        }
        LinearLayout actions = new LinearLayout(panel.host);
        panel.body.addView(actions);
        if (session.error != null) {
            panel.action(actions,panel.host.getString(R.string.translation_settings), v -> openSettings.run());
            panel.action(actions,panel.host.getString(R.string.retry), v -> fetch());
        } else if (!offline && session.offset >= 0 && output != null && !session.study) {
            panel.lookupWordAction(actions, panel.host.getString(R.string.study), v -> select(session.offset, true));
        }
        if (session.offset >= 0 && output != null) {
            panel.lookupWordAction(actions, panel.host.getString(R.string.save_word), v -> {
                Journal journal = Journal.get(panel.host);
                int offset = session.offset;
                String answer = offline ? output : session.favoriteText(output);
                String target = session.languages.target;
                v.setEnabled(false);
                HistoryPage.IO.execute(() -> {
                    try {
                        journal.favorite(sel.wordAt(offset), sel.text, offset, answer,
                                result != null && result.bundled ? BundledTranslator.NAME : offline ? GoogleOffline.NAME : "LLM", target);
                        v.post(() -> ((android.widget.Button) v).setText(R.string.word_saved));
                    } catch (android.database.SQLException e) {
                        v.post(() -> {
                            v.setEnabled(true);
                            android.widget.Toast.makeText(v.getContext(), R.string.favorite_save_failed,
                                    android.widget.Toast.LENGTH_SHORT).show();
                        });
                    }
                });
            });
        }
        LinearLayout tools = panel.lookupTools();
        if (session.offset < 0 || sel.singleWord >= 0) panel.lookupTool(tools, R.string.edit_original, v -> {
            session.draft = sel.text;
            drawEditor();
        });
        if (backup != null) panel.lookupTool(tools, R.string.backup_try_main, v -> {
            BackupPlan.resume(panel.host);
            session.results.remove(session.resultKey());
            fetch();
        });
        if (!offline || session.google) panel.lookupTool(tools, session.google ? R.string.use_llm : R.string.use_google, v -> {
            session.google = !session.google;
            session.study = false;
            session.retryAfterTruncation = false;
            fetch();
        });
        if (!session.effectivePreference().isDefault() && (output != null || session.error != null)) {
            panel.lookupTool(tools, R.string.preference_retry_default, v -> {
                session.useDefaultPreference = true;
                session.retryAfterTruncation = false;
                fetch();
            });
        }
        if (session.offset < 0) {
            LinearLayout neighbors = new LinearLayout(panel.host);
            if (session.paragraph > 0)
                panel.action(neighbors, panel.host.getString(R.string.previous_paragraph), v -> openParagraph(session.paragraph - 1));
            if (session.paragraph + 1 < session.paragraphs.size())
                panel.action(neighbors, panel.host.getString(R.string.next_paragraph), v -> openParagraph(session.paragraph + 1));
            if (neighbors.getChildCount() > 0) panel.body.addView(neighbors);
        }
        final int position = session.offset < 0 ? session.readingPosition : 0;
        panel.scroll.post(() -> panel.scroll.scrollTo(0, position));
    }

    private void wordEntry(String output, boolean examples) {
        TextView entry = panel.text(output, 16, false);
        entry.setLineSpacing(panel.dp(4), 1);
        panel.bindLookupColors(colors -> {
            SpannableString styled = new SpannableString(output);
            java.util.regex.Matcher labels = (examples ? EXAMPLE_LABEL : WORD_LABEL).matcher(output);
            while (labels.find()) {
                styled.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        labels.start(), labels.end(), 0);
                styled.setSpan(new android.text.style.ForegroundColorSpan(colors.primary),
                        labels.start(), labels.end(), 0);
            }
            entry.setText(styled);
        });
    }

    private void accentLabel(String value, int size) {
        TextView label = panel.text(value, size, true);
        panel.bindLookupColors(colors -> label.setTextColor(colors.primary));
    }

    private void drawCorrection() {
        audio.stop();
        panel.clearLookupContent();
        session.previewView = null;
        OcrCorrection lines = session.currentLines();
        boolean[] checked = session.checked;
        panel.readingBack.setVisibility(View.VISIBLE);
        panel.readingBack.setText(R.string.cancel);
        panel.readingBack.setContentDescription(panel.host.getString(R.string.cancel));
        panel.readingBack.setOnClickListener(v -> backToReading());
        TextView hint = panel.text(panel.host.getString(R.string.adjust_hint), 14, false);
        panel.bindLookupColors(colors -> hint.setTextColor(colors.muted));
        for (int i = 0; i < lines.lines.length; i++) {
            final int index = i;
            android.widget.CheckBox row = new android.widget.CheckBox(panel.host);
            row.setText(lines.lines[i]);
            row.setTextSize(16);
            row.setMinHeight(panel.dp(48));
            row.setPaddingRelative(panel.dp(6), panel.dp(6), panel.dp(8), panel.dp(6));
            row.setChecked(checked[i]);
            panel.bindLookupColors(colors -> {
                row.setButtonTintList(ColorStateList.valueOf(colors.primary));
                row.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{colors.onPrimaryContainer, colors.ink}));
                android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
                background.addState(new int[]{android.R.attr.state_checked}, colors.interactive(colors.primaryContainer, 12));
                background.addState(new int[0], colors.interactive(android.graphics.Color.TRANSPARENT, 12));
                row.setBackground(background);
            });
            row.setOnCheckedChangeListener((v, on) -> {
                checked[index] = on;
                hint.setText(R.string.adjust_hint);
            });
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
            layout.topMargin = panel.dp(lines.breaks[i] ? 12 : 3);
            panel.body.addView(row, layout);
        }
        LinearLayout tools = panel.lookupTools();
        panel.lookupTool(tools, R.string.apply_translate, v -> {
            String updated = lines.text(checked);
            if (Completion.blank(updated) || updated.length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH) {
                hint.setText(R.string.edit_length);
                panel.scroll.smoothScrollTo(0, 0);
                return;
            }
            session.checked = null;
            applyText(updated, lines.applied(checked));
        });
        panel.lookupTool(tools, R.string.edit_original, v -> {
            session.draft = lines.text(checked);
            drawEditor();
        });
        addRepick();
        panel.scroll.post(() -> panel.scroll.scrollTo(0, 0));
    }

    private void addRepick() {
        if (reselect != null) panel.action(panel.host.getString(R.string.pick_elsewhere), v -> {
            v.setEnabled(false);
            session.cancel();
            reselect.run();
        });
    }

    private void applyText(String updated, OcrCorrection lines) {
        if (updated.equals(session.selection.text)) {
            draw();
            return;
        }
        if (session.currentLines() != null) session.correction = lines;
        session.paragraphs.set(session.paragraph, updated);
        session.awaitingConfirmation = false;
        openParagraph(session.paragraph);
    }

    private void drawEditor() {
        audio.stop();
        panel.clearLookupContent();
        panel.readingBack.setVisibility(View.GONE);
        panel.text(panel.host.getString(R.string.edit_original), 16, true);
        EditText editor = new EditText(panel.host);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editor.setMinLines(3);
        editor.setMaxLines(8);
        editor.setText(session.draft);
        panel.bindLookupColors(colors -> {
            editor.setTextColor(colors.ink);
            editor.setHighlightColor(colors.primaryContainer);
            editor.setBackgroundTintList(ColorStateList.valueOf(colors.primary));
            if (Build.VERSION.SDK_INT >= 29) {
                Drawable cursor = editor.getTextCursorDrawable();
                if (cursor != null) {
                    cursor = cursor.mutate();
                    cursor.setTint(colors.primary);
                    editor.setTextCursorDrawable(cursor);
                }
            }
        });
        Session editing = session;
        editor.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (editing.draft != null) editing.draft = s.toString();
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        panel.body.addView(editor);
        LinearLayout actions = new LinearLayout(panel.host);
        panel.body.addView(actions);
        panel.action(actions, panel.host.getString(R.string.cancel), v -> backToReading());
        panel.action(actions, panel.host.getString(R.string.apply_translate), v -> {
            String updated = editor.getText().toString().trim();
            if (Completion.blank(updated) || updated.length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH) {
                editor.setError(panel.host.getString(R.string.edit_length));
                return;
            }
            closeEditor();
            OcrCorrection lines = session.currentLines();
            if (session.checked != null && updated.equals(lines.text(session.checked)))
                lines = lines.applied(session.checked);
            else lines = null;
            session.checked = null;
            applyText(updated, lines);
        });
        if (session.checked == null) addRepick();
        panel.scroll.post(() -> panel.scroll.scrollTo(0, 0));
    }

    private void closeEditor() {
        android.view.inputmethod.InputMethodManager keyboard =
                panel.host.getSystemService(android.view.inputmethod.InputMethodManager.class);
        keyboard.hideSoftInputFromWindow(panel.body.getWindowToken(), 0);
        session.draft = null;
    }

    private void openParagraph(int position) {
        session.paragraph = position;
        session.selection = new Selection(session.paragraphs.get(position));
        session.detectedSource = null;
        session.singleWordPassage = false;
        session.offset = session.selection.singleWord;
        session.study = false;
        session.readingPosition = 0;
        session.retryAfterTruncation = false;
        session.useDefaultPreference = false;
        session.results.clear();
        fetch();
    }

    void reattach(Session retained) {
        session = retained;
        session.view = this;
        if (session.resumeAccount) {
            session.resumeAccount = false;
            session.loadAccount();
            return;
        }
        if (session.draft != null) drawEditor();
        else if (session.checked != null) drawCorrection();
        else draw();
    }

    boolean backToReading() {
        if (session != null && session.draft != null) {
            closeEditor();
            if (session.checked != null) drawCorrection();
            else draw();
            return true;
        }
        if (session != null && session.checked != null) {
            session.checked = null;
            draw();
            return true;
        }
        if (session != null && session.study) {
            session.cancel();
            session.study = false;
            session.retryAfterTruncation = false;
            session.error = null;
            if (session.results.containsKey(session.resultKey())) draw();
            else fetch();
            return true;
        }
        if (session == null || session.offset < 0
                || (session.selection.singleWord >= 0 && !session.singleWordPassage)) return false;
        select(-1, false);
        return true;
    }

    void settingsChanged() {
        if (session != null) {
            boolean google = GoogleOffline.selected(panel.host);
            if (session.google != google) session.study = false;
            session.google = google;
            session.useDefaultPreference = false;
            session.results.clear();
            fetch();
        }
    }

    void stopAudio() { audio.pause(); }

    void detach(boolean cancel) {
        audio.stop();
        if (session != null) {
            session.view = null;
            session.previewView = null;
            if (cancel) session.cancel();
        }
    }
}
