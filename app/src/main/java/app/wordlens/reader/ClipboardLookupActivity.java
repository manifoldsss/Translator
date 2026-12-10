package app.wordlens.reader;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;

/** Only the app's own bubble can launch this activity. The clipboard is read once, on focus. */
public final class ClipboardLookupActivity extends LookupActivity {
    private boolean consumed;
    private int failure;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null && state.getInt("clipboard_failure") != 0) {
            showClipboardFailure(state.getInt("clipboard_failure"));
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("clipboard_failure", failure);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || consumed || !awaitingClipboard) return;
        consumed = true;
        awaitingClipboard = false;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) { showClipboardFailure(R.string.clipboard_empty); return; }
            ClipDescription description = clip.getDescription();
            if (Build.VERSION.SDK_INT >= 24) {
                PersistableBundle extras = description.getExtras();
                if (extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE",false)) {
                    showClipboardFailure(R.string.clipboard_sensitive); return;
                }
            }
            // Only plain text is eligible. Never resolve clipboard URIs or open shared files.
            CharSequence copied = clip.getItemAt(0).getText();
            if (copied == null || copied.toString().trim().isEmpty()) {
                showClipboardFailure(R.string.clipboard_no_text); return;
            }
            begin(copied, false);
        } catch (SecurityException e) { showClipboardFailure(R.string.clipboard_denied); }
    }

    private void showClipboardFailure(int reason) {
        failure = reason;
        if (PassagePicker.available()) {
            showMessage(getString(reason));
            return;
        }
        showPickerHelp(reason, () -> {
            if (PassagePicker.openSettings(this)) finish();
        });
    }
}
