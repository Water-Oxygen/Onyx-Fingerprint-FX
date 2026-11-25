package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** Tracks SystemUI process starts only for the optional crash-loop protection. */
public class CrashProtectionReceiver extends BroadcastReceiver {
    private static final long WINDOW_MS = 120000L;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !"com.example.fingerprintfx.PROCESS_STARTED".equals(intent.getAction())) return;
        String sourcePackage = intent.getStringExtra("source_package");
        if (!"com.android.systemui".equals(sourcePackage)) return;

        long elapsed = SystemClock.elapsedRealtime();
        long bootMarker = System.currentTimeMillis() - elapsed;
        SharedPreferences prefs = context.getSharedPreferences("fingerprint_fx", Context.MODE_PRIVATE);
        long previousBootMarker = prefs.getLong("restart_boot_marker_ms", 0L);
        long lastElapsed = prefs.getLong("last_systemui_start_elapsed", 0L);
        int rapid = prefs.getInt("rapid_restart_count", 0);
        if (previousBootMarker == 0L || Math.abs(bootMarker - previousBootMarker) > WINDOW_MS
                || elapsed < lastElapsed) {
            rapid = 0;
        } else if (lastElapsed > 0L && elapsed - lastElapsed <= WINDOW_MS) {
            rapid++;
        } else {
            rapid = 0;
        }
        SharedPreferences.Editor edit = prefs.edit()
                .putLong("restart_boot_marker_ms", bootMarker)
                .putLong("last_systemui_start_elapsed", elapsed)
                .putInt("rapid_restart_count", rapid);
        if (prefs.getBoolean("auto_disable", false) && rapid >= 2) {
            edit.putBoolean("auto_disabled", true)
                    .putString("auto_disabled_reason",
                            "SystemUI started three times within two minutes (restart-loop heuristic)");
        }
        edit.commit();
        OxygenApplication.syncPreferences(context);
    }
}
