package app.wordlens.reader;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;
import android.widget.Toast;

public final class BubbleService extends Service {
    static final String CHANGED = "app.wordlens.reader.BUBBLE_CHANGED";
    private static BubbleService active;
    private static final int NOTIFICATION_ID = 41;
    private static final String POSITION = "bubble", X = "x", Y = "y";
    private static final java.util.Set<Object> hiddenBy = new java.util.HashSet<>();
    private boolean added;
    private Context visual;
    private int usableWidth, usableHeight;
    private WindowManager windows;
    private WindowManager.LayoutParams position;
    private TextView ball;
    private ValueAnimator snapAnimation;
    private boolean confirmingClose;
    private int closeInset;
    private static final String STOP = "stop";
    private static final int EDGE_GAP_DP = 12;
    /** 闲置时半透明，按住时恢复不透明。 */
    private static final float IDLE_ALPHA = 0.42f;
    static boolean running() { return active != null; }

    private Notification notification(Context language) {
        String channel = "reading_shortcut";
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(channel, language.getString(R.string.bubble_title), NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this, channel);
        } else builder = new Notification.Builder(this);
        PendingIntent close = PendingIntent.getService(this, 0, new Intent(this, BubbleService.class)
                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return builder.setSmallIcon(android.R.drawable.ic_menu_search).setContentTitle(language.getString(R.string.bubble_notification))
                .setContentText(language.getString(R.string.bubble_notification_text)).setOngoing(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, language.getString(R.string.bubble_close), close).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || STOP.equals(intent.getAction()) || !Settings.canDrawOverlays(this)) {
            stopSelf(); return START_NOT_STICKY;
        }
        if (active != null) return START_NOT_STICKY;
        String stage = "language";
        try {
            Context language = AppLanguage.context(this);
            stage = "notification";
            startForeground(NOTIFICATION_ID, notification(language));
            stage = "window";
            int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            visual = this;
            if (Build.VERSION.SDK_INT >= 30) {
                android.hardware.display.DisplayManager displays = getSystemService(android.hardware.display.DisplayManager.class);
                Display display = displays == null ? null : displays.getDisplay(Display.DEFAULT_DISPLAY);
                if (display != null) visual = createDisplayContext(display).createWindowContext(type, null);
            }
            windows = visual.getSystemService(WindowManager.class);
            measureWindow();
            int size = dp(44);
            position = new WindowManager.LayoutParams(size, size, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            position.gravity = Gravity.TOP | Gravity.LEFT;
            ball = new TextView(visual);
            ball.setGravity(Gravity.CENTER);
            updateLabel(language);
            ball.setAlpha(IDLE_ALPHA);
            stage = "position";
            restorePosition();
            stage = "attach";
            ball.setOnClickListener(v -> {
                if (confirmingClose) {
                    stopSelf();
                    return;
                }
                if (PassagePicker.beginPicking()) return;
                int[] xy = new int[2];
                ball.getLocationOnScreen(xy);
                Intent lookup = new Intent(this, ClipboardLookupActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                lookup.setSourceBounds(new Rect(xy[0], xy[1], xy[0]+v.getWidth(), xy[1]+v.getHeight()));
                try { startActivity(lookup); }
                catch (ActivityNotFoundException | SecurityException e) { report("clipboard", e); }
            });
            ball.setOnLongClickListener(v -> {
                setCloseConfirmation(true);
                return true;
            });
            ball.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY;
                int x, y;
                boolean dragged, cancelled;
                public boolean onTouch(View v, MotionEvent e) {
                    if (!added || (cancelled && e.getActionMasked() != MotionEvent.ACTION_DOWN
                            && e.getActionMasked() != MotionEvent.ACTION_OUTSIDE)) return true;
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_POINTER_DOWN:
                            cancelled = true;
                            MotionEvent end = MotionEvent.obtain(e);
                            end.setAction(MotionEvent.ACTION_CANCEL);
                            v.onTouchEvent(end);
                            end.recycle();
                            v.setAlpha(confirmingClose ? 1f : IDLE_ALPHA);
                            if (!confirmingClose) snapToEdge();
                            return true;
                        case MotionEvent.ACTION_OUTSIDE:
                            setCloseConfirmation(false);
                            if (added) snapToEdge();
                            return true;
                        case MotionEvent.ACTION_DOWN:
                            cancelled = false;
                            cancelSnap();
                            downX=e.getRawX(); downY=e.getRawY(); x=position.x+closeInset; y=position.y;
                            dragged=false;
                            v.setAlpha(1f);
                            return v.onTouchEvent(e);
                        case MotionEvent.ACTION_MOVE:
                            int dx=Math.round(e.getRawX()-downX), dy=Math.round(e.getRawY()-downY);
                            if (!dragged) {
                                if (Math.hypot(dx, dy) < ViewConfiguration.get(v.getContext()).getScaledTouchSlop()) {
                                    return v.onTouchEvent(e);
                                }
                                dragged = true;
                                setCloseConfirmation(false);
                                v.setAlpha(1f);
                                // End the view's press gesture as soon as dragging starts.
                                MotionEvent cancel = MotionEvent.obtain(e);
                                cancel.setAction(MotionEvent.ACTION_CANCEL);
                                v.onTouchEvent(cancel);
                                cancel.recycle();
                            }
                            position.x=clamp(x+dx, maxX()); position.y=clamp(y+dy, maxY());
                            updateWindow();
                            return true;
                        case MotionEvent.ACTION_UP:
                            v.setAlpha(confirmingClose ? 1f : IDLE_ALPHA);
                            if (!confirmingClose && (dragged || position.x != edgeX(position.x >= maxX() / 2f))) {
                                snapToEdge();
                            }
                            return dragged || v.onTouchEvent(e);
                        case MotionEvent.ACTION_CANCEL:
                            v.setAlpha(confirmingClose ? 1f : IDLE_ALPHA);
                            if (!confirmingClose) snapToEdge();
                            return dragged || v.onTouchEvent(e);
                        default: return true;
                    }
                }
            });
            ball.setVisibility(hiddenBy.isEmpty() ? View.VISIBLE : View.INVISIBLE);
            windows.addView(ball, position);
            added = true;
            active = this;
            signal();
        } catch (RuntimeException e) {
            fail(stage, e);
        }
        return START_NOT_STICKY;
    }

    static void refreshLanguage() {
        BubbleService service = active;
        if (service == null) return;
        Context language = AppLanguage.context(service);
        service.updateLabel(language);
        if (!service.updateWindow()) return;
        try {
            service.startForeground(NOTIFICATION_ID, service.notification(language));
        } catch (RuntimeException e) { service.report("notification", e); }
    }

    private void updateLabel(Context language) {
        int anchor = position.x + closeInset;
        GradientDrawable background = new GradientDrawable();
        ball.setContentDescription(language.getText(confirmingClose ? R.string.bubble_close : R.string.bubble_drag));
        if (confirmingClose) {
            String label = language.getString(R.string.close);
            int ink = language.getColor(R.color.app_on_primary);
            ball.setText(label);
            ball.setTextSize(13);
            ball.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            ball.setTextColor(ink);
            ball.setSingleLine(true);
            Drawable icon = language.getDrawable(R.drawable.card_close).mutate();
            icon.setTint(ink);
            icon.setBounds(0, 0, dp(20), dp(20));
            ball.setCompoundDrawablesRelative(icon, null, null, null);
            ball.setCompoundDrawablePadding(dp(6));
            int contentWidth = dp(20) + dp(6) + (int) Math.ceil(ball.getPaint().measureText(label));
            position.width = Math.min(usableWidth, Math.max(dp(88), contentWidth + dp(22)));
            int padding = Math.max(0, (position.width - contentWidth) / 2);
            ball.setPaddingRelative(padding, 0, padding, 0);
            int expansion = position.width - position.height;
            boolean dockRight = anchor >= (usableWidth - position.height) / 2f;
            position.x = clamp(anchor - (dockRight ? expansion : 0), maxX());
            background.setCornerRadius(position.height / 2f);
            background.setColor(language.getColor(R.color.app_primary));
        } else {
            ball.setText(language.getText(R.string.bubble_glyph));
            ball.setTextSize(19);
            ball.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            ball.setTextColor(0xffffffff);
            ball.setCompoundDrawablesRelative(null, null, null, null);
            ball.setPadding(0, 0, 0, 0);
            position.width = position.height;
            position.x = clamp(anchor, maxX());
            background.setShape(GradientDrawable.OVAL);
            background.setColor(Panel.TEAL);
            background.setStroke(Math.max(1, position.height / 28), 0xffb8d5c9);
        }
        closeInset = confirmingClose ? anchor - position.x : 0;
        ball.setBackground(background);
    }

    private void setCloseConfirmation(boolean confirm) {
        if (confirmingClose == confirm) return;
        if (confirm) cancelSnap();
        confirmingClose = confirm;
        updateLabel(AppLanguage.context(this));
        ball.setAlpha(confirm ? 1f : IDLE_ALPHA);
        // Observe outside taps during confirmation while the underlying app receives the gesture.
        if (confirm) position.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        else position.flags &= ~WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        updateWindow();
    }

    private boolean updateWindow() {
        if (!added || active != this) return false;
        try {
            windows.updateViewLayout(ball, position);
            return true;
        } catch (RuntimeException e) {
            fail("layout", e);
            return false;
        }
    }

    private void report(String stage, RuntimeException error) {
        android.util.Log.w("BubbleService", stage + " " + error.getClass().getSimpleName());
        try {
            Toast.makeText(this, error instanceof SecurityException ? R.string.bubble_failed
                    : R.string.bubble_unavailable, Toast.LENGTH_LONG).show();
        } catch (RuntimeException ignored) { }
    }

    private void fail(String stage, RuntimeException error) {
        try { detach(); report(stage, error); }
        finally { stopSelf(); }
    }

    static void showBall(Object owner, boolean show) {
        if (show) hiddenBy.remove(owner);
        else hiddenBy.add(owner);
        if (active != null) active.ball.setVisibility(hiddenBy.isEmpty() ? View.VISIBLE : View.INVISIBLE);
    }
    private void signal() { sendBroadcast(new Intent(CHANGED).setPackage(getPackageName())); }
    private int clamp(int n, int max) { return Math.max(0, Math.min(n, max)); }
    private DisplayMetrics metrics() { return visual.getResources().getDisplayMetrics(); }
    private void measureWindow() {
        usableWidth = metrics().widthPixels;
        usableHeight = metrics().heightPixels;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            android.graphics.Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            usableWidth = Math.max(1, metrics.getBounds().width() - bars.left - bars.right);
            usableHeight = Math.max(1, metrics.getBounds().height() - bars.top - bars.bottom);
        }
    }
    private int dp(int value) { return AppUi.dp(visual, value); }
    private int maxX() { return Math.max(0, usableWidth-position.width); }
    private int maxY() { return Math.max(0, usableHeight-position.height); }

    private int edgeX(boolean right) {
        int available = maxX();
        int gap = Math.min(available / 2, dp(EDGE_GAP_DP));
        return right ? available - gap : gap;
    }

    private void snapToEdge() {
        cancelSnap();
        boolean dockRight = position.x >= maxX() / 2f;
        int edge = edgeX(dockRight);
        getSharedPreferences(POSITION, MODE_PRIVATE).edit()
                .putFloat(X, dockRight ? 1f : 0f)
                .putFloat(Y, position.y / (float) Math.max(1, maxY()))
                .apply();
        if (position.x == edge) return;
        snapAnimation = ValueAnimator.ofInt(position.x, edge);
        snapAnimation.setDuration(220);
        snapAnimation.setInterpolator(new DecelerateInterpolator());
        snapAnimation.addUpdateListener(animation -> {
            if (!added || active != this || animation != snapAnimation) return;
            position.x = (int) animation.getAnimatedValue();
            updateWindow();
        });
        snapAnimation.start();
    }

    private void cancelSnap() {
        if (snapAnimation == null) return;
        snapAnimation.cancel();
        snapAnimation = null;
    }

    private void restorePosition() {
        java.util.Map<String, ?> prefs = getSharedPreferences(POSITION, MODE_PRIVATE).getAll();
        position.x = edgeX(fraction(prefs.get(X), 1f) >= .5f);
        position.y = Math.round(fraction(prefs.get(Y), .4f) * maxY());
    }

    static float fraction(Object value, float fallback) {
        return value instanceof Float && (Float) value >= 0 && (Float) value <= 1 ? (Float) value : fallback;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (active != this) return;
        try {
            cancelSnap();
            measureWindow();
            confirmingClose = false;
            position.flags &= ~WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
            ball.setAlpha(IDLE_ALPHA);
            closeInset = 0;
            position.width = position.height = dp(44);
            restorePosition();
            refreshLanguage();
        } catch (RuntimeException e) { fail("configuration", e); }
    }

    private void detach() {
        if (active == this) active = null;
        cancelSnap();
        if (!added) return;
        added = false;
        try { windows.removeViewImmediate(ball); }
        catch (RuntimeException e) { android.util.Log.w("BubbleService", "detach " + e.getClass().getSimpleName()); }
    }

    @Override public void onDestroy() {
        try {
            detach();
            stopForeground(true);
            signal();
        } finally { super.onDestroy(); }
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
