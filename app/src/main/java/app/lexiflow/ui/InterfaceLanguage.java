package app.lexiflow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.os.LocaleList;
import java.util.Locale;

/** Interface translation is independent of the study language and dictionary direction. */
enum InterfaceLanguage {
    RUSSIAN("ru"), ENGLISH("en");

    private static final String PREFERENCES = "lexiflow-appearance";
    private static final String KEY = "interfaceLanguage";
    private final String tag;

    InterfaceLanguage(String tag) { this.tag = tag; }

    static InterfaceLanguage read(Context context) {
        return "en".equals(context.getSharedPreferences(PREFERENCES,Context.MODE_PRIVATE).getString(KEY,"ru"))
                ? ENGLISH : RUSSIAN;
    }

    Context wrap(Context base) {
        var overrides = new Configuration(base.getResources().getConfiguration());
        overrides.setLocales(new LocaleList(Locale.forLanguageTag(tag)));
        return base.createConfigurationContext(overrides);
    }

    void save(Context context) {
        context.getSharedPreferences(PREFERENCES,Context.MODE_PRIVATE).edit().putString(KEY,tag).apply();
    }
}
