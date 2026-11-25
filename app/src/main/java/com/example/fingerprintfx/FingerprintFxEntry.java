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
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public class FingerprintFxEntry implements IXposedHookLoadPackage {
    private static final String TAG = "FingerprintFX";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Overlay overlay;

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        XposedBridge.log(TAG + ": loaded in SystemUI " + lpparam.processName);

        hookNamedMethods(lpparam.classLoader,
                "com.android.keyguard.KeyguardUpdateMonitor",
                new String[]{"handleFingerprintAuthenticated", "handleFingerprintAuthFailed",
                        "handleFingerprintAcquired"});
        hookNamedMethods(lpparam.classLoader,
                "com.android.keyguard.KeyguardUpdateMonitorCallback",
                new String[]{"onBiometricAuthenticated", "onBiometricAuthFailed"});
    }

    private void hookNamedMethods(ClassLoader loader, String className, String[] names) {
        try {
            Class<?> type = loader.loadClass(className);
            for (Method method : type.getDeclaredMethods()) {
                boolean match = false;
                for (String name : names) {
                    if (name.equals(method.getName())) {
                        match = true;
                        break;
                    }
                }
                if (!match) continue;

                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        String name = param.method.getName();
                        XposedBridge.log(TAG + ": event " + name);
                        if ("handleFingerprintAuthenticated".equals(name)
                                || "onBiometricAuthenticated".equals(name)) {
                            MAIN.post(() -> show(param.thisObject, true));
                        } else if ("handleFingerprintAuthFailed".equals(name)
                                || "onBiometricAuthFailed".equals(name)) {
                            MAIN.post(() -> show(param.thisObject, false));
                        }
                    }
                });
            }
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": hook lookup " + className + " failed: " + error);
        }
    }

    private static void show(Object owner, boolean success) {
        try {
            Context context = findContext(owner);
            if (context == null) {
                XposedBridge.log(TAG + ": no Context found for callback owner");
                return;
            }
            if (overlay == null) overlay = new Overlay(context);
            overlay.show(success);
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
                // Continue through the class hierarchy.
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

        void show(boolean success) {
            if (windowManager == null) return;
            if (view == null) view = new FxView(context);
            view.setResult(success);

            if (!attached) {
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        2017, // TYPE_STATUS_BAR_SUB_PANEL (hidden framework window type)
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
