package com.example.fingerprintfx;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

import java.util.Map;

public class OxygenApplication extends Application implements XposedServiceHelper.OnServiceListener {
    private static final String TAG = "Water";
    private static final String PREFS = "fingerprint_fx";
    private static volatile XposedService service;

    @Override public void onCreate() {
        super.onCreate();
        // The panel uses a fixed white + blue brand palette (see Theme.Water).
        // Dynamic colour is deliberately NOT applied: wallpaper-derived schemes
        // desaturate the accent and made the whole panel look grey.
        XposedServiceHelper.registerListener(this);
    }

    @Override public void onServiceBind(XposedService boundService) {
        service = boundService;
        syncAll(this, boundService);
        Log.i(TAG, "libxposed service connected; API=" + boundService.getApiVersion());
    }

    @Override public void onServiceDied(XposedService deadService) {
        if (service == deadService) service = null;
        Log.w(TAG, "libxposed service disconnected");
    }

    public static void syncPreferences(Context context) {
        XposedService current = service;
        if (current != null) syncAll(context, current);
    }

    private static void syncAll(Context context, XposedService target) {
        try {
            SharedPreferences local = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            SharedPreferences remote = target.getRemotePreferences(PREFS);
            SharedPreferences.Editor editor = remote.edit();
            if (editor == null) {
                Log.w(TAG, "Remote preferences editor unavailable");
                return;
            }
            Map<String, ?> values = local.getAll();
            for (Map.Entry<String, ?> entry : values.entrySet()) {
                Object value = entry.getValue();
                String key = entry.getKey();
                if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) editor.putInt(key, (Integer) value);
                else if (value instanceof Long) editor.putLong(key, (Long) value);
                else if (value instanceof Float) editor.putFloat(key, (Float) value);
                else if (value instanceof String) editor.putString(key, (String) value);
            }
            if (!editor.commit()) Log.w(TAG, "Remote preference sync commit returned false");
        } catch (Throwable error) {
            Log.w(TAG, "Remote preference sync failed", error);
        }
    }
}
