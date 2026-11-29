package app.wordlens.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public class LookupActivity extends Activity {
    private LookupContent content;
    boolean awaitingClipboard;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        content = new LookupContent(new LookupCard(this).panel,
                () -> startActivityForResult(new Intent(this, SettingsActivity.class), 1));
        LookupContent.Session retained = (LookupContent.Session) getLastNonConfigurationInstance();
        if (retained != null) { content.reattach(retained); return; }
        if (this instanceof ClipboardLookupActivity) {
            if (state == null) awaitingClipboard = true;
            else showMessage("请关闭卡片，再点悬浮球重新查词。");
            return;
        }
        boolean shared = Intent.ACTION_SEND.equals(getIntent().getAction());
        CharSequence selected = getIntent().getCharSequenceExtra(
                shared ? Intent.EXTRA_TEXT : Intent.EXTRA_PROCESS_TEXT);
        if (shared && selected == null && getIntent().getClipData() != null
                && getIntent().getClipData().getItemCount() > 0)
            selected = getIntent().getClipData().getItemAt(0).getText();
        if (shared && (selected == null || selected.toString().trim().matches("(?i)https?://\\S+"))) {
            showMessage("分享中没有附带正文。请回到帖子，点「译」再点正文，或复制正文查词。");
            return;
        }
        begin(selected, state != null);
    }

    final void showMessage(String message) { content.showMessage(message); }
    final void begin(CharSequence selected, boolean interrupted) { content.begin(selected, interrupted); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK) content.settingsChanged();
    }
    @Override public Object onRetainNonConfigurationInstance() { return content.session; }
    @Override public void onBackPressed() {
        if (!content.backToReading()) super.onBackPressed();
    }
    @Override protected void onStart() { super.onStart(); BubbleService.showBall(false); }
    @Override protected void onStop() { BubbleService.showBall(true); super.onStop(); }

    @Override protected void onDestroy() {
        content.detach(!isChangingConfigurations());
        super.onDestroy();
    }
}
