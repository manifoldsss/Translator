package app.wordlens.reader;

import android.content.Context;
import android.widget.ImageView;
import android.widget.LinearLayout;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.concurrent.TimeUnit;

final class GoogleOffline {
    static final String NAME = "Google 离线";
    static final String CACHE_ID = "mlkit";

    static boolean selected(Context context) {
        return Account.prefs(context).getBoolean("google_offline", false);
    }

    static String translate(String text, String source, String target) throws Exception {
        String supportedSource = TranslateLanguage.fromLanguageTag(source);
        if (supportedSource == null)
            throw new Completion.ServiceError("Google 离线暂不支持此原文语言，请换成 LLM 或手动选择。");
        if (supportedSource.equals(target)) return text;
        TranslatorOptions options = new TranslatorOptions.Builder()
                .setSourceLanguage(supportedSource)
                .setTargetLanguage(target)
                .build();
        Translator translator = Translation.getClient(options);
        try {
            Tasks.await(translator.downloadModelIfNeeded(), 2, TimeUnit.MINUTES);
            return Tasks.await(translator.translate(text), 30, TimeUnit.SECONDS);
        } finally {
            translator.close();
        }
    }

    static void showAttribution(LinearLayout parent) {
        ImageView badge = new ImageView(parent.getContext());
        badge.setImageResource(R.drawable.google_translate_attribution);
        badge.setContentDescription("Powered by Google Translate");
        badge.setAdjustViewBounds(true);
        int width = Math.round(144 * parent.getResources().getDisplayMetrics().density);
        parent.addView(badge, new LinearLayout.LayoutParams(width, -2));
    }
}
