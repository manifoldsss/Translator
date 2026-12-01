package app.wordlens.reader;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

/** 固定在屏幕底部、只能上下调高度的小卡片。 */
final class LookupCard {
    private static final String DARK_CARD = "darkCard";

    final Panel panel;
    final FrameLayout root;
    private final Context host;
    private final Window window;
    private final LinearLayout card;
    private final GradientDrawable surface;
    private final TextView back;
    private final ImageButton appearance, close;
    private final int safeHeight, edge, width;
    private int preferredHeight;
    private final SharedPreferences placement;
    private boolean dark;

    LookupCard(Activity host) {
        this(host, host.getWindow(), host::finish);
        host.setFinishOnTouchOutside(true);
    }

    LookupCard(Context host, Runnable close) {
        this(host, null, close);
    }

    private LookupCard(Context host, Window window, Runnable closeCard) {
        this.host = host;
        this.window = window;
        edge = dp(8);
        Rect safe = availableBounds();
        safeHeight = safe.height();
        placement = host.getSharedPreferences("lookup_position", Context.MODE_PRIVATE);
        dark = placement.getBoolean(DARK_CARD, false);
        width = Math.max(1, safe.width());
        preferredHeight = Math.min(dp(placement.getInt("heightDp", 0)), maxHeight());

        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        surface = new GradientDrawable();
        int corner = dp(18);
        surface.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        card.setBackground(surface);
        card.setClipToOutline(true);
        if (window != null) window.setElevation(dp(8));

        FrameLayout bar = new FrameLayout(host);
        int buttonSize = dp(48);
        int gripWidth = Math.min(dp(64), Math.max(dp(24), width - 4 * buttonSize));
        int backWidth = Math.min(dp(132), Math.max(0, (width - gripWidth) / 2));
        back = new TextView(host);
        back.setText(backWidth >= dp(90) ? host.getString(R.string.back_source_arrow) : "←");
        back.setContentDescription(host.getString(R.string.back_source));
        back.setSingleLine(true);
        back.setEllipsize(TextUtils.TruncateAt.END);
        back.setTextSize(15);
        back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        back.setPaddingRelative(dp(14), 0, dp(4), 0);
        back.setVisibility(View.GONE);
        FrameLayout.LayoutParams backLocation = new FrameLayout.LayoutParams(
                backWidth, buttonSize, Gravity.START);
        bar.addView(back, backLocation);

        // 顶部横杠只负责上下调高度
        FrameLayout grip = new FrameLayout(host);
        grip.setContentDescription(host.getString(R.string.resize_card));
        View line = new View(host);
        GradientDrawable handle = new GradientDrawable();
        handle.setColor(0xff27a07e);
        handle.setCornerRadius(dp(3));
        line.setBackground(handle);
        grip.addView(line, new FrameLayout.LayoutParams(dp(34), dp(4), Gravity.CENTER));
        bar.addView(grip, new FrameLayout.LayoutParams(gripWidth, buttonSize, Gravity.CENTER));
        grip.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            int startHeight;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        startHeight = preferredHeight > 0 ? preferredHeight : card.getHeight();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        preferredHeight = clampHeight(startHeight + Math.round(downY - e.getRawY()));
                        ViewGroup.LayoutParams layout = card.getLayoutParams();
                        if (layout.height != preferredHeight) {
                            layout.height = preferredHeight;
                            card.setLayoutParams(layout);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        persistHeight();
                        return true;
                    default:
                        return true;
                }
            }
        });

        appearance = headerButton();
        appearance.setOnClickListener(v -> {
            dark = !dark;
            placement.edit().putBoolean(DARK_CARD, dark).apply();
            applyPalette(palette());
        });
        FrameLayout.LayoutParams appearanceLocation = new FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.END);
        appearanceLocation.setMarginEnd(buttonSize);
        bar.addView(appearance, appearanceLocation);

        close = headerButton();
        close.setImageResource(R.drawable.card_close);
        close.setContentDescription(host.getText(R.string.close));
        close.setOnClickListener(v -> closeCard.run());
        bar.addView(close, new FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.END));
        card.addView(bar, new LinearLayout.LayoutParams(-1, buttonSize));

        ScrollView scroll = new ScrollView(host) {
            @Override protected void onMeasure(int w, int h) {
                int limit = Math.max(0, (preferredHeight > 0 ? preferredHeight : safeHeight / 2) - buttonSize);
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) limit = Math.min(limit, MeasureSpec.getSize(h));
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        scroll.setScrollbarFadingEnabled(false);
        AppUi colors = palette();
        panel = new Panel(host, scroll, colors);
        panel.readingBack = back;
        applyPalette(colors);
        card.addView(scroll);
        // Resize the bottom-aligned view without resizing the Android window on every drag event.
        root = new FrameLayout(host);
        if (Build.VERSION.SDK_INT >= 29) root.setForceDarkAllowed(false);
        root.setOnClickListener(v -> closeCard.run());
        card.setClickable(true);
        root.addView(card, new FrameLayout.LayoutParams(-1, preferredHeight > 0 ? preferredHeight : -2, Gravity.BOTTOM));
        if (window != null) {
            window.setContentView(root);
            card.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> {
                if (focused) hideNavigation();
            });
            align();
        }
    }

    private ImageButton headerButton() {
        ImageButton button = new ImageButton(host);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        return button;
    }

    private AppUi palette() {
        return new AppUi(AppAppearance.withNightMode(host, dark));
    }

    private void applyPalette(AppUi colors) {
        surface.setColor(colors.card);
        surface.setStroke(dp(1), colors.outline);
        back.setTextColor(colors.primary);
        back.setBackground(colors.interactive(Color.TRANSPARENT, 16));
        appearance.setImageResource(dark ? R.drawable.card_light : R.drawable.card_dark);
        CharSequence label = host.getText(dark ? R.string.card_switch_light : R.string.card_switch_dark);
        appearance.setContentDescription(label);
        if (Build.VERSION.SDK_INT >= 26) appearance.setTooltipText(label);
        appearance.setImageTintList(ColorStateList.valueOf(colors.muted));
        appearance.setBackground(colors.interactive(Color.TRANSPARENT, 24));
        close.setImageTintList(ColorStateList.valueOf(colors.muted));
        close.setBackground(colors.interactive(Color.TRANSPARENT, 24));
        panel.setLookupColors(colors);
    }

    private void hideNavigation() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.navigationBars());
            }
        } else {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private Rect availableBounds() {
        WindowManager manager = window == null ? host.getSystemService(WindowManager.class) : window.getWindowManager();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = manager.getCurrentWindowMetrics();
            Rect bounds = new Rect(metrics.getBounds());
            android.graphics.Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bounds.inset(insets.left, insets.top, insets.right, insets.bottom);
            return bounds;
        }
        android.graphics.Point size = new android.graphics.Point();
        manager.getDefaultDisplay().getSize(size);
        return new Rect(0, 0, size.x, size.y);
    }

    private int maxHeight() {
        return Math.max(1, safeHeight - 2 * edge);
    }

    private int clampHeight(int value) {
        return Math.min(maxHeight(), Math.max(dp(140), value));
    }

    private void persistHeight() {
        if (preferredHeight <= 0) return;
        float density = host.getResources().getDisplayMetrics().density;
        placement.edit().putInt("heightDp", Math.round(preferredHeight / density)).apply();
    }

    private void align() {
        WindowManager.LayoutParams params = window.getAttributes();
        boolean fitChanged = false;
        if (Build.VERSION.SDK_INT >= 30) {
            int types = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
            int sides = WindowInsets.Side.LEFT | WindowInsets.Side.TOP | WindowInsets.Side.RIGHT;
            fitChanged = params.getFitInsetsTypes() != types || params.getFitInsetsSides() != sides
                    || params.isFitInsetsIgnoringVisibility();
            if (fitChanged) {
                params.setFitInsetsTypes(types);
                params.setFitInsetsSides(sides);
                params.setFitInsetsIgnoringVisibility(false);
            }
        }
        int targetHeight = WindowManager.LayoutParams.MATCH_PARENT;
        int gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        if (!fitChanged && params.width == width && params.height == targetHeight
                && params.gravity == gravity && params.x == 0 && params.y == 0) return;
        params.gravity = gravity;
        params.width = width;
        params.height = targetHeight;
        params.x = 0;
        params.y = 0;
        window.setAttributes(params);
    }

    private int dp(int n) { return Math.round(n * host.getResources().getDisplayMetrics().density); }
}
