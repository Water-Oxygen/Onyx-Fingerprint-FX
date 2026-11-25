package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;

/**
 * Receives the explicit SystemUI startup signal and records a per-boot marker.
 * Rapid starts are only a heuristic; they do not prove that a crash occurred.
 */
public class ModuleStatusReceiver extends BroadcastReceiver {
    private static final long WINDOW_MS = 120000L;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !"com.example.fingerprintfx.MODULE_LOADED".equals(intent.getAction())) return;
        // Binder caller identity is not a reliable original-sender identity
        // for an app broadcast delivered through system_server. This is only
        // an informational status signal, not an authorization boundary.
        if (!"com.android.systemui".equals(intent.getStringExtra("source_package"))) {
            Log.w("FingerprintFX", "Ignoring activation signal with unexpected source package");
            return;
        }
        String sourceProcess = intent.getStringExtra("source_process");
        if (sourceProcess == null || !sourceProcess.startsWith("com.android.systemui")) {
            Log.w("FingerprintFX", "Ignoring activation signal with unexpected source process");
            return;
        }

        long elapsed = SystemClock.elapsedRealtime();
        long bootMarker = System.currentTimeMillis() - elapsed;
        int bootCount = intent.getIntExtra("boot_count", -1);

        SharedPreferences status = context.getSharedPreferences(
                "fingerprint_fx_status", Context.MODE_PRIVATE);
        status.edit()
                .putBoolean("loaded", true)
                .putInt("boot_count", bootCount)
                .putLong("loaded_elapsed_ms", elapsed)
                .putLong("boot_marker_ms", bootMarker)
                .putString("source_process", sourceProcess)
                .putInt("signal_version", 2)
                .commit();

        SharedPreferences prefs = context.getSharedPreferences("fingerprint_fx", Context.MODE_PRIVATE);
        long previousBootMarker = prefs.getLong("restart_boot_marker_ms", 0L);
        long lastElapsed = prefs.getLong("last_systemui_start_elapsed", 0L);
        int rapid = prefs.getInt("rapid_restart_count", 0);

        if (previousBootMarker == 0L || Math.abs(bootMarker - previousBootMarker) > 120000L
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

        // Three starts in a two-minute window: the first start sets count 0,
        // then the next two rapid starts raise it to 2.
        if (prefs.getBoolean("auto_disable", false) && rapid >= 2) {
            edit.putBoolean("auto_disabled", true)
                    .putString("auto_disabled_reason",
                            "SystemUI started three times within two minutes (restart-loop heuristic)");
        }
        edit.commit();
        Log.i("FingerprintFX", "Activation state recorded from " + sourceProcess
                + ", bootCount=" + bootCount + ", rapidStarts=" + rapid);
        makeReadable(context);
    }

    private void makeReadable(Context context) {
        try {
            File root = new File(context.getApplicationInfo().dataDir);
            File dir = new File(root, "shared_prefs");
            File file = new File(dir, "fingerprint_fx.xml");
            root.setExecutable(true, false);
            dir.setExecutable(true, false);
            file.setReadable(true, false);
        } catch (Throwable ignored) { }
    }
}
