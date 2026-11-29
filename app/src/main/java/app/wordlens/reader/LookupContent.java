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
import java.util.HashMap;
import java.util.regex.Matcher;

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
        final Selection selection;
        final HashMap<String, String> results = new HashMap<>();
        final Handler main = new Handler(Looper.getMainLooper());
        LookupContent view;
        Completion pending;
        String error;
        int offset;
        boolean study;
        int readingPosition;

        Session(String text) {
            selection = new Selection(text);
            offset = selection.singleWord;
        }

        // 末尾带提示词版本：改 prompt 后旧的缓存结果自动失效
        String key() { return offset + "/" + (study ? "study" : "brief") + "/v2"; }

        void cancel() {
            if (pending != null) pending.cancel();
            pending = null;
        }

        void fetch(Account account) {
            cancel();
            error = null;
            String key = key();
            if (results.containsKey(key)) { view.draw(); return; }
            int start = offset;
            boolean detailed = study;
            Completion request = new Completion();
            Journal journal = Journal.get(view.panel.host);
            pending = request;
            view.draw();
            new Thread(() -> {
                String answer = null, problem = null;
                try {
                    answer = journal.cached(account, selection.text, key);
                    if (answer == null) {
                        answer = request.run(account, selection, start, detailed);
                        journal.save(account, selection.text, key, answer, request.inputTokens, request.outputTokens);
                    }
                }
                catch (Completion.ServiceError e) { problem = e.getMessage(); }
                catch (org.json.JSONException e) { problem = "响应格式不兼容，请检查 Chat Completions 服务地址。"; }
                catch (Exception e) { problem = "未能完成请求，请检查网络或稍后重试。"; }
                final String value = answer, failure = problem;
                main.post(() -> {
                    if (pending != request) return;
                    pending = null;
                    if (value != null) results.put(key, value);
                    error = failure;
                    if (view != null) view.draw();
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
        if (text.isEmpty() || text.length() > 6000) {
            showMessage(text.isEmpty() ? "请从原应用选中文字后点「翻译」。" : "选区过长，请选择 6000 字符以内的片段。");
            return;
        }
        session = new Session(text);
        session.view = this;
        if (!interrupted) fetch();
        else {
            session.error = "上次翻译已中断，点重试可重新请求。";
            draw();
        }
    }

    private void fetch() {
        try {
            Account account = Account.load(panel.host);
            if (account != null) { session.fetch(account); return; }
            session.error = "请先配置翻译服务和自己的 API Key。";
        } catch (Exception e) { session.error = "无法读取服务配置，请重新保存 API Key。"; }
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
        panel.readingBack.setVisibility(session.offset >= 0 && sel.singleWord < 0 ? View.VISIBLE : View.GONE);
        panel.readingBack.setOnClickListener(v -> backToReading());
        if (sel.singleWord < 0 && session.offset < 0) {
            panel.text("原文 · 点词查义", 13, true).setTextColor(Panel.TEAL);
            TextView sentence = panel.text("", 18, false);
            SpannableString linked = new SpannableString(sel.text);
            Matcher matches = Selection.WORD.matcher(sel.text);
            while (matches.find()) {
                final int start = matches.start();
                linked.setSpan(new ClickableSpan() {
                    @Override public void onClick(View v) { select(start, false); }
                    @Override public void updateDrawState(TextPaint paint) {
                        paint.setColor(start == session.offset ? Panel.TEAL : Panel.INK);
                        paint.setFakeBoldText(start == session.offset);
                        paint.setUnderlineText(start == session.offset);
                    }
                }, start, matches.end(), 0);
            }
            sentence.setText(linked);
            sentence.setMovementMethod(LinkMovementMethod.getInstance());
        }
        panel.text(session.offset < 0 ? "中文译文" : sel.wordAt(session.offset), session.offset < 0 ? 14 : 23, true);
        if (sel.singleWord >= 0) panel.text("未获取到原句 · 常见释义", 12, false).setTextColor(0xff596d62);
        if (session.study) panel.text("详细学习", 16, true);
        String output = session.results.get(session.key());
        panel.text(output != null ? output : session.error != null ? session.error : "正在查询…", 16, false);
        LinearLayout actions = new LinearLayout(panel.host);
        panel.body.addView(actions);
        if (session.error != null) {
            panel.action(actions,"翻译设置", v -> openSettings.run());
            panel.action(actions,"重试", v -> fetch());
        } else if (session.offset >= 0 && output != null) {
            panel.action(actions,session.study ? "简明释义" : "详细学习", v -> select(session.offset, !session.study));
        }
        final int position = session.offset < 0 ? session.readingPosition : 0;
        panel.scroll.post(() -> panel.scroll.scrollTo(0, position));
    }

    void reattach(Session retained) {
        session = retained;
        session.view = this;
        draw();
    }

    boolean backToReading() {
        if (session == null || session.offset < 0 || session.selection.singleWord >= 0) return false;
        select(-1, false);
        return true;
    }

    void settingsChanged() {
        if (session != null) { session.results.clear(); fetch(); }
    }

    void detach(boolean cancel) {
        if (session != null) {
            session.view = null;
            if (cancel) session.cancel();
        }
    }
}
