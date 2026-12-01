package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class HistoryPage {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    final FrameLayout view;
    private final Activity host;
    private final Panel panel;
    private final ListView list;
    private final EntryAdapter adapter = new EntryAdapter();
    private List<Entry> entries = Collections.emptyList();
    private boolean loading, loaded;
    private int requestVersion;
    private int recordRequest;

    HistoryPage(Activity host, Panel panel) {
        this.host = host;
        this.panel = panel;
        AppUi ui = panel.app;
        view = new FrameLayout(host);
        list = new ListView(host);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(ui.dp(6));
        list.setPadding(ui.dp(22), ui.dp(14), ui.dp(22), ui.dp(16));
        list.setClipToPadding(false);
        list.setSelector(ui.interactive(Color.TRANSPARENT, 16));
        list.setDrawSelectorOnTop(true);
        LinearLayout footer = ui.column();
        ui.add(footer, ui.button(host.getText(R.string.clear_history), false,
                v -> confirmDeletion(null)), 6);
        list.addFooterView(footer, null, false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, item, position, id) -> showRecord(entries.get(position).id));
        view.addView(list, new FrameLayout.LayoutParams(-1, -1));
        view.addView(panel.scroll, new FrameLayout.LayoutParams(-1, -1));
        list.setVisibility(View.GONE);
    }

    void refresh() {
        if (!loading) load(null);
    }

    void dismissPendingRecord() {
        recordRequest++;
    }

    private void load(Runnable mutation) {
        int request = ++requestVersion;
        loading = true;
        if (!loaded || mutation != null) showLoading();
        IO.execute(() -> {
            try {
                if (mutation != null) mutation.run();
                List<Entry> result = readEntries();
                host.runOnUiThread(() -> {
                    if (!canApply(request)) return;
                    loading = false;
                    loaded = true;
                    showEntries(result);
                });
            } catch (SQLiteException error) {
                host.runOnUiThread(() -> {
                    if (!canApply(request)) return;
                    loading = false;
                    loaded = false;
                    showLoadError();
                });
            }
        });
    }

    private boolean canApply(int request) {
        return !host.isFinishing() && !host.isDestroyed() && request == requestVersion;
    }

    private List<Entry> readEntries() {
        ArrayList<Entry> result = new ArrayList<>();
        DateFormat dates = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT,
                host.getResources().getConfiguration().locale);
        String sql = "SELECT id,source,mode,model,at FROM history ORDER BY id DESC LIMIT 100";
        try (Cursor cursor = Journal.get(host).getReadableDatabase().rawQuery(sql, null)) {
            while (cursor.moveToNext()) {
                String mode = cursor.getString(2);
                String model = cursor.getString(3);
                String engine = GoogleOffline.NAME.equals(model) ? host.getString(R.string.google_offline) : model;
                String study = mode != null && mode.contains("/study") ? host.getString(R.string.history_study) : "";
                String detail = study + engine + " · " + dates.format(new Date(cursor.getLong(4)));
                result.add(new Entry(cursor.getLong(0), preview(cursor.getString(1), mode), detail));
            }
        }
        return result;
    }

    private static String preview(String source, String mode) {
        if (source == null) return "";
        String label = "";
        int separator = mode == null ? -1 : mode.indexOf('/');
        if (separator > 0) {
            try {
                int offset = Integer.parseInt(mode.substring(0, separator));
                if (offset >= 0 && offset < source.length()) label = new Selection(source).wordAt(offset);
            } catch (NumberFormatException ignored) {
                // Older entries can still be shown with a preview of the original text.
            }
        }
        if (label.isEmpty()) label = source.replaceAll("\\s+", " ").trim();
        return label.length() > 72 ? label.substring(0, 72) + "…" : label;
    }

    private void showLoading() {
        showMessage();
        ProgressBar spinner = new ProgressBar(host, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(panel.app.primary));
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(panel.dp(24), panel.dp(24));
        layout.gravity = Gravity.CENTER_HORIZONTAL;
        layout.topMargin = panel.dp(26);
        panel.body.addView(spinner, layout);
        TextView text = panel.text(host.getString(R.string.history_loading), 14, false);
        text.setGravity(Gravity.CENTER);
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private void showLoadError() {
        showMessage();
        panel.text(host.getString(R.string.history_load_failed), 15, false);
        panel.action(host.getString(R.string.retry), v -> refresh());
    }

    private void showMessage() {
        list.setVisibility(View.GONE);
        panel.scroll.setVisibility(View.VISIBLE);
        panel.body.removeAllViews();
    }

    private void showEntries(List<Entry> result) {
        entries = result;
        adapter.notifyDataSetChanged();
        if (entries.isEmpty()) {
            showMessage();
            panel.app.emptyState(panel.body, R.drawable.app_history,
                    R.string.history_empty_title, R.string.history_empty);
        } else {
            panel.scroll.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
        }
    }

    private void confirmDeletion(Long id) {
        new AlertDialog.Builder(host)
                .setTitle(id == null ? R.string.clear_history : R.string.delete_history_record)
                .setMessage(id == null ? R.string.clear_history_message : R.string.delete_history_record_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> load(() -> {
                    Journal journal = Journal.get(host);
                    if (id == null) journal.clearHistory();
                    else journal.removeHistory(id);
                })).show();
    }

    private void showRecord(long id) {
        int request = requestVersion;
        int record = ++recordRequest;
        IO.execute(() -> {
            String sql = "SELECT source,answer,base FROM history WHERE id=?";
            try (Cursor cursor = Journal.get(host).getReadableDatabase().rawQuery(sql, new String[]{Long.toString(id)})) {
                if (!cursor.moveToFirst()) {
                    host.runOnUiThread(() -> { if (canApply(request)) refresh(); });
                    return;
                }
                String message = cursor.getString(0) + "\n\n" + cursor.getString(1);
                String base = cursor.getString(2);
                host.runOnUiThread(() -> {
                    if (canApply(request) && record == recordRequest && view.isShown()) showRecordDialog(id, message, base);
                });
            } catch (SQLiteException error) {
                host.runOnUiThread(() -> {
                    if (canApply(request) && record == recordRequest && view.isShown()) {
                        Toast.makeText(host, R.string.history_load_failed, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void showRecordDialog(long id, String message, String base) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(host).setTitle(R.string.query_record)
                .setMessage(message)
                .setNegativeButton(R.string.delete, (d, which) -> confirmDeletion(id))
                .setPositiveButton(R.string.close, null);
        if (GoogleOffline.CACHE_ID.equals(base) || "mlkit:en-zh".equals(base)) {
            LinearLayout attribution = new LinearLayout(host);
            attribution.setPadding(panel.dp(24), 0, panel.dp(24), 0);
            GoogleOffline.showAttribution(attribution);
            dialog.setView(attribution);
        }
        dialog.show();
    }

    private final class EntryAdapter extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Entry getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            AppUi.Row item;
            if (recycled == null) {
                item = panel.app.createRow();
                item.view.setTag(item);
            } else {
                item = (AppUi.Row) recycled.getTag();
            }
            Entry entry = getItem(position);
            item.bind(entry.title, entry.detail);
            return item.view;
        }
    }

    private static final class Entry {
        final long id;
        final String title, detail;

        Entry(long id, String title, String detail) {
            this.id = id;
            this.title = title;
            this.detail = detail;
        }
    }
}
