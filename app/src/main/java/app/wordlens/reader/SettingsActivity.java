package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.text.InputFilter;
import android.widget.EditText;
import android.widget.TextView;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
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
import java.util.EnumMap;

public final class SettingsActivity extends Activity {
    private enum Screen {
        HOME(R.string.app_name, 0), HISTORY(R.string.nav_history, 1), FAVORITES(R.string.nav_favorites, 2),
        SETTINGS(R.string.nav_settings, 3), USAGE(R.string.nav_usage, 1, HISTORY),
        TRANSLATION(R.string.settings_translation, 3, SETTINGS), CAPTURE(R.string.settings_capture, 3, SETTINGS),
        LLM(R.string.llm_setup, 3, TRANSLATION), HELP(R.string.settings_help_privacy, 3, SETTINGS);

        final int title, tab;
        final Screen parent;
        Screen(int title, int tab) { this(title, tab, null); }
        Screen(int title, int tab, Screen parent) {
            this.title = title;
            this.tab = tab;
            this.parent = parent;
        }
    }

    private static final String OPEN_LLM = "open_llm";
    private static final Screen[] TABS = {Screen.HOME, Screen.HISTORY, Screen.FAVORITES, Screen.SETTINGS};
    private final EnumMap<Screen, Panel> pages = new EnumMap<>(Screen.class);
    private final EnumMap<Screen, Runnable> refreshers = new EnumMap<>(Screen.class);
    private AppUi ui;
    private AppNavigation navigation;
    private HistoryPage history;
    private Screen screen;
    private boolean settingsFromHome, exitToLookup;
    private TextView homeState, homeHint, homeLanguages;
    private EditText base, model, secret;
    private TextView status;
    private Button bubble;
    private Button pickerSettings;
    private final BroadcastReceiver bubbleState = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateBubble(); }
    };

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppAppearance.context(AppLanguage.context(base)));
    }

    static Intent llmIntent(Context context) {
        return new Intent(context, SettingsActivity.class).putExtra(OPEN_LLM, true);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new AppUi(this);
        navigation = new AppNavigation(this, ui,
                new int[]{R.string.nav_home, R.string.nav_history, R.string.nav_favorites, R.string.nav_settings},
                new int[]{R.drawable.app_home, R.drawable.nav_history, R.drawable.nav_words, R.drawable.app_settings},
                new int[]{R.drawable.app_home_selected, R.drawable.nav_history,
                        R.drawable.nav_words_selected, R.drawable.app_settings_selected},
                index -> {
                    settingsFromHome = false;
                    exitToLookup = false;
                    show(TABS[index]);
                }, this::onBackPressed, () -> show(Screen.USAGE));
        boolean openLlm = getIntent().getBooleanExtra(OPEN_LLM, false);
        settingsFromHome = state != null && state.getBoolean("settingsFromHome");
        exitToLookup = state == null ? openLlm && getCallingActivity() != null : state.getBoolean("exitToLookup");
        show(state == null ? (openLlm ? Screen.LLM : Screen.HOME) : Screen.valueOf(state.getString("screen")));
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("screen", screen.name());
        state.putBoolean("settingsFromHome", settingsFromHome);
        state.putBoolean("exitToLookup", exitToLookup);
    }

    private void show(Screen next) {
        if (screen == next) return;
        if (screen == Screen.HISTORY) history.dismissPendingRecord();
        View focused = getCurrentFocus();
        if (focused instanceof EditText) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
        Panel page = pages.get(next);
        if (page == null) {
            page = new Panel(ui);
            createPage(next, page);
            pages.put(next, page);
        }
        screen = next;
        setTitle(next.title);
        View content = next == Screen.HISTORY ? history.view : page.scroll;
        navigation.show(content, next.title, next.tab, next.parent != null, next == Screen.HISTORY);
        refreshScreen();
    }

    private void refreshScreen() {
        Runnable refresh = refreshers.get(screen);
        if (refresh != null) refresh.run();
    }

    private void createPage(Screen target, Panel panel) {
        switch (target) {
            case HOME: createHome(panel); break;
            case SETTINGS: createSettings(panel); break;
            case TRANSLATION: createTranslation(panel); break;
            case CAPTURE: createCapture(panel); break;
            case LLM: createLlm(panel); break;
            case HELP: createHelp(panel); break;
            case HISTORY:
                history = new HistoryPage(this, panel);
                refreshers.put(target, history::refresh);
                break;
            case USAGE:
                refreshers.put(target, new UsagePage(this, panel)::render);
                break;
            case FAVORITES:
                refreshers.put(target, new FavoritesPage(this, panel)::render);
                break;
        }
    }

    @Override public void onBackPressed() {
        if (screen == Screen.HOME || (screen == Screen.LLM && exitToLookup)) {
            super.onBackPressed();
        } else if ((screen == Screen.TRANSLATION || screen == Screen.CAPTURE) && settingsFromHome) {
            settingsFromHome = false;
            show(Screen.HOME);
        } else {
            show(screen.parent == null ? Screen.HOME : screen.parent);
        }
    }

    private void createHome(Panel panel) {
        LinearLayout card = ui.column();
        card.setBackground(ui.shape(ui.container, 24));
        card.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20));
        homeState = ui.text("", 24, ui.ink, true);
        card.addView(homeState);
        homeHint = ui.text("", 14, ui.muted, false);
        ui.add(card, homeHint, 8);
        bubble = ui.button("", true, v -> toggleBubble());
        ui.add(card, bubble, 20);
        ui.add(panel.body, card, 0);

        ui.section(panel.body, R.string.current_translation, 24);
        homeLanguages = ui.row(panel.body, getText(R.string.settings_translation), " ", v -> {
            settingsFromHome = true;
            show(Screen.TRANSLATION);
        });
        ui.row(panel.body, getText(R.string.settings_capture), getText(R.string.capture_summary), v -> {
            settingsFromHome = true;
            show(Screen.CAPTURE);
        });
        refreshers.put(Screen.HOME, this::updateHome);
    }

    private void updateHome() {
        updateBubble();
        SharedPreferences prefs = Account.prefs(this);
        TranslationLanguages languages = TranslationLanguages.load(this);
        String engine = GoogleOffline.selected(this) ? getString(R.string.google_offline) : "LLM";
        homeLanguages.setText(getString(R.string.translation_summary,
                TranslationLanguages.name(this, languages.source),
                TranslationLanguages.name(this, languages.target), engine));
    }

    private void createSettings(Panel panel) {
        ui.row(panel.body, getText(R.string.settings_translation), getText(R.string.translation_settings_summary), v -> show(Screen.TRANSLATION));
        ui.row(panel.body, getText(R.string.settings_capture), getText(R.string.capture_summary), v -> show(Screen.CAPTURE));
        ui.section(panel.body, R.string.app_name, 22);
        ui.row(panel.body, getText(R.string.appearance), getText(AppAppearance.selected(this).label), v -> chooseAppearance());
        ui.row(panel.body, getText(R.string.app_language), appLanguageLabel(AppLanguage.selected(this)), v -> chooseAppLanguage());
        ui.row(panel.body, getText(R.string.settings_help_privacy), null, v -> show(Screen.HELP));
    }

    private void chooseAppearance() {
        AppAppearance[] choices = AppAppearance.values();
        CharSequence[] labels = new CharSequence[choices.length];
        for (int i = 0; i < choices.length; i++) labels[i] = getText(choices[i].label);
        AppAppearance selected = AppAppearance.selected(this);
        new AlertDialog.Builder(this).setTitle(R.string.appearance)
                .setSingleChoiceItems(labels, selected.ordinal(), (dialog, index) -> {
                    dialog.dismiss();
                    if (choices[index] != selected) choices[index].apply(this);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void createCapture(Panel panel) {
        ui.section(panel.body, R.string.picker_heading, 0);
        pickerSettings = panel.action("", v -> PassagePicker.openSettings(this));
        panel.text(getString(R.string.picker_help), 14, false);
        SharedPreferences prefs = Account.prefs(this);
        ui.section(panel.body, R.string.capture_ocr, 20);
        captureSwitch(panel, prefs, R.string.picker_ocr_only, R.string.picker_ocr_only_help, PassagePicker.OCR_ONLY);
        captureSwitch(panel, prefs, R.string.picker_llm_filter, R.string.picker_llm_filter_help, OcrCandidates.ENABLED);
        panel.action(getString(R.string.ocr_packs), v -> chooseOcr());
        refreshers.put(Screen.CAPTURE, () -> pickerSettings.setText(
                PassagePicker.available() ? R.string.picker_enabled : R.string.picker_enable));
    }

    private void captureSwitch(Panel panel, SharedPreferences prefs, int label, int help, String key) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setTextColor(ui.ink);
        control.setMinHeight(ui.dp(48));
        control.setEnabled(Build.VERSION.SDK_INT >= 30);
        control.setChecked(prefs.getBoolean(key, false));
        control.setOnCheckedChangeListener((view, checked) -> prefs.edit().putBoolean(key, checked).apply());
        panel.body.addView(control, new LinearLayout.LayoutParams(-1, -2));
        panel.text(getString(help), 14, false);
    }

    private void createTranslation(Panel panel) {
        SharedPreferences prefs = Account.prefs(this);
        TranslationLanguages languages = TranslationLanguages.load(this);
        ui.section(panel.body, R.string.settings_languages, 0);
        languagePicker(panel, prefs, getString(R.string.source_language), TranslationLanguages.SOURCE, languages.source, true);
        languagePicker(panel, prefs, getString(R.string.target_language), TranslationLanguages.TARGET,
                prefs.getString(TranslationLanguages.TARGET, TranslationLanguages.SYSTEM), false);
        ui.section(panel.body, R.string.engine_heading, 22);
        RadioGroup engines = new RadioGroup(this);
        engines.setBackground(ui.shape(ui.card, 16));
        engines.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4));
        RadioButton llm = new RadioButton(this);
        llm.setId(104);
        llm.setText("LLM");
        RadioButton google = new RadioButton(this);
        google.setId(105);
        google.setText(R.string.google_offline);
        for (RadioButton choice : new RadioButton[]{llm, google}) {
            choice.setMinHeight(ui.dp(48));
            choice.setTextColor(ui.ink);
            engines.addView(choice);
        }
        panel.body.addView(engines);
        engines.check(GoogleOffline.selected(this) ? google.getId() : llm.getId());
        engines.setOnCheckedChangeListener((group, id) -> {
            prefs.edit().putBoolean("google_offline", id == google.getId()).apply();
            if (getCallingActivity() != null) setResult(RESULT_OK);
        });
        ui.row(panel.body, getText(R.string.llm_setup), null, v -> show(Screen.LLM));
        ui.row(panel.body, getText(R.string.translation_packs), null, v -> showTranslationPacks());
        panel.text(getString(R.string.packs_help), 14, false);
    }

    private void createLlm(Panel panel) {
        SharedPreferences prefs = Account.prefs(this);
        panel.text(getString(R.string.llm_help), 15, false);
        TextView preference = ui.row(panel.body, getText(R.string.translation_preference),
                preferenceSummary(TranslationPreference.load(this)), v -> showTranslationPreference());
        refreshers.put(Screen.LLM, () -> preference.setText(preferenceSummary(TranslationPreference.load(this))));
        base = field(panel, getString(R.string.api_base), 101, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        base.setText(prefs.getString("base", Account.DEFAULT_BASE));
        model = field(panel, getString(R.string.model_name), 102, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        model.setText(prefs.getString("model", ""));
        model.setHint(getString(R.string.model_hint));
        secret = field(panel, "API Key", 103, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setSaveEnabled(false);
        secret.setHint(prefs.contains("secret") ? getString(R.string.key_saved) : getString(R.string.key_hint));
        ui.add(panel.body, ui.button(getText(R.string.save_settings), true, v -> save()), 16);
        status = panel.text("", 15, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private CharSequence preferenceSummary(TranslationPreference preference) {
        return preference.custom.isEmpty() ? getText(preference.style.label)
                : getString(R.string.preference_summary_custom, getText(preference.style.label));
    }

    private void showTranslationPreference() {
        TranslationPreference current = TranslationPreference.load(this);
        TranslationPreference.Style[] styles = TranslationPreference.Style.values();
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(24), ui.dp(4), ui.dp(24), ui.dp(10));
        content.addView(ui.text(getText(R.string.preference_help), 14, ui.muted, false));

        RadioGroup choices = new RadioGroup(this);
        int[] ids = new int[styles.length];
        for (int i = 0; i < styles.length; i++) {
            RadioButton button = new RadioButton(this);
            ids[i] = View.generateViewId();
            button.setId(ids[i]);
            button.setText(styles[i].label);
            choices.addView(button);
        }
        choices.check(ids[current.style.ordinal()]);
        ui.add(content, choices, 8);
        TextView label = ui.text(getText(R.string.preference_custom), 14, ui.ink, true);
        ui.add(content, label, 10);
        EditText custom = new EditText(this);
        custom.setId(View.generateViewId());
        label.setLabelFor(custom.getId());
        custom.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        custom.setMinLines(2);
        custom.setMaxLines(4);
        custom.setFilters(new InputFilter[]{new InputFilter.LengthFilter(TranslationPreference.MAX_LENGTH)});
        custom.setHint(R.string.preference_example);
        custom.setText(current.custom);
        content.addView(custom);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.translation_preference).setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.defaults, (d, which) -> savePreference(TranslationPreference.DEFAULT))
                .setPositiveButton(R.string.save, (d, which) -> {
                    int selected = choices.getCheckedRadioButtonId();
                    TranslationPreference.Style style = current.style;
                    for (int i = 0; i < ids.length; i++) {
                        if (ids[i] == selected) style = styles[i];
                    }
                    savePreference(new TranslationPreference(style, custom.getText().toString()));
                }).create();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
    }

    private void savePreference(TranslationPreference preference) {
        preference.save(this);
        refreshScreen();
        if (getCallingActivity() != null) setResult(RESULT_OK);
    }

    private void createHelp(Panel panel) {
        ui.section(panel.body, R.string.help_heading, 0);
        panel.text(getString(R.string.help_text), 15, false);
        ui.section(panel.body, R.string.privacy_heading, 20);
        panel.text(getString(R.string.privacy_engine), 15, false);
        panel.text(getString(R.string.privacy_access), 15, false);
        panel.text(getString(R.string.privacy_storage), 15, false);
        panel.text(getString(R.string.google_notice), 14, false);
        panel.text(getString(R.string.source_notice), 14, false);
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
        content.setPadding(ui.dp(24), ui.dp(14), ui.dp(24), ui.dp(8));
        TextView message = new TextView(this);
        message.setTextSize(16);
        message.setText(getString(R.string.download_size));
        message.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(message);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.primary));
        progress.setContentDescription(getString(R.string.installing_pack));
        progress.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams progressLayout = new LinearLayout.LayoutParams(-1, ui.dp(6));
        progressLayout.topMargin = ui.dp(12);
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
        message.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(12));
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

    private void languagePicker(Panel panel, SharedPreferences prefs, String label, String setting, String selected, boolean source) {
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
        refreshScreen();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(BubbleService.CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bubbleState, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(bubbleState, filter);
        updateBubble();
    }

    @Override protected void onStop() { unregisterReceiver(bubbleState); super.onStop(); }

    private void updateBubble() {
        if (bubble == null) return;
        boolean running = BubbleService.running();
        bubble.setText(running ? R.string.bubble_close : R.string.bubble_open);
        homeState.setText(running ? R.string.bubble_running : R.string.bubble_stopped);
        if (!running && !Settings.canDrawOverlays(this)) homeHint.setText(R.string.home_permission_help);
        else homeHint.setText(PassagePicker.available() ? R.string.home_tap_help : R.string.home_clipboard_help);
    }

    private void toggleBubble() {
        if (BubbleService.running()) { stopService(new Intent(this, BubbleService.class)); return; }
        if (Settings.canDrawOverlays(this)) { startBubble(); return; }
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), 71);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.overlay_permission, Toast.LENGTH_LONG).show();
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

    private EditText field(Panel panel, String name, int id, int type) {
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
