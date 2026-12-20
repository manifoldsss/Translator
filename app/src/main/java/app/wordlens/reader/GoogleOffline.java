package app.wordlens.reader;

import android.content.Context;
import android.widget.ImageView;
import android.widget.LinearLayout;
import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.tasks.Task;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.concurrent.TimeUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class GoogleOffline {
    static final String NAME = "Google 离线"; // Stable identifier in existing saved records.
    static final String CACHE_ID = "mlkit";
    private static final Map<String, Task<Void>> downloads = new HashMap<>();
    private static final Map<String, Task<Void>> deletions = new HashMap<>();

    static boolean selected(Context context) {
        return Account.prefs(context).getBoolean("google_offline", false);
    }

    static Task<Set<TranslateRemoteModel>> downloadedModels() {
        return RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel.class);
    }

    static Set<String> installedLanguages(Set<TranslateRemoteModel> models) {
        // ML Kit 17.0.3 compares language strings by reference in TranslateRemoteModel.equals().
        Set<String> languages = new HashSet<>();
        languages.add(TranslateLanguage.ENGLISH);
        for (TranslateRemoteModel model : models) languages.add(model.getLanguage());
        return languages;
    }

    static Task<Void> download(String language) {
        if (deleting(language)) return Tasks.forException(new IllegalStateException("Pack is being deleted"));
        Task<Void> pending = downloads.get(language);
        if (pending != null && !pending.isComplete()) return pending;
        Task<Void> task = RemoteModelManager.getInstance().download(
                new TranslateRemoteModel.Builder(language).build(), new DownloadConditions.Builder().build());
        return track(downloads, language, task);
    }

    static boolean downloading(String language) {
        Task<Void> task = downloads.get(language);
        return task != null && !task.isComplete();
    }

    static Task<Void> delete(String language) {
        Task<Void> pending = deletions.get(language);
        if (pending != null && !pending.isComplete()) return pending;
        if (TranslateLanguage.ENGLISH.equals(language) || downloading(language))
            return Tasks.forException(new IllegalStateException("Pack cannot be deleted now"));
        Task<Void> task = RemoteModelManager.getInstance()
                .deleteDownloadedModel(new TranslateRemoteModel.Builder(language).build());
        return track(deletions, language, task);
    }

    // Pack dialogs and the default Task completion listener all run on the main thread.
    private static Task<Void> track(Map<String, Task<Void>> tasks, String language, Task<Void> task) {
        tasks.put(language, task);
        task.addOnCompleteListener(done -> {
            if (tasks.get(language) == done) tasks.remove(language);
        });
        return task;
    }

    static boolean deleting(String language) {
        Task<Void> task = deletions.get(language);
        return task != null && !task.isComplete();
    }

    static String translate(Context context, String text, String source, String target, Completion job) throws Exception {
        job.checkCancelled();
        String supportedSource = source == null ? null : TranslateLanguage.fromLanguageTag(source);
        target = target == null ? null : TranslateLanguage.fromLanguageTag(target);
        if (target == null) throw new Completion.ServiceError(context.getString(R.string.unsupported_offline_target));
        if (supportedSource == null)
            throw new Completion.ServiceError(context.getString(R.string.unsupported_offline_source));
        if (supportedSource.equals(target)) return text;
        Set<String> installed = installedLanguages(await(context, downloadedModels(), 10, R.string.pack_timeout));
        job.checkCancelled();
        for (String language : new String[]{supportedSource, target}) {
            if (!installed.contains(language)) {
                throw new Completion.ServiceError(context.getString(R.string.pack_missing, TranslationLanguages.name(context, language)));
            }
        }
        TranslatorOptions options = new TranslatorOptions.Builder()
                .setSourceLanguage(supportedSource)
                .setTargetLanguage(target)
                .build();
        Translator translator = Translation.getClient(options);
        try {
            job.checkCancelled();
            String answer = await(context, translator.translate(text), 30, R.string.translation_timeout);
            job.checkCancelled();
            return answer;
        } finally {
            translator.close();
        }
    }

    private static <T> T await(Context context, Task<T> task, int seconds, int timeout) throws Exception {
        try { return Tasks.await(task, seconds, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw e; }
        catch (java.util.concurrent.TimeoutException e) {
            throw new Completion.ServiceError(context.getString(timeout), e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new Completion.ServiceError(context.getString(R.string.offline_failed), e);
        }
    }

    static ImageView showAttribution(LinearLayout parent) {
        ImageView badge = new ImageView(parent.getContext());
        badge.setImageResource(R.drawable.google_translate_attribution);
        badge.setContentDescription(parent.getContext().getText(R.string.google_attribution));
        badge.setAdjustViewBounds(true);
        int width = Math.round(144 * parent.getResources().getDisplayMetrics().density);
        parent.addView(badge, new LinearLayout.LayoutParams(width, -2));
        return badge;
    }
}
