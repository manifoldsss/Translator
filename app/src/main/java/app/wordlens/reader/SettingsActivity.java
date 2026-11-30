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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("句中词 · 翻译设置");
        panel = new Panel(this);
        panel.action("查询历史与用量", v -> startActivity(new Intent(this, HistoryActivity.class)));
        panel.action("生词收藏", v -> startActivity(new Intent(this, FavoritesActivity.class)));
        panel.text("划词悬浮球", 22, true);
        panel.text("点「译」翻译剪贴板。开启下方的点选服务后，可以直接点帖子或评论正文。", 15, false);
        bubble = panel.action("", v -> toggleBubble());
        panel.text("点选正文", 20, true);
        panel.text("在系统无障碍设置中开启「句中词 · 点选正文」。之后点悬浮球，再点正文，所点文字会发给你的翻译服务。", 15, false);
        pickerSettings = panel.action("", v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (ActivityNotFoundException e) { status.setText("请在系统无障碍设置中找到「句中词 · 点选正文」。"); }
        });
        SharedPreferences p = Account.prefs(this);
        panel.text("翻译引擎", 25, true);
        RadioGroup engines = new RadioGroup(this);
        RadioButton llm = new RadioButton(this);
        llm.setId(104);
        llm.setText("LLM");
        RadioButton google = new RadioButton(this);
        google.setId(105);
        google.setText("Google 离线");
        engines.addView(llm);
        engines.addView(google);
        panel.body.addView(engines);
        engines.check(GoogleOffline.selected(this) ? google.getId() : llm.getId());
        engines.setOnCheckedChangeListener((group, id) -> {
            p.edit().putBoolean("google_offline", id == google.getId()).apply();
            if (getCallingActivity() != null) setResult(RESULT_OK);
        });
        panel.text("使用 Google 离线前，请先下载所需的翻译包。建议使用 Wi-Fi。", 15, false);
        TranslationLanguages languages = TranslationLanguages.load(this);
        languagePicker(p, "原文语言", TranslationLanguages.SOURCE, languages.source, true);
        languagePicker(p, "目标语言", TranslationLanguages.TARGET,
                p.getString(TranslationLanguages.TARGET, TranslationLanguages.SYSTEM), false);
        panel.action("Google 离线翻译包", v -> showTranslationPacks());
        panel.action("截图识字语言包", v -> chooseOcr());

        panel.text("LLM 配置", 20, true);
        panel.text("填写兼容 Chat Completions 的服务。使用 LLM 时，选中的文字会发送给此服务。", 16, false);
        base = field("API 根地址", 101, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        base.setText(p.getString("base", Account.DEFAULT_BASE));
        model = field("模型名称", 102, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        model.setText(p.getString("model", ""));
        model.setHint("填写服务商提供的模型 ID");
        secret = field("API Key", 103, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setSaveEnabled(false);
        secret.setHint(p.contains("secret") ? "已保存，留空沿用" : "输入自己的 API Key");
        status = panel.text("", 15, false);
        status.setAccessibilityLiveRegion(TextView.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.action("保存设置", v -> save());
        panel.text("使用方法", 18, true);
        panel.text("也可以把正文分享到「句中词」，或选中英文后点「翻译」。在原文中点词可查看语境义与详细学习。", 16, false);
        panel.text("隐私与权限", 20, true);
        panel.text("使用 LLM 时，查询原文会发送给你配置的服务。Google 离线在手机上翻译原文，ML Kit 可能联网下载语言包、获取更新并发送运行指标。", 15, false);
        panel.text("无障碍：只在你点悬浮球、再点正文之后，读取你点中的那一段；不监听键盘输入，不读密码框，不录屏，不读通知。", 15, false);
        panel.text("存储：API Key 用系统 Keystore 加密后只存在本机；查询历史只保留最近 100 条，可随时清除。", 15, false);
        panel.text("部分自动译文由 Google 提供。Google 对译文不作明示或默示保证，包括准确性、可靠性、适销性、特定用途适用性及不侵权。", 14, false);
        panel.text("句中词无需注册。源码：github.com/manifoldsss/Translator", 15, false);
    }

    private void showTranslationPacks() {
        TranslationLanguages current = TranslationLanguages.load(this);
        ArrayList<String> tags = new ArrayList<>(TranslateLanguage.getAllLanguages());
        tags.sort((a, b) -> TranslationLanguages.name(a).compareTo(TranslationLanguages.name(b)));
        if (tags.remove(current.target)) tags.add(0, current.target);
        if (!current.source.equals(current.target) && tags.remove(current.source)) tags.add(0, current.source);

        GoogleOffline.downloadedModels().addOnCompleteListener(this, task -> {
            if (isFinishing()) return;
            if (!task.isSuccessful()) {
                Toast.makeText(this, "无法读取离线翻译包状态，请重试。", Toast.LENGTH_LONG).show();
                return;
            }
            java.util.Set<String> installed = new java.util.HashSet<>();
            for (var model : task.getResult()) installed.add(model.getLanguage());
            installed.add(TranslateLanguage.ENGLISH);
            String[] rows = new String[tags.size()];
            for (int i = 0; i < rows.length; i++) {
                String language = tags.get(i);
                String state = TranslateLanguage.ENGLISH.equals(language) ? "内置"
                        : GoogleOffline.deleting(language) ? "正在删除"
                        : installed.contains(language) ? "已就绪"
                        : GoogleOffline.downloading(language) ? "正在下载" : "未下载";
                rows[i] = TranslationLanguages.name(language) + " · " + state;
            }
            new AlertDialog.Builder(this).setTitle("Google 离线翻译包")
                    .setItems(rows, (dialog, index) -> {
                        String language = tags.get(index);
                        if (TranslateLanguage.ENGLISH.equals(language)) {
                            Toast.makeText(this, "英语翻译模型随应用提供。", Toast.LENGTH_SHORT).show();
                            showTranslationPacks();
                        } else if (GoogleOffline.deleting(language)) {
                            Toast.makeText(this, "正在删除，请稍后刷新列表。", Toast.LENGTH_SHORT).show();
                            showTranslationPacks();
                        } else if (installed.contains(language) && !GoogleOffline.downloading(language)) {
                            confirmTranslationPackDeletion(language);
                        } else {
                            showTranslationDownload(language);
                        }
                    }).setNegativeButton("关闭", null).show();
        });
    }

    private void confirmTranslationPackDeletion(String language) {
        String name = TranslationLanguages.name(language);
        new AlertDialog.Builder(this)
                .setTitle("删除" + name + "离线翻译包？")
                .setMessage("再次使用该语言进行离线翻译时，可以重新下载。")
                .setNegativeButton("取消", (dialog, which) -> showTranslationPacks())
                .setPositiveButton("删除", (dialog, which) -> {
                    AlertDialog deleting = new AlertDialog.Builder(this)
                            .setMessage("正在删除" + name + "离线翻译包…")
                            .setCancelable(false).show();
                    GoogleOffline.delete(language).addOnCompleteListener(task -> {
                        if (isFinishing() || isDestroyed()) return;
                        deleting.dismiss();
                        String message = task.isSuccessful() ? "已删除" + name + "离线翻译包"
                                : "删除失败，请重试。";
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                        showTranslationPacks();
                    });
                }).show();
    }

    private void showTranslationDownload(String language) {
        String name = TranslationLanguages.name(language);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(panel.dp(24), panel.dp(14), panel.dp(24), panel.dp(8));
        TextView message = new TextView(this);
        message.setTextSize(16);
        message.setText("建议使用 Wi-Fi，语言包通常约 30 MB。");
        message.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(message);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Panel.TEAL));
        progress.setContentDescription("正在下载并安装语言包");
        progress.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams progressLayout = new LinearLayout.LayoutParams(-1, panel.dp(6));
        progressLayout.topMargin = panel.dp(12);
        content.addView(progress, progressLayout);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(name + "离线翻译包")
                .setView(content)
                .setNegativeButton("关闭", null)
                .setPositiveButton("下载", null).create();
        dialog.show();
        Button download = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable start = () -> {
            message.setText("正在下载并安装 " + name + "…\n关闭此窗口后，可以从语言包列表回来查看。");
            progress.setVisibility(android.view.View.VISIBLE);
            download.setEnabled(false);
            GoogleOffline.download(language).addOnCompleteListener(this, task -> {
                if (!dialog.isShowing()) return;
                progress.setVisibility(android.view.View.GONE);
                if (task.isSuccessful()) {
                    message.setText(name + "离线翻译包已就绪。");
                    download.setVisibility(android.view.View.GONE);
                } else {
                    message.setText("下载失败，请检查网络和可用存储空间后重试。");
                    download.setText("重试");
                    download.setEnabled(true);
                }
            });
        };
        download.setOnClickListener(v -> start.run());
        if (GoogleOffline.downloading(language)) start.run();
    }

    private void chooseOcr() {
        String[] labels = {"跟随原文语言（自动识别时用拉丁文字）", "拉丁文字", "中文", "日文", "韩文"};
        new AlertDialog.Builder(this).setTitle("截图识字语言包")
                .setItems(labels, (dialog, index) -> {
                    if (index < 2) {
                        Account.prefs(this).edit().putString("ocr_script", index == 0 ? "" : OcrScripts.LATIN.name()).apply();
                        Toast.makeText(this, "已更新截图识字设置", Toast.LENGTH_SHORT).show();
                    } else downloadOcr(OcrScripts.values()[index - 1]);
                }).setNegativeButton("关闭", null).show();
    }

    private void downloadOcr(OcrScripts script) {
        TextRecognizer recognizer = script.recognizer();
        var client = ModuleInstall.getClient(getApplicationContext());
        TextView message = new TextView(this);
        message.setPadding(panel.dp(24), panel.dp(16), panel.dp(24), panel.dp(12));
        message.setText("正在检查 " + script.label + "识字包…");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("截图识字语言包")
                .setView(message).setPositiveButton("关闭", null).show();
        Runnable installed = () -> {
            if (!dialog.isShowing()) return;
            Account.prefs(this).edit().putString("ocr_script", script.name()).apply();
            message.setText(script.label + "识字包已就绪，已设为当前截图识字语言。");
        };
        Runnable failed = () -> {
            if (dialog.isShowing()) message.setText("下载未完成。请检查网络和 Google Play 服务后重试。");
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
                    else if (message.getText().toString().startsWith("正在检查")) message.setText("正在下载 " + script.label + "识字包…");
                }).addOnFailureListener(error -> failed.run());
    }

    private void languagePicker(SharedPreferences prefs, String label, String setting, String selected, boolean source) {
        ArrayList<String> tags = new ArrayList<>(TranslateLanguage.getAllLanguages());
        tags.sort((a, b) -> TranslationLanguages.name(a).compareTo(TranslationLanguages.name(b)));
        tags.add(0, source ? TranslationLanguages.AUTO : TranslationLanguages.SYSTEM);
        String[] names = new String[tags.size()];
        for (int i = 0; i < names.length; i++) names[i] = TranslationLanguages.name(tags.get(i));

        Button choice = panel.action(label + " · " + TranslationLanguages.name(selected), v -> {
            int current = tags.indexOf(prefs.getString(setting, selected));
            new AlertDialog.Builder(this).setTitle(label)
                    .setSingleChoiceItems(names, current, (dialog, index) -> {
                        prefs.edit().putString(setting, tags.get(index)).apply();
                        ((Button) v).setText(label + " · " + names[index]);
                        if (getCallingActivity() != null) setResult(RESULT_OK);
                        dialog.dismiss();
                    }).setNegativeButton("取消", null).show();
        });
        choice.setAllCaps(false);
    }

    @Override protected void onResume() {
        super.onResume();
        pickerSettings.setText(PassagePicker.available() ? "点选服务已开启 · 管理" : "去开启点选服务");
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(BubbleService.CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bubbleState, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(bubbleState, filter);
        updateBubble();
    }

    @Override protected void onStop() { unregisterReceiver(bubbleState); super.onStop(); }

    private void updateBubble() { bubble.setText(BubbleService.running() ? "关闭悬浮球" : "开启悬浮球"); }

    private void toggleBubble() {
        if (BubbleService.running()) { stopService(new Intent(this, BubbleService.class)); return; }
        if (Settings.canDrawOverlays(this)) { startBubble(); return; }
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), 71);
        } catch (ActivityNotFoundException e) {
            status.setText("请在系统设置中允许「句中词」显示在其他应用上层。");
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
        catch (IllegalArgumentException e) { base.setError("请输入有效的 HTTPS 地址"); return; }
        String name = model.getText().toString().trim();
        if (name.isEmpty()) { model.setError("请输入模型 ID"); return; }
        String token = secret.getText().toString().trim();
        try {
            if (token.isEmpty()) {
                Account old = Account.load(this);
                if (old == null || !old.base.equals(url)) {
                    secret.setError("请为这个服务地址输入 API Key"); return;
                }
                token = old.token;
            }
            new Account(url, name, token).save(this);
            secret.setText("");
            secret.setHint("已保存，留空沿用");
            status.setText("设置已保存。");
            if (getCallingActivity() != null) { setResult(RESULT_OK); finish(); }
        } catch (Exception e) {
            status.setText("未能保存密钥，请重新输入 API Key 后保存。");
        }
    }
}
