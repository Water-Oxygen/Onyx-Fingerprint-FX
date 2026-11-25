package com.example.fingerprintfx;

import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import java.lang.ref.WeakReference;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.DecelerateInterpolator;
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
    private static final String ACTION_UNLOCK_TO_DESKTOP = "com.example.fingerprintfx.UNLOCK_TO_DESKTOP";
    private static volatile WeakReference<Activity> launcherActivity = new WeakReference<>(null);
    private static volatile long lastUnlockBroadcastStamp;
    private static volatile Handler mainHandler;
    private static volatile Context appContext;
    private static volatile Overlay overlay;
    private static volatile BottomOverlay bottomOverlay;
    private static volatile android.content.SharedPreferences launcherPrefs;
    private static volatile long lastDesktopAnimation;
    private static volatile boolean desktopAnimationPending;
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


    private void hookKeyguardVisibility(ClassLoader loader) {
        try {
            Class<?> callback = loader.loadClass("com.android.keyguard.KeyguardUpdateMonitorCallback");
            for (Method method : callback.getDeclaredMethods()) {
                if (!"onKeyguardVisibilityChanged".equals(method.getName())
                        || method.getParameterTypes().length != 1
                        || method.getParameterTypes()[0] != boolean.class) continue;
                method.setAccessible(true);
                hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        boolean visible = Boolean.TRUE.equals(chain.getArg(0));
                        Handler handler = mainHandler;
                        Object owner = chain.getThisObject();
                        if (handler != null) handler.post(() -> {
                            showBottomIndicator(owner, visible);
                            if (!visible) notifyLauncherAfterFingerprintUnlock();
                        });
                        return result;
                    });
                log(Log.INFO, TAG, "Keyguard visibility callback hooked");
            }
        } catch (Throwable error) {
            log(Log.WARN, TAG, "Keyguard visibility hook unavailable", error);
        }
    }

    private static void showBottomIndicator(Object owner, boolean visible) {
        try {
            Context context = findContext(owner);
            if (context == null) context = appContext;
            if (context == null) return;
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs != null && (!prefs.getBoolean("enabled", true)
                    || !prefs.getBoolean("bottom_enabled", true)
                    || prefs.getBoolean("auto_disabled", false))) visible = false;
            if (bottomOverlay == null) bottomOverlay = new BottomOverlay(context);
            bottomOverlay.setVisible(visible, prefs);
        } catch (Throwable error) {
            Log.w(TAG, "Bottom fingerprint indicator unavailable", error);
        }
    }

    private void hookLauncherResume(ClassLoader loader) {
        try {
            Class<?> launcher = loader.loadClass("com.android.launcher3.Launcher");
            int resumeHooks = 0;
            for (Method method : launcher.getDeclaredMethods()) {
                if (!"onResume".equals(method.getName()) || method.getParameterTypes().length != 0) continue;
                method.setAccessible(true);
                hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object owner = chain.getThisObject();
                        if (owner instanceof Activity) {
                            launcherActivity = new WeakReference<>((Activity) owner);
                            launcherActivity = new WeakReference<>((Activity) owner);
                        scheduleDesktopAnimation((Activity) owner);
                        }
                        return result;
                    });
                resumeHooks++;
            }

            // Launcher can remain resumed behind Keyguard. Window focus is the reliable
            // transition signal when the lock screen is dismissed.
            Class<?> activityClass = loader.loadClass("android.app.Activity");
            Method focusMethod = activityClass.getDeclaredMethod("onWindowFocusChanged", boolean.class);
            focusMethod.setAccessible(true);
            hook(focusMethod).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    Object owner = chain.getThisObject();
                    if (Boolean.TRUE.equals(chain.getArg(0)) && launcher.isInstance(owner)
                            && owner instanceof Activity) {
                        scheduleDesktopAnimation((Activity) owner);
                    }
                    return result;
                });
            log(Log.INFO, TAG, "Launcher animation hooks installed: onResume=" + resumeHooks
                    + ", onWindowFocusChanged=true");
        } catch (Throwable error) {
            log(Log.WARN, TAG, "Launcher icon animation hook unavailable", error);
        }
    }

    private static void scheduleDesktopAnimation(Activity activity) {
        android.content.SharedPreferences prefs = launcherPrefs;
        if (prefs != null) scheduleDesktopAnimation(activity,
                prefs.getLong("last_fingerprint_success", 0L));
    }

    private static void scheduleDesktopAnimation(Activity activity, long stamp) {
        try {
            android.content.SharedPreferences prefs = launcherPrefs;
            if (activity == null || prefs == null
                    || !prefs.getBoolean("desktop_enabled", true)
                    || prefs.getBoolean("auto_disabled", false)) return;
            long now = System.currentTimeMillis();
            if (stamp <= lastDesktopAnimation || now < stamp || now - stamp > 15000L
                    || desktopAnimationPending) return;
            Handler handler = mainHandler;
            if (handler == null) return;
            desktopAnimationPending = true;
            handler.postDelayed(() -> runDesktopAnimation(activity, prefs, stamp, 0), 260L);
            Log.i(TAG, "Unlock-to-desktop event received; waiting for Launcher layout");
        } catch (Throwable error) {
            desktopAnimationPending = false;
            Log.w(TAG, "Could not schedule desktop unlock animation", error);
        }
    }

    private static void notifyLauncherAfterFingerprintUnlock() {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || !prefs.getBoolean("desktop_enabled", true)
                    || prefs.getBoolean("auto_disabled", false)) return;
            long stamp = prefs.getLong("last_fingerprint_success", 0L);
            long now = System.currentTimeMillis();
            if (stamp <= lastUnlockBroadcastStamp || now < stamp || now - stamp > 15000L) return;
            lastUnlockBroadcastStamp = stamp;
            Context context = appContext;
            if (context == null) return;
            context.sendBroadcast(new Intent(ACTION_UNLOCK_TO_DESKTOP)
                    .setPackage("com.android.launcher3")
                    .putExtra("fingerprint_success_stamp", stamp));
            Log.i(TAG, "Sent fingerprint unlock completion event to Launcher3; stamp=" + stamp);
        } catch (Throwable error) {
            Log.w(TAG, "Could not notify Launcher3 after keyguard dismissal", error);
        }
    }

    private static void registerLauncherUnlockReceiver(Context context) {
        try {
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context receiverContext, Intent intent) {
                    long stamp = intent.getLongExtra("fingerprint_success_stamp", 0L);
                    WeakReference<Activity> ref = launcherActivity;
                    Activity activity = ref == null ? null : ref.get();
                    if (activity == null) {
                        Log.w(TAG, "Unlock event arrived before Launcher Activity was available");
                        return;
                    }
                    scheduleDesktopAnimation(activity, stamp);
                }
            }, new IntentFilter(ACTION_UNLOCK_TO_DESKTOP));
            Log.i(TAG, "Launcher unlock-completion receiver registered");
        } catch (Throwable error) {
            Log.w(TAG, "Could not register Launcher unlock receiver", error);
        }
    }

    private static void runDesktopAnimation(Activity activity,
            android.content.SharedPreferences prefs, long stamp, int attempt) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                desktopAnimationPending = false;
                return;
            }
            if (animateDesktopIcons(activity, prefs)) {
                lastDesktopAnimation = stamp;
                desktopAnimationPending = false;
                Log.i(TAG, "Desktop unlock animation completed for fingerprint event " + stamp);
                return;
            }
            if (attempt < 7) {
                Handler handler = mainHandler;
                if (handler != null) {
                    handler.postDelayed(() -> runDesktopAnimation(activity, prefs, stamp, attempt + 1), 120L);
                    return;
                }
            }
            desktopAnimationPending = false;
            Log.w(TAG, "No laid-out Launcher icon views found after unlock; animation skipped");
        } catch (Throwable error) {
            desktopAnimationPending = false;
            Log.w(TAG, "Desktop unlock animation scheduling failed safely", error);
        }
    }

    private static boolean animateDesktopIcons(Activity activity, android.content.SharedPreferences prefs) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
            View decor = activity.getWindow().getDecorView();
            java.util.ArrayList<View> icons = new java.util.ArrayList<>();
            collectLauncherIcons(decor, icons);
            int duration = Math.max(180, Math.min(900, prefs.getInt("desktop_duration", 420)));
            float density = activity.getResources().getDisplayMetrics().density;
            float bottomX = activity.getResources().getDisplayMetrics().widthPixels * 0.5f;
            float bottomY = activity.getResources().getDisplayMetrics().heightPixels - 72f * density;
            float amplitude = Math.max(8, Math.min(48, prefs.getInt("desktop_distance", 24))) / 24f;
            int style = prefs.getInt("desktop_style", 0);
            boolean stagger = prefs.getBoolean("desktop_stagger", true);
            int index = 0;
            for (View icon : icons) {
                if (icon.getVisibility() != View.VISIBLE || icon.getWidth() == 0 || icon.getHeight() == 0) continue;
                int[] location = new int[2];
                icon.getLocationOnScreen(location);
                float iconX = location[0] + icon.getWidth() * 0.5f;
                float iconY = location[1] + icon.getHeight() * 0.5f;
                icon.animate().cancel();
                icon.setAlpha(0f);
                icon.setScaleX(style == 2 ? 0.72f : 0.38f);
                icon.setScaleY(style == 2 ? 0.72f : 0.38f);
                icon.setTranslationX((bottomX - iconX) * amplitude);
                icon.setTranslationY((bottomY - iconY) * amplitude);
                ViewPropertyAnimatorCompat.start(icon, duration,
                        stagger ? Math.min(260L, index * 24L) : 0L, style);
                index++;
            }
            if (index > 0) Log.i(TAG, "Desktop icon fly-in started for " + index + " icons");
            return index > 0;
        } catch (Throwable error) {
            Log.w(TAG, "Desktop icon animation failed safely", error);
            return false;
        }
    }

    private static final class ViewPropertyAnimatorCompat {
        static void start(View view, int duration, long delay, int style) {
            android.view.ViewPropertyAnimator animator = view.animate()
                    .alpha(1f).scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                    .setDuration(duration).setStartDelay(delay);
            if (style == 1) animator.setInterpolator(new DecelerateInterpolator(1.8f));
            else if (style == 2) animator.setInterpolator(new AccelerateDecelerateInterpolator());
            else animator.setInterpolator(new OvershootInterpolator(1.08f));
            animator.start();
        }
    }

    private static void collectLauncherIcons(View view, java.util.List<View> output) {
        if (view == null) return;
        String name = view.getClass().getName();
        if (name.endsWith(".BubbleTextView") || name.endsWith(".FolderIcon")
                || name.endsWith(".PredictedAppIcon")) {
            output.add(view);
            return;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectLauncherIcons(group.getChildAt(i), output);
        }
    }

    private static final class BottomOverlay {
        private final Context context;
        private final WindowManager manager;
        private BottomFingerprintView view;
        private boolean attached;

        BottomOverlay(Context context) {
            this.context = context;
            manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        }

        void setVisible(boolean visible, android.content.SharedPreferences prefs) {
            if (manager == null) return;
            if (view == null) view = new BottomFingerprintView(context);
            int size = prefs == null ? 48 : prefs.getInt("bottom_size", 48);
            int alpha = prefs == null ? 72 : prefs.getInt("bottom_alpha", 72);
            view.setIndicatorAlpha(Math.max(20, Math.min(100, alpha)));
            int px = Math.round(size * context.getResources().getDisplayMetrics().density);
            if (!attached) {
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        px, px, WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.y = Math.round(28 * context.getResources().getDisplayMetrics().density);
                manager.addView(view, lp);
                attached = true;
            } else {
                try {
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) view.getLayoutParams();
                    lp.width = px;
                    lp.height = px;
                    manager.updateViewLayout(view, lp);
                } catch (Throwable ignored) { }
            }
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                view.setAlpha(0f);
                view.animate().alpha(1f).setDuration(220L).start();
                view.startBreathing();
            } else {
                view.animate().cancel();
                view.animate().alpha(0f).setDuration(160L)
                        .withEndAction(() -> view.setVisibility(View.GONE)).start();
                view.stopBreathing();
            }
        }
    }

    private static final class BottomFingerprintView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float pulse = 0.82f;
        private int indicatorAlpha = 72;
        private ValueAnimator breathing;

        BottomFingerprintView(Context context) {
            super(context);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        void setIndicatorAlpha(int value) { indicatorAlpha = value; invalidate(); }

        void startBreathing() {
            if (breathing != null && breathing.isRunning()) return;
            breathing = ValueAnimator.ofFloat(0.72f, 1f);
            breathing.setDuration(1350L);
            breathing.setRepeatMode(ValueAnimator.REVERSE);
            breathing.setRepeatCount(ValueAnimator.INFINITE);
            breathing.setInterpolator(new AccelerateDecelerateInterpolator());
            breathing.addUpdateListener(a -> { pulse = (float) a.getAnimatedValue(); invalidate(); });
            breathing.start();
        }

        void stopBreathing() {
            if (breathing != null) breathing.cancel();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float scale = Math.min(getWidth(), getHeight()) / 64f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(2.1f * scale);
            int a = Math.round(225f * indicatorAlpha / 100f * pulse);
            paint.setColor((a << 24) | 0x00ffffff);
            for (int i = 0; i < 5; i++) {
                float w = (7f + i * 3.8f) * scale;
                float top = cy - (13f + (i % 2) * 2f) * scale;
                Path path = new Path();
                path.moveTo(cx - w, cy + 12f * scale);
                path.cubicTo(cx - w * 1.15f, top, cx + w * 1.15f, top, cx + w, cy + 12f * scale);
                canvas.drawPath(path, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy + 14f * scale, 2.2f * scale, paint);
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
                            if ("com.android.systemui".equals(packageName)) {
                                if (overlay == null) overlay = new Overlay(appContext);
                                Overlay prepared = overlay;
                                Handler handler = mainHandler;
                                if (prepared != null && handler != null) handler.post(prepared::prepare);
                            } else if ("com.android.launcher3".equals(packageName)) {
                                registerLauncherUnlockReceiver(context);
                            }
                            context.sendBroadcast(new Intent("com.example.fingerprintfx.PROCESS_STARTED")
                                    .setPackage(MODULE)
                                    .putExtra("source_package", packageName));
                            log(Log.INFO, TAG, "Process start signal sent for " + packageName);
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

        void prepare() {
            if (windowManager == null) return;
            if (view == null) view = new FxView(context);
            if (attached) return;
            try {
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                        PixelFormat.TRANSLUCENT);
                params.gravity = Gravity.TOP | Gravity.START;
                view.setVisibility(View.GONE);
                windowManager.addView(view, params);
                attached = true;
                Log.i(TAG, "Fingerprint animation overlay prepared on keyguard");
            } catch (Throwable error) {
                Log.e(TAG, "Unable to prepare fingerprint overlay", error);
            }
        }

        void show(boolean success, android.content.SharedPreferences prefs) {
            if (windowManager == null) return;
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
            try {
                prepare();
                if (view == null || !attached) return;
                view.configure(duration, alpha, size, position, text, style);
                view.setResult(success);
                view.setVisibility(View.VISIBLE);
                view.animateEffect();
                Log.i(TAG, "Fingerprint " + (success ? "success" : "failure")
                        + " effect started; duration=" + duration + "ms");
            } catch (Throwable error) {
                Log.e(TAG, "Unable to show fingerprint animation overlay", error);
            }
        }
    }
}
