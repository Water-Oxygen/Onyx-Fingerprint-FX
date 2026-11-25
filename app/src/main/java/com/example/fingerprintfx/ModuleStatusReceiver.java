package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.io.File;

/**
 * Receives the explicit SystemUI startup signal. Three rapid starts within
 * a two-minute window are treated as a suspected restart loop.
 */
public class ModuleStatusReceiver extends BroadcastReceiver {
    private static final long WINDOW_MS = 120000L;

    @Override public void onReceive(Context context, Intent intent) {
        int boot = intent.getIntExtra("boot_count", -1);
        SharedPreferences status = context.getSharedPreferences("fingerprint_fx_status", Context.MODE_PRIVATE);
        status.edit().putBoolean("loaded", true).putInt("boot_count", boot).apply();

        SharedPreferences prefs = context.getSharedPreferences("fingerprint_fx", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long last = prefs.getLong("last_systemui_start", 0L);
        int rapid = prefs.getInt("rapid_restart_count", 0);
        if (last > 0L && now >= last && now - last <= WINDOW_MS) rapid++;
        else rapid = 0;

        SharedPreferences.Editor edit = prefs.edit()
                .putLong("last_systemui_start", now)
                .putInt("rapid_restart_count", rapid);
        if (prefs.getBoolean("auto_disable", false) && rapid >= 2) {
            edit.putBoolean("auto_disabled", true)
                .putString("auto_disabled_reason", "SystemUI restarted repeatedly within two minutes");
        }
        edit.apply();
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
