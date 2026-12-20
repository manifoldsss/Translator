package app.wordlens.reader;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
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
    private final Object bubbleToken = new Object();
    private static PassagePicker connected;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout overlay;
    private FrameLayout videoCard;
    private LookupContent videoContent;
    private int sourceWindowId;
    private boolean youtube;
    private Completion selectionJob;
    private TextView hint;
    private boolean diagnosticTap;
    private boolean recognizing;
    private final Runnable timeout = this::dismiss;

    private static final String TAG = "WordLensTree";
    private static final String CHROME_ROLE = "AccessibilityNodeInfo.chromeRole";
    private static final int SWIPE_CANCEL_DP = 28;
    private static final int OCR_CONTEXT_DP = 520;
    static final String OCR_ONLY = "picker_ocr_only";
    /** 各家的正文控件命名：tweet_text / post_body / status_content / note_text … */
    private static final java.util.regex.Pattern BODY_ID = java.util.regex.Pattern.compile(
            "(?i).*/(tweet|post|status|note)[_a-z0-9]*(text|body|content)[_a-z0-9]*");
    /** 纯互动指标/按钮标签，不应被当成正文。 */
    private static final java.util.regex.Pattern CHROME = java.util.regex.Pattern.compile(
            "(?iu)(?:[0-9.,万千kmb]+\\s*)?(?:likes?|follow(?:ing|ers)?|reposts?|views?|repl(?:y|ies)|bookmarks?"
                    + "|translate(?: post)?|show more|see more|promoted|喜欢|点赞|关注|转发|浏览|回复|翻译)(?:\\s*[0-9.,万千kmb]+)?");

    static boolean isChrome(String text) { return CHROME.matcher(text.trim()).matches(); }

    static boolean available() { return connected != null; }

    static boolean openSettings(Activity host) {
        String service = new ComponentName(host, PassagePicker.class).flattenToString();
        // The detail action is restricted on some Android builds.
        Intent details = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, service);
        try {
            host.startActivity(details);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) { }

        // Settings can use the preference key to locate and highlight the service row.
        String preferenceKey = ":settings:fragment_args_key";
        Bundle arguments = new Bundle();
        arguments.putString(preferenceKey, service);
        Intent accessibility = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(preferenceKey, service)
                .putExtra(":settings:show_fragment_args", arguments);
        try {
            host.startActivity(accessibility);
            Toast.makeText(host, R.string.picker_find, Toast.LENGTH_LONG).show();
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(host, R.string.picker_find, Toast.LENGTH_LONG).show();
            return false;
        }
    }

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
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || (videoCard == null && selectionJob == null)) return;
        if (!sourceWindowVisible()) {
            closeVideoCard();
            if (selectionJob != null) dismiss();
        }
    }
    @Override public void onInterrupt() { closeVideoCard(); dismiss(); }
    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() { disconnect(); super.onDestroy(); }
    private void disconnect() {
        BubbleService.showBall(bubbleToken, true);
        if (connected == this) connected = null;
        closeVideoCard();
        dismiss();
    }

    private String ui(int id, Object... args) { return AppLanguage.context(this).getString(id, args); }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void open() {
        if (overlay != null || videoCard != null) return;
        FrameLayout layer = new FrameLayout(this);
        layer.setContentDescription(ui(R.string.tap_text_accessibility));
        layer.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        layer.setFocusableInTouchMode(true);
        layer.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) dismiss();
            return true;
        });
        layer.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            boolean multiTouch;
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (recognizing) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        multiTouch = false;
                        return true;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        multiTouch = true;
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (multiTouch || Math.abs(event.getRawY() - downY) >= dp(SWIPE_CANCEL_DP))
                            dismiss();
                        else if (Math.abs(event.getRawX() - downX) < dp(SWIPE_CANCEL_DP))
                            pick(Math.round(event.getRawX()), Math.round(event.getRawY()));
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
        hint.setText(ui(Account.prefs(this).getBoolean(OCR_ONLY, false)
                ? R.string.tap_text_ocr : R.string.tap_text));
        // 只有用户主动长按时才记录一次结构诊断（不含正文）
        hint.setOnLongClickListener(v -> {
            diagnosticTap = true;
            retryHint(ui(R.string.diagnostic_mode));
            return true;
        });
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hint.setTextSize(15);
        hint.setTextColor(Panel.INK);
        bar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        addAction(bar, ui(R.string.clipboard), v -> {
            dismiss();
            startActivity(new Intent(this, ClipboardLookupActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        });
        addAction(bar, ui(R.string.cancel), v -> dismiss());
        FrameLayout.LayoutParams location = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        location.leftMargin = location.rightMargin = dp(10);
        location.topMargin = dp(8);
        layer.addView(bar, location);
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0, PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        layout.setTitle(ui(R.string.picker_name));
        try {
            getSystemService(WindowManager.class).addView(layer, layout);
            overlay = layer;
            BubbleService.showBall(bubbleToken, false);
            layer.requestFocus();
            main.postDelayed(timeout, 30000);
        } catch (RuntimeException e) {
            Toast.makeText(this, ui(R.string.picker_failed), Toast.LENGTH_SHORT).show();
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
        if (selectionJob != null) {
            selectionJob.cancel();
            selectionJob = null;
        }
        diagnosticTap = false;
        recognizing = false;
        if (overlay == null) return;
        if (overlay.isAttachedToWindow()) getSystemService(WindowManager.class).removeViewImmediate(overlay);
        overlay = null;
        hint = null;
        BubbleService.showBall(bubbleToken, videoCard == null);
    }

    private void pick(int x, int y) {
        String text;
        try {
            boolean diagnose = diagnosticTap;
            diagnosticTap = false;
            AccessibilityNodeInfo root = targetRoot(x, y);
            boolean ocrOnly = Account.prefs(this).getBoolean(OCR_ONLY, false);
            if (diagnose) {
                if (root == null) {
                    retryHint(ui(R.string.diagnostic_no_window));
                } else {
                    android.util.Log.d(TAG, "tap " + x + "," + y + " pkg=" + root.getPackageName());
                    traceNode(root, x, y, 0, new int[]{128});
                    AccessibilityWindowInfo window = root.getWindow();
                    if (window != null) {
                        Rect bounds = new Rect();
                        window.getBoundsInScreen(bounds);
                        Rect crop = ocrCrop(root, bounds, x, y, ocrOnly);
                        android.util.Log.d(TAG, "OCR crop=" + crop + " window=" + bounds);
                    }
                    retryHint(ui(R.string.diagnostic_done));
                }
                return;
            }
            sourceWindowId = root == null ? -1 : root.getWindowId();
            youtube = root != null && "com.google.android.youtube".contentEquals(
                    root.getPackageName() == null ? "" : root.getPackageName());
            if (ocrOnly) {
                startOcr(root, x, y, null, true);
                return;
            }
            AccessibilityNodeInfo hit = root == null ? null : nodeAt(root, x, y, 0);
            if (Build.VERSION.SDK_INT >= 30 && root != null && usesVisibleItemBounds(root.getPackageName())) {
                startOcr(root, x, y, hit == null ? null : textOf(hit), true);
                return;
            }
            String item = webItemText(hit);
            if (item != null) {
                showResult(item);
                return;
            }
            text = root == null ? null : passageAt(root, hit, x, y);
            if (text != null) {
                String fragment = hit == null ? null : textOf(hit);
                if (fragment != null && text.equals(fragment.trim())) {
                    String inline = webInlineText(hit, text);
                    if (!inline.equals(text) && inline.length() <= 6000) {
                        showResult(inline);
                        return;
                    }
                }
            }
            if (text != null && text.length() > PassageOcr.SHORT_LIMIT) {
                String local = hit == null ? null : textOf(hit);
                if (local != null && !local.trim().isEmpty() && text.contains(local.trim())
                        && local.trim().length() < text.length() && !isChrome(local)) {
                    text = local.trim();
                }
                if (Build.VERSION.SDK_INT < 30 && text.length() <= 6000) {
                    showResult(text);
                    return;
                }
            }
            if (text == null || text.length() > PassageOcr.SHORT_LIMIT) {
                startOcr(root, x, y, text, false);
                return;
            }
        }
        catch (SecurityException e) {
            pickFailed(ui(R.string.accessibility_no_text));
            return;
        }
        showResult(text);
    }

    private void startOcr(AccessibilityNodeInfo root, int x, int y, String source, boolean ocrOnly) {
        if (Build.VERSION.SDK_INT < 30 || root == null || root.getWindow() == null) {
            pickFailed(ui(R.string.screenshot_unavailable));
            return;
        }
        AccessibilityWindowInfo window = root.getWindow();
        Rect bounds = new Rect();
        window.getBoundsInScreen(bounds);
        Rect crop = ocrCrop(root, bounds, x, y, ocrOnly);
        if (crop == null) {
            pickFailed(ui(R.string.screenshot_unsafe_region));
            return;
        }
        FrameLayout session = overlay;
        boolean collectCandidates = Account.prefs(this).getBoolean(OcrCandidates.ENABLED, false)
                && !GoogleOffline.selected(this);
        recognizing = true;
        retryHint(ui(R.string.recognizing_text));
        boolean byWindow = Build.VERSION.SDK_INT >= 34;
        // A window capture excludes accessibility overlays. Hide only for the older display capture.
        if (!byWindow) session.setAlpha(0f);
        Runnable capture = () -> {
            if (overlay != session) return;
            AccessibilityNodeInfo current = targetRoot(x, y);
            if (current == null || current.getWindowId() != root.getWindowId()) {
                finishOcr(session, null, ui(R.string.page_changed));
                return;
            }
            TakeScreenshotCallback callback = new TakeScreenshotCallback() {
                @Override public void onFailure(int error) {
                    finishOcr(session, null, ui(R.string.screenshot_failed, error));
                }
                @Override public void onSuccess(ScreenshotResult shot) {
                    try (android.hardware.HardwareBuffer buffer = shot.getHardwareBuffer()) {
                        if (overlay != session) return;
                        session.setAlpha(1f);
                        android.graphics.Bitmap screen = android.graphics.Bitmap.wrapHardwareBuffer(buffer, shot.getColorSpace());
                        if (screen == null) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); return; }
                        Rect src = new Rect(crop);
                        if (byWindow) src.offset(-bounds.left, -bounds.top);
                        if (!new Rect(0, 0, screen.getWidth(), screen.getHeight()).contains(src)) {
                            screen.recycle();
                            finishOcr(session, null, ui(R.string.window_resized));
                            return;
                        }
                        android.graphics.Bitmap section = android.graphics.Bitmap.createBitmap(screen,
                                src.left, src.top, src.width(), src.height());
                        android.graphics.Bitmap pixels = section.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                        if (section != screen) section.recycle();
                        screen.recycle();
                        PassageOcr.read(AppLanguage.context(PassagePicker.this), pixels, x - crop.left, y - crop.top, source, dp(16), collectCandidates,
                                (passage, error) -> finishOcr(session, passage, error));
                    } catch (RuntimeException e) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); }
                }
            };
            try {
                if (byWindow) takeScreenshotOfWindow(root.getWindowId(), getMainExecutor(), callback);
                else takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(), callback);
            } catch (RuntimeException e) { callback.onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); }
        };
        if (byWindow) capture.run();
        else main.postDelayed(capture, 100);
    }

    private void finishOcr(FrameLayout session, PassageOcr.Passage passage, String error) {
        if (overlay != session) return;
        recognizing = false;
        if (!sourceWindowVisible()) { dismiss(); return; }
        if (error != null) pickFailed(error);
        else if (passage == null)
            pickFailed(ui(R.string.no_text_near_tap));
        else if (passage.candidates != null && !GoogleOffline.selected(this)) filterWithLlm(session, passage);
        else showResult(passage.paragraphs, passage.index, null, false, passage.correction);
    }

    private void filterWithLlm(FrameLayout session, PassageOcr.Passage passage) {
        android.content.Context context = AppLanguage.context(this);
        Completion job = new Completion();
        selectionJob = job;
        recognizing = true;
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, 90000);
        new Thread(() -> {
            OcrCandidates.Pick result = null;
            Account account = null;
            try {
                account = Account.load(context);
                if (account != null) {
                    TranslationLanguages languages = TranslationLanguages.load(context);
                    boolean includeTranslation = !TranslationLanguages.AUTO.equals(languages.source)
                            && TranslationPreference.load(context).isDefault();
                    Journal journal = Journal.get(context);
                    int revision = journal.cacheRevision();
                    List<String> key = passage.candidates.cacheKey(account, languages);
                    key.add(Boolean.toString(includeTranslation));
                    result = journal.recentSelection(key);
                    if (result == null && BackupPlan.pausedUntil(context, account) == 0) {
                        main.post(() -> {
                            if (selectionJob == job && overlay == session) {
                                retryHint(ui(includeTranslation ? R.string.picker_llm_filtering : R.string.picker_llm_selecting));
                            }
                        });
                        String input = passage.candidates.input().toString();
                        result = passage.candidates.parse(
                                job.selectPassage(context, account, input, languages, includeTranslation), includeTranslation);
                        job.checkCancelled();
                        journal.rememberSelection(key, result, revision);
                        if (includeTranslation) {
                            String source = languages.identifySource(context, result.text);
                            journal.save(account.base, account.model, result.text,
                                    LookupContent.Session.key(-1, false, false, result.text) + "/" + source + "/" + languages.target,
                                    result.translation, job, false, revision);
                            journal.rememberResult(LookupContent.recentKey(account.base, account.model, languages,
                                    result.text, -1, false, false, TranslationPreference.DEFAULT), result.translation, revision);
                        } else {
                            journal.recordUsage(account.base, account.model, job);
                        }
                    }
                }
            } catch (Exception e) {
                if (e instanceof Completion.Unavailable)
                    BackupPlan.pause(context, account, (Completion.Unavailable) e);
                if (account != null && (job.inputTokens >= 0 || job.outputTokens >= 0)) {
                    try { Journal.get(context).recordUsage(account.base, account.model, job); }
                    catch (android.database.SQLException ignored) { }
                }
            }
            OcrCandidates.Pick picked = result;
            OcrCorrection correction = picked == null || picked.text.equals(passage.paragraphs.get(passage.index))
                    ? passage.correction : passage.candidates.correctionFor(picked);
            main.post(() -> {
                if (selectionJob != job || overlay != session) return;
                selectionJob = null;
                if (!sourceWindowVisible()) { dismiss(); return; }
                if (picked == null) {
                    Toast.makeText(context, ui(R.string.picker_llm_local), Toast.LENGTH_SHORT).show();
                    showResult(passage.paragraphs, passage.index, null, true, passage.correction);
                    return;
                }
                List<String> paragraphs = new java.util.ArrayList<>(passage.paragraphs);
                paragraphs.set(passage.index, picked.text);
                showResult(paragraphs, passage.index, picked.translation, false, correction);
            });
        }, "wordlens-passage-selection").start();
    }

    private Rect ocrCrop(AccessibilityNodeInfo root, Rect window, int x, int y, boolean ocrOnly) {
        Rect crop = new Rect(window);
        if (ocrOnly) {
            // Keep wrapped text on both sides of an inline link in the image.
            crop.top = Math.max(window.top, y - dp(OCR_CONTEXT_DP));
            crop.bottom = Math.min(window.bottom, y + dp(OCR_CONTEXT_DP));
        } else {
            hitBounds(root, x, y, crop, 0);
            // A span, link or inline control can have much smaller bounds than its text lines.
            if (crop.height() < dp(240)) {
                crop.top = Math.min(crop.top, y - dp(120));
                crop.bottom = Math.max(crop.bottom, y + dp(120));
            }
            if (crop.width() < window.width() * .6) {
                crop.left = window.left;
                crop.right = window.right;
            }
        }
        if (!crop.intersect(window) || !crop.contains(x, y)
                || !excludeProtected(root, crop, x, y, 0)) return null;
        return crop;
    }

    private static boolean usesVisibleItemBounds(CharSequence packageName) {
        if (packageName == null) return false;
        switch (packageName.toString()) {
            case "com.instagram.android":
            case "com.google.android.youtube":
            case "com.twitter.android":
            case "com.zhiliaoapp.musically":
            case "com.ss.android.ugc.trill":
            case "com.spotify.music":
                return true;
            default:
                return false;
        }
    }

    private void hitBounds(AccessibilityNodeInfo node, int x, int y, Rect best, int depth) {
        if (node == null || depth > 64 || isProtected(node)) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !bounds.contains(x, y)) return;
        if (!bounds.isEmpty() && node.isVisibleToUser() && best.contains(bounds)) best.set(bounds);
        for (int i = 0; i < node.getChildCount(); i++) hitBounds(node.getChild(i), x, y, best, depth + 1);
    }

    private boolean excludeProtected(AccessibilityNodeInfo node, Rect crop, int x, int y, int depth) {
        if (node == null) return true;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !Rect.intersects(crop, bounds)) return true;
        if (depth > 64) return false;
        if (isProtected(node)) {
            if (bounds.isEmpty() || bounds.contains(x, y)) return false;
            // Keep only the side of the protected rectangle that contains the tap.
            if (y < bounds.top) crop.bottom = bounds.top;
            else if (y >= bounds.bottom) crop.top = bounds.bottom;
            else if (x < bounds.left) crop.right = bounds.left;
            else crop.left = bounds.right;
            return crop.contains(x, y);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (!excludeProtected(node.getChild(i), crop, x, y, depth + 1)) return false;
        }
        return true;
    }

    private void pickFailed(String message) {
        if (overlay == null) return;
        recognizing = false;
        overlay.setAlpha(1f);
        retryHint(message);
    }

    private void retryHint(String message) {
        hint.setText(message);
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, 30000);
    }

    private void showResult(String text) {
        showResult(Collections.singletonList(text), 0, null, false, null);
    }

    private void showResult(List<String> paragraphs, int index, String translation, boolean confirm,
                            OcrCorrection correction) {
        try {
            if (youtube) showVideoCard(paragraphs, index, translation, confirm, correction);
            else startActivity(PassageResultActivity.intent(this, paragraphs, index, translation, confirm, correction)
                    .putExtra(PassageResultActivity.FROM_PICKER, true));
        } catch (android.content.ActivityNotFoundException | SecurityException | WindowManager.BadTokenException e) {
            pickFailed(ui(R.string.card_failed));
            return;
        }
        dismiss();
    }

    private void showVideoCard(List<String> paragraphs, int index, String translation, boolean confirm,
                               OcrCorrection correction) {
        LookupCard card = new LookupCard(AppLanguage.context(this), this::closeVideoCard);
        LookupContent content = new LookupContent(card.panel, () -> {
            closeVideoCard();
            startActivity(SettingsActivity.llmIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }, () -> {
            closeVideoCard();
            open();
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0, PixelFormat.TRANSLUCENT);
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        params.setTitle(ui(R.string.video_card_title));
        card.root.setFocusableInTouchMode(true);
        card.root.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
            if (newFocus != null) newFocus.setOnKeyListener((v, key, event) -> {
                if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE) return false;
                if (event.getAction() == KeyEvent.ACTION_UP && !content.backToReading()) closeVideoCard();
                return true;
            });
        });
        getSystemService(WindowManager.class).addView(card.root, params);
        videoCard = card.root;
        BubbleService.showBall(bubbleToken, false);
        videoContent = content;
        card.root.requestFocus();
        content.beginPicked(paragraphs, index, false, confirm, translation, correction);
    }

    private void closeVideoCard() {
        if (videoCard == null) return;
        FrameLayout closing = videoCard;
        videoCard = null;
        videoContent.detach(true);
        videoContent = null;
        if (closing.isAttachedToWindow()) getSystemService(WindowManager.class).removeViewImmediate(closing);
        BubbleService.showBall(bubbleToken, overlay == null);
    }

    private boolean sourceWindowVisible() {
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getId() == sourceWindowId)
                return Build.VERSION.SDK_INT < 26 || !window.isInPictureInPictureMode();
        }
        return false;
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

    private String passageAt(AccessibilityNodeInfo root, AccessibilityNodeInfo hit, int x, int y) {
        String body = bodyAt(root, x, y);
        if (body != null) return body;
        String text = hit == null ? null : textOf(hit);
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty() || isChrome(trimmed)) return null;
        return trimmed;
    }

    static String webItemText(AccessibilityNodeInfo hit) {
        // Use the nearest semantic container. Wrapped links can span multiple visual lines.
        AccessibilityNodeInfo node = hit;
        for (int depth = 0; node != null && depth < 24; depth++, node = node.getParent()) {
            if (isProtected(node) || node.isScrollable()) return null;
            String role = String.valueOf(node.getExtras().getCharSequence(CHROME_ROLE));
            if ("list".equals(role) || "rootWebArea".equals(role) || "button".equals(role)
                    || "checkBox".equals(role)) return null;
            if ("paragraph".equals(role) || "listItem".equals(role)) {
                StringBuilder content = new StringBuilder();
                if (!appendWebText(node, content, true, new int[]{128})) return null;
                String text = content.toString();
                return text.isEmpty() || isChrome(text) ? null : text;
            }
        }
        return null;
    }

    private static boolean appendWebText(AccessibilityNodeInfo node, StringBuilder content,
                                         boolean itemRoot, int[] remaining) {
        if (--remaining[0] < 0) return false;
        if (!node.isVisibleToUser() || isProtected(node)) return true;
        String role = String.valueOf(node.getExtras().getCharSequence(CHROME_ROLE));
        if ("listMarker".equals(role) || "button".equals(role) || "checkBox".equals(role)
                || (!itemRoot && ("list".equals(role) || "listItem".equals(role)))) return true;

        int children = node.getChildCount();
        for (int i = 0; i < children; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null || !appendWebText(child, content, false, remaining)) return false;
        }
        if (children != 0) return true;
        String part = textOf(node);
        if (part == null) return true;
        part = part.trim();
        if (content.length() > 0 && OcrParagraphs.needsSpace(content.charAt(content.length() - 1), part.charAt(0))) {
            content.append(' ');
        }
        content.append(part);
        return content.length() <= 6000;
    }

    private String webInlineText(AccessibilityNodeInfo hit, String text) {
        AccessibilityNodeInfo parent = hit.getParent();
        if (parent == null || isProtected(parent) || parent.isScrollable()) return text;
        boolean web = false;
        AccessibilityNodeInfo ancestor = parent;
        for (int depth = 0; ancestor != null && depth < 20; depth++, ancestor = ancestor.getParent()) {
            if (isProtected(ancestor)) return text;
            if ("android.webkit.WebView".equals(String.valueOf(ancestor.getClassName()))) {
                web = true;
                break;
            }
        }
        if (!web || parent.getChildCount() > 20) return text;
        Rect hitBounds = new Rect();
        hit.getBoundsInScreen(hitBounds);
        StringBuilder combined = new StringBuilder();
        Rect bounds = new Rect();
        int lastRight = Integer.MIN_VALUE;
        boolean includedHit = false;
        for (int i = 0; i < parent.getChildCount(); i++) {
            AccessibilityNodeInfo child = parent.getChild(i);
            if (child == null || !child.isVisibleToUser() || isProtected(child)) continue;
            child.getBoundsInScreen(bounds);
            if (bounds.isEmpty() || Math.abs(bounds.top - hitBounds.top) > dp(6)) continue;
            String part = child.equals(hit) ? text : textOf(child);
            if (part == null || part.trim().isEmpty() || isChrome(part)) continue;
            // Only join sideways neighbors on the opening line, never other list items.
            if (bounds.left < lastRight || (combined.length() > 0 && bounds.left - lastRight > dp(24))) return text;
            if (combined.length() > 0) combined.append(' ');
            combined.append(part.trim());
            lastRight = bounds.right;
            includedHit |= child.equals(hit);
        }
        return includedHit && combined.length() > text.length() ? combined.toString() : text;
    }

    /**
     * 正文控件优先：按 viewId 找"帖子正文"类节点，取离点击点最近（面积最小）的那个。
     * 不再依赖固定包名和固定 id —— X 的详情页与时间线用的是不同布局。
     */
    private String bodyAt(AccessibilityNodeInfo root, int x, int y) {
        java.util.ArrayList<AccessibilityNodeInfo> found = new java.util.ArrayList<>();
        collectBodies(root, found, x, y, 0);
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

    private void collectBodies(AccessibilityNodeInfo node, java.util.List<AccessibilityNodeInfo> out,
                               int x, int y, int depth) {
        if (node == null || depth > 40 || out.size() > 200) return;
        // 受保护子树整棵跳过，不再向下钻
        if (isProtected(node)) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty() && !bounds.contains(x, y)) return;
        String id = node.getViewIdResourceName();
        if (id != null && BODY_ID.matcher(id).matches() && node.isVisibleToUser()) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) collectBodies(child, out, x, y, depth + 1);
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
                + " role=" + node.getExtras().getCharSequence(CHROME_ROLE)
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
