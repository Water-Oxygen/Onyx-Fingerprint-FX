package com.example.fingerprintfx;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/**
 * Ring buffer of every lockscreen-widget decision.
 *
 * The in-memory snapshot is always authoritative and is drawn directly onto the
 * overlay in force mode, so a screenshot is enough even when no cross-process
 * channel works. In parallel the text is pushed into the settings app through
 * DiagProvider, which runs in the app process and can write its own preferences.
 */
final class LockscreenDiag {
    static final String KEY = "lockscreen_diag";
    private static final String TAG = "WaterWidget";
    private static final int MAX_LINES = 90;
    private static final Uri DIAG_URI = Uri.parse("content://" + DiagProvider.AUTHORITY);
    private static final java.util.concurrent.ExecutorService PUBLISHER =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "water-diag");
                thread.setDaemon(true);
                return thread;
            });
    private static final java.util.ArrayDeque<String> LINES = new java.util.ArrayDeque<>();
    private static String joined = "";
    private static long lastWriteUptime;
    private static volatile Context appContext;

    private LockscreenDiag() {}

    /** Called with any SystemUI context; only the application context is kept. */
    static void attach(Context context) {
        if (context == null) return;
        Context safe = context.getApplicationContext();
        if (safe != null) appContext = safe;
    }

    /** Always current, entirely in-process: used by the on-screen debug frame. */
    static synchronized String snapshot() {
        return joined;
    }

    static void record(SharedPreferences prefs, String message) {
        try {
            Log.i(TAG, "[diag] " + message);
            String line = new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.US).format(new java.util.Date()) + "  " + message;
            boolean shouldPublish;
            synchronized (LockscreenDiag.class) {
                LINES.addLast(line);
                while (LINES.size() > MAX_LINES) LINES.removeFirst();
                StringBuilder builder = new StringBuilder();
                for (String item : LINES) builder.append(item).append('\n');
                joined = builder.toString();
                long now = android.os.SystemClock.uptimeMillis();
                shouldPublish = lastWriteUptime == 0 || now - lastWriteUptime >= 250L;
                if (shouldPublish) lastWriteUptime = now;
                // Best effort: on some ROMs the framework-side remote preferences
                // are readable by the app, on others they are not. The provider is
                // the reliable path; this is kept as a free extra.
                if (shouldPublish && prefs != null) {
                    try { prefs.edit().putString(KEY, joined).apply(); }
                    catch (Throwable ignored) { }
                }
            }
            if (shouldPublish) publish();
        } catch (Throwable ignored) { }
    }

    private static void publish() {
        final Context context = appContext;
        final String payload = snapshot();
        if (context == null || payload.isEmpty()) return;
        PUBLISHER.execute(() -> {
            // Channel 1: an explicit broadcast. A manifest receiver in the app
            // process is started on demand, so this works even when the settings
            // activity was never opened and when ContentProvider.call() is blocked
            // by the ROM's SELinux / package visibility rules.
            try {
                android.content.Intent intent = new android.content.Intent(
                        DiagProvider.ACTION_DIAG)
                        .setPackage("com.example.fingerprintfx")
                        .putExtra(DiagProvider.ARG_TEXT, payload);
                context.sendBroadcast(intent);
            } catch (Throwable error) {
                Log.w(TAG, "Diagnostic broadcast failed: " + error);
            }
            // Channel 2: provider call, kept as an independent second path.
            try {
                Bundle extras = new Bundle();
                extras.putString(DiagProvider.ARG_TEXT, payload);
                Bundle result = context.getContentResolver().call(
                        DIAG_URI, DiagProvider.METHOD_SET, null, extras);
                if (result == null || !result.getBoolean("ok", false)) {
                    Log.w(TAG, "Diagnostic provider rejected the payload");
                }
            } catch (Throwable error) {
                Log.w(TAG, "Diagnostic provider unavailable: " + error);
            }
        });
    }

    /** Force both the file copy and the provider push, used at session boundaries. */
    static void flush(SharedPreferences prefs) {
        try {
            String payload;
            synchronized (LockscreenDiag.class) {
                payload = joined;
                lastWriteUptime = android.os.SystemClock.uptimeMillis();
            }
            if (prefs != null) {
                try { prefs.edit().putString(KEY, payload).apply(); }
                catch (Throwable ignored) { }
            }
            publish();
        } catch (Throwable ignored) { }
    }

    static void clear(SharedPreferences prefs) {
        try {
            synchronized (LockscreenDiag.class) {
                LINES.clear();
                joined = "";
                lastWriteUptime = 0;
            }
            if (prefs != null) {
                try { prefs.edit().putString(KEY, "").apply(); }
                catch (Throwable ignored) { }
            }
            publish();
        } catch (Throwable ignored) { }
    }
}
