package app.wordlens.reader;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.InputStream;

/** Reads one image that the user explicitly shares through Android. */
public final class ScreenshotLookupActivity extends Activity {
    private final Object bubbleToken = new Object();
    private static final int MAX_IMAGE_EDGE = 2560;
    private TextView message;
    private ImageView preview;
    private Bitmap image;
    private boolean recognizing;
    private boolean visible;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.context(base));
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(0xfff8f6f0);
        message = new TextView(this);
        message.setTextSize(16);
        message.setTextColor(Panel.INK);
        message.setPadding(dp(18), dp(12), dp(18), dp(12));
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message.setText(R.string.opening_screenshot);
        layout.addView(message);
        preview = new ImageView(this);
        preview.setContentDescription(getString(R.string.screenshot_tap_text));
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        layout.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        GestureDetector tap = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent event) {
                pick(event.getX(), event.getY());
                return true;
            }
        });
        preview.setOnTouchListener((view, event) -> tap.onTouchEvent(event));

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            layout.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        setContentView(layout);

        Uri shared;
        try { shared = sharedImage(getIntent()); }
        catch (RuntimeException e) { shared = null; }
        if (shared == null) {
            message.setText(R.string.screenshot_open_failed);
            return;
        }
        Uri source = shared;
        new Thread(() -> {
            Bitmap loaded;
            try { loaded = decode(source); }
            catch (IOException | RuntimeException e) { loaded = null; }
            Bitmap result = loaded;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (result != null) result.recycle();
                    return;
                }
                if (result == null) {
                    message.setText(R.string.screenshot_open_failed);
                    return;
                }
                image = result;
                image.setDensity(Bitmap.DENSITY_NONE);
                preview.setImageBitmap(image);
                message.setText(R.string.screenshot_tap_text);
            });
        }, "wordlens-open-screenshot").start();
    }

    private static Uri sharedImage(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction())
                || intent.getType() == null || !intent.getType().startsWith("image/")) return null;
        Uri uri = Build.VERSION.SDK_INT >= 33 ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                : intent.getParcelableExtra(Intent.EXTRA_STREAM);
        ClipData clip = intent.getClipData();
        if (uri == null && clip != null && clip.getItemCount() == 1) uri = clip.getItemAt(0).getUri();
        return uri != null && "content".equals(uri.getScheme()) ? uri : null;
    }

    private Bitmap decode(Uri source) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = getContentResolver().openInputStream(source)) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > MAX_IMAGE_EDGE) {
            options.inSampleSize *= 2;
        }
        try (InputStream stream = getContentResolver().openInputStream(source)) {
            return BitmapFactory.decodeStream(stream, null, options);
        }
    }

    private void pick(float x, float y) {
        if (image == null || recognizing) return;
        Matrix inverse = new Matrix();
        if (!preview.getImageMatrix().invert(inverse)) return;
        float[] point = {x, y};
        inverse.mapPoints(point);
        if (point[0] < 0 || point[0] >= image.getWidth() || point[1] < 0 || point[1] >= image.getHeight()) return;
        Bitmap pixels = image.copy(Bitmap.Config.ARGB_8888, false);
        if (pixels == null) { message.setText(R.string.ocr_failed); return; }
        recognizing = true;
        message.setText(R.string.recognizing_text);
        PassageOcr.read(this, pixels, (int) point[0], (int) point[1], null,
                Math.max(1, Math.round(inverse.mapRadius(dp(16)))), false, (passage, error) -> {
            if (isFinishing() || isDestroyed()) return;
            recognizing = false;
            if (!visible) {
                message.setText(R.string.screenshot_tap_text);
                return;
            }
            if (error != null || passage == null) {
                message.setText(error != null ? error : getString(R.string.no_text_near_tap));
                return;
            }
            message.setText(R.string.screenshot_tap_text);
            startActivity(PassageResultActivity.intent(this, passage.paragraphs, passage.index, null, true, passage.correction)
                    .setFlags(0));
        });
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        BubbleService.showBall(bubbleToken, false);
    }

    @Override protected void onPause() {
        visible = false;
        super.onPause();
    }

    @Override protected void onStop() {
        BubbleService.showBall(bubbleToken, true);
        super.onStop();
    }

    @Override protected void onDestroy() {
        preview.setImageDrawable(null);
        if (image != null) image.recycle();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
