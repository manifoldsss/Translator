package app.wordlens.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public class LookupActivity extends Activity {
    private final Object bubbleToken = new Object();
    private LookupContent content;
    boolean awaitingClipboard;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppLanguage.context(base));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        content = new LookupContent(new LookupCard(this).panel,
                () -> startActivityForResult(SettingsActivity.llmIntent(this), 1), reselectAction());
        LookupContent.Session retained = (LookupContent.Session) getLastNonConfigurationInstance();
        if (retained != null) { content.reattach(retained); return; }
        if (this instanceof ClipboardLookupActivity) {
            if (state == null) awaitingClipboard = true;
            else showMessage(getString(R.string.clipboard_reopen));
            return;
        }
        loadPassage(content, state != null);
    }

    Runnable reselectAction() { return null; }

    void loadPassage(LookupContent content, boolean interrupted) {
        boolean shared = Intent.ACTION_SEND.equals(getIntent().getAction());
        CharSequence selected = getIntent().getCharSequenceExtra(
                shared ? Intent.EXTRA_TEXT : Intent.EXTRA_PROCESS_TEXT);
        if (shared && selected == null && getIntent().getClipData() != null
                && getIntent().getClipData().getItemCount() > 0)
            selected = getIntent().getClipData().getItemAt(0).getText();
        if (shared && (selected == null || selected.toString().trim().matches("(?i)https?://\\S+"))) {
            showMessage(getString(R.string.shared_no_text));
            return;
        }
        content.beginExternal(selected);
    }

    final void showMessage(String message) { content.showMessage(message); }
    final void showPickerHelp(int reason, Runnable openSettings) { content.showPickerHelp(reason, openSettings); }
    final void begin(CharSequence selected, boolean interrupted) { content.begin(selected, interrupted); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK) content.settingsChanged();
    }
    @Override public Object onRetainNonConfigurationInstance() { return content.session; }
    @Override public void onBackPressed() {
        if (!content.backToReading()) super.onBackPressed();
    }
    @Override protected void onStart() { super.onStart(); BubbleService.showBall(bubbleToken, false); }
    @Override protected void onStop() {
        content.stopAudio();
        BubbleService.showBall(bubbleToken, true);
        super.onStop();
    }

    @Override protected void onDestroy() {
        content.detach(!isChangingConfigurations());
        super.onDestroy();
    }
}
