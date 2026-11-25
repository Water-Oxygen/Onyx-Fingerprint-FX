package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class ModuleStatusReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        int boot = intent.getIntExtra("boot_count", -1);
        context.getSharedPreferences("fingerprint_fx_status", Context.MODE_PRIVATE)
                .edit().putBoolean("loaded", true).putInt("boot_count", boot).apply();
    }
}
