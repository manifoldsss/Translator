package app.wordlens.reader;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class Panel {
    final android.content.Context host;
    final LinearLayout body;
    final ScrollView scroll;
    TextView readingBack;
    TextView engineLabel;
    static final int INK = 0xff172e31, TEAL = 0xff126d64;

    Panel(Activity host) {
        this(host,host.getString(R.string.settings_title));
    }
    Panel(Activity host,String heading) {
        this(host, new ScrollView(host), false);
        LinearLayout page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(0xfffffdf8);
        TextView title = new TextView(host);
        title.setText(heading);
        title.setTextSize(20);
        title.setTextColor(INK);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(dp(22), dp(14), dp(22), dp(12));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        page.addView(title);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        page.setFocusableInTouchMode(true);
        host.setContentView(page);
        if (Build.VERSION.SDK_INT >= 30) {
            host.getWindow().setDecorFitsSystemWindows(false);
            page.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
            android.view.WindowInsetsController controller = host.getWindow().getInsetsController();
            if (controller != null) {
                int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                host.getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
                host.getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
                controller.setSystemBarsAppearance(light, light);
            }
        }
    }

    Panel(android.content.Context host, ScrollView scroll, boolean compact) {
        this.host = host;
        this.scroll = scroll;
        body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(compact ? 16 : 22), dp(compact ? 0 : 14), dp(compact ? 16 : 22), dp(compact ? 8 : 16));
        if (!compact) body.setBackgroundColor(0xfffffdf8);
        scroll.addView(body);
    }

    int dp(int value) {
        return Math.round(host.getResources().getDisplayMetrics().density * value);
    }

    TextView text(String value, int size, boolean bold) {
        TextView view = new TextView(host);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(INK);
        view.setPadding(0, dp(6), 0, dp(5));
        view.setLineSpacing(dp(2), 1);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        body.addView(view);
        return view;
    }

    Button action(String label, View.OnClickListener listener) {
        return action(body, label, listener);
    }

    Button action(LinearLayout parent, String label, View.OnClickListener listener) {
        Button b = new Button(host, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(TEAL);
        b.setOnClickListener(listener);
        if (parent != body) {
            b.setTextSize(14);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(8), 0, dp(8), 0);
        }
        parent.addView(b);
        return b;
    }
}
