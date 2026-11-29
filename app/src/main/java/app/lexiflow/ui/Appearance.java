package app.lexiflow.ui;

import android.content.Context;
import androidx.appcompat.app.AppCompatDelegate;

enum Appearance {
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES),
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);

    private final int nightMode;

    Appearance(int nightMode) { this.nightMode = nightMode; }

    static Appearance read(Context context) {
        String stored = context.getSharedPreferences("lexiflow-appearance",Context.MODE_PRIVATE)
                .getString("theme",SYSTEM.name());
        for (var mode : values()) if (mode.name().equals(stored)) return mode;
        return SYSTEM;
    }

    void apply() { AppCompatDelegate.setDefaultNightMode(nightMode); }

    void select(Context context) {
        context.getSharedPreferences("lexiflow-appearance",Context.MODE_PRIVATE)
                .edit().putString("theme",name()).apply();
        apply();
    }
}
