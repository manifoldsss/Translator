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
            if (clip == null || clip.getItemCount() == 0) { showMessage(getString(R.string.clipboard_empty)); return; }
            ClipDescription description = clip.getDescription();
            if (Build.VERSION.SDK_INT >= 24) {
                PersistableBundle extras = description.getExtras();
                if (extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE",false)) {
                    showMessage(getString(R.string.clipboard_sensitive)); return;
                }
            }
            // Only plain text is eligible. Never resolve clipboard URIs or open shared files.
            CharSequence copied = clip.getItemAt(0).getText();
            if (copied == null || copied.toString().trim().isEmpty()) {
                showMessage(getString(R.string.clipboard_no_text)); return;
            }
            begin(copied, false);
        } catch (SecurityException e) { showMessage(getString(R.string.clipboard_denied)); }
    }
}
