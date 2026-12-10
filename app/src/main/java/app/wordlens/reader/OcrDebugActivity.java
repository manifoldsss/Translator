package app.wordlens.reader;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

public final class OcrDebugActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppUi ui = new AppUi(this);
        List<String> failures = SegmentationCases.failures();
        int total = SegmentationCases.count();

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setBackgroundColor(ui.surface);
        LinearLayout content = ui.column();
        int padding = ui.dp(24);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content);

        TextView summary = new TextView(this);
        summary.setText((total - failures.size()) + " / " + total + " 通过");
        summary.setTextSize(24);
        summary.setTextColor(ui.primary);
        content.addView(summary);

        for (String failure : failures) {
            TextView row = new TextView(this);
            row.setText(failure);
            row.setTextSize(15);
            row.setTextColor(ui.ink);
            row.setPadding(0, ui.dp(16), 0, 0);
            content.addView(row);
        }
        setContentView(scroll);
    }
}
