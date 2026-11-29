package app.wordlens.reader;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** A small window with a fixed drag handle and a separately scrollable definition. */
final class LookupCard {
    final Panel panel;
    private final Context host;
    private final Window window;
    private final LinearLayout card;
    private final int screenWidth, screenHeight, edge;
    private int width, preferredHeight;
    private final SharedPreferences placement;
    private boolean moved;
    private int x, y;

    LookupCard(Activity host) {
        this(host, host.getWindow(), host::finish);
        host.setFinishOnTouchOutside(true);
    }

    LookupCard(Context host, Window window, Runnable closeCard) {
        this.host = host;
        this.window = window;
        edge = dp(8);
        screenWidth = host.getResources().getDisplayMetrics().widthPixels;
        screenHeight = host.getResources().getDisplayMetrics().heightPixels;
        placement = host.getSharedPreferences("lookup_position", Activity.MODE_PRIVATE);
        width = Math.min(dp(placement.getInt("widthDp",330)), screenWidth - 2 * edge);
        preferredHeight = Math.min(dp(placement.getInt("heightDp",0)),screenHeight - 2 * edge);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(0xfffffdf7);
        surface.setCornerRadius(dp(18));
        surface.setStroke(dp(1), 0xffb9d1c6);
        card.setBackground(surface);
        card.setClipToOutline(true);
        window.setElevation(dp(8));

        LinearLayout bar = new LinearLayout(host);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(3),0,dp(3),0);
        // 缩放柄放在左上角：右手单手握持时拇指够不到右上角
        TextView resize = new TextView(host);
        resize.setText("⤢");
        resize.setTextSize(20);
        resize.setTextColor(Panel.TEAL);
        resize.setGravity(Gravity.CENTER);
        resize.setContentDescription("拖动调整大小，向左加宽、向上拉高");
        bar.addView(resize,dp(42),dp(40));
        TextView back = new TextView(host);
        back.setText("← 返回原文");
        back.setTextColor(Panel.TEAL);
        back.setTextSize(15);
        back.setGravity(Gravity.CENTER);
        back.setVisibility(View.GONE);
        bar.addView(back, dp(88), dp(40));
        FrameLayout grip = new FrameLayout(host);
        grip.setContentDescription("拖动翻译卡片");
        View line = new View(host);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xff9bb5a9);
        shape.setCornerRadius(dp(3));
        line.setBackground(shape);
        grip.addView(line, new FrameLayout.LayoutParams(dp(34),dp(4),Gravity.CENTER));
        bar.addView(grip, new LinearLayout.LayoutParams(0, dp(40), 1));
        resize.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startWidth, startHeight, right, bottom;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX=e.getRawX(); downY=e.getRawY();
                        startWidth=width; startHeight=card.getHeight();
                        // 左上角缩放：固定右边和下边，向左、向上拉动时变大
                        right=x+startWidth; bottom=y+startHeight;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newWidth=clampWidth(startWidth+Math.round(downX-e.getRawX()));
                        int newHeight=clampHeight(startHeight+Math.round(downY-e.getRawY()));
                        width=newWidth; preferredHeight=newHeight;
                        moved=true;
                        position(right-newWidth,bottom-newHeight);
                        return true;
                    case MotionEvent.ACTION_UP:
                        persistSize();
                        return true;
                    default: return true;
                }
            }
        });
        grip.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX,startY;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX=e.getRawX(); downY=e.getRawY(); startX=x; startY=y; return true;
                    case MotionEvent.ACTION_MOVE:
                        moved=true;
                        position(startX+Math.round(e.getRawX()-downX),startY+Math.round(e.getRawY()-downY));
                        return true;
                    case MotionEvent.ACTION_UP:
                        return true;
                    default: return true;
                }
            }
        });
        TextView close = new TextView(host);
        close.setText("×");
        close.setTextColor(0xff51665e);
        close.setTextSize(22);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("关闭");
        close.setOnClickListener(v -> closeCard.run());
        bar.addView(close,dp(44),dp(40));
        card.addView(bar);
        ScrollView scroll = new ScrollView(host) {
            @Override protected void onMeasure(int w, int h) {
                int limit = Math.max(dp(64), (preferredHeight>0 ? preferredHeight : (int)(screenHeight * .53)) - dp(40));
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) limit=Math.min(limit,MeasureSpec.getSize(h));
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        panel=new Panel(host,scroll,true);
        panel.readingBack = back;
        card.addView(scroll);
        window.setContentView(card);
        card.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b-t != ob-ot) align();
        });
        align();
    }

    private int clampWidth(int value) {
        return Math.min(screenWidth - 2 * edge, Math.max(dp(220), value));
    }

    private int clampHeight(int value) {
        return Math.min(screenHeight - 2 * edge, Math.max(dp(140), value));
    }

    private void persistSize() {
        if (preferredHeight <= 0) return;
        float density = host.getResources().getDisplayMetrics().density;
        placement.edit().putInt("widthDp", Math.round(width / density))
                .putInt("heightDp", Math.round(preferredHeight / density)).apply();
    }

    private void align() {
        if (moved) { position(x,y); return; }
        position((screenWidth-width)/2, screenHeight-card.getHeight()-edge);
    }

    private int dp(int n) { return Math.round(n*host.getResources().getDisplayMetrics().density); }
    private void position(int left, int top) {
        x=Math.max(edge,Math.min(left,screenWidth-width-edge));
        int height = preferredHeight>0 ? preferredHeight : card.getHeight();
        y=Math.max(edge,Math.min(top,screenHeight-height-edge));
        WindowManager.LayoutParams params=window.getAttributes();
        int layoutHeight=preferredHeight>0 ? preferredHeight : WindowManager.LayoutParams.WRAP_CONTENT;
        if (params.width==width && params.height==layoutHeight && params.x==x && params.y==y && params.gravity==(Gravity.TOP|Gravity.LEFT)) return;
        params.gravity=Gravity.TOP|Gravity.LEFT;
        params.width=width;
        params.height=layoutHeight;
        params.x=x; params.y=y;
        window.setAttributes(params);
    }
}
