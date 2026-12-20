package app.wordlens.reader;

import android.app.Activity;
import app.wordlens.reader.SettingsActivity.Screen;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class AppNavigation {
    interface SelectTab { void select(Screen screen); }
    private final AppUi ui;
    private final LinearLayout root, toolbar, bottom;
    private final FrameLayout content;
    private final LinearLayout[] tabs;
    private final ImageView[] icons;
    private final Screen[] screens;
    private final TextView[] labels;
    private final TextView heading;
    private final ImageView back;
    private final Button usage;

    AppNavigation(Activity host, AppUi ui, Screen[] screens,
                  SelectTab select, Runnable goBack, Runnable showUsage) {
        this.ui = ui;
        this.screens = screens;
        root = ui.column();
        root.setBackgroundColor(ui.surface);
        root.setFocusableInTouchMode(true);

        toolbar = new LinearLayout(host);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPaddingRelative(ui.dp(16), 0, ui.dp(20), 0);
        toolbar.setMinimumHeight(ui.dp(62));
        back = ui.icon(R.drawable.app_back, ui.ink);
        back.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        back.setBackground(ui.interactive(Color.TRANSPARENT, 24));
        back.setContentDescription(host.getText(R.string.app_back));
        back.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        back.setOnClickListener(v -> goBack.run());
        back.setFocusable(true);
        toolbar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        heading = ui.text("", 26, ui.ink, true);
        heading.setPaddingRelative(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        AppUi.markHeading(heading);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        usage = ui.button(host.getText(R.string.nav_usage), false, v -> showUsage.run());
        toolbar.addView(usage);
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        content = new FrameLayout(host);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        bottom = new LinearLayout(host);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setBackgroundColor(ui.container);
        root.addView(bottom, new LinearLayout.LayoutParams(-1, -2));
        tabs = new LinearLayout[screens.length];
        icons = new ImageView[screens.length];
        labels = new TextView[screens.length];
        for (int index = 0; index < screens.length; index++) {
            Screen screen = screens[index];
            LinearLayout tab = tabs[index] = ui.column();
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(ui.dp(70));
            tab.setPadding(0, ui.dp(6), 0, ui.dp(6));
            tab.setBackground(ui.interactive(Color.TRANSPARENT, 24));
            tab.setContentDescription(host.getText(screens[index].tabTitle));
            tab.setOnClickListener(v -> select.select(screen));
            tab.setFocusable(true);
            ImageView icon = icons[index] = ui.icon(screens[index].icon, ui.muted);
            icon.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(4));
            tab.addView(icon, new LinearLayout.LayoutParams(ui.dp(64), ui.dp(32)));
            TextView label = labels[index] = ui.text(host.getText(screens[index].tabTitle), 12, ui.muted, true);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, ui.dp(3), 0, 0);
            tab.addView(label, new LinearLayout.LayoutParams(-1, -2));
            bottom.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        host.setContentView(root);
        styleInsets(host);
    }

    void show(View page, int title, Screen tab, boolean showBack, boolean showUsage) {
        root.requestFocus();
        content.removeAllViews();
        content.addView(page, new FrameLayout.LayoutParams(-1, -1));
        heading.setText(title);
        heading.setTextSize(showBack ? 22 : 26);
        back.setVisibility(showBack ? View.VISIBLE : View.GONE);
        usage.setVisibility(showUsage ? View.VISIBLE : View.GONE);
        for (int index = 0; index < tabs.length; index++) {
            boolean current = screens[index] == tab;
            tabs[index].setSelected(current);
            icons[index].setImageResource(current ? screens[index].selectedIcon : screens[index].icon);
            icons[index].setBackground(current ? ui.shape(ui.primaryContainer, 16) : null);
            icons[index].setImageTintList(ColorStateList.valueOf(current ? ui.onPrimaryContainer : ui.muted));
            labels[index].setTextColor(current ? ui.ink : ui.muted);
        }
    }

    private void styleInsets(Activity host) {
        if (Build.VERSION.SDK_INT < 30) return;
        host.getWindow().setDecorFitsSystemWindows(false);
        host.getWindow().setStatusBarColor(Color.TRANSPARENT);
        host.getWindow().setNavigationBarColor(Color.TRANSPARENT);
        WindowInsetsController controller = host.getWindow().getInsetsController();
        if (controller != null) {
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            boolean dark = (host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
        }
        root.setOnApplyWindowInsetsListener((view, window) -> {
            android.graphics.Insets bars = window.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            boolean typing = window.isVisible(WindowInsets.Type.ime());
            int bottomInset = typing ? Math.max(bars.bottom, window.getInsets(WindowInsets.Type.ime()).bottom) : 0;
            view.setPadding(bars.left, bars.top, bars.right, bottomInset);
            bottom.setPadding(0, 0, 0, bars.bottom);
            bottom.setVisibility(typing ? View.GONE : View.VISIBLE);
            return window;
        });
        root.requestApplyInsets();
    }
}
