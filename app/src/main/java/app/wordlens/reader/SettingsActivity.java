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
    enum Screen {
        HOME(R.string.app_name, R.string.nav_home, R.drawable.app_home, R.drawable.app_home_selected),
        HISTORY(R.string.nav_history, R.string.nav_history, R.drawable.nav_history, R.drawable.nav_history),
        FAVORITES(R.string.nav_favorites, R.string.nav_favorites, R.drawable.nav_words, R.drawable.nav_words_selected),
        SETTINGS(R.string.nav_settings, R.string.nav_settings, R.drawable.app_settings, R.drawable.app_settings_selected),
        USAGE(R.string.nav_usage, HISTORY), TRANSLATION(R.string.settings_translation, SETTINGS),
        CAPTURE(R.string.settings_capture, SETTINGS), LLM(R.string.llm_setup, TRANSLATION),
        BACKUPS(R.string.backup_title, LLM), API(R.string.chat_api, LLM), CHAT(R.string.chat_title, LLM),
        HELP(R.string.settings_help_privacy, SETTINGS);

        final int title, tabTitle, icon, selectedIcon;
        final Screen parent, tab;

        Screen(int title, int tabTitle, int icon, int selectedIcon) {
            this.title = title;
            this.tabTitle = tabTitle;
            this.icon = icon;
            this.selectedIcon = selectedIcon;
            parent = null;
            tab = this;
        }

        Screen(int title, Screen parent) {
            this.title = title;
            this.parent = parent;
            tab = parent.tab;
            tabTitle = tab.tabTitle;
            icon = tab.icon;
            selectedIcon = tab.selectedIcon;
        }
    }

    private static final String OPEN_LLM = "open_llm";
    private static final Screen[] TABS = {Screen.HOME, Screen.HISTORY, Screen.FAVORITES, Screen.SETTINGS};
    private final EnumMap<Screen, Panel> pages = new EnumMap<>(Screen.class);
    private final EnumMap<Screen, Runnable> refreshers = new EnumMap<>(Screen.class);
    private AppUi ui;
    private AppNavigation navigation;
    private HistoryPage history, favorites;
    private Screen screen;
    private boolean settingsFromHome, exitToLookup;
    private TextView homeState, homeHint, homeEngine, homeCapture;
    private TextView settingsEngine, settingsCapture;
    private boolean llmFromSettings;
    private EditText base, model, secret;
    private TextView status;
    private ChatGptSettings chat;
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
        navigation = new AppNavigation(this, ui, TABS, selected -> {
            settingsFromHome = false;
            llmFromSettings = false;
            exitToLookup = false;
            show(selected);
        }, this::onBackPressed, () -> show(Screen.USAGE));
        boolean openLlm = getIntent().getBooleanExtra(OPEN_LLM, false);
        settingsFromHome = state != null && state.getBoolean("settingsFromHome");
        llmFromSettings = state != null && state.getBoolean("llmFromSettings");
        exitToLookup = state == null ? openLlm && getCallingActivity() != null : state.getBoolean("exitToLookup");
        show(state == null ? (openLlm ? Screen.LLM : Screen.HOME) : Screen.valueOf(state.getString("screen")));
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("screen", screen.name());
        state.putBoolean("settingsFromHome", settingsFromHome);
        state.putBoolean("llmFromSettings", llmFromSettings);
        state.putBoolean("exitToLookup", exitToLookup);
    }

    private void show(Screen next) {
        if (screen == next) return;
        if (screen == Screen.HISTORY) history.dismissPendingRecord();
        if (screen == Screen.FAVORITES) favorites.dismissPendingRecord();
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
        View content = next == Screen.HISTORY ? history.view : next == Screen.FAVORITES ? favorites.view : page.scroll;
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
            case API: createApi(panel); break;
            case CHAT:
                chat = new ChatGptSettings(this, ui, panel, () -> {
                    if (status != null) status.setText("");
                    if (getCallingActivity() != null) { setResult(RESULT_OK); finish(); }
                });
                refreshers.put(target, chat::refresh);
                break;
            case BACKUPS:
                refreshers.put(target, new BackupSettings(this, ui, panel, this::backupChanged)::render);
                break;
            case HELP: createHelp(panel); break;
            case HISTORY:
                history = new HistoryPage(this, panel, false);
                refreshers.put(target, history::refresh);
                break;
            case USAGE:
                refreshers.put(target, new UsagePage(this, panel)::render);
                break;
            case FAVORITES:
                favorites = new HistoryPage(this, panel, true);
                refreshers.put(target, favorites::refresh);
                break;
        }
    }

    @Override public void onBackPressed() {
        if (screen == Screen.HOME || (screen == Screen.LLM && exitToLookup)) {
            super.onBackPressed();
        } else if (screen == Screen.LLM && llmFromSettings) {
            llmFromSettings = false;
            show(Screen.SETTINGS);
        } else if ((screen == Screen.TRANSLATION || screen == Screen.CAPTURE) && settingsFromHome) {
            settingsFromHome = false;
            show(Screen.HOME);
        } else {
            show(screen.parent == null ? Screen.HOME : screen.parent);
        }
    }

    private void createHome(Panel panel) {
        LinearLayout card = ui.column();
        card.setBackground(ui.shape(ui.primaryContainer, 28));
        card.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(20));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout info = ui.column();
        homeState = ui.text("", 22, ui.onPrimaryContainer, true);
        info.addView(homeState);
        homeHint = ui.text("", 14, ui.onPrimaryContainer, false);
        homeHint.setLineSpacing(ui.dp(3), 1f);
        ui.add(info, homeHint, 7);
        header.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.ImageView art = new android.widget.ImageView(this);
        art.setImageResource(R.drawable.home_art);
        art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (getResources().getConfiguration().fontScale <= 1.3f)
            header.addView(art, new LinearLayout.LayoutParams(ui.dp(95), ui.dp(86)));
        card.addView(header);
        bubble = ui.button("", true, v -> toggleBubble());
        ui.add(card, bubble, 16);
        ui.add(panel.body, card, 0);

        Runnable updatePair = languages(panel, 24);
        LinearLayout options = ui.group(panel.body, R.string.ui_quick, 24);
        homeEngine = ui.option(options, R.drawable.ic_engine, R.string.engine_heading, " ", v -> {
            settingsFromHome = true;
            show(Screen.TRANSLATION);
        });
        homeCapture = ui.option(options, R.drawable.ic_scan, R.string.ui_mode, " ", v -> {
            settingsFromHome = true;
            show(Screen.CAPTURE);
        });
        refreshers.put(Screen.HOME, () -> {
            updateBubble();
            updatePair.run();
            homeEngine.setText(GoogleOffline.selected(this) ? getString(R.string.offline_engine) : modelLabel());
            homeCapture.setText(captureLabel());
        });
    }

    private String modelLabel() {
        SharedPreferences prefs = Account.prefs(this);
        if (ChatGpt.active(this)) {
            String label = Account.text(prefs, "chat_label", "");
            if (!label.isEmpty() && ChatGpt.connected(this)) return "ChatGPT · " + label;
        } else if (prefs.contains("secret")) return "API · " + Account.text(prefs, "model", "");
        return getString(R.string.chat_not_ready);
    }

    private int captureLabel() {
        if (!PassagePicker.available()) return R.string.ui_copy;
        return Account.prefs(this).getBoolean(PassagePicker.OCR_ONLY, false)
                ? R.string.picker_ocr_only : R.string.ui_tap;
    }

    private void createSettings(Panel panel) {
        LinearLayout services = ui.group(panel.body, R.string.ui_services, 0);
        ui.option(services, R.drawable.ic_language, R.string.settings_translation,
                getText(R.string.translation_settings_summary), v -> show(Screen.TRANSLATION));
        settingsEngine = ui.option(services, R.drawable.ic_engine, R.string.llm_setup, " ", v -> {
            llmFromSettings = true;
            show(Screen.LLM);
        });
        settingsCapture = ui.option(services, R.drawable.ic_scan, R.string.settings_capture,
                " ", v -> show(Screen.CAPTURE));
        LinearLayout personal = ui.group(panel.body, R.string.ui_personal, 24);
        ui.option(personal, R.drawable.ic_appearance, R.string.appearance,
                getText(AppAppearance.selected(this).label), v -> chooseAppearance());
        ui.option(personal, R.drawable.ic_theme, R.string.app_language,
                appLanguageLabel(AppLanguage.selected(this)), v -> chooseAppLanguage());
        ui.option(ui.group(panel.body, 0, 20), R.drawable.ic_help,
                R.string.settings_help_privacy, null, v -> show(Screen.HELP));
        refreshers.put(Screen.SETTINGS, () -> {
            settingsEngine.setText(modelLabel());
            settingsCapture.setText(captureLabel());
        });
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
        LinearLayout options = ui.group(panel.body, R.string.capture_ocr, 20);
        captureSwitch(options, prefs, R.string.picker_ocr_only, R.string.picker_ocr_only_help, PassagePicker.OCR_ONLY);
        captureSwitch(options, prefs, R.string.picker_llm_filter, R.string.picker_llm_filter_help, OcrCandidates.ENABLED);
        ui.option(ui.group(panel.body, 0, 16), R.drawable.ic_download, R.string.ocr_packs, null, v -> chooseOcr());
        refreshers.put(Screen.CAPTURE, () -> pickerSettings.setText(
                PassagePicker.available() ? R.string.picker_enabled : R.string.picker_enable));
    }

    private void captureSwitch(LinearLayout group, SharedPreferences prefs, int label, int help, String key) {
        Switch control = ui.toggle(group, label, help, prefs.getBoolean(key, false));
        control.setEnabled(Build.VERSION.SDK_INT >= 30);
        control.setOnCheckedChangeListener((view, checked) -> prefs.edit().putBoolean(key, checked).apply());
    }

    private void createTranslation(Panel panel) {
        SharedPreferences prefs = Account.prefs(this);
        Runnable pair = languages(panel, 0);
        ui.section(panel.body, R.string.engine_heading, 22);
        RadioGroup engines = new RadioGroup(this);
        boolean stacked = getResources().getConfiguration().fontScale > 1.25f
                || getResources().getConfiguration().screenWidthDp < 350;
        engines.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        engines.setBackground(ui.shape(ui.card, 24));
        engines.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        RadioButton llm = new RadioButton(this);
        llm.setId(R.id.engine_llm);
        llm.setText("LLM");
        RadioButton google = new RadioButton(this);
        google.setId(R.id.engine_google);
        google.setText(R.string.offline_engine);
        for (RadioButton choice : new RadioButton[]{llm, google}) {
            choice.setMinHeight(ui.dp(48));
            choice.setTextSize(15);
            choice.setGravity(android.view.Gravity.CENTER);
            choice.setButtonDrawable((android.graphics.drawable.Drawable) null);
            android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_checked}, ui.interactive(ui.primaryContainer, 22));
            bg.addState(new int[]{}, ui.interactive(android.graphics.Color.TRANSPARENT, 22));
            choice.setBackground(bg);
            choice.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ui.onPrimaryContainer, ui.muted}));
            engines.addView(choice, new RadioGroup.LayoutParams(stacked ? -1 : 0, -2, stacked ? 0 : 1));
        }
        panel.body.addView(engines);
        engines.check(GoogleOffline.selected(this) ? google.getId() : llm.getId());
        engines.setOnCheckedChangeListener((group, id) -> {
            prefs.edit().putBoolean("google_offline", id == google.getId()).apply();
            if (getCallingActivity() != null) setResult(RESULT_OK);
        });
        LinearLayout manage = ui.group(panel.body, R.string.ui_manage, 24);
        Switch bundled = ui.toggle(manage, R.string.bundled_pair, R.string.bundled_help, BundledTranslator.enabled(this));
        bundled.setOnCheckedChangeListener((v, enabled) -> {
            prefs.edit().putBoolean(BundledTranslator.ENABLED, enabled).apply();
            if (getCallingActivity() != null) setResult(RESULT_OK);
        });
        TextView engine = ui.option(manage, R.drawable.ic_engine, R.string.llm_setup, " ", v -> show(Screen.LLM));
        ui.option(manage, R.drawable.ic_download, R.string.translation_packs, getText(R.string.packs_help),
                v -> showTranslationPacks());
        refreshers.put(Screen.TRANSLATION, () -> {
            pair.run();
            engine.setText(modelLabel());
        });
    }

    private void backupChanged(Account promoted) {
        if (promoted != null && base != null) {
            base.setText(promoted.base);
            model.setText(promoted.model);
            secret.setText("");
            secret.setHint(R.string.key_saved);
            if (chat != null) chat.apiSaved();
            status.setText(R.string.settings_saved);
        }
        if (getCallingActivity() != null) setResult(RESULT_OK);
    }

    private void createLlm(Panel panel) {
        SharedPreferences prefs = Account.prefs(this);
        LinearLayout summary = ui.group(panel.body, 0, 0);
        summary.setBackground(ui.shape(ui.container, 22));
        summary.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        summary.addView(ui.text(getText(R.string.ui_main), 13, ui.primary, true));
        TextView modelName = ui.text("", 19, ui.ink, true);
        ui.add(summary, modelName, 5);
        LinearLayout accounts = ui.group(panel.body, R.string.ui_account, 24);
        TextView profile = ui.option(accounts, R.drawable.ic_engine, R.string.chat_title, " ", v -> show(Screen.CHAT));
        TextView apiName = ui.option(accounts, R.drawable.ic_api, R.string.chat_api, " ", v -> show(Screen.API));
        LinearLayout options = ui.group(panel.body, R.string.ui_options, 24);
        TextView preference = ui.option(options, R.drawable.ic_tune, R.string.translation_preference,
                " ", v -> showTranslationPreference());
        TextView backups = ui.option(options, R.drawable.ic_backup, R.string.backup_title,
                " ", v -> show(Screen.BACKUPS));
        refreshers.put(Screen.LLM, () -> {
            modelName.setText(modelLabel());
            profile.setText(ChatGpt.connected(this) ? R.string.chat_models : R.string.chat_login);
            apiName.setText(prefs.contains("secret") ? Account.text(prefs, "model", "") : getString(R.string.ui_add_api));
            preference.setText(preferenceSummary(TranslationPreference.load(this)));
            backups.setText(BackupPlan.enabled(this) ? R.string.backup_on : R.string.backup_off);
        });
    }

    private void createApi(Panel panel) {
        SharedPreferences prefs = Account.prefs(this);
        panel.text(getString(R.string.llm_help), 15, false);
        base = field(panel, getString(R.string.api_base), R.id.api_address, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        base.setText(Account.text(prefs, "base", Account.DEFAULT_BASE));
        model = field(panel, getString(R.string.model_name), R.id.api_model, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        model.setText(Account.text(prefs, "model", ""));
        model.setHint(getString(R.string.model_hint));
        secret = field(panel, "API Key", R.id.api_secret, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setSaveEnabled(false);
        secret.setHint(prefs.contains("secret") ? getString(R.string.key_saved) : getString(R.string.key_hint));
        ui.add(panel.body, ui.button(getText(R.string.chat_save_api), true, this::save), 16);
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
        panel.text(getString(R.string.bundled_notice), 14, false);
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
        java.util.Collections.sort(tags, (a, b) -> TranslationLanguages.name(this, a).compareTo(TranslationLanguages.name(this, b)));
        if (tags.remove(current.target)) tags.add(0, current.target);
        if (!current.source.equals(current.target) && tags.remove(current.source)) tags.add(0, current.source);

        GoogleOffline.downloadedModels().addOnCompleteListener(this, task -> {
            if (isFinishing()) return;
            if (!task.isSuccessful()) {
                Toast.makeText(this, getString(R.string.packs_state_failed), Toast.LENGTH_LONG).show();
                return;
            }
            java.util.Set<String> installed = GoogleOffline.installedLanguages(task.getResult());
            String[] rows = new String[tags.size()];
            for (int i = 0; i < rows.length; i++) {
                String language = tags.get(i);
                String state = TranslateLanguage.ENGLISH.equals(language) ? getString(R.string.built_in)
                        : GoogleOffline.deleting(language) ? getString(R.string.deleting)
                        : installed.contains(language) ? getString(R.string.ready)
                        : GoogleOffline.downloading(language) ? getString(R.string.downloading) : getString(R.string.not_downloaded);
                if (TranslateLanguage.CHINESE.equals(language) && BundledTranslator.enabled(this)) {
                    state = getString(R.string.chinese_pack_state, state);
                }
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

    private AlertDialog packDialog;
    private static final class PackListener implements com.google.android.gms.tasks.OnCompleteListener<Void> {
        com.google.android.gms.tasks.OnCompleteListener<Void> callback;
        @Override public void onComplete(com.google.android.gms.tasks.Task<Void> task) {
            if (callback != null) callback.onComplete(task);
            callback = null;
        }
    }

    private void observePack(AlertDialog dialog, com.google.android.gms.tasks.Task<Void> task,
                             com.google.android.gms.tasks.OnCompleteListener<Void> callback) {
        PackListener listener = new PackListener();
        listener.callback = callback;
        packDialog = dialog;
        dialog.setOnDismissListener(d -> {
            listener.callback = null;
            if (packDialog == dialog) packDialog = null;
        });
        task.addOnCompleteListener(listener);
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
                    observePack(deleting, GoogleOffline.delete(language), task -> {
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
            observePack(dialog, GoogleOffline.download(language), task -> {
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

    private Runnable languages(Panel panel, int gap) {
        LinearLayout pair = new LinearLayout(this);
        pair.setGravity(android.view.Gravity.CENTER_VERTICAL);
        pair.setBaselineAligned(false);
        pair.setBackground(ui.shape(ui.card, 22));
        pair.setClipToOutline(true);
        ui.section(panel.body, R.string.ui_pair, gap);
        ui.add(panel.body, pair, 0);
        Runnable from = languageTile(pair, R.string.source_language, true);
        pair.addView(ui.icon(R.drawable.ic_arrow, ui.primary), new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        Runnable to = languageTile(pair, R.string.target_language, false);
        return () -> {
            from.run();
            to.run();
        };
    }

    private Runnable languageTile(LinearLayout pair, int title, boolean source) {
        LinearLayout tile = ui.column();
        tile.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        tile.setPadding(ui.dp(8), ui.dp(17), ui.dp(8), ui.dp(17));
        tile.setBackground(ui.interactive(android.graphics.Color.TRANSPARENT, 16));
        TextView label = ui.text(getText(title), 13, ui.muted, false);
        label.setGravity(android.view.Gravity.CENTER);
        tile.addView(label);
        LinearLayout selection = new LinearLayout(this);
        selection.setGravity(android.view.Gravity.CENTER);
        TextView name = ui.text("", 18, ui.ink, true);
        name.setGravity(android.view.Gravity.CENTER);
        selection.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.ImageView more = ui.icon(R.drawable.app_forward, ui.muted);
        more.setRotation(90);
        selection.addView(more, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        selection.setPaddingRelative(ui.dp(18), 0, 0, 0);
        ui.add(tile, selection, 5);
        tile.setOnClickListener(v -> languagePicker(title, source));
        tile.setFocusable(true);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        size.gravity = android.view.Gravity.TOP;
        pair.addView(tile, size);
        return () -> {
            SharedPreferences prefs = Account.prefs(this);
            String tag = source ? prefs.getString(TranslationLanguages.SOURCE, "en")
                    : prefs.getString(TranslationLanguages.TARGET, TranslationLanguages.SYSTEM);
            boolean system = TranslationLanguages.SYSTEM.equals(tag);
            label.setText(system ? R.string.follow_system : title);
            name.setText(TranslationLanguages.name(this, system ? TranslationLanguages.systemTarget(this) : tag));
        };
    }

    private void languagePicker(int label, boolean source) {
        SharedPreferences prefs = Account.prefs(this);
        String setting = source ? TranslationLanguages.SOURCE : TranslationLanguages.TARGET;
        ArrayList<String> tags = new ArrayList<>(TranslateLanguage.getAllLanguages());
        java.util.Collections.sort(tags, (a, b) -> TranslationLanguages.name(this, a).compareTo(TranslationLanguages.name(this, b)));
        tags.add(0, source ? TranslationLanguages.AUTO : TranslationLanguages.SYSTEM);
        String[] names = new String[tags.size()];
        for (int i = 0; i < names.length; i++) names[i] = TranslationLanguages.name(this, tags.get(i));
        int current = tags.indexOf(prefs.getString(setting, source ? "en" : TranslationLanguages.SYSTEM));
        new AlertDialog.Builder(this).setTitle(label)
                .setSingleChoiceItems(names, current, (dialog, index) -> {
                    prefs.edit().putString(setting, tags.get(index)).apply();
                    refreshScreen();
                    if (getCallingActivity() != null) setResult(RESULT_OK);
                    dialog.dismiss();
                }).setNegativeButton(getString(R.string.cancel), null).show();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshScreen();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(BubbleService.CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bubbleState, filter, RECEIVER_NOT_EXPORTED);
        else registerLegacyBubbleReceiver(filter);
    }

    // API 23–32 have no NOT_EXPORTED receiver flag. The callback only re-reads local state.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerLegacyBubbleReceiver(IntentFilter filter) {
        registerReceiver(bubbleState, filter);
        updateBubble();
    }

    @Override protected void onStop() { unregisterReceiver(bubbleState); super.onStop(); }

    @Override protected void onDestroy() {
        if (packDialog != null) packDialog.dismiss();
        if (chat != null) chat.destroy();
        if (history != null) history.dispose();
        if (favorites != null) favorites.dispose();
        super.onDestroy();
    }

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
        TextView label = ui.text(name, 14, ui.primary, true);
        ui.add(panel.body, label, 16);
        EditText field = new EditText(this);
        field.setId(id);
        label.setLabelFor(id);
        field.setInputType(type);
        field.setSingleLine(true);
        field.setTextSize(16);
        field.setTextColor(ui.ink);
        field.setHintTextColor(ui.muted);
        field.setMinHeight(ui.dp(54));
        field.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        android.graphics.drawable.GradientDrawable focus = ui.shape(ui.card, 14);
        focus.setStroke(ui.dp(2), ui.primary);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focus);
        states.addState(new int[]{}, ui.shape(ui.card, 14));
        field.setBackground(states);
        ui.add(panel.body, field, 6);
        return field;
    }

    private void save(View button) {
        String url;
        try { url = Account.normalizeBase(base.getText().toString()); }
        catch (IllegalArgumentException e) { base.setError(getString(R.string.invalid_url)); return; }
        String name = model.getText().toString().trim();
        if (name.isEmpty()) { model.setError(getString(R.string.missing_model)); return; }
        String supplied = secret.getText().toString().trim();
        android.content.Context app = getApplicationContext();
        button.setEnabled(false);
        base.setEnabled(false);
        model.setEnabled(false);
        secret.setEnabled(false);
        Account.IO.execute(() -> {
            int failure = 0;
            try {
                String token = supplied;
                if (token.isEmpty()) {
                    Account old = Account.loadApi(app);
                    if (old == null || !old.base.equals(url)) failure = R.string.missing_key;
                    else token = old.token;
                }
                if (failure == 0) new Account(url, name, token).save(app);
            } catch (Exception e) { failure = R.string.key_save_failed; }
            int error = failure;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                button.setEnabled(true);
                base.setEnabled(true);
                model.setEnabled(true);
                secret.setEnabled(true);
                if (error == R.string.missing_key) secret.setError(getString(error));
                else if (error != 0) status.setText(error);
                else {
                    if (chat != null) chat.apiSaved();
                    secret.setText("");
                    secret.setHint(getString(R.string.key_saved));
                    status.setText(R.string.settings_saved);
                    if (getCallingActivity() != null) { setResult(RESULT_OK); finish(); }
                }
            });
        });
    }
}
