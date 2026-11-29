package app.wordlens.reader;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.PersistableBundle;

/** Only the app's own bubble can launch this activity. The clipboard is read once, on focus. */
public final class ClipboardLookupActivity extends LookupActivity {
    private boolean consumed;

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || consumed || !awaitingClipboard) return;
        consumed = true;
        awaitingClipboard = false;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) { showMessage("请先在原应用复制一个词或一句话。"); return; }
            ClipDescription description = clip.getDescription();
            if (Build.VERSION.SDK_INT >= 24) {
                PersistableBundle extras = description.getExtras();
                if (extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE",false)) {
                    showMessage("这段剪贴板内容已标记为敏感。请重新复制要翻译的文字。"); return;
                }
            }
            // Only plain text is eligible. Never resolve clipboard URIs or open shared files.
            CharSequence copied = clip.getItemAt(0).getText();
            if (copied == null || copied.toString().trim().isEmpty()) {
                showMessage("剪贴板里没有可翻译的文字。"); return;
            }
            begin(copied, false);
        } catch (SecurityException e) { showMessage("系统未允许读取剪贴板，请重新复制后再点悬浮球。"); }
    }
}
