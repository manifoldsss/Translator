package app.wordlens.reader;

import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;

final class Panel {
    interface PaletteBinding { void apply(AppUi colors); }

    final android.content.Context host;
    final LinearLayout body;
    final ScrollView scroll;
    final AppUi app;
    private final ArrayList<PaletteBinding> lookupBindings = new ArrayList<>();
    private AppUi lookupColors;
    TextView readingBack;
    static final int INK = 0xff172e31, TEAL = 0xff126d64;

    Panel(android.content.Context host, ScrollView scroll, AppUi colors) {
        this(host, scroll, null, colors);
    }

    Panel(AppUi app) {
        this(app.context, new ScrollView(app.context), app, null);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
    }

    private Panel(android.content.Context host, ScrollView scroll, AppUi app, AppUi lookupColors) {
        this.host = host;
        this.scroll = scroll;
        this.app = app;
        this.lookupColors = lookupColors;
        boolean compact = lookupColors != null;
        body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(compact ? 16 : 22), dp(compact ? 0 : 14), dp(compact ? 16 : 22), dp(compact ? 8 : 16));
        if (!compact) body.setBackgroundColor(app.surface);
        scroll.addView(body);
    }

    int dp(int value) {
        return Math.round(host.getResources().getDisplayMetrics().density * value);
    }

    void clearLookupContent() {
        body.removeAllViews();
        lookupBindings.clear();
    }

    void bindLookupColors(PaletteBinding binding) {
        lookupBindings.add(binding);
        binding.apply(lookupColors);
    }

    void setLookupColors(AppUi colors) {
        lookupColors = colors;
        for (PaletteBinding binding : lookupBindings) binding.apply(colors);
    }

    AppUi lookupColors() { return lookupColors; }

    void lookupDivider() {
        View line = new View(host);
        bindLookupColors(colors -> line.setBackgroundColor(colors.outline));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(1));
        layout.topMargin = dp(12);
        layout.bottomMargin = dp(12);
        body.addView(line, layout);
    }

    LinearLayout lookupTools() {
        LinearLayout tools = new LinearLayout(host) {
            @Override protected void onMeasure(int width, int height) {
                int needed = 0;
                int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                for (int i = 0; i < getChildCount(); i++) {
                    View button = getChildAt(i);
                    button.measure(unspecified, unspecified);
                    needed += button.getMeasuredWidth();
                }
                needed += dp(8) * Math.max(0, getChildCount() - 1);
                boolean stack = MeasureSpec.getMode(width) != MeasureSpec.UNSPECIFIED
                        && needed > MeasureSpec.getSize(width);
                setOrientation(stack ? VERTICAL : HORIZONTAL);
                super.onMeasure(width, height);
            }
        };
        GradientDrawable gap = new GradientDrawable();
        gap.setColor(Color.TRANSPARENT);
        gap.setSize(dp(8), 0);
        tools.setDividerDrawable(gap);
        tools.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(6);
        body.addView(tools, layout);
        return tools;
    }

    void lookupTool(LinearLayout tools, int label, View.OnClickListener listener) {
        Button button = new Button(host, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setOnClickListener(listener);
        bindLookupColors(colors -> {
            button.setBackground(colors.outlinedPill());
            button.setTextColor(colors.primary);
            button.setPaddingRelative(dp(12), dp(9), dp(12), dp(9));
        });
        tools.addView(button, new LinearLayout.LayoutParams(-2, -2));
    }

    TextView text(String value, int size, boolean bold) {
        TextView view = app == null ? new TextView(host) : app.text(value, size, bold ? app.ink : app.muted, bold);
        if (app == null) {
            view.setText(value);
            view.setTextSize(size);
            bindLookupColors(colors -> view.setTextColor(colors.ink));
            if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        view.setPadding(0, dp(6), 0, dp(5));
        view.setLineSpacing(dp(2), 1);
        body.addView(view);
        return view;
    }

    Button action(String label, View.OnClickListener listener) {
        return action(body, label, listener);
    }

    Button action(LinearLayout parent, String label, View.OnClickListener listener) {
        return action(parent, label, listener, false);
    }

    Button lookupWordAction(LinearLayout parent, String label, View.OnClickListener listener) {
        return action(parent, label, listener, true);
    }

    private Button action(LinearLayout parent, String label, View.OnClickListener listener, boolean wordAction) {
        if (app != null) {
            Button button = app.button(label, false, listener);
            button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            app.add(parent, button, 5);
            return button;
        }
        Button b = new Button(host, null, android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setText(label);
        b.setOnClickListener(listener);
        if (parent != body) {
            b.setTextSize(14);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(8), 0, dp(8), 0);
        }
        Drawable defaultBackground = b.getBackground();
        bindLookupColors(colors -> {
            int nightMode = colors.context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            boolean emphasize = wordAction && nightMode == Configuration.UI_MODE_NIGHT_YES;
            b.setTextColor(emphasize ? colors.onPrimaryContainer : colors.primary);
            if (wordAction) {
                b.setBackground(emphasize
                        ? new InsetDrawable(colors.interactive(colors.primaryContainer, 24), 0, dp(5), 0, dp(5))
                        : defaultBackground);
                b.setPaddingRelative(dp(10), 0, dp(10), 0);
            }
        });
        if (wordAction) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            if (parent.getChildCount() > 0) params.setMarginStart(dp(6));
            parent.addView(b, params);
        } else {
            parent.addView(b);
        }
        return b;
    }
}
