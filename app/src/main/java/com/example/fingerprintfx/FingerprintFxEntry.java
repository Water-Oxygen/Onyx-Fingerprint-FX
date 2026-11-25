package com.example.fingerprintfx;

import android.content.Context;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

public class FingerprintFxEntry extends XposedModule {
    private static final String TAG = "Water";
    private static final String MODULE = "com.example.fingerprintfx";
    private static volatile Handler mainHandler;
    private static volatile Context appContext;
    private static volatile Overlay overlay;
    private static volatile BottomOverlay bottomOverlay;
    private static volatile android.content.SharedPreferences launcherPrefs;
    private static volatile long lastDesktopAnimation;
    private static volatile android.content.SharedPreferences remotePrefs;
    private String targetPackage;
    private int installedHooks;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        log(Log.INFO, TAG, "Modern libxposed entry loaded; API=" + getApiVersion()
                + ", framework=" + getFrameworkName());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        targetPackage = param.getPackageName();
        ClassLoader loader = param.getClassLoader();
        if ("com.android.systemui".equals(targetPackage)) {
            try {
                remotePrefs = getRemotePreferences("fingerprint_fx");
            } catch (Throwable error) {
                log(Log.WARN, TAG, "Remote preferences unavailable; using safe defaults: " + error);
            }
            if (remotePrefs == null || !remotePrefs.getBoolean("auto_disabled", false)) {
                hookNamedMethods(loader, "com.android.keyguard.KeyguardUpdateMonitor",
                        new String[]{"handleFingerprintAuthenticated", "handleFingerprintAuthFailed"});
                hookNamedMethods(loader, "com.android.keyguard.KeyguardUpdateMonitorCallback",
                        new String[]{"onBiometricAuthenticated", "onBiometricAuthFailed"});
                hookKeyguardVisibility(loader);
            } else {
                log(Log.INFO, TAG, "Visual hooks skipped because auto-disable is set");
            }
            hookApplicationAttach(loader, targetPackage);
            log(Log.INFO, TAG, "SystemUI hooks installed=" + installedHooks);
        } else if ("com.android.launcher3".equals(targetPackage)) {
            try { launcherPrefs = getRemotePreferences("fingerprint_fx"); }
            catch (Throwable error) { log(Log.WARN, TAG, "Launcher3 remote preferences unavailable", error); }
            hookApplicationAttach(loader, targetPackage);
            hookLauncherResume(loader);
            log(Log.INFO, TAG, "Launcher3 desktop icon choreography hooks installed");
        } else {
            detach();
        }
    }

    private void hookApplicationAttach(ClassLoader loader, String packageName) {
        try {
            Class<?> appClass = loader.loadClass("android.app.Application");
            int count = 0;
            for (Method method : appClass.getDeclaredMethods()) {
                if (!"attach".equals(method.getName()) || method.getParameterTypes().length != 1
                        || !Context.class.isAssignableFrom(method.getParameterTypes()[0])) continue;
                hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Context context = (Context) chain.getArg(0);
                            appContext = context.getApplicationContext() != null
                                    ? context.getApplicationContext() : context;
                            Looper looper = Looper.getMainLooper();
                            if (looper != null) mainHandler = new Handler(looper);
                            int bootCount = -1;
                            try {
                                bootCount = android.provider.Settings.Global.getInt(
                                        context.getContentResolver(),
                                        android.provider.Settings.Global.BOOT_COUNT);
                            } catch (Throwable ignored) { }
                            context.sendBroadcast(new Intent("com.example.fingerprintfx.MODULE_LOADED")
                                    .setPackage(MODULE)
                                    .putExtra("boot_count", bootCount)
                                    .putExtra("source_package", packageName)
                                    .putExtra("source_process", android.app.Application.getProcessName())
                                    .putExtra("hook_count", installedHooks)
                                    .putExtra("api_version", getApiVersion()));
                            log(Log.INFO, TAG, "Scope report sent for " + packageName
                                    + ", installedHooks=" + installedHooks);
                        } catch (Throwable error) {
                            log(Log.ERROR, TAG, "Application.attach report failed for " + packageName, error);
                        }
                        return result;
                    });
                count++;
            }
            if (count == 0) log(Log.WARN, TAG, "No compatible Application.attach method in " + packageName);
            installedHooks += count;
        } catch (Throwable error) {
            log(Log.ERROR, TAG, "Application.attach hook failed for " + packageName, error);
        }
    }

    private void hookNamedMethods(ClassLoader loader, String className, String[] names) {
        try {
            Class<?> type = loader.loadClass(className);
            int hooked = 0;
            for (Method method : type.getDeclaredMethods()) {
                boolean match = false;
                for (String name : names) if (name.equals(method.getName())) { match = true; break; }
                if (!match) continue;
                try {
                    method.setAccessible(true);
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object result = chain.proceed();
                            String name = chain.getExecutable().getName();
                            List<Object> args = chain.getArgs();
                            boolean biometric = name.startsWith("onBiometric");
                            if (biometric && !isFingerprintSource(args)) return result;
                            boolean success = "handleFingerprintAuthenticated".equals(name)
                                    || "onBiometricAuthenticated".equals(name);
                            boolean failure = "handleFingerprintAuthFailed".equals(name)
                                    || "onBiometricAuthFailed".equals(name);
                            if (success || failure) {
                                if (success && remotePrefs != null) {
                                    try { remotePrefs.edit().putLong("last_fingerprint_success", System.currentTimeMillis()).commit(); }
                                    catch (Throwable ignored) { }
                                }
                                Handler handler = mainHandler;
                                Object owner = chain.getThisObject();
                                if (handler != null) handler.post(() -> show(owner, success));
                                else log(Log.WARN, TAG, "Fingerprint event received before main Handler was ready");
                            }
                            return result;
                        });
                    hooked++;
                } catch (Throwable methodError) {
                    log(Log.WARN, TAG, "Cannot hook " + className + "." + method.getName(), methodError);
                }
            }
            installedHooks += hooked;
            log(Log.INFO, TAG, "Hooks installed for " + className + "=" + hooked);
        } catch (Throwable error) {
            log(Log.WARN, TAG, "Hook lookup failed for " + className, error);
        }
    }

    private static boolean isFingerprintSource(List<Object> args) {
        if (args == null) return false;
        for (Object arg : args) {
            if (arg != null && "FINGERPRINT".equalsIgnoreCase(String.valueOf(arg))) return true;
        }
        return false;
    }

    private static void show(Object owner, boolean success) {
        try {
            android.content.SharedPreferences prefs = null;
            Context context = findContext(owner);
            if (context == null) context = appContext;
            if (context == null) return;
            if (overlay == null) overlay = new Overlay(context);
            overlay.show(success, remotePrefs);
        } catch (Throwable error) {
            Log.e(TAG, "Overlay unavailable", error);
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
                Log.w(TAG, "Context lookup failed", error);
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

        void show(boolean success, android.content.SharedPreferences prefs) {
            if (windowManager == null) return;
            if (view == null) view = new FxView(context);
            int duration = prefs == null ? 850 : prefs.getInt("duration", 850);
            int alpha = prefs == null ? 90 : prefs.getInt("alpha", 90);
            int size = prefs == null ? 100 : prefs.getInt("size", 100);
            int position = prefs == null ? 2 : prefs.getInt("position", 2);
            boolean text = prefs == null || prefs.getBoolean("text", true);
            int style = prefs == null ? (success ? 0 : 1)
                    : prefs.getInt(success ? "success_style" : "failure_style", success ? 0 : 1);
            if (prefs != null && (!prefs.getBoolean("enabled", true)
                    || prefs.getBoolean("auto_disabled", false)
                    || (success && !prefs.getBoolean("success", true))
                    || (!success && !prefs.getBoolean("failure", true)))) return;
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
            }
            view.animateEffect();
        }
    }
}
