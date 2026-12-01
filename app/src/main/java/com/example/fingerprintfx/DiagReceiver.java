package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives the lockscreen decision log from the injected SystemUI process.
 *
 * A manifest-registered receiver is started on demand by an explicit broadcast,
 * unlike a dynamically registered one that only exists while the settings activity
 * is alive. This is the reliable fallback when ContentProvider.call() is blocked
 * by the ROM, and it is the reason screen-off / screen-on events now show up in
 * the self-check panel even when the app has never been opened.
 */
public class DiagReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!DiagProvider.ACTION_DIAG.equals(intent.getAction())) return;
        String text = intent.getStringExtra(DiagProvider.ARG_TEXT);
        if (text == null) return;
        try {
            context.getSharedPreferences("fingerprint_fx", Context.MODE_PRIVATE)
                    .edit().putString(LockscreenDiag.KEY, text).commit();
        } catch (Throwable ignored) { }
    }
}
