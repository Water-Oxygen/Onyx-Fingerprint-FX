package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** Records module process entry for SystemUI and Launcher3; SystemUI drives overall activation. */
public class CrashProtectionReceiver extends BroadcastReceiver {
    private static final long WINDOW_MS = 120000L;

    /** Older builds stored some timestamp values as Integer. Read them safely
     * so a stale preference cannot crash the process-start receiver. */
    private static long readLongCompat(SharedPreferences prefs, String key, long fallback) {
        try {
            // Number covers legacy Integer and current Long preference encodings.
            Object value = prefs.getAll().get(key);
            return value instanceof Number ? ((Number) value).longValue() : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !"com.example.fingerprintfx.PROCESS_STARTED".equals(intent.getAction())) return;
        String sourcePackage = intent.getStringExtra("source_package");
        final boolean systemUi = "com.android.systemui".equals(sourcePackage);
        final boolean launcher = "com.android.launcher3".equals(sourcePackage);
        if (!systemUi && !launcher) return;

        long elapsed = SystemClock.elapsedRealtime();
        long now = System.currentTimeMillis();
        long bootMarker = now - elapsed;
        SharedPreferences prefs = context.getSharedPreferences("fingerprint_fx", Context.MODE_PRIVATE);
        String prefix = systemUi ? "systemui" : "launcher";
        long previousMarker = readLongCompat(prefs, prefix + "_boot_marker_ms", 0L);
        boolean sameBoot = previousMarker > 0L && Math.abs(bootMarker - previousMarker) <= WINDOW_MS;

        SharedPreferences.Editor edit = prefs.edit()
                .putBoolean(prefix + "_active", true)
                .putLong(prefix + "_boot_marker_ms", bootMarker)
                .putLong(prefix + "_last_seen_wall", now)
                .putLong(prefix + "_last_seen_elapsed", elapsed);

        // Keep the optional restart-loop guard limited to SystemUI.
        if (systemUi) {
            long lastElapsed = readLongCompat(prefs, "last_systemui_start_elapsed", 0L);
            int rapid = prefs.getInt("rapid_restart_count", 0);
            if (!sameBoot || elapsed < lastElapsed) {
                rapid = 0;
            } else if (lastElapsed > 0L && elapsed - lastElapsed <= WINDOW_MS) {
                rapid++;
            } else {
                rapid = 0;
            }
            edit.putLong("restart_boot_marker_ms", bootMarker)
                    .putLong("last_systemui_start_elapsed", elapsed)
                    .putInt("rapid_restart_count", rapid);
            if (prefs.getBoolean("auto_disable", false) && rapid >= 2) {
                edit.putBoolean("auto_disabled", true)
                        .putString("auto_disabled_reason",
                                "SystemUI started three times within two minutes (restart-loop heuristic)");
            }
        }
        edit.commit();
        OxygenApplication.syncPreferences(context);
    }
}
