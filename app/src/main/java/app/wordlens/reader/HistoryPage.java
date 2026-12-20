package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.database.Cursor;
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
    static final ExecutorService IO = Executors.newSingleThreadExecutor();

    final FrameLayout view;
    private final Activity host;
    private final Panel panel;
    private final ListView list;
    private final EntryAdapter adapter = new EntryAdapter();
    private List<Entry> entries = Collections.emptyList();
    private final boolean favorites;
    private final Journal journal;
    private final android.content.Context strings;
    private boolean loading, loaded, refreshAgain, more, disposed;
    private java.util.concurrent.Future<?> detailTask, query;
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private int requestVersion;
    private int recordRequest;

    HistoryPage(Activity host, Panel panel, boolean favorites) {
        this.favorites = favorites;
        journal = Journal.get(host);
        strings = AppLanguage.context(host.getApplicationContext());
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
        if (!favorites) list.addFooterView(footer, null, false);
        if (favorites) list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            public void onScrollStateChanged(android.widget.AbsListView v, int state) { }
            public void onScroll(android.widget.AbsListView v, int first, int visible, int count) {
                if (more && !loading && visible > 0 && first + visible >= count - 3) load(true, false);
            }
        });
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, item, position, id) -> showRecord(entries.get(position)));
        view.addView(list, new FrameLayout.LayoutParams(-1, -1));
        view.addView(panel.scroll, new FrameLayout.LayoutParams(-1, -1));
        list.setVisibility(View.GONE);
    }

    void refresh() {
        if (loading) refreshAgain = true;
        else load(false, false);
    }

    void dismissPendingRecord() {
        recordRequest++;
        if (detailTask != null) detailTask.cancel(false);
    }

    void dispose() {
        disposed = true;
        dismissPendingRecord();
        if (query != null) query.cancel(false);
    }

    // Work and callbacks must capture values only. The page is supplied on delivery.
    private interface Result<T> { void accept(HistoryPage page, T value); }
    private <T> java.util.concurrent.Future<?> submit(java.util.concurrent.Callable<T> work, Result<T> result) {
        java.lang.ref.WeakReference<HistoryPage> ref = new java.lang.ref.WeakReference<>(this);
        return IO.submit(() -> {
            T value;
            try { value = work.call(); }
            catch (Exception e) {
                android.util.Log.w("Journal", e.getClass().getSimpleName());
                value = null;
            }
            T delivered = value;
            MAIN.post(() -> {
                HistoryPage page = ref.get();
                if (page != null && !page.disposed && !page.host.isFinishing() && !page.host.isDestroyed())
                    result.accept(page, delivered);
            });
        });
    }

    private void load(boolean append, boolean deleted) {
        if (disposed) return;
        int request = ++requestVersion;
        loading = true;
        more = false;
        if (!loaded) showLoading();
        int offset = append ? entries.size() : 0;
        boolean saved = favorites;
        Journal db = journal;
        android.content.Context context = strings;
        query = submit(() -> saved ? FavoritesPage.read(db, offset) : readEntries(db, context), (page, rows) -> {
            if (request != page.requestVersion) return;
            page.loading = false;
            if (rows == null) page.showLoadError(append, deleted);
            else {
                page.loaded = true;
                page.more = saved && rows.size() == FavoritesPage.PAGE;
                List<Entry> combined = new ArrayList<>();
                if (append) combined.addAll(page.entries);
                combined.addAll(rows);
                page.showEntries(combined);
            }
            if (page.refreshAgain) {
                page.refreshAgain = false;
                page.refresh();
            }
        });
    }

    private static List<Entry> readEntries(Journal db, android.content.Context host) {
        ArrayList<Entry> result = new ArrayList<>();
        DateFormat dates = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT,
                host.getResources().getConfiguration().locale);
        String sql = "SELECT id,source,mode,model,at,version,base FROM history ORDER BY id DESC LIMIT " + Journal.HISTORY_LIMIT;
        try (Cursor cursor = db.getReadableDatabase().rawQuery(sql, null)) {
            while (cursor.moveToNext()) {
                String mode = cursor.getString(2);
                String model = cursor.getString(3);
                String engine = google(cursor.getString(6)) ? host.getString(R.string.google_offline) : model;
                String study = mode != null && mode.contains("/examples/") ? host.getString(R.string.history_examples)
                        : mode != null && mode.contains("/study") ? host.getString(R.string.history_study) : "";
                String detail = study + engine + " · " + dates.format(new Date(cursor.getLong(4)));
                result.add(new Entry(cursor.getLong(0), preview(cursor.getString(1), mode), detail, cursor.getString(5)));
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
        return shorten(label);
    }

    static String shorten(String text) {
        return text.codePointCount(0, text.length()) > 72 ? text.substring(0, text.offsetByCodePoints(0, 72)) + "…" : text;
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
        TextView text = panel.text(host.getString(favorites ? R.string.words_loading : R.string.history_loading), 14, false);
        text.setGravity(Gravity.CENTER);
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private void showLoadError(boolean append, boolean deleted) {
        int error = deleted ? R.string.deleted_refresh_failed
                : favorites ? R.string.words_load_failed : R.string.history_load_failed;
        if (entries.isEmpty()) {
            showMessage();
            panel.text(host.getString(error), 15, false);
            panel.action(host.getString(R.string.retry), v -> refresh());
        } else if (view.isShown()) {
            new AlertDialog.Builder(host).setMessage(error).setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.retry, (d, w) -> load(append, false)).show();
        }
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
            if (favorites) panel.app.emptyState(panel.body, R.drawable.app_book,
                    R.string.words_empty_title, R.string.favorite_help);
            else panel.app.emptyState(panel.body, R.drawable.app_history,
                    R.string.history_empty_title, R.string.history_empty);
        } else {
            panel.scroll.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
        }
    }

    private void confirmDeletion(Entry entry) {
        new AlertDialog.Builder(host)
                .setTitle(entry == null ? R.string.clear_history : R.string.delete_history_record)
                .setMessage(entry == null ? R.string.clear_history_message : R.string.delete_history_record_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> delete(entry)).show();
    }

    private void delete(Entry entry) {
        Journal db = journal;
        boolean saved = favorites;
        ++requestVersion;
        dismissPendingRecord();
        loading = true;
        more = false;
        submit(() -> {
            if (entry != null) return db.remove(saved, entry.id, entry.version);
            db.clearHistory();
            return true;
        }, (page, removed) -> {
            page.loading = false;
            if (removed == null) {
                if (page.view.isShown()) new AlertDialog.Builder(page.host).setMessage(R.string.record_delete_failed)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.retry, (d, w) -> {
                            if (saved) page.showRecord(entry);
                            else page.confirmDeletion(entry);
                        }).show();
                page.refresh();
                return;
            }
            if (!removed) Toast.makeText(page.host, R.string.record_changed, Toast.LENGTH_SHORT).show();
            if (removed) {
                List<Entry> remaining = new ArrayList<>(page.entries);
                if (entry == null) remaining.clear();
                else for (int i = remaining.size() - 1; i >= 0; i--) {
                    Entry row = remaining.get(i);
                    if (row.id == entry.id && row.version.equals(entry.version)) remaining.remove(i);
                }
                page.showEntries(remaining);
            }
            page.load(false, removed);
        });
    }

    private static boolean google(String base) {
        return GoogleOffline.CACHE_ID.equals(base) || "mlkit:en-zh".equals(base);
    }

    private void showRecord(Entry entry) {
        dismissPendingRecord();
        int request = requestVersion, record = recordRequest;
        Journal db = journal;
        boolean saved = favorites;
        detailTask = submit(() -> {
            String sql = (saved ? "SELECT source,answer,engine,target FROM favorites" : "SELECT source,answer,base FROM history")
                    + " WHERE id=? AND version=?";
            try (Cursor cursor = db.getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(entry.id), entry.version})) {
                if (!cursor.moveToFirst()) return new String[0];
                return new String[]{cursor.getString(0) + "\n\n" + cursor.getString(1), cursor.getString(2), saved ? cursor.getString(3) : ""};
            }
        }, (page, result) -> {
            if (request != page.requestVersion || record != page.recordRequest || !page.view.isShown()) return;
            if (result == null) Toast.makeText(page.host, saved ? R.string.words_load_failed
                    : R.string.history_load_failed, Toast.LENGTH_SHORT).show();
            else if (result.length == 0) page.refresh();
            else page.showRecordDialog(entry, result[0], result[1], result[2]);
        });
    }

    private void showRecordDialog(Entry entry, String message, String base, String target) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(host)
                .setTitle(favorites ? entry.title + " · " + TranslationLanguages.name(host, target) : host.getString(R.string.query_record))
                .setMessage(message)
                .setNegativeButton(favorites ? R.string.favorite_remove : R.string.delete, (d, which) -> {
                    if (favorites) delete(entry);
                    else confirmDeletion(entry);
                }).setPositiveButton(R.string.close, null);
        if (favorites ? GoogleOffline.NAME.equals(base) : google(base)) {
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
                item.name.setMaxLines(2);
                item.name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                item.view.setTag(item);
            } else {
                item = (AppUi.Row) recycled.getTag();
            }
            Entry entry = getItem(position);
            item.bind(entry.title, entry.detail);
            return item.view;
        }
    }

    static final class Entry {
        final long id;
        final String title, detail, version;

        Entry(long id, String title, String detail, String version) {
            this.version = version;
            this.id = id;
            this.title = title;
            this.detail = detail;
        }
    }
}
