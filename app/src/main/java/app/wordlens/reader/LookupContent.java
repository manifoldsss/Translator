package app.wordlens.reader;

import android.os.Handler;
import android.os.Looper;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

final class LookupContent {
    private final Panel panel;
    private final Runnable openSettings;
    Session session;

    LookupContent(Panel panel, Runnable openSettings) {
        this.panel = panel;
        this.openSettings = openSettings;
    }

    // Keep only this popup's results in memory. Rotation reattaches the view to the same request.
    static final class Session {
        Selection selection;
        final List<String> paragraphs;
        final HashMap<String, String> results = new HashMap<>();
        final Handler main = new Handler(Looper.getMainLooper());
        LookupContent view;
        Object pending;
        boolean google;
        boolean awaitingConfirmation;
        boolean retryAfterTruncation;
        TranslationLanguages languages;
        String error;
        int offset;
        boolean study;
        int readingPosition;
        int paragraph;
        String draft;

        Session(List<String> paragraphs, int paragraph) {
            this.paragraphs = new ArrayList<>(paragraphs);
            this.paragraph = paragraph;
            selection = new Selection(paragraphs.get(paragraph));
            offset = selection.singleWord;
        }

        // 末尾带提示词版本：改 prompt 后旧的缓存结果自动失效
        String key() { return offset + "/" + (study ? "study" : "brief") + (google ? "/v4" : "/v5"); }
        String resultKey() { return (google ? "google/" : "llm/") + key(); }

        void cancel() {
            if (pending instanceof Completion) ((Completion) pending).cancel();
            pending = null;
        }

        void fetch(Account account) {
            cancel();
            error = null;
            String key = key(), resultKey = resultKey();
            if (results.containsKey(resultKey)) { view.draw(); return; }
            int start = offset;
            Selection selection = this.selection;
            boolean detailed = study;
            boolean retryLonger = retryAfterTruncation;
            TranslationLanguages languagePair = languages;
            Completion request = google ? null : new Completion();
            Object job = google ? new Object() : request;
            String base = google ? GoogleOffline.CACHE_ID : account.base;
            String model = google ? GoogleOffline.NAME : account.model;
            Journal journal = Journal.get(view.panel.host);
            pending = job;
            view.draw();
            android.content.Context context = view.panel.host;
            new Thread(() -> {
                String answer = null, problem = null;
                boolean truncated = false;
                try {
                    String source = languagePair.identifySource(context, selection.text);
                    String target = languagePair.target;
                    String cacheKey = key + "/" + source + "/" + target;
                    answer = journal.cached(base, model, selection.text, cacheKey);
                    if (answer == null) {
                        answer = request == null
                                ? GoogleOffline.translate(context, start < 0 ? selection.text : selection.wordAt(start), source, target)
                                : request.run(context, account, selection, start, detailed, source, target, retryLonger);
                        if (answer == null || answer.trim().isEmpty()) {
                            answer = null;
                            problem = context.getString(R.string.empty_result);
                        } else {
                            journal.save(base, model, selection.text, cacheKey, answer, request);
                        }
                    }
                }
                catch (Completion.TruncatedResponse e) {
                    truncated = true;
                    problem = e.getMessage();
                    try { journal.recordUsage(base, model, request); }
                    catch (android.database.SQLException ignored) { }
                }
                catch (Completion.ServiceError e) { problem = e.getMessage(); }
                catch (org.json.JSONException e) { problem = context.getString(R.string.incompatible_response); }
                catch (Exception e) {
                    problem = request == null ? context.getString(R.string.offline_failed)
                            : context.getString(R.string.network_failed);
                }
                final String value = answer, failure = problem;
                final boolean wasTruncated = truncated;
                main.post(() -> {
                    if (pending != job) return;
                    pending = null;
                    if (value != null) results.put(resultKey, value);
                    error = failure;
                    retryAfterTruncation = wasTruncated;
                    if (view != null && draft == null) view.draw();
                });
            }, "wordlens-translation").start();
        }
    }

    final void showMessage(String message) {
        panel.body.removeAllViews();
        panel.text(message, 16, false);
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
        String text = paragraphs.get(position);
        if (text.isEmpty() || text.length() > 6000) {
            showMessage(text.isEmpty() ? panel.host.getString(R.string.select_text_first) : panel.host.getString(R.string.selection_long));
            return;
        }
        session = new Session(paragraphs, position);
        session.google = GoogleOffline.selected(panel.host);
        session.languages = TranslationLanguages.load(panel.host);
        session.view = this;
        session.awaitingConfirmation = confirm;
        if (confirm) draw();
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
            session.study = false;
        }
        session.languages = languages;
        if (session.google) {
            session.fetch(null);
            return;
        }
        try {
            Account account = Account.load(panel.host);
            if (account != null) { session.fetch(account); return; }
            session.error = panel.host.getString(R.string.configure_llm);
        } catch (Exception e) { session.error = panel.host.getString(R.string.config_unreadable); }
        session.cancel();
        draw();
    }

    private void select(int offset, boolean study) {
        if (session.offset < 0 && offset >= 0) session.readingPosition = panel.scroll.getScrollY();
        session.offset = offset;
        session.study = study;
        session.retryAfterTruncation = false;
        fetch();
    }

    private void draw() {
        panel.body.removeAllViews();
        Selection sel = session.selection;
        if (session.awaitingConfirmation) {
            panel.readingBack.setVisibility(View.GONE);
            panel.text(panel.host.getString(session.google ? R.string.confirm_offline : R.string.confirm_llm), 14, true);
            panel.action(panel.host.getString(R.string.translate), v -> {
                session.awaitingConfirmation = false;
                fetch();
            });
            panel.text(sel.text, 18, false);
            return;
        }
        panel.readingBack.setVisibility(session.offset >= 0 && sel.singleWord < 0 ? View.VISIBLE : View.GONE);
        panel.readingBack.setOnClickListener(v -> backToReading());
        if (sel.singleWord < 0 && session.offset < 0) {
            panel.text(session.google ? panel.host.getString(R.string.original_translate_word) : panel.host.getString(R.string.original_lookup_word), 13, true).setTextColor(Panel.TEAL);
            TextView sentence = panel.text("", 18, false);
            SpannableString linked = new SpannableString(sel.text);
            for (int[] word : sel.words) {
                final int start = word[0];
                linked.setSpan(new ClickableSpan() {
                    @Override public void onClick(View v) { select(start, false); }
                    @Override public void updateDrawState(TextPaint paint) {
                        paint.setColor(start == session.offset ? Panel.TEAL : Panel.INK);
                        paint.setFakeBoldText(start == session.offset);
                        paint.setUnderlineText(start == session.offset);
                    }
                }, start, word[1], 0);
            }
            sentence.setText(linked);
            sentence.setMovementMethod(LinkMovementMethod.getInstance());
        }
        if (session.offset < 0) {
            panel.text(panel.host.getString(R.string.translation_heading, TranslationLanguages.name(panel.host, session.languages.target)), 14, true)
                    .setTextColor(Panel.TEAL);
        } else {
            panel.text(sel.wordAt(session.offset), 23, true);
        }
        if (sel.singleWord >= 0 && !session.google)
            panel.text(panel.host.getString(R.string.word_without_context), 12, false).setTextColor(0xff596d62);
        if (session.study) panel.text(panel.host.getString(R.string.study), 16, true);
        String output = session.results.get(session.resultKey());
        if (output == null && session.error == null && session.pending != null) {
            int message = session.google ? R.string.offline_working
                    : session.study ? R.string.study_working : R.string.looking_up;
            LinearLayout waiting = new LinearLayout(panel.host);
            waiting.setGravity(Gravity.CENTER_VERTICAL);
            waiting.setPadding(0, panel.dp(6), 0, panel.dp(5));
            ProgressBar progress = new ProgressBar(panel.host, null, android.R.attr.progressBarStyleSmall);
            progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            waiting.addView(progress, new LinearLayout.LayoutParams(panel.dp(18), panel.dp(18)));
            TextView status = new TextView(panel.host);
            status.setText(message);
            status.setTextSize(16);
            status.setTextColor(Panel.INK);
            status.setPaddingRelative(panel.dp(8), 0, 0, 0);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            waiting.addView(status);
            panel.body.addView(waiting);
        } else if (output != null || session.error != null) {
            panel.text(output != null ? output : session.error, 16, false);
        }
        if (session.google && output != null) GoogleOffline.showAttribution(panel.body);
        LinearLayout actions = new LinearLayout(panel.host);
        panel.body.addView(actions);
        if (session.error != null) {
            panel.action(actions,panel.host.getString(R.string.translation_settings), v -> openSettings.run());
            panel.action(actions,panel.host.getString(R.string.retry), v -> fetch());
        } else if (!session.google && session.offset >= 0 && output != null) {
            panel.action(actions,session.study ? panel.host.getString(R.string.brief_meaning) : panel.host.getString(R.string.study), v -> select(session.offset, !session.study));
        }
        if (session.offset >= 0 && output != null) {
            panel.action(actions, panel.host.getString(R.string.save_word), v -> {
                Journal.get(panel.host).favorite(sel.wordAt(session.offset), sel.text, session.offset, output,
                        session.google ? GoogleOffline.NAME : "LLM", session.languages.target);
                ((android.widget.Button) v).setText(panel.host.getString(R.string.word_saved));
            });
        }
        LinearLayout tools = new LinearLayout(panel.host);
        panel.body.addView(tools);
        if (session.offset < 0 || sel.singleWord >= 0) panel.action(tools, panel.host.getString(R.string.edit_original), v -> {
            session.draft = sel.text;
            drawEditor();
        });
        panel.action(tools, session.google ? panel.host.getString(R.string.use_llm) : panel.host.getString(R.string.use_google), v -> {
            session.google = !session.google;
            session.study = false;
            session.retryAfterTruncation = false;
            fetch();
        });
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

    private void drawEditor() {
        panel.body.removeAllViews();
        panel.readingBack.setVisibility(View.GONE);
        panel.text(panel.host.getString(R.string.edit_original), 16, true);
        EditText editor = new EditText(panel.host);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editor.setMinLines(3);
        editor.setMaxLines(8);
        editor.setText(session.draft);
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
        panel.action(actions, panel.host.getString(R.string.cancel), v -> { closeEditor(); draw(); });
        panel.action(actions, panel.host.getString(R.string.apply_translate), v -> {
            String updated = editor.getText().toString().trim();
            if (updated.isEmpty() || updated.length() > 6000) {
                editor.setError(panel.host.getString(R.string.edit_length));
                return;
            }
            closeEditor();
            session.paragraphs.set(session.paragraph, updated);
            openParagraph(session.paragraph);
        });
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
        session.offset = session.selection.singleWord;
        session.study = false;
        session.readingPosition = 0;
        session.retryAfterTruncation = false;
        session.results.clear();
        fetch();
    }

    void reattach(Session retained) {
        session = retained;
        session.view = this;
        if (session.draft == null) draw();
        else drawEditor();
    }

    boolean backToReading() {
        if (session != null && session.draft != null) { closeEditor(); draw(); return true; }
        if (session == null || session.offset < 0 || session.selection.singleWord >= 0) return false;
        select(-1, false);
        return true;
    }

    void settingsChanged() {
        if (session != null) {
            boolean google = GoogleOffline.selected(panel.host);
            if (session.google != google) session.study = false;
            session.google = google;
            session.results.clear();
            fetch();
        }
    }

    void detach(boolean cancel) {
        if (session != null) {
            session.view = null;
            if (cancel) session.cancel();
        }
    }
}
