package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Checkable;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;
import java.util.LinkedHashMap;

final class ChatGptSettings {
    private final Activity host;
    private final SharedPreferences prefs;
    private final TextView current, status, identity, effortNote;
    private final Button login, models, logout, cancel;
    private final Runnable saved;
    private volatile ChatGptLogin pending;
    private volatile boolean destroyed;
    private volatile boolean cancelled;
    private boolean busy;

    ChatGptSettings(Activity host, AppUi ui, Panel panel, Runnable saved) {
        this.host = host;
        this.saved = saved;
        prefs = Account.prefs(host);
        current = panel.text("", 15, true);
        effortNote = panel.text("", 14, false);
        LinearLayout card = ui.column();
        card.setBackground(ui.shape(ui.container, 20));
        card.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        ui.add(panel.body, card, 16);
        card.addView(ui.text(host.getString(R.string.chat_help), 14, ui.ink, false));
        identity = ui.text("", 14, ui.ink, true);
        ui.add(card, identity, 8);
        status = ui.text("", 14, ui.ink, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(card, status, 8);
        login = ui.button(host.getText(R.string.chat_login), true, v -> signIn());
        models = ui.button(host.getText(R.string.chat_models), true, v -> chooseModel());
        logout = ui.button(host.getText(R.string.chat_logout), false, v -> disconnect());
        cancel = ui.button(host.getText(R.string.cancel), false, v -> {
            ChatGptLogin attempt = pending;
            if (attempt != null) {
                cancelled = true;
                attempt.close();
            }
        });
        for (Button b : new Button[]{login, models, cancel, logout}) ui.add(card, b, 8);
        ui.add(card, ui.button(host.getText(R.string.chat_usage), false, v -> openUsage(host)), 8);
        refresh();
    }

    static void openUsage(Activity host) {
        try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ChatGpt.USAGE))); }
        catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(host, ChatGpt.USAGE, Toast.LENGTH_LONG).show();
        }
    }

    void refresh() {
        boolean connected = ChatGpt.connected(host);
        String hint = prefs.getString("chat_hint", "");
        identity.setText(hint);
        identity.setVisibility(connected && !hint.isEmpty() ? View.VISIBLE : View.GONE);
        String label = ChatGpt.active(host)
                ? Account.text(prefs, "chat_label", "").isEmpty() ? host.getString(R.string.chat_not_ready)
                : "ChatGPT · " + Account.text(prefs, "chat_label", "")
                : prefs.contains("secret") ? "API · " + Account.text(prefs, "model", "") : host.getString(R.string.chat_not_ready);
        current.setText(host.getString(R.string.chat_current, label));
        String minimum = ChatGptModel.forSlug(Account.text(prefs, "chat_model", "")).effort(false);
        boolean showEffort = connected && ChatGpt.active(host) && minimum != null;
        effortNote.setVisibility(showEffort ? View.VISIBLE : View.GONE);
        if (showEffort) effortNote.setText("none".equals(minimum)
                ? R.string.chat_effort_fast : R.string.chat_effort_low);
        login.setVisibility(!busy && !connected ? View.VISIBLE : View.GONE);
        models.setVisibility(!busy && connected ? View.VISIBLE : View.GONE);
        logout.setVisibility(!busy && connected ? View.VISIBLE : View.GONE);
        cancel.setVisibility(busy && pending != null ? View.VISIBLE : View.GONE);
        status.setVisibility(status.length() == 0 ? View.GONE : View.VISIBLE);
    }

    void destroy() {
        destroyed = true;
        ChatGptLogin attempt = pending;
        if (attempt != null) attempt.close();
    }

    private void state(boolean busy, int message) {
        this.busy = busy;
        status.setText(message == 0 ? "" : host.getString(message));
        refresh();
    }

    private interface Job { Runnable run() throws Exception; }

    private void run(int message, Job work) {
        if (busy) return;
        cancelled = false;
        state(true, message);
        new Thread(() -> {
            try {
                Runnable done = work.run();
                host.runOnUiThread(() -> {
                    if (destroyed || host.isFinishing()) return;
                    state(false, 0);
                    done.run();
                });
            } catch (Exception e) {
                int error = cancelled ? 0 : e instanceof ChatGpt.Failure ? ((ChatGpt.Failure)e).message
                        : e instanceof SecurityException ? R.string.chat_identity : R.string.chat_failed;
                host.runOnUiThread(() -> { if (!destroyed) state(false, error); });
            }
        }, "wordlens-chatgpt").start();
    }

    private void signIn() {
        if (!prefs.contains("chat_credentials")) { authorize(true); return; }
        new AlertDialog.Builder(host).setTitle(R.string.chat_login)
                .setItems(new String[]{host.getString(R.string.chat_resume), host.getString(R.string.chat_new)},
                        (d, index) -> authorize(index == 1)).setNegativeButton(R.string.cancel, null).show();
    }

    private void authorize(boolean fresh) {
        run(R.string.chat_wait, () -> {
            try (ChatGptLogin attempt = ChatGpt.start(host, fresh)) {
                pending = attempt;
                host.runOnUiThread(() -> {
                    if (destroyed || pending != attempt) { attempt.close(); return; }
                    refresh();
                    try {
                        host.startActivity(new Intent(Intent.ACTION_VIEW, attempt.url)
                                .addCategory(Intent.CATEGORY_BROWSABLE));
                    } catch (RuntimeException e) { attempt.close(); }
                });
                Uri response = attempt.awaitCallback(host.getString(R.string.chat_return));
                pending = null;
                if (destroyed || cancelled) throw new java.io.IOException();
                host.runOnUiThread(() -> { if (!destroyed) state(true, R.string.chat_verifying); });
                org.json.JSONObject record = attempt.exchange(response);
                if (destroyed || cancelled) throw new java.io.IOException();
                ChatGpt.connect(host, record);
                return this::chooseModel;
            } finally { pending = null; }
        });
    }

    // Keep the indicator outside the text. Reapplying a CheckedTextView's measured padding
    // during recycling can reserve the check mark's width again on every bind.
    static final class ModelRow extends LinearLayout implements Checkable {
        final TextView name, hint;
        private final RadioButton indicator;

        ModelRow(AppUi ui) {
            super(ui.context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(ui.dp(52));
            setPaddingRelative(ui.dp(22), ui.dp(10), ui.dp(16), ui.dp(10));
            LinearLayout text = ui.column();
            name = ui.text("", 16, ui.ink, false);
            name.setTextDirection(View.TEXT_DIRECTION_LTR);
            hint = ui.text("", 13, ui.primary, false);
            text.addView(name);
            ui.add(text, hint, 2);
            addView(text, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            indicator = new RadioButton(ui.context);
            indicator.setButtonTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ui.primary, ui.muted}));
            indicator.setClickable(false);
            indicator.setFocusable(false);
            indicator.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams mark = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            mark.setMarginStart(ui.dp(12));
            addView(indicator, mark);
        }

        void bind(String label, int hintId) {
            name.setText(label);
            hint.setText(hintId == 0 ? "" : getContext().getText(hintId));
            hint.setVisibility(hintId == 0 ? GONE : VISIBLE);
        }

        @Override public boolean isChecked() { return indicator.isChecked(); }
        @Override public void setChecked(boolean checked) { indicator.setChecked(checked); }
        @Override public void toggle() { setChecked(!isChecked()); }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(RadioButton.class.getName());
            info.setCheckable(true);
            info.setChecked(isChecked());
        }
    }

    static ArrayAdapter<String> modelRows(Context context, String[] slugs, String[] labels) {
        AppUi ui = new AppUi(context);
        return new ArrayAdapter<String>(context, 0, labels) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                ModelRow row = recycled instanceof ModelRow ? (ModelRow) recycled : new ModelRow(ui);
                row.bind(labels[position], ChatGptModel.forSlug(slugs[position]).hint);
                return row;
            }
        };
    }

    private void chooseModel() {
        String session = prefs.getString("chat_session", null);
        run(R.string.chat_loading, () -> {
            LinkedHashMap<String, String> catalog = ChatGpt.models(host, session);
            String[] slugs = catalog.keySet().toArray(new String[0]);
            String[] labels = catalog.values().toArray(new String[0]);
            return () -> {
                int selected = java.util.Arrays.asList(slugs).indexOf(Account.text(prefs, "chat_model", ""));
                int mode = host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
                AlertDialog.Builder builder = new AlertDialog.Builder(host, mode == Configuration.UI_MODE_NIGHT_YES
                        ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
                builder.setTitle(R.string.chat_models)
                        .setSingleChoiceItems(modelRows(builder.getContext(), slugs, labels), selected, (dialog, i) -> {
                            dialog.dismiss();
                            if (session == null || !session.equals(prefs.getString("chat_session", null))) return;
                            prefs.edit().putBoolean("use_chatgpt", true).putString("chat_model", slugs[i])
                                    .putString("chat_label", labels[i]).apply();
                            state(false, GoogleOffline.selected(host) ? R.string.chat_offline : R.string.chat_enabled);
                            saved.run();
                        }).setNegativeButton(R.string.cancel, null).show();
            };
        });
    }

    private void disconnect() {
        new AlertDialog.Builder(host).setMessage(R.string.chat_logout_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.chat_logout, (dialog, which) -> run(R.string.chat_signing_out, () -> {
                    boolean revoked = ChatGpt.disconnect(host);
                    return () -> state(false, revoked ? R.string.chat_signed_out : R.string.chat_revoke_failed);
                })).show();
    }

    void apiSaved() {
        if (!busy) state(false, 0);
        else refresh();
    }
}
