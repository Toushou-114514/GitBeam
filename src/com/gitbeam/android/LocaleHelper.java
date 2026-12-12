package com.gitbeam.android;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/** Applies the language and light/dark choice before the activity inflates anything. */
final class LocaleHelper {

    private LocaleHelper() {
    }

    static Context wrap(Context base) {
        Prefs prefs = new Prefs(base);
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        boolean changed = false;

        String tag = prefs.language();
        if (tag != null && !tag.isEmpty()) {
            Locale locale;
            if ("zh-CN".equals(tag)) {
                locale = Locale.SIMPLIFIED_CHINESE;
            } else if ("zh-TW".equals(tag)) {
                locale = Locale.TRADITIONAL_CHINESE;
            } else {
                locale = Locale.ENGLISH;
            }
            configuration.setLocale(locale);
            changed = true;
        }

        int theme = prefs.theme();
        if (theme != Prefs.THEME_SYSTEM) {
            int night = theme == Prefs.THEME_DARK
                    ? Configuration.UI_MODE_NIGHT_YES
                    : Configuration.UI_MODE_NIGHT_NO;
            configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
            changed = true;
        }

        return changed ? base.createConfigurationContext(configuration) : base;
    }
}
