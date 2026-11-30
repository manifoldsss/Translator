package app.wordlens.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class TranslationLanguages {
    static final String AUTO = "auto";
    static final String SYSTEM = "system";
    static final String SOURCE = "source_language";
    static final String TARGET = "target_language";
    final String source;
    final String target;

    private TranslationLanguages(String source, String target) {
        this.source = source;
        this.target = target;
    }

    static TranslationLanguages load(Context context) {
        SharedPreferences prefs = Account.prefs(context);
        String target = prefs.getString(TARGET, SYSTEM);
        return new TranslationLanguages(prefs.getString(SOURCE, "en"),
                SYSTEM.equals(target) ? systemTarget() : target);
    }

    static String systemTarget() {
        Configuration configuration = Resources.getSystem().getConfiguration();
        if (Build.VERSION.SDK_INT >= 24) {
            android.os.LocaleList locales = configuration.getLocales();
            for (int i = 0; i < locales.size(); i++) {
                String language = TranslateLanguage.fromLanguageTag(locales.get(i).getLanguage());
                if (language != null) return language;
            }
        } else if (configuration.locale != null) {
            String language = TranslateLanguage.fromLanguageTag(configuration.locale.getLanguage());
            if (language != null) return language;
        }
        return "zh";
    }

    String identifySource(String text) throws Exception {
        if (!AUTO.equals(source)) return source;
        LanguageIdentifier identifier = LanguageIdentification.getClient();
        try {
            String detected = Tasks.await(identifier.identifyLanguage(text), 10, TimeUnit.SECONDS);
            if (detected == null || "und".equals(detected))
                throw new Completion.ServiceError("无法确定原文语言，请在翻译设置里手动选择。");
            return detected;
        } finally {
            identifier.close();
        }
    }

    static String name(String tag) {
        if (AUTO.equals(tag)) return "自动识别";
        if (SYSTEM.equals(tag)) return "跟随系统语言（" + name(systemTarget()) + "）";
        if ("zh".equals(tag)) return "简体中文";
        return Locale.forLanguageTag(tag).getDisplayName(Locale.SIMPLIFIED_CHINESE);
    }

    static String promptName(String tag) {
        return "zh".equals(tag) ? "Simplified Chinese"
                : Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH);
    }
}
