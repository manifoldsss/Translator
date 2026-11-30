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
    private boolean diagnosticTap;
    private boolean recognizing;
    private String collected = "";
    private int collectionWindow = -1;
    private LinearLayout preview;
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

    static boolean isChrome(String text) { return CHROME.matcher(text.trim()).matches(); }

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
        View frame = new View(this);
        GradientDrawable outline = new GradientDrawable();
        outline.setColor(0x22009588);
        outline.setStroke(dp(2), Panel.TEAL);
        frame.setBackground(outline);
        frame.setVisibility(View.GONE);
        layer.addView(frame, new FrameLayout.LayoutParams(1, 1));
        layer.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) dismiss();
            return true;
        });
        layer.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            boolean moved;
            boolean selecting;
            final Runnable hold = () -> {
                if (overlay != layer || moved || recognizing) return;
                selecting = true;
                layer.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                retryHint("拖到文字另一角，松手识别");
            };
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (recognizing || preview != null) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX(); downY = event.getRawY(); moved = false;
                        selecting = false;
                        layer.postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout());
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!moved && Math.hypot(event.getRawX() - downX, event.getRawY() - downY) > dp(8))
                            moved = true;
                        if (moved) layer.removeCallbacks(hold);
                        if (selecting) {
                            int[] origin = new int[2];
                            layer.getLocationOnScreen(origin);
                            frame.setX(Math.min(downX, event.getRawX()) - origin[0]);
                            frame.setY(Math.min(downY, event.getRawY()) - origin[1]);
                            frame.setLayoutParams(new FrameLayout.LayoutParams(
                                    Math.max(1, (int)Math.abs(event.getRawX() - downX)),
                                    Math.max(1, (int)Math.abs(event.getRawY() - downY))));
                            frame.setVisibility(View.VISIBLE);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        layer.removeCallbacks(hold);
                        frame.setVisibility(View.GONE);
                        if (selecting) {
                            Rect box = new Rect((int)downX, (int)downY,
                                    (int)event.getRawX(), (int)event.getRawY());
                            box.sort();
                            if (box.width() < dp(8) || box.height() < dp(8)) {
                                retryHint("长按后拖出一个文字框");
                            } else {
                                int x = box.centerX(), y = box.centerY();
                                startOcr(targetRoot(x, y), x, y, box);
                            }
                        } else if (moved) {
                            float x1 = downX, y1 = downY, x2 = event.getRawX(), y2 = event.getRawY();
                            dismiss(false);              // 立刻收起，之后完全跟手
                            replayScroll(x1, y1, x2, y2); // 把这一下补上
                            armLater();                   // 滚停后自动回到取词
                        } else {
                            pick(Math.round(event.getRawX()), Math.round(event.getRawY()));
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        layer.removeCallbacks(hold);
                        frame.setVisibility(View.GONE);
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
        hint.setText(collected.isEmpty() ? "点正文翻译 · 长按拖动框选" : "向上滑，再点下一屏正文");
        // 只有用户主动长按时才记录一次结构诊断（不含正文）
        hint.setOnLongClickListener(v -> {
            diagnosticTap = true;
            retryHint("诊断模式：点正文记录控件结构");
            return true;
        });
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hint.setTextSize(15);
        hint.setTextColor(Panel.INK);
        bar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        if (!collected.isEmpty()) addAction(bar, "已收集", v -> {
            if (!recognizing) showPreview();
        });
        else addAction(bar, "剪贴板", v -> {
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
            if (collected.isEmpty()) main.postDelayed(timeout, 30000);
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
        if (showBall) {
            collected = "";
            collectionWindow = -1;
        }
        preview = null;
        main.removeCallbacks(timeout);
        main.removeCallbacks(arm);
        awaitingArm = false;
        diagnosticTap = false;
        recognizing = false;
        if (overlay == null) {
            if (showBall) BubbleService.showBall(true);
            return;
        }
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
        try {
            boolean diagnose = diagnosticTap;
            diagnosticTap = false;
            AccessibilityNodeInfo root = targetRoot(x, y);
            if (diagnose) {
                if (root == null) {
                    retryHint("点击位置没有可诊断的应用窗口。");
                } else {
                    android.util.Log.d(TAG, "tap " + x + "," + y + " pkg=" + root.getPackageName());
                    traceNode(root, x, y, 0, new int[]{128});
                    retryHint("已记录本次点击的结构。再点正文可翻译。");
                }
                return;
            }
            if (!collected.isEmpty()) {
                if (root == null || root.getWindowId() != collectionWindow) {
                    retryHint("请回到原帖，或点「已收集」查看原文。");
                } else startOcr(root, x, y, null);
                return;
            }
            text = root == null ? null : passageAt(root, x, y);
            if (text == null) {
                startOcr(root, x, y, null);
                return;
            }
        }
        catch (SecurityException e) {
            retryHint("系统未提供正文。可改用剪贴板。");
            return;
        }
        if (text.length() > 6000) {
            retryHint("这段超过 6000 字符。请点较短片段。");
            return;
        }
        showResult(text);
    }

    private void startOcr(AccessibilityNodeInfo root, int x, int y, Rect box) {
        if (Build.VERSION.SDK_INT < 30 || root == null || root.getWindow() == null) {
            retryHint("当前窗口无法截图取词，可使用剪贴板。");
            return;
        }
        AccessibilityWindowInfo window = root.getWindow();
        Rect bounds = new Rect();
        window.getBoundsInScreen(bounds);
        Rect crop = new Rect(bounds);
        if (box != null) {
            if (!bounds.contains(box)) { retryHint("请在同一个应用内框选"); return; }
            crop.set(box);
        } else {
            hitBounds(root, x, y, crop, 0);
        }
        if (crop.isEmpty() || !crop.intersect(bounds) || overlapsProtected(root, crop, 0)) {
            retryHint("此区域无法截图，请框选正文或使用剪贴板。");
            return;
        }
        FrameLayout session = overlay;
        recognizing = true;
        retryHint("正在本机识别文字…");
        boolean byWindow = Build.VERSION.SDK_INT >= 34;
        if (!byWindow) session.setAlpha(0f);
        Runnable capture = () -> {
            if (overlay != session) return;
            AccessibilityNodeInfo current = targetRoot(x, y);
            if (current == null || current.getWindowId() != root.getWindowId()) {
                finishOcr(session, null, "页面已变化，请重新点选");
                return;
            }
            TakeScreenshotCallback callback = new TakeScreenshotCallback() {
                @Override public void onFailure(int error) {
                    finishOcr(session, null, "截图失败（" + error + "），可重试或使用剪贴板。");
                }
                @Override public void onSuccess(ScreenshotResult shot) {
                    try (android.hardware.HardwareBuffer buffer = shot.getHardwareBuffer()) {
                        if (overlay != session) return;
                        android.graphics.Bitmap screen = android.graphics.Bitmap.wrapHardwareBuffer(buffer, shot.getColorSpace());
                        if (screen == null) { onFailure(-1); return; }
                        Rect src = new Rect(crop);
                        if (byWindow) src.offset(-bounds.left, -bounds.top);
                        if (!new Rect(0, 0, screen.getWidth(), screen.getHeight()).contains(src)) {
                            screen.recycle();
                            finishOcr(session, null, "窗口大小已变化，请重试");
                            return;
                        }
                        android.graphics.Bitmap section = android.graphics.Bitmap.createBitmap(screen,
                                src.left, src.top, src.width(), src.height());
                        android.graphics.Bitmap pixels = section.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                        if (section != screen) section.recycle();
                        screen.recycle();
                        session.setAlpha(1f);
                        PassageOcr.read(pixels, x - crop.left, y - crop.top, box != null, dp(8),
                                (text, error) -> {
                                    if (overlay == session && box == null && error == null
                                            && text != null && !text.isEmpty() && !isChrome(text)) {
                                        recognizing = false;
                                        collectionWindow = window.getId();
                                        collected = CollectedPassage.merge(collected, text);
                                        showPreview();
                                    } else finishOcr(session, text, error);
                                });
                    } catch (RuntimeException e) { onFailure(-1); }
                }
            };
            try {
                if (byWindow) takeScreenshotOfWindow(root.getWindowId(), getMainExecutor(), callback);
                else takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(), callback);
            } catch (RuntimeException e) { callback.onFailure(-1); }
        };
        session.postDelayed(capture, byWindow ? 0 : 100);
    }

    private void finishOcr(FrameLayout session, String text, String error) {
        if (overlay != session) return;
        recognizing = false;
        session.setAlpha(1f);
        if (error != null) retryHint(error);
        else if (text == null || text.isEmpty() || CHROME.matcher(text).matches())
            retryHint("这里没识别到正文。长按后拖动可框选。");
        else if (text.length() > 6000) retryHint("这段超过 6000 字符，请框选较短片段。");
        else showResult(text);
    }

    private void hitBounds(AccessibilityNodeInfo node, int x, int y, Rect best, int depth) {
        if (node == null || depth > 64 || isProtected(node)) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !bounds.contains(x, y)) return;
        if (!bounds.isEmpty() && node.isVisibleToUser() && best.contains(bounds)) best.set(bounds);
        for (int i = 0; i < node.getChildCount(); i++) hitBounds(node.getChild(i), x, y, best, depth + 1);
    }

    private boolean overlapsProtected(AccessibilityNodeInfo node, Rect crop, int depth) {
        if (node == null) return false;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !Rect.intersects(crop, bounds)) return false;
        if (isProtected(node) || depth > 64) return true;
        for (int i = 0; i < node.getChildCount(); i++)
            if (overlapsProtected(node.getChild(i), crop, depth + 1)) return true;
        return false;
    }

    private void showPreview() {
        if (overlay == null || preview != null) return;
        main.removeCallbacks(timeout);
        LinearLayout sheet = new LinearLayout(this);
        preview = sheet;
        sheet.setClickable(true);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(12));
        sheet.setBackgroundColor(0xffecf6ef);
        TextView title = new TextView(this);
        title.setText("已收集原文 · 可编辑");
        title.setTextColor(Panel.INK);
        sheet.addView(title);
        android.widget.EditText source = new android.widget.EditText(this);
        source.setText(collected);
        source.setTextSize(16);
        source.setMaxLines(7);
        source.setMinLines(2);
        sheet.setFocusableInTouchMode(true);
        sheet.addView(source);
        LinearLayout actions = new LinearLayout(this);
        sheet.addView(actions);
        addAction(actions, "继续收集", v -> {
            String draft = source.getText().toString().trim();
            if (draft.isEmpty()) { source.setError("请保留要收集的文字"); return; }
            collected = draft;
            dismiss(false);
            open();
        });
        addAction(actions, "翻译已选内容", v -> {
            String draft = source.getText().toString().trim();
            if (draft.isEmpty() || draft.length() > 6000) {
                source.setError("请保留 1 至 6000 个字符"); return;
            }
            showResult(draft);
        });
        overlay.addView(sheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        sheet.requestFocus();
    }

    private void retryHint(String message) {
        hint.setText(message);
        main.removeCallbacks(timeout);
        if (collected.isEmpty()) main.postDelayed(timeout, 30000);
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

    private AccessibilityNodeInfo targetRoot(int x, int y) {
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
            return root;
        }
        return null;
    }

    private String passageAt(AccessibilityNodeInfo root, int x, int y) {
        String body = bodyAt(root, x, y);
        if (body != null) return body;
        AccessibilityNodeInfo node = nodeAt(root, x, y, 0);
        String text = node == null ? null : textOf(node);
        if (text == null) return null;
        String trimmed = text.trim();
        return trimmed.isEmpty() || CHROME.matcher(trimmed).matches() ? null : trimmed;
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
        if (isProtected(node)) return;
        String id = node.getViewIdResourceName();
        if (id != null && BODY_ID.matcher(id).matches() && node.isVisibleToUser()) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) collectBodies(child, out, depth + 1);
        }
    }

    /** 取点击点上最深的一个带文字节点。 */
    private AccessibilityNodeInfo nodeAt(AccessibilityNodeInfo node, int x, int y, int depth) {
        if (node == null || depth > 64) return null;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !bounds.contains(x, y)) return null;
        if (isProtected(node)) return null;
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

    private void appendBody(AccessibilityNodeInfo node, StringBuilder body, int depth) {
        if (depth > 32 || body.length() > 6000 || isProtected(node)) return;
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

    private void traceNode(AccessibilityNodeInfo node, int x, int y, int depth, int[] remaining) {
        if (node == null || depth > 64 || remaining[0] <= 0 || isProtected(node)) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !bounds.contains(x, y)) return;
        remaining[0]--;
        android.util.Log.d(TAG, "depth=" + depth + " class=" + node.getClassName()
                + " id=" + node.getViewIdResourceName() + " bounds=" + bounds
                + " visible=" + node.isVisibleToUser() + " scroll=" + node.isScrollable()
                + " children=" + node.getChildCount());
        for (int i = 0; i < node.getChildCount() && remaining[0] > 0; i++) {
            traceNode(node.getChild(i), x, y, depth + 1, remaining);
        }
    }

    private static boolean isProtected(AccessibilityNodeInfo node) {
        return node.isPassword() || node.isEditable()
                || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive());
    }
}
