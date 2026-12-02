package com.example.fingerprintfx;

import android.content.SharedPreferences;

/** Centralized, fail-closed defaults shared by the app and hooked processes. */
final class WaterPreferences {
    private static final String MIGRATION_KEY = "safe_defaults_v19";
    private WaterPreferences() { }

    /**
     * Applies the one-shot default migrations, newest last.
     *
     * <p>Every block below only fills in keys that are <em>missing</em>. A user upgrading from
     * an older build keeps whatever they had already turned on. Writing unconditional
     * {@code false} values here is what silently killed the unlock fly-in, the panel
     * animations and the notification animation for anyone jumping from 2.1 to a newer build:
     * all the pending {@code safe_defaults_v22..v28} blocks fired at once and overwrote a live
     * configuration.
     */
    static void ensureSafeDefaults(SharedPreferences prefs) {
        if (prefs == null) return;
        if (!prefs.getBoolean("safe_defaults_v22", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "qs_enabled", false);
            absent(editor, prefs, "qs_animation", false);
            absent(editor, prefs, "notification_enabled", false);
            absent(editor, prefs, "notification_animation", false);
            editor.putBoolean("safe_defaults_v22", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v23", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "sidebar_enabled", false);
            editor.putBoolean("safe_defaults_v23", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v25", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "qs_enabled", false);
            absent(editor, prefs, "qs_animation", false);
            absent(editor, prefs, "desktop_enabled", false);
            absent(editor, prefs, "transition_enabled", false);
            absent(editor, prefs, "status_clock_bg_enabled", false);
            absent(editor, prefs, "dock_glass_enabled", false);
            absent(editor, prefs, "qs17_enabled", false);
            editor.putBoolean("safe_defaults_v25", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v26", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "qs_enabled", false);
            // These keys belonged to an abandoned quick-settings reskin. Removing them is the
            // migration itself, so it stays unconditional.
            editor.remove("qs17_enabled")
                    .remove("qs17_theme")
                    .remove("qs17_panel_alpha")
                    .remove("qs17_panel_radius")
                    .remove("qs17_columns")
                    .remove("qs_theme")
                    .remove("qs_tile_shape")
                    .remove("qs_tile_corner_radius")
                    .putBoolean("safe_defaults_v26", true)
                    .commit();
        }
        if (!prefs.getBoolean("safe_defaults_v28", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "unlock_mid_blur_enabled", false);
            absentInt(editor, prefs, "unlock_mid_blur", 12);
            absentInt(editor, prefs, "fingerprint_blur", 0);
            absentInt(editor, prefs, "desktop_flyin_blur", 0);
            absentInt(editor, prefs, "desktop_transition_blur", 12);
            absentInt(editor, prefs, "sidebar_blur", 0);
            absentInt(editor, prefs, "super_island_blur", 0);
            editor.putBoolean("safe_defaults_v28", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v27", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "super_island_enabled", false);
            absent(editor, prefs, "super_island_media_enabled", true);
            absent(editor, prefs, "super_island_artwork_enabled", true);
            editor.putBoolean("safe_defaults_v27", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v24", false)) {
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "lockscreen_enabled", false);
            absent(editor, prefs, "lockscreen_tiles_enabled", false);
            absent(editor, prefs, "lockscreen_animation", false);
            absent(editor, prefs, "lockscreen_tile_animation", false);
            absent(editor, prefs, "desktop_enabled", false);
            absent(editor, prefs, "desktop_stagger", true);
            editor.remove("credential_enabled")
                    .remove("credential_success")
                    .remove("credential_failure")
                    .remove("credential_duration")
                    .putBoolean("safe_defaults_v24", true)
                    .commit();
        }
        if (!prefs.getBoolean("safe_defaults_v29", false)) {
            // The white dock capsule is the new visual default, but an explicitly chosen
            // user colour is never overwritten.
            SharedPreferences.Editor editor = prefs.edit();
            absentString(editor, prefs, "dock_glass_color", "#E6FFFFFF");
            editor.putBoolean("safe_defaults_v29", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v30", false)) {
            // The old white/blue pass flattened the palette: background and card surface both
            // became pure white, so every card lost its edge and the Material 3 layering
            // disappeared. v30 restores the layering with a blue tonal palette, and it only
            // rewrites the dock colour when the user never picked one, or when it is still
            // the flat white that the previous default left behind.
            SharedPreferences.Editor editor = prefs.edit();
            String dock = prefs.getString("dock_glass_color", null);
            if (dock == null || "#B8FFFFFF".equalsIgnoreCase(dock)) {
                editor.putString("dock_glass_color", "#E6FFFFFF");
            }
            editor.putBoolean("safe_defaults_v30", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v31", false)) {
            // Hide widgets on the pattern / PIN / password page by default, but let the
            // user keep them visible there. Only fill in the key when it is absent.
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "lockscreen_hide_on_bouncer", true);
            editor.putBoolean("safe_defaults_v31", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v32", false)) {
            // Fade is on by default so widgets ease in instead of blinking; both keys
            // are only filled when absent so an explicit user choice is never reset.
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "lockscreen_fade_enabled", true);
            absentInt(editor, prefs, "lockscreen_fade_duration", 280);
            editor.putBoolean("safe_defaults_v32", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v33", false)) {
            // "No dark panel" is OFF by default so upgrading never changes the
            // existing look; only fill the key when it is absent.
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "lockscreen_widget_no_background", false);
            editor.putBoolean("safe_defaults_v33", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v34", false)) {
            // Highlight outline is OFF by default; strength / width are only
            // filled when absent so an explicit user choice is never reset.
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "lockscreen_widget_outline", false);
            absentInt(editor, prefs, "lockscreen_widget_outline_alpha", 70);
            absentInt(editor, prefs, "lockscreen_widget_outline_width", 2);
            editor.putBoolean("safe_defaults_v34", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v36", false)) {
            // 2.4.21: status-bar icon tinting (disabled by default).
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "statusbar_icon_tint_enabled", false);
            absentString(editor, prefs, "statusbar_icon_tint_color", "#FFFFFFFF");
            absent(editor, prefs, "statusbar_icon_tint_dynamic", false);
            absentString(editor, prefs, "statusbar_icon_tint_low_color", "#FFF44336");
            absentString(editor, prefs, "statusbar_icon_tint_mid_color", "#FFFFC107");
            absentString(editor, prefs, "statusbar_icon_tint_high_color", "#FF4CAF50");
            absentInt(editor, prefs, "statusbar_icon_tint_low_at", 20);
            absentInt(editor, prefs, "statusbar_icon_tint_high_at", 80);
            absent(editor, prefs, "statusbar_icon_tint_smooth", true);
            absentString(editor, prefs, "statusbar_icon_tint_charging_color", "#FF4CAF50");
            absent(editor, prefs, "statusbar_icon_tint_charge_follows", false);
            editor.putBoolean("safe_defaults_v36", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v37", false)) {
            // 2.4.22: per-category status-bar icon tinting (all off by default).
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "statusbar_icon_tint_mobile_enabled", false);
            absentString(editor, prefs, "statusbar_icon_tint_mobile_color", "#FFFFFFFF");
            absent(editor, prefs, "statusbar_icon_tint_wifi_enabled", false);
            absentString(editor, prefs, "statusbar_icon_tint_wifi_color", "#FFFFFFFF");
            absent(editor, prefs, "statusbar_icon_tint_notification_enabled", false);
            absentString(editor, prefs, "statusbar_icon_tint_notification_color", "#FFFFFFFF");
            absent(editor, prefs, "statusbar_icon_tint_clock_enabled", false);
            absentString(editor, prefs, "statusbar_icon_tint_clock_color", "#FFFFFFFF");
            editor.putBoolean("safe_defaults_v37", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v38", false)) {
            // 2.4.24: fake 5G/NR network-type label (all off / safe by default).
            SharedPreferences.Editor editor = prefs.edit();
            absent(editor, prefs, "fake_nr_enabled", false);
            absent(editor, prefs, "fake_nr_match_lte", true);
            absent(editor, prefs, "fake_nr_match_4g", true);
            absentString(editor, prefs, "fake_nr_label", "5G");
            absent(editor, prefs, "fake_nr_color_enabled", false);
            absentString(editor, prefs, "fake_nr_color", "#FFFFFFFF");
            // Charging circle defaults to yellow as requested (2.4.24); the
            // percentage TextView is intentionally left untouched.
            editor.putString("statusbar_icon_tint_charging_color", "#FFFFC107");
            editor.putBoolean("safe_defaults_v38", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v39", false)) {
            // 2.4.24b: system-native fake 5G mode (0=off, 3=NR_NSA, 4=NR_NSA_MMWAVE).
            SharedPreferences.Editor editor = prefs.edit();
            absentInt(editor, prefs, "fake_nr_system_mode", 0);
            editor.putBoolean("safe_defaults_v39", true).commit();
        }
        if (prefs.getBoolean(MIGRATION_KEY, false)) return;
        SharedPreferences.Editor firstRun = prefs.edit();
        absent(firstRun, prefs, "enabled", false);
        absent(firstRun, prefs, "success", false);
        absent(firstRun, prefs, "failure", false);
        absent(firstRun, prefs, "text", false);
        absent(firstRun, prefs, "bottom_enabled", false);
        absent(firstRun, prefs, "credential_enabled", false);
        absent(firstRun, prefs, "credential_success", false);
        absent(firstRun, prefs, "credential_failure", false);
        absent(firstRun, prefs, "desktop_enabled", false);
        absent(firstRun, prefs, "desktop_stagger", false);
        absent(firstRun, prefs, "auto_disable", false);
        firstRun.putBoolean(MIGRATION_KEY, true).commit();
    }

    /** Writes {@code value} only when {@code key} has never been set. */
    private static void absent(SharedPreferences.Editor editor, SharedPreferences prefs,
                               String key, boolean value) {
        if (!prefs.contains(key)) editor.putBoolean(key, value);
    }

    /** Writes {@code value} only when {@code key} has never been set. */
    private static void absentInt(SharedPreferences.Editor editor, SharedPreferences prefs,
                                  String key, int value) {
        if (!prefs.contains(key)) editor.putInt(key, value);
    }

    /** Writes {@code value} only when {@code key} has never been set. */
    private static void absentString(SharedPreferences.Editor editor, SharedPreferences prefs,
                                     String key, String value) {
        if (!prefs.contains(key)) editor.putString(key, value);
    }
}
