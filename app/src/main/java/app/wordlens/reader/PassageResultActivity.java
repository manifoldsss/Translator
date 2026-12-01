package app.wordlens.reader;

import android.content.Context;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;

public final class PassageResultActivity extends LookupActivity {
    private static final String PARAGRAPHS = "paragraphs";
    private static final String INDEX = "index";
    private static final String TRANSLATION = "translation";
    private static final String CONFIRM = "confirm";

    static Intent intent(Context context, List<String> paragraphs, int index, String translation, boolean confirm) {
        return new Intent(context, PassageResultActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putStringArrayListExtra(PARAGRAPHS, new ArrayList<>(paragraphs))
                .putExtra(INDEX, index)
                .putExtra(TRANSLATION, translation)
                .putExtra(CONFIRM, confirm);
    }

    @Override void loadPassage(LookupContent content, boolean interrupted) {
        ArrayList<String> paragraphs = getIntent().getStringArrayListExtra(PARAGRAPHS);
        int index = getIntent().getIntExtra(INDEX, -1);
        if (paragraphs == null || index < 0 || index >= paragraphs.size()) {
            finish();
            return;
        }
        content.beginPicked(paragraphs, index, interrupted, getIntent().getBooleanExtra(CONFIRM, false),
                getIntent().getStringExtra(TRANSLATION));
    }
}
