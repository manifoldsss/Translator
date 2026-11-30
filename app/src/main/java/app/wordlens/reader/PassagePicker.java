package app.wordlens.reader;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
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
    private WindowManager.LayoutParams overlayParams;
    private TextView hint;
    private Dialog resultCard;
    private static final long ARM_DELAY = 700;
    private boolean awaitingArm;
    private final Runnable arm = this::armNow;
    private final Runnable timeout = this::dismiss;

    private static final String TAG = "WordLensTree";
    /** 各家的正文控件命名：tweet_text / post_body / status_content / note_text … */
    private static final java.util.regex.Pattern BODY_ID = java.util.regex.Pattern.compile(
            "(?i).*/(tweet|post|status|note)[_a-z0-9]*(text|body|content)[_a-z0-9]*");
    /** 纯互动指标/按钮标签，不应被当成正文。 */
    private static final java.util.regex.Pattern CHROME = java.util.regex.Pattern.compile(
            "(?iu)(?:[0-9.,万千kmb]+\\s*)?(?:likes?|follow(?:ing|ers)?|reposts?|views?|repl(?:y|ies)|bookmarks?"
                    + "|translate(?: post)?|show more|see more|promoted|喜欢|点赞|关注|转发|浏览|回复|翻译)(?:\\s*[0-9.,万千kmb]+)?");

    static boolean available() { return connected != null; }

    static boolean beginPicking() {
        if (connected == null) return false;
        connected.open();
        return true;
    }

    @Override protected void onServiceConnected() {
        connected = this;
        deleteStaleDump();
    }

    /** 旧版会在取词失败时自动落盘正文，升级后把残留文件清掉。 */
    private void deleteStaleDump() {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.File file = new java.io.File(dir, "tree.txt");
            if (file.exists()) file.delete();
        } catch (RuntimeException ignored) { }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // 拖动收起遮罩后，等滚动停下来再自动回到取词模式
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED && awaitingArm) {
            main.removeCallbacks(arm);
            main.postDelayed(arm, ARM_DELAY);
        }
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
        layer.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            boolean moved;
            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX(); downY = event.getRawY(); moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!moved && Math.hypot(event.getRawX() - downX, event.getRawY() - downY) > dp(8))
                            moved = true;
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            float x1 = downX, y1 = downY, x2 = event.getRawX(), y2 = event.getRawY();
                            dismiss(false);              // 立刻收起，之后完全跟手
                            replayScroll(x1, y1, x2, y2); // 把这一下补上
                            armLater();                   // 滚停后自动回到取词
                        } else {
                            pick(Math.round(event.getRawX()), Math.round(event.getRawY()));
                        }
                        return true;
                    default:
                        return true;
                }
            }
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
        hint.setText("点文字取词 · 拖动可滚动");
        // 只有用户主动长按时才记录一次结构诊断（不含正文）
        hint.setOnLongClickListener(v -> {
            dumpTree(-1, -1);
            Toast.makeText(this, "已记录结构诊断（不含文字）", Toast.LENGTH_SHORT).show();
            return true;
        });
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
        overlayParams = layout;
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

    private void dismiss() { dismiss(true); }

    private void dismiss(boolean showBall) {
        main.removeCallbacks(timeout);
        main.removeCallbacks(arm);
        awaitingArm = false;
        if (overlay == null) return;
        if (overlay.isAttachedToWindow()) getSystemService(WindowManager.class).removeViewImmediate(overlay);
        overlay = null;
        hint = null;
        overlayParams = null;
        if (showBall) BubbleService.showBall(true);
    }

    /**
     * 拖动时立刻收起遮罩，让下层应用自己滚（跟手、有惯性）；
     * 这一下手势已经落在遮罩上，所以补发一次同样的滑动，免得"拖了没反应"。
     */
    private void replayScroll(float fromX, float fromY, float toX, float toY) {
        Path path = new Path();
        path.moveTo(fromX, fromY);
        path.lineTo(toX, toY);
        try {
            dispatchGesture(new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 120))
                    .build(), null, null);
        } catch (RuntimeException ignored) { }
    }

    /** 滚动停下（700ms 没有新的滚动事件）后自动回到取词模式。 */
    private void armLater() {
        awaitingArm = true;
        main.removeCallbacks(arm);
        main.postDelayed(arm, ARM_DELAY);
    }

    private void armNow() {
        if (!awaitingArm) return;
        awaitingArm = false;
        open();
    }

    private void pick(int x, int y) {
        String text;
        try { text = passageAt(x, y); }
        catch (SecurityException e) {
            retryHint("系统未提供正文。可改用剪贴板。");
            return;
        }
        if (text == null) {
            retryHint("这一页没把文字交给无障碍。请长按选中后复制，再点悬浮球。");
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
            String body = bodyAt(root, x, y);
            if (body != null) return body;
            AccessibilityNodeInfo node = nodeAt(root, x, y, 0);
            if (node == null) return null;
            String text = readable(node);
            if (text == null) return null;
            String trimmed = text.trim();
            if (trimmed.isEmpty() || CHROME.matcher(trimmed).matches()) return null;
            return trimmed;
        }
        return null;
    }

    /**
     * 正文控件优先：按 viewId 找"帖子正文"类节点，取离点击点最近（面积最小）的那个。
     * 不再依赖固定包名和固定 id —— X 的详情页与时间线用的是不同布局。
     */
    private String bodyAt(AccessibilityNodeInfo root, int x, int y) {
        java.util.ArrayList<AccessibilityNodeInfo> found = new java.util.ArrayList<>();
        collectBodies(root, found, 0);
        Rect r = new Rect();
        AccessibilityNodeInfo best = null;
        long bestArea = Long.MAX_VALUE;
        for (AccessibilityNodeInfo node : found) {
            node.getBoundsInScreen(r);
            if (r.isEmpty() || !r.contains(x, y) || !node.isVisibleToUser()) continue;
            long area = (long) r.width() * r.height();
            if (area < bestArea) { bestArea = area; best = node; }
        }
        if (best == null) return null;
        StringBuilder body = new StringBuilder();
        appendBody(best, body, 0);
        String text = body.length() > 0 ? body.toString() : textOf(best);
        return text == null || text.trim().isEmpty() ? null : text.trim();
    }

    private void collectBodies(AccessibilityNodeInfo node, java.util.List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 40 || out.size() > 200) return;
        // 受保护子树整棵跳过，不再向下钻
        if (node.isPassword() || node.isEditable()
                || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive())) return;
        String id = node.getViewIdResourceName();
        if (id != null && BODY_ID.matcher(id).matches() && node.isVisibleToUser()) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) collectBodies(child, out, depth + 1);
        }
    }

    /** 取点击点上最深的一个带文字节点；祖先的合并语义留给 readable() 处理。 */
    private AccessibilityNodeInfo nodeAt(AccessibilityNodeInfo node, int x, int y, int depth) {
        if (node == null || depth > 64) return null;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !bounds.contains(x, y)) return null;
        if (node.isPassword() || node.isEditable()
                || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive())) return null;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = nodeAt(child, x, y, depth + 1);
            if (found != null) return found;
        }
        if (!bounds.contains(x, y) || !node.isVisibleToUser() || node.isScrollable()) return null;
        return textOf(node) == null ? null : node;
    }

    private static String textOf(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        if (text != null && text.toString().trim().length() > 0) return text.toString();
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.toString().trim().length() > 0) return desc.toString();
        return null;
    }

    /**
     * 点到的可能是话题、@、行内链接或按钮标签，只有一个词。向上找一层更完整的段落。
     * 只在"太短或缺空格"时上溯，避免把整屏内容当成正文。
     */
    private String readable(AccessibilityNodeInfo node) {
        String text = textOf(node);
        if (text == null) return null;
        String trimmed = text.trim();
        // 互动按钮、点赞数、链接标签不向上合并，否则会把整排按钮或相邻评论并进来
        if (CHROME.matcher(trimmed).matches()) return text;
        String role = String.valueOf(node.getClassName());
        if (role.endsWith("Button") || node.isClickable()) return text;
        if (trimmed.length() >= 40 && trimmed.contains(" ")) return text;
        AccessibilityNodeInfo current = node.getParent();
        for (int level = 0; level < 4 && current != null; level++) {
            StringBuilder merged = new StringBuilder();
            appendBody(current, merged, 0);
            String candidate = merged.length() > 0 ? merged.toString().trim() : null;
            if (candidate != null && candidate.length() > trimmed.length() * 2 && candidate.length() <= 2000)
                return candidate;
            current = current.getParent();
        }
        return text;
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

    /** 取不到正文时把当前窗口树写进 logcat 和 files/tree.txt，便于离线分析。 */
    private void dumpTree(int x, int y) {
        try {
            StringBuilder out = new StringBuilder("tap " + x + "," + y + "\n");
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return;
            for (AccessibilityWindowInfo window : windows) {
                Rect b = new Rect();
                window.getBoundsInScreen(b);
                AccessibilityNodeInfo root = window.getRoot();
                out.append("WINDOW type=").append(window.getType())
                        .append(" pkg=").append(root == null ? "?" : root.getPackageName())
                        .append(' ').append(b).append('\n');
                if (root != null) describe(root, out, 0);
            }
            android.util.Log.d(TAG, out.toString());
            java.io.File dir = getExternalFilesDir(null);
            if (dir != null) {
                java.io.File file = new java.io.File(dir, "tree.txt");
                try (java.io.FileOutputStream stream = new java.io.FileOutputStream(file)) {
                    stream.write(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) { }
    }

    private void describe(AccessibilityNodeInfo node, StringBuilder out, int depth) {
        if (node == null || depth > 24 || out.length() > 200000) return;
        Rect b = new Rect();
        node.getBoundsInScreen(b);
        for (int i = 0; i < depth && i < 12; i++) out.append("  ");
        String text = textOf(node);
        out.append(node.getClassName()).append(" id=").append(node.getViewIdResourceName())
                .append(' ').append(b)
                .append(node.isVisibleToUser() ? "" : " hidden")
                .append(node.isScrollable() ? " scroll" : "")
                .append(node.isClickable() ? " clickable" : "")
                .append(text == null ? " noText" : " hasText")
                .append('\n');
        for (int i = 0; i < node.getChildCount(); i++) describe(node.getChild(i), out, depth + 1);
    }
}
