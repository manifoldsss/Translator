package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest;
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState;
import com.google.android.gms.common.moduleinstall.InstallStatusListener;
import java.util.ArrayList;

public final class SettingsActivity extends Activity {
    private Panel panel;
    private EditText base, model, secret;
    private TextView status;
    private Button bubble;
    private Button pickerSettings;
    private final BroadcastReceiver bubbleState = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateBubble(); }
    };

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppLanguage.context(base));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(getString(R.string.settings_title));
        panel = new Panel(this);
        panel.action(getString(R.string.app_language) + " · " + appLanguageLabel(AppLanguage.selected(this)),
                v -> chooseAppLanguage());
        panel.action(getString(R.string.history_usage), v -> startActivity(new Intent(this, HistoryActivity.class)));
        panel.action(getString(R.string.favorites), v -> startActivity(new Intent(this, FavoritesActivity.class)));
        panel.text(getString(R.string.bubble_title), 22, true);
        panel.text(getString(R.string.bubble_help), 15, false);
        bubble = panel.action("", v -> toggleBubble());
        panel.text(getString(R.string.picker_heading), 20, true);
        panel.text(getString(R.string.picker_help), 15, false);
        pickerSettings = panel.action("", v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (ActivityNotFoundException e) { status.setText(getString(R.string.picker_find)); }
        });
        SharedPreferences p = Account.prefs(this);
        Switch ocrOnly = new Switch(this);
        ocrOnly.setText(R.string.picker_ocr_only);
        ocrOnly.setMinHeight(panel.dp(48));
        ocrOnly.setEnabled(Build.VERSION.SDK_INT >= 30);
        ocrOnly.setChecked(p.getBoolean(PassagePicker.OCR_ONLY, false));
        ocrOnly.setOnCheckedChangeListener((view, checked) ->
                p.edit().putBoolean(PassagePicker.OCR_ONLY, checked).apply());
        panel.body.addView(ocrOnly, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.text(getString(R.string.picker_ocr_only_help), 15, false);
        panel.text(getString(R.string.engine_heading), 25, true);
        RadioGroup engines = new RadioGroup(this);
        RadioButton llm = new RadioButton(this);
        llm.setId(104);
        llm.setText("LLM");
        RadioButton google = new RadioButton(this);
        google.setId(105);
        google.setText(getString(R.string.google_offline));
        engines.addView(llm);
        engines.addView(google);
        panel.body.addView(engines);
        engines.check(GoogleOffline.selected(this) ? google.getId() : llm.getId());
        engines.setOnCheckedChangeListener((group, id) -> {
            p.edit().putBoolean("google_offline", id == google.getId()).apply();
            if (getCallingActivity() != null) setResult(RESULT_OK);
        });
        panel.text(getString(R.string.packs_help), 15, false);
        TranslationLanguages languages = TranslationLanguages.load(this);
        languagePicker(p, getString(R.string.source_language), TranslationLanguages.SOURCE, languages.source, true);
        languagePicker(p, getString(R.string.target_language), TranslationLanguages.TARGET,
                p.getString(TranslationLanguages.TARGET, TranslationLanguages.SYSTEM), false);
        panel.action(getString(R.string.translation_packs), v -> showTranslationPacks());
        panel.action(getString(R.string.ocr_packs), v -> chooseOcr());

        panel.text(getString(R.string.llm_setup), 20, true);
        panel.text(getString(R.string.llm_help), 16, false);
        base = field(getString(R.string.api_base), 101, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        base.setText(p.getString("base", Account.DEFAULT_BASE));
        model = field(getString(R.string.model_name), 102, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        model.setText(p.getString("model", ""));
        model.setHint(getString(R.string.model_hint));
        secret = field("API Key", 103, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setSaveEnabled(false);
        secret.setHint(p.contains("secret") ? getString(R.string.key_saved) : getString(R.string.key_hint));
        status = panel.text("", 15, false);
        status.setAccessibilityLiveRegion(TextView.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.action(getString(R.string.save_settings), v -> save());
        panel.text(getString(R.string.help_heading), 18, true);
        panel.text(getString(R.string.help_text), 16, false);
        panel.text(getString(R.string.privacy_heading), 20, true);
        panel.text(getString(R.string.privacy_engine), 15, false);
        panel.text(getString(R.string.privacy_access), 15, false);
        panel.text(getString(R.string.privacy_storage), 15, false);
        panel.text(getString(R.string.google_notice), 14, false);
        panel.text(getString(R.string.source_notice), 15, false);
    }

    private String appLanguageLabel(String language) {
        if ("zh-Hans".equals(language)) return "简体中文";
        if ("en".equals(language)) return "English";
        return getString(R.string.follow_system);
    }

    private void chooseAppLanguage() {
        String[] tags = {"", "zh-Hans", "en"};
        String[] labels = {appLanguageLabel(tags[0]), appLanguageLabel(tags[1]), appLanguageLabel(tags[2])};
        int current = java.util.Arrays.asList(tags).indexOf(AppLanguage.selected(this));
        new AlertDialog.Builder(this).setTitle(R.string.app_language)
                .setSingleChoiceItems(labels, current, (dialog, index) -> {
                    dialog.dismiss();
                    if (index == current) return;
                    AppLanguage.set(this, tags[index]);
                    BubbleService.refreshLanguage();
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void showTranslationPacks() {
        TranslationLanguages current = TranslationLanguages.load(this);
        ArrayList<String> tags = new ArrayList<>(TranslateLanguage.getAllLanguages());
        tags.sort((a, b) -> TranslationLanguages.name(this, a).compareTo(TranslationLanguages.name(this, b)));
        if (tags.remove(current.target)) tags.add(0, current.target);
        if (!current.source.equals(current.target) && tags.remove(current.source)) tags.add(0, current.source);

        GoogleOffline.downloadedModels().addOnCompleteListener(this, task -> {
            if (isFinishing()) return;
            if (!task.isSuccessful()) {
                Toast.makeText(this, getString(R.string.packs_state_failed), Toast.LENGTH_LONG).show();
                return;
            }
            java.util.Set<String> installed = new java.util.HashSet<>();
            for (var model : task.getResult()) installed.add(model.getLanguage());
            installed.add(TranslateLanguage.ENGLISH);
            String[] rows = new String[tags.size()];
            for (int i = 0; i < rows.length; i++) {
                String language = tags.get(i);
                String state = TranslateLanguage.ENGLISH.equals(language) ? getString(R.string.built_in)
                        : GoogleOffline.deleting(language) ? getString(R.string.deleting)
                        : installed.contains(language) ? getString(R.string.ready)
                        : GoogleOffline.downloading(language) ? getString(R.string.downloading) : getString(R.string.not_downloaded);
                rows[i] = TranslationLanguages.name(this, language) + " · " + state;
            }
            new AlertDialog.Builder(this).setTitle(getString(R.string.translation_packs))
                    .setItems(rows, (dialog, index) -> {
                        String language = tags.get(index);
                        if (TranslateLanguage.ENGLISH.equals(language)) {
                            Toast.makeText(this, getString(R.string.english_built_in), Toast.LENGTH_SHORT).show();
                            showTranslationPacks();
                        } else if (GoogleOffline.deleting(language)) {
                            Toast.makeText(this, getString(R.string.delete_refresh), Toast.LENGTH_SHORT).show();
                            showTranslationPacks();
                        } else if (installed.contains(language) && !GoogleOffline.downloading(language)) {
                            confirmTranslationPackDeletion(language);
                        } else {
                            showTranslationDownload(language);
                        }
                    }).setNegativeButton(getString(R.string.close), null).show();
        });
    }

    private void confirmTranslationPackDeletion(String language) {
        String name = TranslationLanguages.name(this, language);
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.pack_delete_title, name))
                .setMessage(getString(R.string.pack_redownload))
                .setNegativeButton(getString(R.string.cancel), (dialog, which) -> showTranslationPacks())
                .setPositiveButton(getString(R.string.delete), (dialog, which) -> {
                    AlertDialog deleting = new AlertDialog.Builder(this)
                            .setMessage(getString(R.string.pack_deleting, name))
                            .setCancelable(false).show();
                    GoogleOffline.delete(language).addOnCompleteListener(task -> {
                        if (isFinishing() || isDestroyed()) return;
                        deleting.dismiss();
                        String message = task.isSuccessful() ? getString(R.string.pack_deleted, name)
                                : getString(R.string.delete_failed);
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                        showTranslationPacks();
                    });
                }).show();
    }

    private void showTranslationDownload(String language) {
        String name = TranslationLanguages.name(this, language);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(panel.dp(24), panel.dp(14), panel.dp(24), panel.dp(8));
        TextView message = new TextView(this);
        message.setTextSize(16);
        message.setText(getString(R.string.download_size));
        message.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(message);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Panel.TEAL));
        progress.setContentDescription(getString(R.string.installing_pack));
        progress.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams progressLayout = new LinearLayout.LayoutParams(-1, panel.dp(6));
        progressLayout.topMargin = panel.dp(12);
        content.addView(progress, progressLayout);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.pack_download_title, name))
                .setView(content)
                .setNegativeButton(getString(R.string.close), null)
                .setPositiveButton(getString(R.string.download), null).create();
        dialog.show();
        Button download = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable start = () -> {
            message.setText(getString(R.string.pack_running, name));
            progress.setVisibility(android.view.View.VISIBLE);
            download.setEnabled(false);
            GoogleOffline.download(language).addOnCompleteListener(task -> {
                if (isFinishing() || isDestroyed() || !dialog.isShowing()) return;
                progress.setVisibility(android.view.View.GONE);
                if (task.isSuccessful()) {
                    message.setText(getString(R.string.pack_ready, name));
                    download.setVisibility(android.view.View.GONE);
                } else {
                    message.setText(getString(R.string.download_failed));
                    download.setText(getString(R.string.retry));
                    download.setEnabled(true);
                }
            });
        };
        download.setOnClickListener(v -> start.run());
        if (GoogleOffline.downloading(language)) start.run();
    }

    private void chooseOcr() {
        OcrScripts[] scripts = OcrScripts.values();
        String[] labels = new String[scripts.length + 1];
        labels[0] = getString(R.string.ocr_follow);
        for (int i = 0; i < scripts.length; i++) {
            String language = getString(scripts[i].label);
            labels[i + 1] = scripts[i] == OcrScripts.LATIN ? language
                    : getString(R.string.ocr_requires_play_services, language);
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.ocr_packs))
                .setItems(labels, (dialog, index) -> {
                    if (index < 2) {
                        Account.prefs(this).edit().putString("ocr_script", index == 0 ? "" : OcrScripts.LATIN.name()).apply();
                        Toast.makeText(this, getString(R.string.ocr_updated), Toast.LENGTH_SHORT).show();
                    } else downloadOcr(scripts[index - 1]);
                }).setNegativeButton(getString(R.string.close), null).show();
    }

    private void downloadOcr(OcrScripts script) {
        String prerequisite = script.prerequisiteError(this);
        if (prerequisite != null) {
            new AlertDialog.Builder(this).setTitle(R.string.ocr_packs).setMessage(prerequisite)
                    .setPositiveButton(R.string.close, null).show();
            return;
        }
        TextRecognizer recognizer = script.recognizer();
        var client = ModuleInstall.getClient(getApplicationContext());
        TextView message = new TextView(this);
        message.setPadding(panel.dp(24), panel.dp(16), panel.dp(24), panel.dp(12));
        message.setText(getString(R.string.ocr_checking, getString(script.label)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(getString(R.string.ocr_packs))
                .setView(message).setPositiveButton(getString(R.string.close), null).show();
        Runnable installed = () -> {
            if (!dialog.isShowing()) return;
            Account.prefs(this).edit().putString("ocr_script", script.name()).apply();
            message.setText(getString(R.string.ocr_ready, getString(script.label)));
        };
        Runnable failed = () -> {
            if (dialog.isShowing()) message.setText(getString(R.string.ocr_download_failed));
        };
        InstallStatusListener listener = update -> {
            int state = update.getInstallState();
            if (state == InstallState.STATE_COMPLETED) installed.run();
            else if (state == InstallState.STATE_FAILED || state == InstallState.STATE_CANCELED) failed.run();
        };
        dialog.setOnDismissListener(d -> {
            client.unregisterListener(listener);
            recognizer.close();
        });
        client.installModules(ModuleInstallRequest.newBuilder().addApi(recognizer).setListener(listener).build())
                .addOnSuccessListener(response -> {
                    if (!dialog.isShowing()) return;
                    if (response.areModulesAlreadyInstalled()) installed.run();
                    else if (message.getText().toString().equals(getString(R.string.ocr_checking, getString(script.label)))) message.setText(getString(R.string.ocr_downloading, getString(script.label)));
                }).addOnFailureListener(error -> failed.run());
    }

    private void languagePicker(SharedPreferences prefs, String label, String setting, String selected, boolean source) {
        ArrayList<String> tags = new ArrayList<>(TranslateLanguage.getAllLanguages());
        tags.sort((a, b) -> TranslationLanguages.name(this, a).compareTo(TranslationLanguages.name(this, b)));
        tags.add(0, source ? TranslationLanguages.AUTO : TranslationLanguages.SYSTEM);
        String[] names = new String[tags.size()];
        for (int i = 0; i < names.length; i++) names[i] = TranslationLanguages.name(this, tags.get(i));

        Button choice = panel.action(label + " · " + TranslationLanguages.name(this, selected), v -> {
            int current = tags.indexOf(prefs.getString(setting, selected));
            new AlertDialog.Builder(this).setTitle(label)
                    .setSingleChoiceItems(names, current, (dialog, index) -> {
                        prefs.edit().putString(setting, tags.get(index)).apply();
                        ((Button) v).setText(label + " · " + names[index]);
                        if (getCallingActivity() != null) setResult(RESULT_OK);
                        dialog.dismiss();
                    }).setNegativeButton(getString(R.string.cancel), null).show();
        });
        choice.setAllCaps(false);
    }

    @Override protected void onResume() {
        super.onResume();
        pickerSettings.setText(PassagePicker.available() ? getString(R.string.picker_enabled) : getString(R.string.picker_enable));
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(BubbleService.CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bubbleState, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(bubbleState, filter);
        updateBubble();
    }

    @Override protected void onStop() { unregisterReceiver(bubbleState); super.onStop(); }

    private void updateBubble() { bubble.setText(BubbleService.running() ? getString(R.string.bubble_close) : getString(R.string.bubble_open)); }

    private void toggleBubble() {
        if (BubbleService.running()) { stopService(new Intent(this, BubbleService.class)); return; }
        if (Settings.canDrawOverlays(this)) { startBubble(); return; }
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), 71);
        } catch (ActivityNotFoundException e) {
            status.setText(getString(R.string.overlay_permission));
        }
    }

    private void startBubble() {
        Intent service = new Intent(this, BubbleService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 71 && Settings.canDrawOverlays(this)) startBubble();
    }

    private EditText field(String name, int id, int type) {
        TextView label = panel.text(name, 15, true);
        EditText field = new EditText(this);
        field.setId(id);
        label.setLabelFor(id);
        field.setInputType(type);
        field.setSingleLine(true);
        panel.body.addView(field);
        return field;
    }

    private void save() {
        String url;
        try { url = Account.normalizeBase(base.getText().toString()); }
        catch (IllegalArgumentException e) { base.setError(getString(R.string.invalid_url)); return; }
        String name = model.getText().toString().trim();
        if (name.isEmpty()) { model.setError(getString(R.string.missing_model)); return; }
        String token = secret.getText().toString().trim();
        try {
            if (token.isEmpty()) {
                Account old = Account.load(this);
                if (old == null || !old.base.equals(url)) {
                    secret.setError(getString(R.string.missing_key)); return;
                }
                token = old.token;
            }
            new Account(url, name, token).save(this);
            secret.setText("");
            secret.setHint(getString(R.string.key_saved));
            status.setText(getString(R.string.settings_saved));
            if (getCallingActivity() != null) { setResult(RESULT_OK); finish(); }
        } catch (Exception e) {
            status.setText(getString(R.string.key_save_failed));
        }
    }
}
