package com.example.fingerprintfx;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public class FingerprintFxEntry implements IXposedHookLoadPackage {
    private static final String TAG = "FingerprintFX";
    private static final String MODULE = "com.example.fingerprintfx";
    // Never construct Handler in this class initializer: LSPosed may instantiate
    // the entry before the main thread Looper is prepared.
    private static volatile Handler mainHandler;
    private static volatile Context appContext;
    private static volatile Overlay overlay;
    private static XSharedPreferences preferences;

    @Override public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        XposedBridge.log(TAG + ": entry reached SystemUI process=" + lpparam.processName);
        try {
            preferences = new XSharedPreferences(MODULE, "fingerprint_fx");
            preferences.reload();
            XposedBridge.log(TAG + ": preferences opened");
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": preferences unavailable: " + error);
        }

        if (preferences != null && preferences.getBoolean("auto_disabled", false)) {
            XposedBridge.log(TAG + ": auto-disabled; visual hooks skipped");
        } else {
            hookNamedMethods(lpparam.classLoader,
                    "com.android.keyguard.KeyguardUpdateMonitor",
                    new String[]{"handleFingerprintAuthenticated", "handleFingerprintAuthFailed"});
            hookNamedMethods(lpparam.classLoader,
                    "com.android.keyguard.KeyguardUpdateMonitorCallback",
                    new String[]{"onBiometricAuthenticated", "onBiometricAuthFailed"});
        }

        hookApplicationAttach(lpparam.classLoader);
    }

    private void hookApplicationAttach(ClassLoader loader) {
        try {
            Class<?> appClass = loader.loadClass("android.app.Application");
            int hooked = 0;
            for (Method method : appClass.getDeclaredMethods()) {
                if (!"attach".equals(method.getName()) || method.getParameterTypes().length != 1
                        || !Context.class.isAssignableFrom(method.getParameterTypes()[0])) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Context context = (Context) param.args[0];
                            appContext = context.getApplicationContext() != null
                                    ? context.getApplicationContext() : context;
                            Looper looper = Looper.getMainLooper();
                            if (looper != null) {
                                mainHandler = new Handler(looper);
                                XposedBridge.log(TAG + ": main Handler initialized after Application.attach");
                            } else {
                                XposedBridge.log(TAG + ": main Looper is null after Application.attach");
                            }
                            int bootCount;
                            try {
                                bootCount = android.provider.Settings.Global.getInt(
                                        context.getContentResolver(),
                                        android.provider.Settings.Global.BOOT_COUNT);
                            } catch (Throwable ignored) {
                                bootCount = -1;
                            }
                            context.sendBroadcast(new android.content.Intent(
                                    "com.example.fingerprintfx.MODULE_LOADED")
                                    .setPackage(MODULE)
                                    .putExtra("boot_count", bootCount)
                                    .putExtra("source_package", "com.android.systemui")
                                    .putExtra("source_process", android.app.Application.getProcessName()));
                            XposedBridge.log(TAG + ": activation signal sent");
                        } catch (Throwable error) {
                            XposedBridge.log(TAG + ": Application.attach callback failed: " + error);
                        }
                    }
                });
                hooked++;
            }
            XposedBridge.log(TAG + ": Application.attach hooks installed=" + hooked);
            if (hooked == 0) XposedBridge.log(TAG + ": no compatible Application.attach method found");
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": Application.attach hook failed: " + error);
        }
    }

    private void hookNamedMethods(ClassLoader loader, String className, String[] names) {
        try {
            Class<?> type = loader.loadClass(className);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                boolean match = false;
                for (String name : names) {
                    if (name.equals(method.getName())) { match = true; break; }
                }
                if (!match) continue;
                try {
                    method.setAccessible(true);
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            String name = param.method.getName();
                            boolean biometricCallback = name.startsWith("onBiometric");
                            if (biometricCallback && !isFingerprintSource(param.args)) return;
                            boolean success = "handleFingerprintAuthenticated".equals(name)
                                    || "onBiometricAuthenticated".equals(name);
                            boolean failure = "handleFingerprintAuthFailed".equals(name)
                                    || "onBiometricAuthFailed".equals(name);
                            if (!success && !failure) return;
                            XposedBridge.log(TAG + ": fingerprint callback " + name + " success=" + success);

                            Handler handler = mainHandler;
                            if (handler == null) {
                                XposedBridge.log(TAG + ": result ignored; main Handler not ready");
                                return;
                            }
                            handler.post(() -> show(param.thisObject, success));
                        }
                    });
                    hooked++;
                } catch (Throwable methodError) {
                    XposedBridge.log(TAG + ": cannot hook " + className + "." + method.getName()
                            + ": " + methodError);
                }
            }
            XposedBridge.log(TAG + ": hooks installed for " + className + "=" + hooked);
            if (hooked == 0) XposedBridge.log(TAG + ": no matching methods in " + className);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": hook lookup " + className + " failed: " + error);
        }
    }

    private static boolean isFingerprintSource(Object[] args) {
        if (args == null) return false;
        for (Object arg : args) {
            if (arg != null && "FINGERPRINT".equalsIgnoreCase(String.valueOf(arg))) return true;
        }
        return false;
    }

    private static void show(Object owner, boolean success) {
        try {
            XSharedPreferences prefs = preferences;
            if (prefs != null) {
                prefs.reload();
                if (prefs.getBoolean("auto_disabled", false)) return;
                if (!prefs.getBoolean("enabled", true)) return;
                if (success && !prefs.getBoolean("success", true)) return;
                if (!success && !prefs.getBoolean("failure", true)) return;
            }

            Context context = findContext(owner);
            if (context == null) context = appContext;
            if (context == null) {
                XposedBridge.log(TAG + ": no SystemUI Context available for overlay");
                return;
            }

            // Do not re-check isKeyguardLocked here. A successful fingerprint
            // callback may dismiss the keyguard before this main-thread task runs.
            if (overlay == null) overlay = new Overlay(context);
            overlay.show(success, prefs);
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": overlay unavailable: " + error);
        }
    }

    private static Context findContext(Object owner) {
        if (owner == null) return null;
        Class<?> type = owner.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("mContext");
                field.setAccessible(true);
                Object value = field.get(owner);
                if (value instanceof Context) return (Context) value;
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable error) {
                XposedBridge.log(TAG + ": Context lookup failed: " + error);
                return null;
            }
            type = type.getSuperclass();
        }
        return null;
    }

    private static final class Overlay {
        private final Context context;
        private final WindowManager windowManager;
        private FxView view;
        private boolean attached;

        Overlay(Context context) {
            this.context = context;
            windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        }

        void show(boolean success, XSharedPreferences prefs) {
            if (windowManager == null) return;
            if (view == null) view = new FxView(context);

            int duration = prefs == null ? 850 : prefs.getInt("duration", 850);
            int alpha = prefs == null ? 90 : prefs.getInt("alpha", 90);
            int size = prefs == null ? 100 : prefs.getInt("size", 100);
            int position = prefs == null ? 2 : prefs.getInt("position", 2);
            boolean text = prefs == null || prefs.getBoolean("text", true);
            int style = prefs == null ? (success ? 0 : 1)
                    : prefs.getInt(success ? "success_style" : "failure_style", success ? 0 : 1);

            view.configure(duration, alpha, size, position, text, style);
            view.setResult(success);
            if (!attached) {
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        2017,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                params.gravity = Gravity.TOP | Gravity.START;
                windowManager.addView(view, params);
                attached = true;
                XposedBridge.log(TAG + ": effect overlay attached");
            }
            view.animateEffect();
        }
    }
}
