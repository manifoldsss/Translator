package app.wordlens.reader;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class AppUi {
    final Context context;
    final int surface, card, container, ink, muted, outline;
    final int primary, onPrimary, primaryContainer, onPrimaryContainer;

    AppUi(Context context) {
        this.context = context;
        surface = context.getColor(R.color.app_surface);
        card = context.getColor(R.color.app_card);
        container = context.getColor(R.color.app_container);
        ink = context.getColor(R.color.app_ink);
        muted = context.getColor(R.color.app_muted);
        outline = context.getColor(R.color.app_outline);
        primary = context.getColor(R.color.app_primary);
        onPrimary = context.getColor(R.color.app_on_primary);
        primaryContainer = context.getColor(R.color.app_primary_container);
        onPrimaryContainer = context.getColor(R.color.app_on_primary_container);
    }

    int dp(int size) { return dp(context, size); }

    static int dp(Context context, int size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }

    static void markHeading(TextView heading) {
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    RippleDrawable interactive(int background, int radius) {
        return interactive(shape(background, radius), radius);
    }

    private RippleDrawable interactive(Drawable background, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((primary & 0x00ffffff) | 0x24000000),
                background, shape(0xffffffff, radius));
    }

    Drawable outlinedPill() {
        GradientDrawable border = shape(card, 24);
        border.setStroke(dp(1), outline);
        return new InsetDrawable(interactive(border, 24), 0, dp(5), 0, dp(5));
    }

    TextView text(CharSequence value, int size, int color, boolean strong) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return text;
    }

    Button button(CharSequence label, boolean filled, View.OnClickListener click) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(filled ? onPrimary : primary);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(16), dp(8), dp(16), dp(8));
        button.setBackground(interactive(filled ? primary : card, 24));
        button.setOnClickListener(click);
        return button;
    }

    ImageView icon(int resource, int color) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(resource);
        icon.setImageTintList(ColorStateList.valueOf(color));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    void add(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(gap);
        parent.addView(child, lp);
    }

    TextView section(LinearLayout parent, int title, int gap) {
        TextView heading = text(context.getText(title), 14, primary, true);
        heading.setPadding(dp(4), 0, dp(4), dp(7));
        markHeading(heading);
        add(parent, heading, gap);
        return heading;
    }

    void emptyState(LinearLayout parent, int image, int title, int message) {
        LinearLayout empty = column();
        empty.setBackground(shape(card, 22));
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(20), dp(22), dp(20), dp(22));
        ImageView symbol = icon(image, onPrimaryContainer);
        symbol.setBackground(shape(primaryContainer, 22));
        symbol.setPadding(dp(10), dp(10), dp(10), dp(10));
        empty.addView(symbol, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView heading = text(context.getText(title), 18, ink, true);
        heading.setGravity(Gravity.CENTER);
        add(empty, heading, 12);
        TextView description = text(context.getText(message), 14, muted, false);
        description.setGravity(Gravity.CENTER);
        add(empty, description, 6);
        add(parent, empty, 0);
    }

    TextView row(LinearLayout parent, CharSequence title, CharSequence detail, View.OnClickListener click) {
        Row item = createRow();
        item.bind(title, detail);
        item.view.setOnClickListener(click);
        item.view.setFocusable(true);
        add(parent, item.view, 6);
        return item.summary;
    }

    LinearLayout group(LinearLayout parent, int heading, int gap) {
        if (heading != 0) section(parent, heading, gap);
        LinearLayout box = column();
        box.setBackground(shape(card, 22));
        box.setClipToOutline(true);
        add(parent, box, heading == 0 ? gap : 0);
        return box;
    }

    void divider(LinearLayout group, int inset) {
        View line = new View(context);
        line.setBackgroundColor(outline);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
        lp.setMarginStart(dp(inset));
        lp.setMarginEnd(dp(16));
        group.addView(line, lp);
    }

    TextView option(LinearLayout group, int glyph, int title, CharSequence detail, View.OnClickListener click) {
        if (group.getChildCount() > 0) divider(group, 56);
        Row item = createRow();
        item.bind(context.getText(title), detail);
        item.summary.setMaxLines(Integer.MAX_VALUE);
        item.summary.setEllipsize(null);
        item.view.setMinimumHeight(dp(detail == null ? 56 : 72));
        item.view.setBackground(interactive(android.graphics.Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(23), dp(23));
        iconSize.setMarginEnd(dp(17));
        item.view.addView(icon(glyph, primary), 0, iconSize);
        item.view.setOnClickListener(click);
        item.view.setFocusable(true);
        group.addView(item.view);
        return item.summary;
    }

    android.widget.Switch toggle(LinearLayout group, int title, int message, boolean checked) {
        if (group.getChildCount() > 0) divider(group, 16);
        android.widget.Switch control = new android.widget.Switch(context);
        control.setText(title);
        control.setTextSize(16);
        control.setTextColor(ink);
        control.setPadding(dp(16), dp(8), dp(16), dp(4));
        control.setSwitchPadding(dp(10));
        control.setMinHeight(dp(50));
        control.setChecked(checked);
        group.addView(control);
        description(group, message);
        return control;
    }

    void description(LinearLayout parent, int message) {
        TextView note = text(context.getText(message), 14, muted, false);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(dp(16), 0, dp(16), dp(14));
        parent.addView(note);
    }

    Row createRow() {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(16), dp(12), dp(12), dp(12));
        row.setBackground(interactive(card, 16));
        LinearLayout labels = column();
        TextView name = text("", 16, ink, true);
        labels.addView(name);
        TextView summary = text("", 13, muted, false);
        summary.setMaxLines(2);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        summary.setPadding(0, dp(3), 0, 0);
        summary.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            public void afterTextChanged(android.text.Editable text) { }
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                summary.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
            }
        });
        labels.addView(summary);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(icon(R.drawable.app_forward, muted), new LinearLayout.LayoutParams(dp(24), dp(24)));
        return new Row(row, name, summary);
    }

    static final class Row {
        final LinearLayout view;
        final TextView name, summary;

        Row(LinearLayout view, TextView name, TextView summary) {
            this.view = view;
            this.name = name;
            this.summary = summary;
        }

        void bind(CharSequence title, CharSequence detail) {
            name.setText(title);
            summary.setText(detail);
        }
    }
}
