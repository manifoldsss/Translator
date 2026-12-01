package app.wordlens.reader;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;

enum AppAppearance {
    SYSTEM(R.string.follow_system, UiModeManager.MODE_NIGHT_AUTO),
    LIGHT(R.string.appearance_light, UiModeManager.MODE_NIGHT_NO),
    DARK(R.string.appearance_dark, UiModeManager.MODE_NIGHT_YES);

    private static final String PREFERENCE = "app_appearance";
    private static final String APPLIED_TO_SYSTEM = "launch_appearance";
    final int label;
    private final int nightMode;

    AppAppearance(int label, int nightMode) {
        this.label = label;
        this.nightMode = nightMode;
    }

    static AppAppearance selected(Context context) {
        String saved = Account.prefs(context).getString(PREFERENCE, SYSTEM.name());
        if (LIGHT.name().equals(saved)) return LIGHT;
        if (DARK.name().equals(saved)) return DARK;
        return SYSTEM;
    }

    static Context context(Context base) {
        AppAppearance appearance = selected(base);
        if (Build.VERSION.SDK_INT >= 31) appearance.syncLaunchTheme(base);
        if (appearance == SYSTEM) {
            int systemNight = Resources.getSystem().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            int activityNight = base.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            // The activity can briefly retain the previous app override while Android clears it.
            if (systemNight != activityNight) {
                return withNightMode(base, systemNight == Configuration.UI_MODE_NIGHT_YES);
            }
            return base;
        }
        return withNightMode(base, appearance == DARK);
    }

    static Context withNightMode(Context base, boolean dark) {
        Configuration override = new Configuration();
        override.uiMode = dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        return base.createConfigurationContext(override);
    }

    void apply(Activity activity) {
        Account.prefs(activity).edit().putString(PREFERENCE, name()).apply();
        if (Build.VERSION.SDK_INT >= 31) syncLaunchTheme(activity);
        activity.recreate();
    }

    private void syncLaunchTheme(Context context) {
        SharedPreferences prefs = Account.prefs(context);
        if (name().equals(prefs.getString(APPLIED_TO_SYSTEM, SYSTEM.name()))) return;
        // MODE_NIGHT_AUTO clears the app-specific override and inherits the system configuration.
        context.getSystemService(UiModeManager.class).setApplicationNightMode(nightMode);
        prefs.edit().putString(APPLIED_TO_SYSTEM, name()).apply();
    }
}
