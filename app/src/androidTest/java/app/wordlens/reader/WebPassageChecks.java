package app.wordlens.reader;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.webkit.WebView;

/** Real Chromium accessibility nodes for the inline-link and list cases, with no network or login. */
final class WebPassageChecks {
    static void run(Instrumentation runner) {
        UiAutomation automation = runner.getUiAutomation();
        AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(info);
        Activity host = runner.startActivitySync(new Intent(runner.getTargetContext(), SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        WebView[] browser = new WebView[1];
        try {
            runner.runOnMainSync(() -> {
                WebView view = browser[0] = new WebView(host);
                host.setContentView(view);
                view.loadDataWithBaseURL(null, "<html lang=en><meta name=viewport content='width=device-width'>"
                        + "<p>Use a <a href='#'>snackbar</a> instead of a toast. A long line with "
                        + "<b>inline emphasis</b> should stay together.</p>"
                        + "<p>The next paragraph contains <code>code</code>.</p>"
                        + "<ul><li>First <a href='#'>example</a></li><li>Second</li></ul>"
                        + "<p>点击<a href='#'>页面链接</a>，查看内容。</p>"
                        + "<p>Plain text. <button>Share</button> Read further.</p></html>",
                        "text/html", "utf-8", null);
            });
            String first = "Use a snackbar instead of a toast. A long line with inline emphasis should stay together.";
            expect(automation, "snackbar", first);
            expect(automation, "inline emphasis", first);
            expect(automation, "code", "The next paragraph contains code.");
            expect(automation, "example", "First example");
            expect(automation, "页面链接", "点击页面链接，查看内容。");
            expect(automation, "Plain text.", "Plain text. Read further.");
        } finally {
            runner.runOnMainSync(() -> {
                if (browser[0] != null) {
                    host.setContentView(new android.view.View(host));
                    browser[0].destroy();
                }
                host.finish();
            });
        }
    }

    private static void expect(UiAutomation automation, String needle, String expected) {
        long deadline = SystemClock.elapsedRealtime() + 8000;
        while (SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null && "app.wordlens.reader".contentEquals(String.valueOf(root.getPackageName()))) {
                AccessibilityNodeInfo node = find(root, needle);
                if (node != null) {
                    String actual = PassagePicker.webItemText(node);
                    if (!expected.equals(actual)) throw new AssertionError(needle + " failed in WebView");
                    return;
                }
            }
            SystemClock.sleep(150);
        }
        throw new AssertionError("WebView missing node for " + needle);
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String needle) {
        if (node == null) return null;
        if (needle.equals(String.valueOf(node.getText()).trim())) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo match = find(node.getChild(i), needle);
            if (match != null) return match;
        }
        return null;
    }
}
