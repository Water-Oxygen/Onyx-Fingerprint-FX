package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

/**
 * Stores per-scope diagnostics sent by the modern libxposed entry.
 * These reports are diagnostics, not a security or authentication signal.
 */
public class ModuleStatusReceiver extends BroadcastReceiver {
    private static final long WINDOW_MS = 120000L;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !"com.example.fingerprintfx.MODULE_LOADED".equals(intent.getAction())) return;
        String sourcePackage = intent.getStringExtra("source_package");
        if (!"com.android.systemui".equals(sourcePackage)
                && !"com.android.launcher3".equals(sourcePackage)) return;

        long elapsed = SystemClock.elapsedRealtime();
        long bootMarker = System.currentTimeMillis() - elapsed;
        int bootCount = intent.getIntExtra("boot_count", -1);
        int hookCount = intent.getIntExtra("hook_count", 0);
        int apiVersion = intent.getIntExtra("api_version", 0);
        String sourceProcess = intent.getStringExtra("source_process");

        SharedPreferences status = context.getSharedPreferences(
                "fingerprint_fx_status", Context.MODE_PRIVATE);
        SharedPreferences.Editor statusEdit = status.edit()
                .putBoolean(sourcePackage + "_entry_loaded", true)
                .putBoolean(sourcePackage + "_report_current_boot", true)
                .putInt(sourcePackage + "_hook_count", hookCount)
                .putInt(sourcePackage + "_api_version", apiVersion)
                .putLong(sourcePackage + "_loaded_elapsed_ms", elapsed)
                .putLong(sourcePackage + "_boot_marker_ms", bootMarker)
                .putString(sourcePackage + "_source_process", sourceProcess == null ? "" : sourceProcess)
                .putLong(sourcePackage + "_last_seen_wall_ms", System.currentTimeMillis());
        if ("com.android.systemui".equals(sourcePackage)) {
            statusEdit.putBoolean("loaded", true)
                    .putInt("boot_count", bootCount)
                    .putLong("loaded_elapsed_ms", elapsed)
                    .putLong("boot_marker_ms", bootMarker)
                    .putString("source_process", sourceProcess == null ? "" : sourceProcess)
                    .putLong("last_seen_wall_ms", System.currentTimeMillis())
                    .putInt("signal_version", 3);
        }
        statusEdit.commit();

        if ("com.android.systemui".equals(sourcePackage)) {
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
        Log.i("Water", "Scope diagnostic: " + sourcePackage
                + ", hooks=" + hookCount + ", API=" + apiVersion);
    }
}
