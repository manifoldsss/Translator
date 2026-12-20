package app.wordlens.reader;

import android.content.Context;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;

public final class PassageResultActivity extends LookupActivity {
    static final String FROM_PICKER = "from_picker";
    private boolean reopenPicker;
    private static final String PARAGRAPHS = "paragraphs";
    private static final String INDEX = "index";
    private static final String TRANSLATION = "translation";
    private static final String CONFIRM = "confirm";

    static Intent intent(Context context, List<String> paragraphs, int index, String translation, boolean confirm,
                         OcrCorrection correction) {
        Intent intent = new Intent(context, PassageResultActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putStringArrayListExtra(PARAGRAPHS, new ArrayList<>(paragraphs))
                .putExtra(INDEX, index)
                .putExtra(TRANSLATION, translation)
                .putExtra(CONFIRM, confirm);
        if (correction != null) {
            intent.putExtra("lines", correction.lines).putExtra("included", correction.included)
                    .putExtra("breaks", correction.breaks).putExtra("suggest", correction.suggest);
        }
        return intent;
    }

    @Override Runnable reselectAction() {
        return () -> {
            // A shared screenshot already has its own tap target under the card.
            reopenPicker = getIntent().getBooleanExtra(FROM_PICKER, false);
            finish();
        };
    }

    @Override protected void onStop() {
        super.onStop();
        // Wait until the card has left the foreground before targeting the original app.
        if (reopenPicker) {
            reopenPicker = false;
            if (!PassagePicker.beginPicking()) {
                android.widget.Toast.makeText(this, R.string.picker_failed, android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override void loadPassage(LookupContent content, boolean interrupted) {
        ArrayList<String> paragraphs = getIntent().getStringArrayListExtra(PARAGRAPHS);
        int index = getIntent().getIntExtra(INDEX, -1);
        if (paragraphs == null || index < 0 || index >= paragraphs.size()) {
            finish();
            return;
        }
        Intent intent = getIntent();
        OcrCorrection correction = intent.hasExtra("lines") ? new OcrCorrection(intent.getStringArrayExtra("lines"),
                intent.getBooleanArrayExtra("included"), intent.getBooleanArrayExtra("breaks"),
                intent.getBooleanExtra("suggest", false)) : null;
        content.beginPicked(paragraphs, index, interrupted, intent.getBooleanExtra(CONFIRM, false),
                intent.getStringExtra(TRANSLATION), correction);
    }
}
