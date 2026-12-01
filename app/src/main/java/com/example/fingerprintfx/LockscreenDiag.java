package com.example.fingerprintfx;

import android.content.SharedPreferences;
import android.util.Log;

/**
 * Ring buffer of every lockscreen-widget decision, persisted into the shared
 * preference file so the settings app can show it without adb.
 *
 * The point is diagnosis: "the clock does not show" has at least six distinct
 * causes on this code path (feature off, empty layout, latch still held,
 * keyguard not reported locked, shade host missing, ROM class renamed), and
 * they are indistinguishable from the outside. Every gate writes one line, so
 * the last few seconds of decisions say exactly where it stopped.
 */
final class LockscreenDiag {
    static final String KEY = "lockscreen_diag";
    private static final String TAG = "WaterWidget";
    private static final int MAX_LINES = 90;
    /** Cheap enough to keep one copy in memory; the file copy is throttled. */
    private static final java.util.ArrayDeque<String> LINES = new java.util.ArrayDeque<>();
    private static String joined = "";
    private static long lastWriteUptime;

    private LockscreenDiag() {}

    static synchronized String snapshot() {
        return joined;
    }

    static void record(SharedPreferences prefs, String message) {
        try {
            Log.i(TAG, "[diag] " + message);
            String line = new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.US).format(new java.util.Date()) + "  " + message;
            synchronized (LockscreenDiag.class) {
                LINES.addLast(line);
                while (LINES.size() > MAX_LINES) {
                    LINES.removeFirst();
                }
                StringBuilder builder = new StringBuilder();
                for (String item : LINES) {
                    builder.append(item).append('\n');
                }
                joined = builder.toString();
                long now = android.os.SystemClock.uptimeMillis();
                // Writing on every gate would hammer the preference file during a
                // single lockscreen entrance; 250 ms keeps the tail current anyway.
                if (prefs == null || (lastWriteUptime != 0 && now - lastWriteUptime < 250L)) {
                    return;
                }
                lastWriteUptime = now;
                prefs.edit().putString(KEY, joined).apply();
            }
        } catch (Throwable ignored) { }
    }

    /** Force the file copy, used when a session ends. */
    static void flush(SharedPreferences prefs) {
        if (prefs == null) return;
        try {
            synchronized (LockscreenDiag.class) {
                lastWriteUptime = android.os.SystemClock.uptimeMillis();
                prefs.edit().putString(KEY, joined).apply();
            }
        } catch (Throwable ignored) { }
    }

    static void clear(SharedPreferences prefs) {
        try {
            synchronized (LockscreenDiag.class) {
                LINES.clear();
                joined = "";
                lastWriteUptime = 0;
            }
            if (prefs != null) prefs.edit().putString(KEY, "").apply();
        } catch (Throwable ignored) { }
    }
}
