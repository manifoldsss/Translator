package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

final class BackupSettings {
    private final Activity host;
    private final AppUi ui;
    private final Panel panel;
    private final SharedPreferences prefs;
    interface Changed { void apply(Account promoted); }
    private final Changed changed;

    BackupSettings(Activity host, AppUi ui, Panel panel, Changed changed) {
        this.host = host;
        this.ui = ui;
        this.panel = panel;
        this.changed = changed;
        prefs = Account.prefs(host);
    }

    private int generation;
    private boolean saving;

    private boolean alive() { return !host.isDestroyed() && !host.isFinishing(); }

    void render() {
        int version = ++generation;
        android.content.Context context = host.getApplicationContext();
        Account.IO.execute(() -> {
            Account primary = null;
            List<Account> accounts = null;
            try { primary = Account.load(context); }
            catch (Exception ignored) { }
            try { accounts = BackupPlan.accounts(context); }
            catch (Exception ignored) { }
            Account main = primary;
            List<Account> entries = accounts;
            host.runOnUiThread(() -> {
                if (alive() && version == generation) display(main, entries);
            });
        });
    }

    private void display(Account primary, List<Account> entries) {
        panel.body.removeAllViews();
        ui.section(panel.body, R.string.backup_main, 0);
        panel.text(primary == null ? host.getString(R.string.chat_not_ready)
                : BackupPlan.label(host, primary), 16, true);
        long until = BackupPlan.pausedUntil(host, primary);
        if (until != 0) {
            panel.text(prefs.getBoolean(BackupPlan.RESTORE, true)
                    ? host.getString(R.string.backup_next, java.text.DateFormat.getDateTimeInstance(
                            java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new Date(until)))
                    : host.getString(R.string.backup_paused), 14, false);
            panel.action(host.getString(R.string.backup_resume), v -> {
                BackupPlan.resume(host);
                changed.apply(null);
                render();
            });
            if (primary.chatSession != null)
                panel.action(host.getString(R.string.chat_usage), v -> ChatGptSettings.openUsage(host));
        }
        LinearLayout options = ui.group(panel.body, R.string.ui_master, 18);
        toggle(options, R.string.backup_enabled, R.string.backup_help, BackupPlan.ENABLED, false);
        if (BackupPlan.enabled(host))
            toggle(options, R.string.backup_auto, R.string.backup_delay, BackupPlan.RESTORE, true);
        ui.section(panel.body, R.string.backup_apis, 18);
        panel.text(host.getString(R.string.backup_cost), 14, false);
        if (entries != null) {
            for (int i = 0; i < entries.size(); i++) {
                Account item = entries.get(i);
                int index = i;
                String detail = BackupPlan.same(item, primary) ? host.getString(R.string.backup_duplicate)
                        : item.base;
                ui.row(panel.body, (i + 1) + ". " + item.model, detail, v -> options(entries, index));
            }
            if (prefs.contains("secret")) {
                panel.action(host.getString(R.string.backup_import), v -> {
                    int version = generation;
                    android.content.Context context = host.getApplicationContext();
                    Account.IO.execute(() -> {
                        Account loaded = null;
                        try { loaded = Account.loadApi(context); }
                        catch (Exception ignored) { }
                        Account current = loaded;
                        host.runOnUiThread(() -> {
                            if (!alive() || version != generation || !panel.body.isShown()) return;
                            if (current != null) edit(entries, -1, current);
                            else error();
                        });
                    });
                });
            }
            panel.action(host.getString(R.string.backup_add), v -> edit(entries, -1, null));
        } else {
            panel.text(host.getString(R.string.backup_error), 14, false);
            panel.action(host.getString(R.string.backup_clear), v -> new AlertDialog.Builder(host)
                    .setMessage(R.string.backup_clear_confirm).setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete, (d, i) -> persist(Collections.emptyList())).show());
        }
        toggle(ui.group(panel.body, R.string.offline_engine, 20), R.string.backup_google,
                R.string.backup_google_help, BackupPlan.OFFLINE, true);
    }

    private void toggle(LinearLayout group, int title, int help, String key, boolean initial) {
        Switch control = ui.toggle(group, title, help, prefs.getBoolean(key, initial));
        control.setOnClickListener(v -> {
            boolean value = control.isChecked();
            if (value && key.equals(BackupPlan.ENABLED)) {
                control.setChecked(false);
                new AlertDialog.Builder(host).setTitle(R.string.backup_enabled)
                        .setMessage(R.string.backup_consent).setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.backup_enable, (d, which) -> update(key, true)).show();
            } else update(key, value);
        });
    }

    private void update(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
        if (key.equals(BackupPlan.ENABLED) && !value) BackupPlan.resume(host);
        changed.apply(null);
        render();
    }

    private void options(List<Account> entries, int index) {
        Account item = entries.get(index);
        List<Integer> choices = new ArrayList<>();
        if (index > 0) choices.add(R.string.backup_up);
        if (index + 1 < entries.size()) choices.add(R.string.backup_down);
        choices.add(R.string.backup_edit);
        choices.add(R.string.backup_promote);
        choices.add(R.string.delete);
        String[] labels = new String[choices.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = host.getString(choices.get(i));
        new AlertDialog.Builder(host).setTitle(BackupPlan.label(host, item)).setItems(labels, (d, which) -> {
            int action = choices.get(which);
            if (action == R.string.backup_edit) edit(entries, index, item);
            else if (action == R.string.backup_promote) {
                new AlertDialog.Builder(host).setMessage(R.string.backup_replace)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.backup_promote, (dialog, i) -> {
                            write(null, item, null);
                        }).show();
            } else if (action == R.string.delete) {
                new AlertDialog.Builder(host).setMessage(R.string.backup_remove)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.delete, (dialog, i) -> {
                            entries.remove(index);
                            persist(entries);
                        }).show();
            } else {
                Collections.swap(entries, index, index + (action == R.string.backup_up ? -1 : 1));
                persist(entries);
            }
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private EditText field(LinearLayout parent, String title, String value, int variation) {
        ui.add(parent, ui.text(title, 14, ui.muted, false), 10);
        EditText input = new EditText(host);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        input.setSaveEnabled(false);
        input.setText(value);
        parent.addView(input);
        return input;
    }

    private void edit(List<Account> entries, int index, Account old) {
        LinearLayout fields = ui.column();
        fields.setPadding(ui.dp(24), ui.dp(4), ui.dp(24), ui.dp(8));
        EditText base = field(fields, host.getString(R.string.api_base), old == null ? "" : old.base,
                InputType.TYPE_TEXT_VARIATION_URI);
        EditText model = field(fields, host.getString(R.string.model_name), old == null ? "" : old.model,
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText key = field(fields, "API Key", "", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setHint(old == null ? R.string.key_hint : R.string.key_saved);
        ui.add(fields, ui.text(host.getText(R.string.backup_cost), 14, ui.muted, false), 12);
        ScrollView scroll = new ScrollView(host);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(index < 0 ? R.string.backup_add : R.string.backup_edit)
                .setView(scroll).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url;
            try { url = Account.normalizeBase(base.getText().toString()); }
            catch (IllegalArgumentException e) { base.setError(host.getString(R.string.invalid_url)); return; }
            String name = model.getText().toString().trim();
            if (name.isEmpty()) { model.setError(host.getString(R.string.missing_model)); return; }
            String token = key.getText().toString().trim();
            if (token.isEmpty() && old != null && url.equals(old.base)) token = old.token;
            if (token.isEmpty()) { key.setError(host.getString(R.string.missing_key)); return; }
            Account entry = new Account(url, name, token);
            for (int i = 0; i < entries.size(); i++) {
                if (i != index && BackupPlan.same(entry, entries.get(i))) {
                    model.setError(host.getString(R.string.backup_exists));
                    return;
                }
            }
            List<Account> updated = new ArrayList<>(entries);
            if (index < 0) updated.add(entry);
            else updated.set(index, entry);
            write(updated, null, dialog);
        });
    }

    private void persist(List<Account> entries) { write(entries, null, null); }

    private void write(List<Account> entries, Account promoted, AlertDialog dialog) {
        if (saving) return;
        saving = true;
        generation++;
        if (dialog != null) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        android.content.Context context = host.getApplicationContext();
        List<Account> snapshot = entries == null ? null : new ArrayList<>(entries);
        Account.IO.execute(() -> {
            boolean success = false;
            try {
                if (promoted == null) BackupPlan.save(context, snapshot);
                else {
                    promoted.save(context);
                    BackupPlan.resume(context);
                }
                success = true;
            } catch (Exception ignored) { }
            boolean saved = success;
            host.runOnUiThread(() -> {
                if (!alive()) return;
                saving = false;
                if (dialog != null && dialog.isShowing()) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    if (saved) dialog.dismiss();
                }
                if (saved) changed.apply(promoted);
                else error();
                render();
            });
        });
    }

    private void error() { Toast.makeText(host, R.string.backup_error, Toast.LENGTH_LONG).show(); }
}
