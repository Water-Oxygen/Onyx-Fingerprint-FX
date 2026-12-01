package com.example.fingerprintfx;

import android.content.SharedPreferences;

/** Centralized, fail-closed defaults shared by the app and hooked processes. */
final class WaterPreferences {
    private static final String MIGRATION_KEY = "safe_defaults_v19";
    private WaterPreferences() { }

    static void ensureSafeDefaults(SharedPreferences prefs) {
        if (prefs == null) return;
        if (!prefs.getBoolean("safe_defaults_v22", false)) {
            prefs.edit()
                    .putBoolean("qs_enabled", false)
                    .putBoolean("qs_animation", false)
                    .putBoolean("notification_enabled", false)
                    .putBoolean("notification_animation", false)
                    .putBoolean("safe_defaults_v22", true)
                    .commit();
        }
        if (!prefs.getBoolean("safe_defaults_v23", false)) {
            prefs.edit()
                    .putBoolean("sidebar_enabled", false)
                    .putBoolean("safe_defaults_v23", true)
                    .commit();
        }
        if (!prefs.getBoolean("safe_defaults_v25", false)) {
            prefs.edit().putBoolean("qs_enabled", false)
                    .putBoolean("qs_animation", false)
                    .putBoolean("desktop_enabled", false)
                    .putBoolean("transition_enabled", false)
                    .putBoolean("status_clock_bg_enabled", false)
                    .putBoolean("dock_glass_enabled", false)
                    .putBoolean("qs17_enabled", false)
                    .putBoolean("safe_defaults_v25", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v26", false)) {
            prefs.edit()
                    .putBoolean("qs_enabled", false)
                    .remove("qs17_enabled")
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
            prefs.edit().putBoolean("unlock_mid_blur_enabled", false)
                    .putInt("unlock_mid_blur", 12)
                    .putInt("fingerprint_blur", 0)
                    .putInt("desktop_flyin_blur", 0)
                    .putInt("desktop_transition_blur", 12)
                    .putInt("sidebar_blur", 0)
                    .putInt("super_island_blur", 0)
                    .putBoolean("safe_defaults_v28", true).commit();
        }
        if (!prefs.getBoolean("safe_defaults_v27", false)) {
            prefs.edit()
                    .putBoolean("super_island_enabled", false)
                    .putBoolean("super_island_media_enabled", true)
                    .putBoolean("super_island_artwork_enabled", true)
                    .putBoolean("safe_defaults_v27", true)
                    .commit();
        }
        if (!prefs.getBoolean("safe_defaults_v24", false)) {
            prefs.edit()
                    .putBoolean("lockscreen_enabled", false)
                    .putBoolean("lockscreen_tiles_enabled", false)
                    .putBoolean("lockscreen_animation", false)
                    .putBoolean("lockscreen_tile_animation", false)
                    .putBoolean("desktop_enabled", false)
                    .putBoolean("desktop_stagger", true)
                    .remove("credential_enabled")
                    .remove("credential_success")
                    .remove("credential_failure")
                    .remove("credential_duration")
                    .putBoolean("safe_defaults_v24", true)
                    .commit();
        }
        if (!prefs.getBoolean("safe_defaults_v29", false)) {
            // Large folders change the cell footprint of a live workspace item, so they stay
            // opt-in. The white dock capsule is the new visual default, but an explicitly
            // chosen user colour is never overwritten.
            android.content.SharedPreferences.Editor editor = prefs.edit()
                    .putBoolean("big_folder_enabled", false)
                    .putInt("big_folder_grid", 0)
                    .putString("big_folder_color", "#FFFFFFFF")
                    .putInt("big_folder_radius", 28)
                    .putInt("big_folder_padding", 8)
                    .putInt("big_folder_icon_scale", 78)
                    .putInt("big_folder_alpha", 100)
                    .putBoolean("big_folder_direct_open", true);
            if (!prefs.contains("dock_glass_color")) {
                editor.putString("dock_glass_color", "#B8FFFFFF");
            }
            editor.putBoolean("safe_defaults_v29", true).commit();
        }
        if (prefs.getBoolean(MIGRATION_KEY, false)) return;
        prefs.edit()
                .putBoolean("enabled", false)
                .putBoolean("success", false)
                .putBoolean("failure", false)
                .putBoolean("text", false)
                .putBoolean("bottom_enabled", false)
                .putBoolean("credential_enabled", false)
                .putBoolean("credential_success", false)
                .putBoolean("credential_failure", false)
                .putBoolean("desktop_enabled", false)
                .putBoolean("desktop_stagger", false)
                .putBoolean("auto_disable", false)
                .putBoolean(MIGRATION_KEY, true)
                .commit();
    }
}
