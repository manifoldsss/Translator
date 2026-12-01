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

    static Task<Void> download(String language) {
        if (deleting(language)) return Tasks.forException(new IllegalStateException("Pack is being deleted"));
        Task<Void> pending = downloads.get(language);
        if (pending != null && !pending.isComplete()) return pending;
        Task<Void> task = RemoteModelManager.getInstance().download(
                new TranslateRemoteModel.Builder(language).build(), new DownloadConditions.Builder().build());
        downloads.put(language, task);
        task.addOnCompleteListener(done -> {
            if (downloads.get(language) == done) downloads.remove(language);
        });
        return task;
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
        deletions.put(language, task);
        task.addOnCompleteListener(done -> {
            if (deletions.get(language) == done) deletions.remove(language);
        });
        return task;
    }

    static boolean deleting(String language) {
        Task<Void> task = deletions.get(language);
        return task != null && !task.isComplete();
    }

    static String translate(Context context, String text, String source, String target) throws Exception {
        String supportedSource = TranslateLanguage.fromLanguageTag(source);
        if (supportedSource == null)
            throw new Completion.ServiceError(context.getString(R.string.unsupported_offline_source));
        if (supportedSource.equals(target)) return text;
        Set<TranslateRemoteModel> installed = Tasks.await(downloadedModels(), 10, TimeUnit.SECONDS);
        for (String language : new String[]{supportedSource, target}) {
            if (!TranslateLanguage.ENGLISH.equals(language)
                    && !installed.contains(new TranslateRemoteModel.Builder(language).build())) {
                throw new Completion.ServiceError(context.getString(R.string.pack_missing, TranslationLanguages.name(context, language)));
            }
        }
        TranslatorOptions options = new TranslatorOptions.Builder()
                .setSourceLanguage(supportedSource)
                .setTargetLanguage(target)
                .build();
        Translator translator = Translation.getClient(options);
        try {
            return Tasks.await(translator.translate(text), 30, TimeUnit.SECONDS);
        } finally {
            translator.close();
        }
    }

    static ImageView showAttribution(LinearLayout parent) {
        ImageView badge = new ImageView(parent.getContext());
        badge.setImageResource(R.drawable.google_translate_attribution);
        badge.setContentDescription("Powered by Google Translate");
        badge.setAdjustViewBounds(true);
        int width = Math.round(144 * parent.getResources().getDisplayMetrics().density);
        parent.addView(badge, new LinearLayout.LayoutParams(width, -2));
        return badge;
    }
}
