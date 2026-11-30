package app.wordlens.reader;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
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
    private WindowManager windows;
    private WindowManager.LayoutParams position;
    private TextView ball;
    private ValueAnimator snapAnimation;
    private static final String STOP = "stop";
    private static final int EDGE_GAP_DP = 12;
    /** 闲置时半透明，按住时恢复不透明。 */
    private static final float IDLE_ALPHA = 0.42f;
    static boolean running() { return active != null; }

    private Notification notification() {
        String channel = "reading_shortcut";
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(channel, "划词悬浮球", NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this, channel);
        } else builder = new Notification.Builder(this);
        PendingIntent close = PendingIntent.getService(this, 0, new Intent(this, BubbleService.class)
                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return builder.setSmallIcon(android.R.drawable.ic_menu_search).setContentTitle("句中词悬浮球")
                .setContentText("轻点「译」打开翻译").setOngoing(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭悬浮球", close).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || STOP.equals(intent.getAction()) || !Settings.canDrawOverlays(this)) {
            stopSelf(); return START_NOT_STICKY;
        }
        if (active != null) return START_NOT_STICKY;
        try {
            startForeground(41, notification());
            windows = getSystemService(WindowManager.class);
            int size = Math.round(44 * getResources().getDisplayMetrics().density);
            int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            position = new WindowManager.LayoutParams(size, size, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            position.gravity = Gravity.TOP | Gravity.LEFT;
            ball = new TextView(this);
            ball.setText("译");
            ball.setTextSize(19);
            ball.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            ball.setGravity(Gravity.CENTER);
            ball.setTextColor(0xffffffff);
            ball.setContentDescription("翻译，拖动后自动贴边");
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(Panel.TEAL);
            bg.setStroke(Math.max(1, size / 28), 0xffb8d5c9);
            ball.setBackground(bg);
            ball.setAlpha(IDLE_ALPHA);
            restorePosition();
            ball.setOnClickListener(v -> {
                if (PassagePicker.beginPicking()) return;
                Toast.makeText(this, "点选服务已被系统关闭（更新应用后常见），请到设置里重新开启",
                        Toast.LENGTH_LONG).show();
                int[] xy = new int[2];
                ball.getLocationOnScreen(xy);
                Intent lookup = new Intent(this, ClipboardLookupActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                lookup.setSourceBounds(new Rect(xy[0], xy[1], xy[0]+size, xy[1]+size));
                startActivity(lookup);
            });
            ball.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY;
                int x, y;
                boolean dragged;
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            cancelSnap();
                            downX=e.getRawX(); downY=e.getRawY(); x=position.x; y=position.y;
                            dragged=false; v.setAlpha(1f); return true;
                        case MotionEvent.ACTION_MOVE:
                            int dx=Math.round(e.getRawX()-downX), dy=Math.round(e.getRawY()-downY);
                            if (!dragged && Math.hypot(dx,dy) < ViewConfiguration.get(v.getContext()).getScaledTouchSlop()) return true;
                            dragged=true;
                            position.x=clamp(x+dx, maxX()); position.y=clamp(y+dy, maxY());
                            windows.updateViewLayout(ball, position);
                            return true;
                        case MotionEvent.ACTION_UP:
                            v.setAlpha(IDLE_ALPHA);
                            if (dragged || position.x != edgeX(position.x >= maxX() / 2f)) snapToEdge();
                            if (!dragged) v.performClick();
                            return true;
                        case MotionEvent.ACTION_CANCEL:
                            v.setAlpha(IDLE_ALPHA);
                            snapToEdge();
                            return true;
                        default: return true;
                    }
                }
            });
            windows.addView(ball, position);
            active = this;
            signal();
        } catch (RuntimeException e) {
            Toast.makeText(this,"悬浮球未能显示，请检查悬浮窗权限。",Toast.LENGTH_LONG).show();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    static void showBall(boolean show) {
        if (active != null) active.ball.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
    }
    private void signal() { sendBroadcast(new Intent(CHANGED).setPackage(getPackageName())); }
    private int clamp(int n, int max) { return Math.max(0, Math.min(n, max)); }
    private DisplayMetrics metrics() { return getResources().getDisplayMetrics(); }
    private int maxX() { return Math.max(0, metrics().widthPixels-position.width); }
    private int maxY() { return Math.max(0, metrics().heightPixels-position.height); }

    private int edgeX(boolean right) {
        int available = maxX();
        int gap = Math.min(available / 2, Math.round(EDGE_GAP_DP * metrics().density));
        return right ? available - gap : gap;
    }

    private void snapToEdge() {
        cancelSnap();
        boolean dockRight = position.x >= maxX() / 2f;
        int edge = edgeX(dockRight);
        getSharedPreferences("bubble", MODE_PRIVATE).edit()
                .putFloat("x", dockRight ? 1f : 0f)
                .putFloat("y", position.y / (float) Math.max(1, maxY()))
                .apply();
        if (position.x == edge) return;
        snapAnimation = ValueAnimator.ofInt(position.x, edge);
        snapAnimation.setDuration(220);
        snapAnimation.setInterpolator(new DecelerateInterpolator());
        snapAnimation.addUpdateListener(animation -> {
            if (!ball.isAttachedToWindow()) return;
            position.x = (int) animation.getAnimatedValue();
            windows.updateViewLayout(ball, position);
        });
        snapAnimation.start();
    }

    private void cancelSnap() {
        if (snapAnimation == null) return;
        snapAnimation.cancel();
        snapAnimation = null;
    }

    private void restorePosition() {
        SharedPreferences p=getSharedPreferences("bubble", MODE_PRIVATE);
        position.x = edgeX(p.getFloat("x", 1f) >= .5f);
        position.y = clamp(Math.round(p.getFloat("y", .4f) * maxY()), maxY());
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (active == this) {
            cancelSnap();
            restorePosition();
            windows.updateViewLayout(ball, position);
        }
    }
    @Override public void onDestroy() {
        active = null;
        cancelSnap();
        if (ball != null && ball.isAttachedToWindow()) windows.removeViewImmediate(ball);
        stopForeground(true);
        signal();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
