package app.wordlens.reader;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;

/** Read plain text once on focus. Save only failure codes across recreation. */
public final class ClipboardLookupActivity extends LookupActivity {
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
        if (!focus || !awaitingClipboard) return;
        awaitingClipboard = false;
        ClipData clip;
        try {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard == null) throw new IllegalStateException();
            clip = clipboard.getPrimaryClip();
        } catch (SecurityException | IllegalStateException e) {
            showClipboardFailure(R.string.clipboard_denied);
            return;
        }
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
        if (copied == null || Completion.blank(copied)) {
            showClipboardFailure(R.string.clipboard_no_text); return;
        }
        if (copied.toString().trim().length() > OcrSegmenter.MAX_PARAGRAPH_LENGTH) {
            showClipboardFailure(R.string.selection_long);
            return;
        }
        begin(copied, false);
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
