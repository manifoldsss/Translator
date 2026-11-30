package app.wordlens.reader;

import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.LinearLayout;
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
        String key() { return offset + "/" + (study ? "study" : "brief") + "/v4"; }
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
            TranslationLanguages languagePair = languages;
            Completion request = google ? null : new Completion();
            Object job = google ? new Object() : request;
            String base = google ? GoogleOffline.CACHE_ID : account.base;
            String model = google ? GoogleOffline.NAME : account.model;
            Journal journal = Journal.get(view.panel.host);
            pending = job;
            view.draw();
            new Thread(() -> {
                String answer = null, problem = null;
                try {
                    String source = languagePair.identifySource(selection.text);
                    String target = languagePair.target;
                    String cacheKey = key + "/" + source + "/" + target;
                    answer = journal.cached(base, model, selection.text, cacheKey);
                    if (answer == null) {
                        answer = request == null
                                ? GoogleOffline.translate(start < 0 ? selection.text : selection.wordAt(start), source, target)
                                : request.run(account, selection, start, detailed, source, target);
                        if (answer == null || answer.trim().isEmpty()) {
                            answer = null;
                            problem = "翻译结果为空，请重试。";
                        } else {
                            journal.save(base, model, selection.text, cacheKey, answer, request);
                        }
                    }
                }
                catch (Completion.ServiceError e) { problem = e.getMessage(); }
                catch (org.json.JSONException e) { problem = "响应格式不兼容，请检查 Chat Completions 服务地址。"; }
                catch (Exception e) {
                    problem = request == null ? "Google 离线翻译未完成。请检查语言包状态，或重试。"
                            : "未能完成请求，请检查网络或稍后重试。";
                }
                final String value = answer, failure = problem;
                main.post(() -> {
                    if (pending != job) return;
                    pending = null;
                    if (value != null) results.put(resultKey, value);
                    error = failure;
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

    void begin(List<String> paragraphs, int position, boolean interrupted) {
        String text = paragraphs.get(position);
        if (text.isEmpty() || text.length() > 6000) {
            showMessage(text.isEmpty() ? "请从原应用选中文字后点「翻译」。" : "选区过长，请选择 6000 字符以内的片段。");
            return;
        }
        session = new Session(paragraphs, position);
        session.google = GoogleOffline.selected(panel.host);
        session.languages = TranslationLanguages.load(panel.host);
        session.view = this;
        if (!interrupted) fetch();
        else {
            session.error = "上次翻译已中断，点重试可重新请求。";
            draw();
        }
    }

    private void fetch() {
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
            session.error = "请先配置翻译服务和自己的 API Key。";
        } catch (Exception e) { session.error = "无法读取服务配置，请重新保存 API Key。"; }
        session.cancel();
        draw();
    }

    private void select(int offset, boolean study) {
        if (session.offset < 0 && offset >= 0) session.readingPosition = panel.scroll.getScrollY();
        session.offset = offset;
        session.study = study;
        fetch();
    }

    private void draw() {
        panel.body.removeAllViews();
        Selection sel = session.selection;
        panel.engineLabel.setText(session.google ? GoogleOffline.NAME : "LLM");
        panel.readingBack.setVisibility(session.offset >= 0 && sel.singleWord < 0 ? View.VISIBLE : View.GONE);
        panel.readingBack.setOnClickListener(v -> backToReading());
        if (sel.singleWord < 0 && session.offset < 0) {
            panel.text(session.google ? "原文 · 点词翻译" : "原文 · 点词查义", 13, true).setTextColor(Panel.TEAL);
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
            panel.text(TranslationLanguages.name(session.languages.target) + "译文", 14, true)
                    .setTextColor(Panel.TEAL);
        } else {
            panel.text(sel.wordAt(session.offset), 23, true);
        }
        if (sel.singleWord >= 0 && !session.google)
            panel.text("未获取到原句 · 常见释义", 12, false).setTextColor(0xff596d62);
        if (session.study) panel.text("详细学习", 16, true);
        String output = session.results.get(session.resultKey());
        String loading = session.google ? "正在离线翻译…" : "正在查询…";
        panel.text(output != null ? output : session.error != null ? session.error : loading, 16, false);
        if (session.google && output != null) GoogleOffline.showAttribution(panel.body);
        LinearLayout actions = new LinearLayout(panel.host);
        panel.body.addView(actions);
        if (session.error != null) {
            panel.action(actions,"翻译设置", v -> openSettings.run());
            panel.action(actions,"重试", v -> fetch());
        } else if (!session.google && session.offset >= 0 && output != null) {
            panel.action(actions,session.study ? "简明释义" : "详细学习", v -> select(session.offset, !session.study));
        }
        if (session.offset >= 0 && output != null) {
            panel.action(actions, "收藏生词", v -> {
                Journal.get(panel.host).favorite(sel.wordAt(session.offset), sel.text, session.offset, output,
                        session.google ? GoogleOffline.NAME : "LLM", session.languages.target);
                ((android.widget.Button) v).setText("已收藏");
            });
        }
        LinearLayout tools = new LinearLayout(panel.host);
        panel.body.addView(tools);
        if (session.offset < 0 || sel.singleWord >= 0) panel.action(tools, "编辑原文", v -> {
            session.draft = sel.text;
            drawEditor();
        });
        panel.action(tools, session.google ? "用 LLM 重译" : "用 Google 重译", v -> {
            session.google = !session.google;
            session.study = false;
            fetch();
        });
        if (session.offset < 0) {
            LinearLayout neighbors = new LinearLayout(panel.host);
            if (session.paragraph > 0)
                panel.action(neighbors, "前一段", v -> openParagraph(session.paragraph - 1));
            if (session.paragraph + 1 < session.paragraphs.size())
                panel.action(neighbors, "后一段", v -> openParagraph(session.paragraph + 1));
            if (neighbors.getChildCount() > 0) panel.body.addView(neighbors);
        }
        final int position = session.offset < 0 ? session.readingPosition : 0;
        panel.scroll.post(() -> panel.scroll.scrollTo(0, position));
    }

    private void drawEditor() {
        panel.body.removeAllViews();
        panel.readingBack.setVisibility(View.GONE);
        panel.text("编辑原文", 16, true);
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
        panel.action(actions, "取消", v -> { closeEditor(); draw(); });
        panel.action(actions, "应用并翻译", v -> {
            String updated = editor.getText().toString().trim();
            if (updated.isEmpty() || updated.length() > 6000) {
                editor.setError("请输入 1 至 6000 个字符");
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
