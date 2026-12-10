package app.wordlens.reader;

import android.app.Activity;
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
    interface SelectTab { void select(int index); }
    private final AppUi ui;
    private final LinearLayout root, toolbar, bottom;
    private final FrameLayout content;
    private final LinearLayout[] tabs;
    private final ImageView[] icons;
    private final int[] images, selectedImages;
    private final TextView[] labels;
    private final TextView heading;
    private final ImageView back;
    private final Button usage;

    AppNavigation(Activity host, AppUi ui, int[] titles, int[] images, int[] selectedImages,
                  SelectTab select, Runnable goBack, Runnable showUsage) {
        this.ui = ui;
        this.images = images;
        this.selectedImages = selectedImages;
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
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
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
        tabs = new LinearLayout[titles.length];
        icons = new ImageView[titles.length];
        labels = new TextView[titles.length];
        for (int index = 0; index < titles.length; index++) {
            int tabIndex = index;
            LinearLayout tab = tabs[index] = ui.column();
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(ui.dp(70));
            tab.setPadding(0, ui.dp(6), 0, ui.dp(6));
            tab.setBackground(ui.interactive(Color.TRANSPARENT, 24));
            tab.setContentDescription(host.getText(titles[index]));
            tab.setOnClickListener(v -> select.select(tabIndex));
            tab.setFocusable(true);
            ImageView icon = icons[index] = ui.icon(images[index], ui.muted);
            icon.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(4));
            tab.addView(icon, new LinearLayout.LayoutParams(ui.dp(64), ui.dp(32)));
            TextView label = labels[index] = ui.text(host.getText(titles[index]), 12, ui.muted, true);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, ui.dp(3), 0, 0);
            tab.addView(label, new LinearLayout.LayoutParams(-1, -2));
            bottom.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        host.setContentView(root);
        styleInsets(host);
    }

    void show(View page, int title, int tab, boolean showBack, boolean showUsage) {
        root.requestFocus();
        content.removeAllViews();
        content.addView(page, new FrameLayout.LayoutParams(-1, -1));
        heading.setText(title);
        back.setVisibility(showBack ? View.VISIBLE : View.GONE);
        usage.setVisibility(showUsage ? View.VISIBLE : View.GONE);
        for (int index = 0; index < tabs.length; index++) {
            boolean current = index == tab;
            tabs[index].setSelected(current);
            icons[index].setImageResource(current ? selectedImages[index] : images[index]);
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
            int bottomInset = typing ? window.getInsets(WindowInsets.Type.ime()).bottom : 0;
            view.setPadding(bars.left, bars.top, bars.right, bottomInset);
            bottom.setPadding(0, 0, 0, bars.bottom);
            bottom.setVisibility(typing ? View.GONE : View.VISIBLE);
            return window;
        });
        root.requestApplyInsets();
    }
}
