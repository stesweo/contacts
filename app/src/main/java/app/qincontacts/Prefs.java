package app.qincontacts;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    private Prefs() {}

    static final String HIDE_HINT = "hideHint", ACCOUNT = "account";
    /** Stored in [ACCOUNT] when new contacts should stay on the phone only. */
    static final String PHONE_ONLY = "";

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("contacts", Context.MODE_PRIVATE);
    }

    static boolean on(Context c, String key) {
        return sp(c).getBoolean(key, key.equals(HIDE_HINT));
    }

    static void toggle(Context c, String key) {
        sp(c).edit().putBoolean(key, !on(c, key)).apply();
    }

    /** The Google address new contacts go to, [PHONE_ONLY], or null if never chosen. */
    static String account(Context c) {
        return sp(c).getString(ACCOUNT, null);
    }

    static void setAccount(Context c, String name) {
        sp(c).edit().putString(ACCOUNT, name).apply();
    }
}
