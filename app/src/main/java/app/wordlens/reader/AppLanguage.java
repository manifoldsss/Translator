package app.wordlens.reader;

import android.app.Activity;
import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;
import java.util.Locale;

final class AppLanguage {
    private static final String PREFERENCE = "app_language";

    static String selected(Context context) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleList selected = context.getSystemService(LocaleManager.class).getApplicationLocales();
            return selected.isEmpty() ? "" : selected.get(0).toLanguageTag();
        }
        return Account.prefs(context).getString(PREFERENCE, "");
    }

    static void set(Activity activity, String language) {
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager.class).setApplicationLocales(LocaleList.forLanguageTags(language));
        } else {
            Account.prefs(activity).edit().putString(PREFERENCE, language).apply();
            activity.recreate();
        }
    }

    static Context context(Context base) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager manager = base.getSystemService(LocaleManager.class);
            LocaleList desired = manager.getApplicationLocales();
            if (desired.isEmpty()) desired = manager.getSystemLocales();
            if (desired.isEmpty() || desired.equals(base.getResources().getConfiguration().getLocales())) return base;

            // Services and activities launched over another app can have a different resource configuration.
            Configuration config = new Configuration();
            config.setLocales(desired);
            return base.createConfigurationContext(config);
        }
        String language = selected(base);
        if (language.isEmpty()) return base;
        Configuration config = new Configuration();
        config.setLocale(Locale.forLanguageTag(language));
        return base.createConfigurationContext(config);
    }
}
