package com.aanotificationshade.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** The app's saved settings. Everything lives in one small preferences file. */
final class Prefs {

    private static final String FILE = "state";

    private static final String DISMISS = "dismiss_enabled";
    private static final String POPUPS = "car_popups";
    private static final String HIDDEN = "hidden_apps";  // apps the user unchecked in "Choose apps"
    private static final String SEEN = "seen_apps_v2";   // apps that have posted a notification (not counting media players)

    private static Set<String> sSeen;

    private Prefs() {}

    static SharedPreferences file(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /**
     * "Show delete buttons". On by default in the car: the X is the only way to clear a
     * notification there, because Android Auto doesn't say where a swipe started.
     */
    static boolean dismissEnabled(Context c) { return file(c).getBoolean(DISMISS, true); }
    static void setDismissEnabled(Context c, boolean on) { file(c).edit().putBoolean(DISMISS, on).apply(); }

    /** Pop-ups on the car screen when the app isn't open there. On by default. */
    static boolean carPopups(Context c) { return file(c).getBoolean(POPUPS, true); }
    static void setCarPopups(Context c, boolean on) { file(c).edit().putBoolean(POPUPS, on).apply(); }

    /**
     * Apps the user has unchecked. Storing the unchecked ones (not the checked ones) is what makes
     * every app, including one installed later, show in the car until someone unchecks it.
     */
    static Set<String> hiddenApps(Context c) {
        return new HashSet<>(file(c).getStringSet(HIDDEN, Collections.<String>emptySet()));
    }

    static void setHidden(Context c, String pkg, boolean hidden) {
        Set<String> s = hiddenApps(c);
        boolean changed = hidden ? s.add(pkg) : s.remove(pkg);
        if (changed) file(c).edit().putStringSet(HIDDEN, s).apply();
    }

    /** Apps that have posted at least one notification since this app was installed. */
    static synchronized Set<String> seenApps(Context c) {
        if (sSeen == null) {
            sSeen = new HashSet<>(file(c).getStringSet(SEEN, Collections.<String>emptySet()));
        }
        return new HashSet<>(sSeen);
    }

    static synchronized void markSeen(Context c, Collection<String> pkgs) {
        if (sSeen == null) {
            sSeen = new HashSet<>(file(c).getStringSet(SEEN, Collections.<String>emptySet()));
        }
        if (sSeen.addAll(pkgs)) {
            file(c).edit().putStringSet(SEEN, new HashSet<>(sSeen)).apply();
        }
    }
}
