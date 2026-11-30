package app.wordlens.reader;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.*;
import android.widget.*;

/** 固定在屏幕底部、只能上下调高度的小卡片。 */
final class LookupCard {
    private static final int SURFACE_COLOR = 0xfffffdf7;
    final Panel panel;
    private final Context host;
    private final Window window;
    private final LinearLayout card;
    private final int safeHeight, edge, width, windowWidth, navigationHeight;
    private int footerHeight;
    private int preferredHeight;
    private final SharedPreferences placement;

    LookupCard(Activity host) {
        this(host, host.getWindow(), host::finish);
        host.setFinishOnTouchOutside(true);
    }

    LookupCard(Context host, Window window, Runnable closeCard) {
        this.host = host;
        this.window = window;
        edge = dp(8);
        Rect safe = availableBounds();
        safeHeight = safe.height();
        windowWidth = safe.width();
        navigationHeight = bottomNavigationHeight();
        footerHeight = edge + navigationHeight;
        placement = host.getSharedPreferences("lookup_position", Context.MODE_PRIVATE);
        width = Math.max(1, safe.width() - 2 * edge);
        preferredHeight = Math.min(dp(placement.getInt("heightDp", 0)), maxHeight());

        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(SURFACE_COLOR);
        surface.setCornerRadius(dp(18));
        surface.setStroke(dp(1), 0xffb9d1c6);
        card.setBackground(surface);
        card.setClipToOutline(true);
        window.setElevation(dp(8));

        FrameLayout bar = new FrameLayout(host);
        TextView back = new TextView(host);
        int headerSideWidth = Math.max(0, width / 2 - dp(34));
        int backWidth = Math.max(0, Math.min(dp(88), headerSideWidth - dp(44)));
        back.setText(backWidth >= dp(80) ? host.getString(R.string.back_source_arrow) : "←");
        back.setContentDescription(host.getString(R.string.back_source));
        back.setSingleLine(true);
        back.setTextColor(Panel.TEAL);
        back.setTextSize(15);
        back.setGravity(Gravity.CENTER);
        back.setVisibility(View.GONE);
        FrameLayout.LayoutParams backLocation = new FrameLayout.LayoutParams(
                backWidth, dp(40), Gravity.END);
        backLocation.rightMargin = dp(44);
        bar.addView(back, backLocation);

        // 顶部横杠只负责上下调高度
        FrameLayout grip = new FrameLayout(host);
        grip.setContentDescription(host.getString(R.string.resize_card));
        View line = new View(host);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xff9bb5a9);
        shape.setCornerRadius(dp(3));
        line.setBackground(shape);
        grip.addView(line, new FrameLayout.LayoutParams(dp(34), dp(4), Gravity.CENTER));
        bar.addView(grip, new FrameLayout.LayoutParams(dp(64), dp(40), Gravity.CENTER));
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
                        align();
                        return true;
                    case MotionEvent.ACTION_UP:
                        persistHeight();
                        return true;
                    default:
                        return true;
                }
            }
        });

        TextView close = new TextView(host);
        close.setText("×");
        close.setTextColor(0xff51665e);
        close.setTextSize(22);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription(host.getString(R.string.close));
        close.setOnClickListener(v -> closeCard.run());
        bar.addView(close, new FrameLayout.LayoutParams(dp(44), dp(40), Gravity.END));
        TextView engine = new TextView(host);
        engine.setTextColor(Panel.TEAL);
        engine.setTextSize(12);
        engine.setSingleLine(true);
        engine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        engine.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams engineLocation = new FrameLayout.LayoutParams(
                Math.max(0, Math.min(dp(104), headerSideWidth - dp(16))), dp(40), Gravity.START);
        engineLocation.leftMargin = dp(16);
        bar.addView(engine, engineLocation);
        card.addView(bar, new LinearLayout.LayoutParams(-1, dp(40)));

        ScrollView scroll = new ScrollView(host) {
            @Override protected void onMeasure(int w, int h) {
                int limit = Math.max(0, (preferredHeight > 0 ? preferredHeight : safeHeight / 2) - dp(40));
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) limit = Math.min(limit, MeasureSpec.getSize(h));
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        panel = new Panel(host, scroll, true);
        panel.readingBack = back;
        panel.engineLabel = engine;
        card.addView(scroll);
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(width, -2);
        cardLayout.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(card, cardLayout);
        View footer = new View(host);
        footer.setBackgroundColor(SURFACE_COLOR);
        footer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(footer, new LinearLayout.LayoutParams(-1, footerHeight));
        window.setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                int height = edge + (insets.isVisible(WindowInsets.Type.ime()) ? 0 : navigationHeight);
                if (height != footerHeight) {
                    footerHeight = height;
                    ViewGroup.LayoutParams layout = footer.getLayoutParams();
                    layout.height = height;
                    footer.setLayoutParams(layout);
                    align();
                }
                return insets;
            });
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setNavigationBarColor(SURFACE_COLOR);
            if (Build.VERSION.SDK_INT >= 26) {
                View decor = window.getDecorView();
                decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            } else window.setNavigationBarColor(0xff172e31);
        }
        align();
    }

    private int bottomNavigationHeight() {
        if (Build.VERSION.SDK_INT < 30) return 0;
        return window.getWindowManager().getCurrentWindowMetrics().getWindowInsets()
                .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout()).bottom;
    }

    private Rect availableBounds() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = window.getWindowManager().getCurrentWindowMetrics();
            Rect bounds = new Rect(metrics.getBounds());
            android.graphics.Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bounds.inset(insets.left, insets.top, insets.right, insets.bottom);
            return bounds;
        }
        android.graphics.Point size = new android.graphics.Point();
        window.getWindowManager().getDefaultDisplay().getSize(size);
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
                    || !params.isFitInsetsIgnoringVisibility();
            if (fitChanged) {
                params.setFitInsetsTypes(types);
                params.setFitInsetsSides(sides);
                params.setFitInsetsIgnoringVisibility(true);
            }
        }
        int targetHeight = preferredHeight > 0 ? preferredHeight + footerHeight : WindowManager.LayoutParams.WRAP_CONTENT;
        int gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        if (!fitChanged && params.width == windowWidth && params.height == targetHeight
                && params.gravity == gravity && params.x == 0 && params.y == 0) return;
        params.gravity = gravity;
        params.width = windowWidth;
        params.height = targetHeight;
        params.x = 0;
        params.y = 0;
        window.setAttributes(params);
    }

    private int dp(int n) { return Math.round(n * host.getResources().getDisplayMetrics().density); }
}
