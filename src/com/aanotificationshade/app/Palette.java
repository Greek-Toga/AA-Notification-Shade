package com.aanotificationshade.app;

import android.content.Context;

/**
 * Material You colors from the phone's wallpaper, the same ones the widget uses with its
 * "Solid background" setting, in a light and a dark version. The car's day/night mode picks one.
 */
final class Palette {
    final int bg, card, textPrimary, textSecondary, iconCircle, onIconCircle, pill, onPill, accent, track;
    final boolean dark;

    private Palette(Context c, boolean dark) {
        this.dark = dark;
        if (dark) {
            bg = c.getColor(android.R.color.system_surface_container_lowest_dark);
            card = c.getColor(android.R.color.system_surface_container_high_dark);
            textPrimary = c.getColor(android.R.color.system_on_surface_dark);
            // A little more contrast than the phone's grey for easier reading in the car.
            textSecondary = mix(c.getColor(android.R.color.system_on_surface_variant_dark), textPrimary, 0.35f);
            iconCircle = c.getColor(android.R.color.system_primary_dark);
            onIconCircle = c.getColor(android.R.color.system_on_primary_dark);
            pill = c.getColor(android.R.color.system_secondary_container_dark);
            onPill = c.getColor(android.R.color.system_on_secondary_container_dark);
            accent = c.getColor(android.R.color.system_primary_dark);
            track = c.getColor(android.R.color.system_surface_container_highest_dark);
        } else {
            bg = c.getColor(android.R.color.system_surface_container_light);
            card = c.getColor(android.R.color.system_surface_bright_light);
            textPrimary = c.getColor(android.R.color.system_on_surface_light);
            textSecondary = mix(c.getColor(android.R.color.system_on_surface_variant_light), textPrimary, 0.35f);
            iconCircle = c.getColor(android.R.color.system_primary_light);
            onIconCircle = c.getColor(android.R.color.system_on_primary_light);
            pill = c.getColor(android.R.color.system_secondary_container_light);
            onPill = c.getColor(android.R.color.system_on_secondary_container_light);
            accent = c.getColor(android.R.color.system_primary_light);
            track = c.getColor(android.R.color.system_surface_container_highest_light);
        }
    }

    static Palette of(Context c, boolean dark) { return new Palette(c, dark); }

    /** Mix two colors: t = 0 gives a, t = 1 gives b. */
    static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000 | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }
}
