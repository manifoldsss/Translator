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

    private static String legacy(Context context) {
        android.content.SharedPreferences prefs = Account.prefs(context);
        Object value = prefs.getAll().get(PREFERENCE);
        if ("zh-Hans".equals(value) || "en".equals(value)) return (String) value;
        if (value != null && !"".equals(value)) prefs.edit().remove(PREFERENCE).apply();
        return "";
    }

    @android.annotation.TargetApi(33)
    private static synchronized LocaleList application(Context context, LocaleManager manager) {
        LocaleList locales = manager.getApplicationLocales();
        android.content.SharedPreferences prefs = Account.prefs(context);
        if (!prefs.contains(PREFERENCE)) return locales;
        String saved = legacy(context);
        if (locales.isEmpty() && !saved.isEmpty()) {
            locales = LocaleList.forLanguageTags(saved);
            manager.setApplicationLocales(locales);
        }
        // Removing the old key also records migration when the user later resets the system picker.
        prefs.edit().remove(PREFERENCE).apply();
        return locales;
    }

    static String selected(Context context) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager manager = context.getSystemService(LocaleManager.class);
            if (manager != null) {
                LocaleList selected = application(context, manager);
                return selected.isEmpty() ? "" : selected.get(0).toLanguageTag();
            }
        }
        return legacy(context);
    }

    static void set(Activity activity, String language) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager manager = activity.getSystemService(LocaleManager.class);
            if (manager != null) {
                manager.setApplicationLocales(LocaleList.forLanguageTags(language));
                Account.prefs(activity).edit().remove(PREFERENCE).apply();
                return;
            }
        }
        Account.prefs(activity).edit().putString(PREFERENCE, language).apply();
        activity.recreate();
    }

    static Context context(Context base) {
        Configuration config = new Configuration();
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleManager manager = base.getSystemService(LocaleManager.class);
            if (manager != null) {
                java.util.Set<Locale> merged = new java.util.LinkedHashSet<>();
                for (LocaleList list : new LocaleList[]{application(base, manager), manager.getSystemLocales()})
                    for (int i = 0; i < list.size(); i++) merged.add(list.get(i));
                LocaleList desired = new LocaleList(merged.toArray(new Locale[0]));
                if (desired.isEmpty() || desired.equals(base.getResources().getConfiguration().getLocales())) return base;
                config.setLocales(desired);
                return base.createConfigurationContext(config);
            }
        }
        String language = legacy(base);
        if (language.isEmpty()) return base;
        config.setLocale(Locale.forLanguageTag(language));
        return base.createConfigurationContext(config);
    }
}
