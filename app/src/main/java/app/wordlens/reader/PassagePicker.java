package app.wordlens.reader;

import android.accessibilityservice.AccessibilityService;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Collections;
import java.util.List;

public final class PassagePicker extends AccessibilityService {
    private static PassagePicker connected;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout overlay;
    private TextView hint;
    private Dialog resultCard;
    private final Runnable timeout = this::dismiss;

    static boolean available() { return connected != null; }

    static boolean beginPicking() {
        if (connected == null) return false;
        connected.open();
        return true;
    }

    @Override protected void onServiceConnected() { connected = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // A tap on the picker is the only trigger for retrieving window content.
    }
    @Override public void onInterrupt() { dismiss(); }
    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() { disconnect(); super.onDestroy(); }
    private void disconnect() {
        if (connected == this) connected = null;
        dismiss();
        if (resultCard != null) resultCard.dismiss();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void open() {
        if (overlay != null) return;
        FrameLayout layer = new FrameLayout(this);
        layer.setContentDescription("点一下要翻译的正文");
        layer.setBackgroundColor(0x09005246);
        layer.setFocusableInTouchMode(true);
        layer.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) dismiss();
            return true;
        });
        layer.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP)
                pick(Math.round(event.getRawX()), Math.round(event.getRawY()));
            return true;
        });
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(2), dp(6), dp(2));
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(0xffecf6ef);
        surface.setCornerRadius(dp(18));
        bar.setBackground(surface);
        bar.setElevation(dp(6));
        hint = new TextView(this);
        hint.setText("点帖子或评论正文");
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hint.setTextSize(15);
        hint.setTextColor(Panel.INK);
        bar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        addAction(bar, "剪贴板", v -> {
            dismiss();
            startActivity(new Intent(this, ClipboardLookupActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        });
        addAction(bar, "取消", v -> dismiss());
        FrameLayout.LayoutParams location = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        location.leftMargin = location.rightMargin = dp(10);
        location.topMargin = dp(8);
        layer.addView(bar, location);
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0, PixelFormat.TRANSLUCENT);
        layout.setTitle("句中词 · 点选正文");
        try {
            getSystemService(WindowManager.class).addView(layer, layout);
            overlay = layer;
            BubbleService.showBall(false);
            layer.requestFocus();
            main.postDelayed(timeout, 30000);
        } catch (RuntimeException e) {
            Toast.makeText(this, "点选窗口未能打开。请检查点选服务是否已开启。", Toast.LENGTH_SHORT).show();
        }
    }

    private void addAction(LinearLayout bar, String label, View.OnClickListener listener) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setTextColor(Panel.TEAL);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(listener);
        bar.addView(b);
    }

    private void dismiss() {
        main.removeCallbacks(timeout);
        if (overlay == null) return;
        if (overlay.isAttachedToWindow()) getSystemService(WindowManager.class).removeViewImmediate(overlay);
        overlay = null;
        hint = null;
        BubbleService.showBall(true);
    }

    private void pick(int x, int y) {
        String text;
        try { text = passageAt(x, y); }
        catch (SecurityException e) {
            retryHint("系统未提供正文。可改用剪贴板。");
            return;
        }
        if (text == null) {
            retryHint("这里没读到文字。请再点一行正文，或选剪贴板。");
            return;
        }
        if (text.length() > 6000) {
            retryHint("这段超过 6000 字符。请点较短片段。");
            return;
        }
        showResult(text);
    }

    private void retryHint(String message) {
        hint.setText(message);
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, 30000);
    }

    private void showResult(String text) {
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        android.view.Window window = dialog.getWindow();
        window.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
        window.setTitle("句中词 · 翻译卡片");
        LookupCard card = new LookupCard(dialog.getContext(), window, dialog::dismiss);
        LookupContent content = new LookupContent(card.panel, () -> {
            startActivity(new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            dialog.dismiss();
        });
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnKeyListener((d, key, event) -> key == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_UP && content.backToReading());
        dialog.setOnDismissListener(d -> {
            content.detach(true);
            if (resultCard == dialog) { resultCard = null; BubbleService.showBall(true); }
        });
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException | SecurityException e) {
            retryHint("卡片未能显示。可重试或选剪贴板。");
            return;
        }
        resultCard = dialog;
        dismiss();
        BubbleService.showBall(false);
        content.begin(text, false);
    }

    private String passageAt(int x, int y) {
        List<AccessibilityWindowInfo> windows = new java.util.ArrayList<>(getWindows());
        Collections.sort(windows, (a, b) -> Integer.compare(b.getLayer(), a.getLayer()));
        Rect bounds = new Rect();
        for (AccessibilityWindowInfo window : windows) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            window.getBoundsInScreen(bounds);
            if (!bounds.contains(x, y)) continue;
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) return null;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null || getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
            if ("com.twitter.android".contentEquals(root.getPackageName())) {
                // Resolve the body independently of clipped or recycled timeline parents.
                for (String id : new String[]{"tweet_text","tweet_detail_text","tweet_body","tweet_content_text"}) {
                    for (AccessibilityNodeInfo body : root.findAccessibilityNodeInfosByViewId("com.twitter.android:id/"+id)) {
                        body.getBoundsInScreen(bounds);
                        if (!bounds.contains(x,y) || !body.isVisibleToUser()) continue;
                        StringBuilder paragraph = new StringBuilder();
                        appendBody(body, paragraph, 0);
                        if (paragraph.length()>0) return paragraph.toString();
                    }
                }
                String candidate = hit(root,x,y,0);
                if (candidate != null && candidate.trim().matches("(?iu)(?:[0-9.,万千kmb]+\\s*)?(?:likes?|follow(?:ing|ers)?|reposts?|views?|repl(?:y|ies)|bookmarks?|喜欢|点赞|关注|转发|浏览)(?:\\s*[0-9.,万千kmb]+)?"))
                    return null;
                return candidate;
            }
            return hit(root, x, y, 0);
        }
        return null;
    }

    private String hit(AccessibilityNodeInfo node, int x, int y, int depth) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if ((!bounds.isEmpty() && !bounds.contains(x, y)) || depth > 64 || node.isPassword() || node.isEditable()
                || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive())) return null;
        String id = node.getViewIdResourceName();
        boolean namedBody = id != null && id.matches("(?i).*/(tweet_?(detail_?)?(text|body|content)|post_?(text|body)|comment_?text)");
        if (namedBody && bounds.contains(x,y) && node.isVisibleToUser()) {
            StringBuilder passage = new StringBuilder();
            appendBody(node, passage, 0);
            if (passage.length() > 0) return passage.toString();
        }
        // TextView/paragraph text already includes its wrapped lines and inline spans.
        CharSequence text = node.getText();
        if (bounds.contains(x,y) && node.isVisibleToUser() && !node.isScrollable() && text != null && text.toString().trim().length() > 0)
            return text.toString().trim();
        for (int i = node.getChildCount() - 1; i >= 0; i--) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            String found = hit(child, x, y, depth+1);
            if (found != null) return found;
        }
        CharSequence desc = node.getContentDescription();
        if (desc == null || !bounds.contains(x,y) || !node.isVisibleToUser() || node.isScrollable()) return null;
        String role = String.valueOf(node.getClassName());
        if (role.endsWith("Button") || role.endsWith("ImageView") || role.endsWith("WebView")) return null;
        String value = desc.toString().trim();
        // Some feeds expose the body as a merged label on a row with decorative children.
        // Never use a page-sized container's aggregated description as the selected passage.
        boolean body = role.endsWith("TextView") || namedBody;
        if (!body && node.getChildCount() != 0 && (!value.contains(" ")
                || bounds.height() > getResources().getDisplayMetrics().heightPixels * .65f)) return null;
        return value.isEmpty() ? null : value;
    }

    private void appendBody(AccessibilityNodeInfo node, StringBuilder body, int depth) {
        if (depth > 32 || body.length() > 6000 || node.isEditable() || node.isPassword()
                || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive())) return;
        CharSequence words = node.getText();
        if (words == null || words.length() == 0) words = node.getContentDescription();
        if (node.isVisibleToUser() && words != null && words.length() > 0) {
            if (body.length() > 0) body.append(' ');
            body.append(words);
            return;
        }
        for (int i=0;i<node.getChildCount() && body.length()<=6000;i++) {
            AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null) appendBody(child,body,depth+1);
        }
    }
}
