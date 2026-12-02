package com.example.fingerprintfx;

import android.content.Context;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import android.widget.ImageView;
import android.view.MotionEvent;
import android.graphics.drawable.Drawable;
import android.content.pm.PackageManager;
import android.content.ComponentName;
import android.app.ActivityManager;
import java.lang.ref.WeakReference;
import android.app.Activity;
import android.graphics.RectF;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.text.TextUtils;
import android.graphics.drawable.GradientDrawable;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

public class FingerprintFxEntry extends XposedModule {
    private static final String TAG = "Water";
    private static final String MODULE = "com.example.fingerprintfx";
    private static volatile WeakReference<Activity> launcherActivity = new WeakReference<>(null);
    private static volatile android.content.BroadcastReceiver launcherUnlockReceiver;
    private static volatile android.content.BroadcastReceiver systemUiScreenReceiver;
    private static volatile Handler mainHandler;
    private static volatile Context appContext;
    private static volatile Overlay overlay;
    private static volatile BottomOverlay bottomOverlay;
    private static volatile android.content.SharedPreferences launcherPrefs;
    private static volatile long lastDesktopAnimation;
    private static volatile long lastAppTransitionEnter;
    private static volatile long pendingAppTransitionEnter;
    private static volatile boolean desktopAnimationPending;
    private static volatile android.content.SharedPreferences remotePrefs;
    private static volatile SuperIslandOverlay superIslandOverlay;
    private static final java.util.Map<View, Boolean> observedSystemUiRoots =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<View, Boolean> pendingSystemUiRoots =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<View, Long> lastSystemUiScanUptime =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static volatile long widgetRecoveryGeneration;
    private static volatile boolean diagnosticsBootstrapped;
    private static volatile android.content.SharedPreferences.OnSharedPreferenceChangeListener remotePrefsListener;
    private static volatile android.content.SharedPreferences.OnSharedPreferenceChangeListener launcherPrefsListener;
    private static final java.util.Map<View, String> styledSystemUiViews =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    // Preserve original view properties so opt-in styling can be safely reverted.
    private static final java.util.Map<View, Drawable> originalLockscreenClockBackgrounds =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<TextView, Float> originalLockscreenClockSizes =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<TextView, android.content.res.ColorStateList> originalLockscreenClockColors =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<View, float[]> originalDockIconTransforms =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** Final translation of each dock icon, re-asserted every frame so a launcher
     *  "return to home" animation cannot snap icons back to their pre-dock cells. */
    private static final java.util.Map<View, float[]> dockIconTargets =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static volatile android.view.ViewTreeObserver dockGuardObserver;
    private static volatile android.view.ViewTreeObserver.OnPreDrawListener dockGuardListener;
    private static volatile boolean dockGuardEnabled;
    private static volatile SidebarOverlay sidebarOverlay;
    private static volatile boolean sidebarTracking;
    private static volatile boolean sidebarActivated;
    private static volatile boolean sidebarLeft;
    private static volatile boolean sidebarHoldScheduled;
    private static volatile float sidebarDownX;
    private static volatile float sidebarDownY;
    private static volatile float sidebarLastY;
    private static volatile long sidebarDownTime;
    private static volatile Object sidebarGestureOwner;
    private static volatile Method sidebarCancelMethod;
    private static volatile MotionEvent sidebarLastEvent;
    private static volatile Runnable sidebarHoldRunnable;
    // 2.4.21: cached battery state for status-bar icon dynamic tinting. Filled by a
    // sticky ACTION_BATTERY_CHANGED receiver in SystemUI, read by the getTint hook.
    private static volatile int statusBarBatteryLevel = -1;
    private static volatile boolean statusBarBatteryCharging = false;
    private static volatile android.content.BroadcastReceiver statusBarBatteryReceiver;
    // 2.4.24: original colour filters of battery circle drawables, so disabling
    // the tint restores the system original immediately.
    private static final java.util.Map<android.graphics.drawable.Drawable, android.graphics.PorterDuffColorFilter>
            originalBatteryCircleFilters = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    // 2.4.24: fake 5G/NR network-type label. Cached from prefs for the hot setText hook.
    private static volatile boolean fakeNrEnabled;
    private static volatile boolean fakeNrMatchLte = true;
    private static volatile boolean fakeNrMatch4g = true;
    private static volatile String fakeNrLabel = "5G";
    private static volatile boolean fakeNrColorEnabled;
    private static volatile int fakeNrColor = 0xFFFFFFFF;
    // 2.4.24b: system-native fake 5G. Instead of rewriting the "LTE" text, hook
    // TelephonyDisplayInfo.getOverrideNetworkType() so SystemUI itself renders
    // its stock NR_5G icon group. 0=off, 3=NR_NSA (5G), 4=NR_NSA_MMWAVE (5G+).
    private static volatile int fakeNrSystemMode;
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
        if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
        if ("com.android.systemui".equals(targetPackage)) {
            try {
                remotePrefs = getRemotePreferences("fingerprint_fx");
                WaterPreferences.ensureSafeDefaults(remotePrefs);
                if (remotePrefsListener == null) {
                    remotePrefsListener = (shared, key) -> {
                        Handler handler = mainHandler;
                        if (handler == null) return;
                        handler.post(() -> {
                            refreshFakeNrCache();
                            // Flipping diagnostic mode must mount/remove the keyguard-layer
                            // window immediately, without waiting for a lock/unlock cycle.
                            LockscreenWidgetComposer.onSystemUiReady(appContext, remotePrefs);
                            ArrayList<View> roots;
                            synchronized (observedSystemUiRoots) {
                                roots = new ArrayList<>(observedSystemUiRoots.keySet());
                            }
                            for (View root : roots) {
                                if (root != null) scheduleSystemUiCustomization(root);
                            }
                        });
                    };
                    remotePrefs.registerOnSharedPreferenceChangeListener(remotePrefsListener);
                }
            } catch (Throwable error) {
                log(Log.WARN, TAG, "Remote preferences unavailable; using safe defaults: " + error);
            }
            if (remotePrefs == null || !remotePrefs.getBoolean("auto_disabled", false)) {
                hookNamedMethods(loader, "com.android.keyguard.KeyguardUpdateMonitor",
                        new String[]{"handleFingerprintAuthenticated", "handleFingerprintAuthFailed"});
                hookNamedMethods(loader, "com.android.keyguard.KeyguardUpdateMonitorCallback",
                        new String[]{"onBiometricAuthenticated", "onBiometricAuthFailed"});
                hookKeyguardVisibility(loader);
                hookLockscreenWindowLifecycle(loader);
                hookKeyguardDone(loader);
                hookSystemUiCustomization(loader);
                hookStatusBarIconTint(loader);
                hookFakeNrLabel(loader);
                hookFakeNrSystem(loader);
                refreshFakeNrCache();

                hookSuperIslandMedia(loader);
                hookSuperIslandNotifications(loader);
                hookEdgeBackGesture(loader);
            } else {
                log(Log.INFO, TAG, "Visual hooks skipped because auto-disable is set");
            }
            hookApplicationAttach(loader, targetPackage);
            log(Log.INFO, TAG, "SystemUI hooks installed=" + installedHooks);
        } else if ("com.android.launcher3".equals(targetPackage)) {
            try {
                launcherPrefs = getRemotePreferences("fingerprint_fx");
                WaterPreferences.ensureSafeDefaults(launcherPrefs);
                // Live-refresh the dock as soon as a slider moves in the settings app.
                // Without this the capsule only updates on the next resume/focus event,
                // which reads as "I changed the padding and nothing happened".
                if (launcherPrefsListener == null) {
                    launcherPrefsListener = (shared, key) -> {
                        if (key != null && !key.startsWith("dock_glass_")
                                && !"desktop_icon_tuning_enabled".equals(key)
                                && !"desktop_icon_scale".equals(key)
                                && !"desktop_icon_alpha".equals(key)) return;
                        Handler handler = mainHandler;
                        if (handler == null) return;
                        handler.post(() -> {
                            Activity live = launcherActivity.get();
                            if (live != null && !live.isFinishing()) scheduleDockGlass(live);
                        });
                    };
                    launcherPrefs.registerOnSharedPreferenceChangeListener(launcherPrefsListener);
                }
            } catch (Throwable error) { log(Log.WARN, TAG, "Launcher3 remote preferences unavailable", error); }
            hookApplicationAttach(loader, targetPackage);
            hookLauncherResume(loader);
            log(Log.INFO, TAG, "Launcher3 desktop icon choreography hooks installed");
        } else {
            detach();
        }
    }


    /**
     * Re-scan the already observed SystemUI windows several times after a screen-on
     * or keyguard-visible transition. On some Android 11 ROMs the keyguard state,
     * status view and full-screen shade host become ready in separate frames.
     */
    private static void scheduleLockscreenWidgetRecovery(String reason) {
        Handler handler = mainHandler;
        if (handler == null) return;
        final long generation = ++widgetRecoveryGeneration;
        // Two narrowly-scoped retries are enough for the keyguard hierarchy to settle.
        // Avoid four full SystemUI scans on every visibility/bouncer/screen event.
        final long[] delays = new long[]{360L, 1050L};
        for (long delay : delays) {
            handler.postDelayed(() -> {
                if (generation != widgetRecoveryGeneration) return;
                android.content.SharedPreferences prefs = remotePrefs;
                if (prefs == null || !prefs.getBoolean("lockscreen_widgets_enabled", false)
                        || !LockscreenWidgetComposer.allowsRecoveryScan(prefs)) return;
                LockscreenDiag.record(prefs, "recovery scan: reason=" + reason
                        + " delay=" + delay + "ms");
                refreshObservedLockscreenWidgetRoots();
            }, delay);
        }
    }

    /**
     * Application.attach() is easy to miss: LSPosed injects after the process has
     * already started on many ROMs, so that hook never fires and every downstream
     * initializer (screen receiver, diagnostic bridge, force window) stays dead.
     * Any SystemUI view attach is a reliable second entry point, which is why the
     * log used to stay empty even after a full screen-off / screen-on cycle.
     */
    private static void ensureDiagnosticsBootstrapped(Context context) {
        if (context == null) return;
        Context safe = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        if (appContext == null) appContext = safe;
        if (mainHandler == null) {
            Looper looper = Looper.getMainLooper();
            if (looper != null) mainHandler = new Handler(looper);
        }
        if (diagnosticsBootstrapped) return;
        synchronized (FingerprintFxEntry.class) {
            if (diagnosticsBootstrapped) return;
            diagnosticsBootstrapped = true;
            LockscreenDiag.attach(safe);
            LockscreenDiag.record(remotePrefs,
                    "bootstrap: SystemUI view tree active, diagnostic bridge ready");
            LockscreenDiag.flush(remotePrefs);
            // Defer the window mount out of the hook's call stack: adding a window
            // from inside a WindowManagerGlobal.addView intercept would re-enter it.
            Runnable init = () -> {
                registerSystemUiScreenReceiver(safe);
                registerStatusBarBatteryReceiver(safe);
                LockscreenWidgetComposer.onSystemUiReady(safe, remotePrefs);
                Log.i(TAG, "Diagnostic bridge bootstrapped from the SystemUI view tree");
            };
            Handler handler = mainHandler;
            if (handler != null) handler.post(init);
            else init.run();
        }
    }

    /** Screen-off is deliberately non-destructive; screen-on requests a bounded remount check. */
    private static void registerSystemUiScreenReceiver(Context context) {
        if (context == null || systemUiScreenReceiver != null) return;
        synchronized (FingerprintFxEntry.class) {
            if (systemUiScreenReceiver != null) return;
            try {
                android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context receiverContext, Intent intent) {
                        if (intent == null) return;
                        String action = intent.getAction();
                        if (Intent.ACTION_SCREEN_ON.equals(action)) {
                            LockscreenDiag.record(remotePrefs, "event: screen on");
                            // Re-assert the keyguard-layer window after every sleep:
                            // some ROMs drop overlay windows while the display is off.
                            LockscreenWidgetComposer.onSystemUiReady(receiverContext, remotePrefs);
                            Log.i(TAG, "Screen on observed; scheduling lockscreen widget recovery");
                            if (LockscreenWidgetComposer.isKeyguardVisibleSignal()) {
                                showBottomIndicator(null, true);
                            }
                            if (LockscreenWidgetComposer.isUnlockLatched()
                                    && !LockscreenWidgetComposer.allowsRecoveryScan(remotePrefs)) {
                                // Screen-on while the session is still latched as unlocked:
                                // do not rescan, the next real lockscreen clears the latch.
                                Log.d(TAG, "Screen on ignored; unlock latch still held");
                                return;
                            }
                            scheduleLockscreenWidgetRecovery("screen-on");
                        } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                            // Keep the current layer and its configuration; do not treat sleep as unlock.
                            // Screen-off only arms the relock reset of the sticky unlock latch.
                            LockscreenDiag.record(remotePrefs, "event: screen off");
                            LockscreenWidgetComposer.onScreenOff();
                            LockscreenDiag.flush(remotePrefs);
                            Log.d(TAG, "Screen off observed; preserving lockscreen widget state");
                        } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                            // Second, independent unlock signal: some ROMs skip the
                            // KeyguardViewMediator completion callbacks entirely.
                            LockscreenDiag.record(remotePrefs, "event: user present (unlock)");
                            LockscreenWidgetComposer.dismissForUnlock();
                            LockscreenDiag.flush(remotePrefs);
                            Log.i(TAG, "User present broadcast; lockscreen widgets dismissed for this session");
                        }
                    }
                };
                android.content.IntentFilter filter = new android.content.IntentFilter();
                filter.addAction(Intent.ACTION_SCREEN_ON);
                filter.addAction(Intent.ACTION_SCREEN_OFF);
                filter.addAction(Intent.ACTION_USER_PRESENT);
                context.registerReceiver(receiver, filter);
                systemUiScreenReceiver = receiver;
                Log.i(TAG, "SystemUI screen lifecycle receiver registered");
            } catch (Throwable error) {
                Log.w(TAG, "Unable to register SystemUI screen lifecycle receiver", error);
            }
        }
    }

    /**
     * A screen-on scan of remembered roots is not enough: SystemUI can replace
     * NotificationShadeWindowView while the device is unlocked/asleep. Observe
     * the actual View attach lifecycle so the new keyguard window is populated.
     */
    private void hookLockscreenWindowLifecycle(ClassLoader loader) {
        // Do not hook android.view.View globally: that intercepts attach/detach for
        // every SystemUI view and adds avoidable work to hot UI paths. Hook only the
        // concrete shade-window class when this ROM overrides the lifecycle methods.
        String[] candidates = new String[]{
                "com.android.systemui.statusbar.phone.NotificationShadeWindowView",
                "com.android.systemui.statusbar.NotificationShadeWindowView"
        };
        for (String name : candidates) {
            try {
                Class<?> shadeClass = loader.loadClass(name);
                int installed = 0;
                for (Method method : shadeClass.getDeclaredMethods()) {
                    if (!"onAttachedToWindow".equals(method.getName())
                            && !"onDetachedFromWindow".equals(method.getName())) continue;
                    if (method.getParameterTypes().length != 0) continue;
                    method.setAccessible(true);
                    boolean attach = "onAttachedToWindow".equals(method.getName());
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object result = chain.proceed();
                                Object self = chain.getThisObject();
                                if (self instanceof View) {
                                    View root = (View) self;
                                    if (attach) {
                                        Handler handler = mainHandler;
                                        if (handler != null) handler.postDelayed(() -> {
                                            if (!root.isAttachedToWindow()) return;
                                            LockscreenWidgetComposer.onNotificationShadeWindowAttached(root);
                                            // The composer owns all gating (lock state plus the
                                            // sticky unlock latch), so a recreated shade window on
                                            // the next lockscreen can always recover the widgets.
                                            applyLockscreenWidgetTree(root);
                                        }, 100L);
                                    } else {
                                        LockscreenWidgetComposer.onNotificationShadeWindowDetached(root);
                                    }
                                }
                                return result;
                            });
                    installed++;
                }
                if (installed > 0) {
                    Log.i(TAG, "Shade-window-only lifecycle hooks installed for " + name
                            + ": " + installed);
                    return;
                }
            } catch (Throwable error) {
                Log.d(TAG, "Shade window lifecycle override unavailable: " + name);
            }
        }
        Log.w(TAG, "No shade-window lifecycle override found; addView and keyguard callbacks remain active");
        LockscreenDiag.record(remotePrefs, "hook: no shade-window lifecycle method on this ROM");
    }

    private void hookKeyguardVisibility(ClassLoader loader) {
        // Hook the monitor's actual state transition, not only the callback base class.
        // OEM callback implementations may override onKeyguardVisibilityChanged.
        try {
            Class<?> monitor = loader.loadClass("com.android.keyguard.KeyguardUpdateMonitor");
            Method method = monitor.getDeclaredMethod("onKeyguardVisibilityChanged", boolean.class);
            method.setAccessible(true);
            hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    boolean visible = Boolean.TRUE.equals(chain.getArg(0));
                    Handler handler = mainHandler;
                    Object owner = chain.getThisObject();
                    if (handler != null) handler.post(() -> {
                        // Visibility can change while opening the notification shade; it is
                        // not proof of an unlock. Only KeyguardViewMediator completion dismisses.
                        showBottomIndicator(owner, visible);
                        // A hidden keyguard can mean screen-off/AOD or a transient
                        // transition. It is not an unlock signal. Only the mediator's
                        // completed-unlock hook removes lockscreen widgets.
                        LockscreenWidgetComposer.onKeyguardVisibilityChanged(visible);
                        LockscreenDiag.flush(remotePrefs);
                        if (visible) {
                            // The visibility callback is the authoritative lockscreen event.
                            // Set the signal first, then attach directly during the recovery scan.
                            scheduleLockscreenWidgetRecovery("keyguard-visible");
                        }
                    });
                    Log.i(TAG, "Keyguard monitor visibility changed: visible=" + visible);
                    return result;
                });
            Log.i(TAG, "KeyguardUpdateMonitor.onKeyguardVisibilityChanged hooked");
        } catch (Throwable error) {
            log(Log.WARN, TAG, "Keyguard monitor visibility hook unavailable", error);
        }

        // Pattern / PIN / password entry does not change keyguard visibility, so it
        // needs its own signal: hide the widget window while the security screen is
        // up, restore it when the user goes back to the lockscreen clock page.
        // AOSP and OEM builds name this differently, so try several methods and
        // also the callback base class; reflection in the composer is the last resort.
        String[] bouncerMethods = {
                "sendKeyguardBouncerChanged", "onKeyguardBouncerChanged",
                "setBouncerShowing", "onBouncerVisibilityChanged",
                "reportBouncerShown", "handleBouncerShown",
                "setKeyguardBouncerShowing", "onKeyguardBouncerShowingChanged",
                "onBouncerShowingChanged", "setBouncerVisible"
        };
        String[] bouncerClasses = {
                "com.android.keyguard.KeyguardUpdateMonitor",
                "com.android.keyguard.KeyguardUpdateMonitorCallback",
                "com.android.systemui.keyguard.KeyguardViewMediator"
        };
        int bouncerHooks = 0;
        for (String className : bouncerClasses) {
            try {
                Class<?> target = loader.loadClass(className);
                // 2.4.18: OEM builds often use (boolean, boolean) or other
                // overloads. Match by NAME and take the first boolean argument
                // instead of requiring exactly one boolean parameter.
                for (Method method : target.getDeclaredMethods()) {
                    String name = method.getName();
                    boolean wanted = false;
                    for (String candidate : bouncerMethods) {
                        if (candidate.equals(name)) { wanted = true; break; }
                    }
                    if (!wanted) continue;
                    Class<?>[] params = method.getParameterTypes();
                    int boolIndex = -1;
                    for (int k = 0; k < params.length; k++) {
                        if (params[k] == boolean.class || params[k] == Boolean.class) {
                            boolIndex = k;
                            break;
                        }
                    }
                    if (boolIndex < 0) continue;
                    final int argIndex = boolIndex;
                    try {
                        method.setAccessible(true);
                        final String label = className + "." + name;
                        hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    Object result = chain.proceed();
                                    boolean showing = Boolean.TRUE.equals(chain.getArg(argIndex));
                                    Handler handler = mainHandler;
                                    if (handler != null) handler.post(() -> {
                                        LockscreenWidgetComposer.onBouncerVisibilityChanged(
                                                showing, remotePrefs);
                                        // 2.4.18: do NOT run a recovery scan while the
                                        // credential page is up -- apply() used to
                                        // fade the overlay back in and defeat the hide.
                                        if (!showing) {
                                            scheduleLockscreenWidgetRecovery("bouncer-hidden");
                                        }
                                    });
                                    Log.i(TAG, "Keyguard bouncer changed via " + label
                                            + ": showing=" + showing);
                                    return result;
                                });
                        bouncerHooks++;
                        installedHooks++;
                        Log.i(TAG, label + " hooked for bouncer transitions");
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable error) {
                log(Log.WARN, TAG, "Bouncer class unavailable: " + className, error);
            }
        }
        if (bouncerHooks == 0) {
            LockscreenDiag.record(remotePrefs,
                    "hook: no bouncer transition method; reflection fallback only");
        }
    }
    /**
     * KeyguardViewMediator is the common completion point for fingerprint, PIN,
     * password and pattern unlock on AOSP-derived Android 11 builds. The previous
     * implementation relied only on a KeyguardUpdateMonitor visibility callback,
     * which is not consistently present across ROM variants.
     */
    private void hookKeyguardDone(ClassLoader loader) {
        String[] candidates = new String[]{
                "com.android.systemui.keyguard.KeyguardViewMediator",
                "com.android.systemui.statusbar.phone.KeyguardViewMediator"
        };
        int total = 0;
        for (String className : candidates) {
            try {
                Class<?> type = loader.loadClass(className);
                int count = 0;
                for (Method method : type.getDeclaredMethods()) {
                    String name = method.getName();
                    if (!"keyguardDone".equals(name) && !"handleKeyguardDone".equals(name)) continue;
                    method.setAccessible(true);
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object result = chain.proceed();
                                LockscreenWidgetComposer.dismissForUnlock();
                                LockscreenDiag.flush(remotePrefs);
                                Log.i(TAG, "Keyguard completion observed via "
                                        + chain.getExecutable().getDeclaringClass().getName()
                                        + "." + chain.getExecutable().getName());
                                return result;
                            });
                    count++;
                }
                total += count;
                if (count > 0) {
                    Log.i(TAG, "Keyguard completion hooks installed for " + className + "=" + count);
                    break;
                }
            } catch (Throwable error) {
                Log.w(TAG, "Keyguard completion class unavailable: " + className, error);
            }
        }
        if (total == 0) {
            Log.w(TAG, "No KeyguardViewMediator completion method found; visibility callback remains fallback");
        }
    }

    /**
     * Apply opt-in appearance controls to known SystemUI QS tile and notification row
     * roots. Hooking the framework attach callback avoids depending on one ROM-specific
     * controller class; strict class-name filtering keeps unrelated SystemUI views intact.
     */

    /**
     * Gesture sidebar for Android 11 AOSP-derived SystemUI.
     * A normal edge-back swipe remains untouched unless the user keeps holding
     * after crossing the inward threshold. At the hold threshold we cancel the
     * native back animation, show the app rail on the originating edge, and use
     * the release position to choose the highlighted recent app.
     */
    private void hookEdgeBackGesture(ClassLoader loader) {
        String[] candidates = new String[] {
                "com.android.systemui.statusbar.phone.EdgeBackGestureHandler",
                "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler"
        };
        for (String name : candidates) {
            try {
                Class<?> type = loader.loadClass(name);
                int count = 0;
                for (Method method : type.getDeclaredMethods()) {
                    if (!"onMotionEvent".equals(method.getName())
                            || method.getParameterTypes().length != 1
                            || method.getParameterTypes()[0] != MotionEvent.class) continue;
                    method.setAccessible(true);
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object result = chain.proceed();
                                Object owner = chain.getThisObject();
                                Object arg = chain.getArg(0);
                                if (arg instanceof MotionEvent) {
                                    handleSidebarGesture(owner, (MotionEvent) arg);
                                }
                                return result;
                            });
                    count++;
                }
                if (count > 0) {
                    Log.i(TAG, "Gesture sidebar hooked: " + name + " methods=" + count);
                    return;
                }
            } catch (Throwable error) {
                Log.w(TAG, "Edge gesture class unavailable: " + name, error);
            }
        }
        Log.w(TAG, "Gesture sidebar unavailable: no compatible EdgeBackGestureHandler found");
    }

    private static void handleSidebarGesture(Object owner, MotionEvent event) {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || !prefs.getBoolean("sidebar_enabled", false)
                    || prefs.getBoolean("auto_disabled", false)) {
                clearSidebarGesture();
                return;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                // A tap on the already-open rail belongs to its app icon/folder views.
                // Do not let the next edge-gesture DOWN tear the window down first.
                if (sidebarOverlay != null && sidebarOverlay.containsRawPoint(
                        event.getRawX(), event.getRawY())) {
                    return;
                }
                // A new outside edge touch dismisses the rail, but must not be mistaken
                // for a click on one of its children.
                if (sidebarOverlay != null && sidebarOverlay.isAttached()) {
                    sidebarOverlay.dismissAnimated();
                    clearSidebarGesture(false);
                    return;
                }
                clearSidebarGesture();
                // Only take over a gesture that SystemUI itself accepted as a back gesture.
                // This avoids reacting to excluded regions, edge touches, or disabled navigation.
                if (!readBooleanField(owner, "mAllowGesture")) return;
                Context context = appContext;
                if (context == null) context = findContext(owner);
                if (context == null) return;
                float width = context.getResources().getDisplayMetrics().widthPixels;
                float edge = 36f * context.getResources().getDisplayMetrics().density;
                float x = event.getX();
                sidebarLeft = x <= edge;
                boolean atEdge = sidebarLeft || x >= width - edge;
                if (!atEdge) return;
                sidebarTracking = true;
                sidebarGestureOwner = owner;
                sidebarDownX = x;
                sidebarDownY = event.getY();
                sidebarLastY = event.getRawY();
                sidebarDownTime = event.getEventTime();
                replaceSidebarLastEvent(event);
                return;
            }
            if (!sidebarTracking) return;
            sidebarLastY = event.getRawY();
            replaceSidebarLastEvent(event);

            if (sidebarActivated) {
                if (sidebarOverlay != null && action == MotionEvent.ACTION_MOVE
                        && sidebarOverlay.containsRawPoint(event.getRawX(), event.getRawY())) {
                    sidebarOverlay.selectAt(event.getRawX(), event.getRawY());
                }
                if (action == MotionEvent.ACTION_UP) {
                    if (sidebarOverlay != null) {
                        sidebarOverlay.finishGestureAt(event.getRawX(), event.getRawY());
                    }
                    clearSidebarGesture(false);
                } else if (action == MotionEvent.ACTION_CANCEL
                        || action == MotionEvent.ACTION_POINTER_DOWN) {
                    clearSidebarGesture();
                }
                return;
            }

            if (action == MotionEvent.ACTION_MOVE && !sidebarHoldScheduled) {
                Context context = appContext;
                if (context == null) context = findContext(owner);
                if (context == null) return;
                float density = context.getResources().getDisplayMetrics().density;
                float inward = sidebarLeft ? event.getX() - sidebarDownX
                        : sidebarDownX - event.getX();
                float vertical = Math.abs(event.getY() - sidebarDownY);
                if (inward >= 44f * density && vertical <= 96f * density) {
                    sidebarHoldScheduled = true;
                    long hold = Math.max(250L, Math.min(1000L,
                            prefs.getInt("sidebar_hold_ms", 380)));
                    Handler handler = mainHandler;
                    if (handler == null) return;
                    sidebarHoldRunnable = () -> activateSidebarGesture(owner);
                    handler.postDelayed(sidebarHoldRunnable, hold);
                }
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                clearSidebarGesture();
            }
        } catch (Throwable error) {
            Log.w(TAG, "Gesture sidebar event processing failed", error);
            clearSidebarGesture();
        }
    }

    private static void activateSidebarGesture(Object owner) {
        try {
            if (!sidebarTracking || sidebarActivated) return;
            MotionEvent last = sidebarLastEvent;
            if (last == null) return;
            Class<?> type = owner.getClass();
            Method cancel = null;
            while (type != null && cancel == null) {
                try {
                    cancel = type.getDeclaredMethod("cancelGesture", MotionEvent.class);
                    cancel.setAccessible(true);
                } catch (NoSuchMethodException ignored) {
                    type = type.getSuperclass();
                }
            }
            if (cancel == null) {
                Log.w(TAG, "Native back gesture cancellation method not found; sidebar gesture aborted");
                clearSidebarGesture();
                return;
            }
            MotionEvent cancelInput = MotionEvent.obtain(last);
            try {
                cancel.invoke(owner, cancelInput);
            } finally {
                cancelInput.recycle();
            }
            sidebarCancelMethod = cancel;
            sidebarActivated = true;
            Context context = appContext;
            if (context == null) context = findContext(owner);
            if (context == null) {
                clearSidebarGesture();
                return;
            }
            if (sidebarOverlay == null) sidebarOverlay = new SidebarOverlay(context);
            sidebarOverlay.show(sidebarLeft,
                    Math.max(3, Math.min(8, remotePrefs.getInt("sidebar_visible_apps", 5))));
            sidebarOverlay.selectAt(last.getRawX(), sidebarLastY);
            Log.i(TAG, "Gesture sidebar activated on " + (sidebarLeft ? "left" : "right"));
        } catch (Throwable error) {
            Log.w(TAG, "Could not activate gesture sidebar", error);
            clearSidebarGesture();
        }
    }

    private static boolean readBooleanField(Object owner, String name) {
        Class<?> type = owner == null ? null : owner.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(owner);
                return value instanceof Boolean && (Boolean) value;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Throwable error) {
                Log.w(TAG, "Could not read SystemUI gesture state " + name, error);
                return false;
            }
        }
        Log.w(TAG, "SystemUI gesture state field unavailable: " + name);
        return false;
    }

    private static void replaceSidebarLastEvent(MotionEvent event) {
        MotionEvent old = sidebarLastEvent;
        sidebarLastEvent = MotionEvent.obtain(event);
        if (old != null) old.recycle();
    }

    private static void clearSidebarGesture() {
        clearSidebarGesture(true);
    }

    private static void clearSidebarGesture(boolean dismissOverlay) {
        if (dismissOverlay && sidebarOverlay != null && sidebarOverlay.isAttached()) sidebarOverlay.dismiss();
        Handler handler = mainHandler;
        Runnable pending = sidebarHoldRunnable;
        if (handler != null && pending != null) handler.removeCallbacks(pending);
        sidebarHoldRunnable = null;
        MotionEvent last = sidebarLastEvent;
        sidebarLastEvent = null;
        if (last != null) last.recycle();
        sidebarTracking = false;
        sidebarActivated = false;
        sidebarHoldScheduled = false;
        sidebarGestureOwner = null;
        sidebarCancelMethod = null;
    }

    private static final class SidebarOverlay {
        private final Context context;
        private final WindowManager manager;
        private final PackageManager packageManager;
        private final LinearLayout panel;
        private final ScrollView scrollView;
        private final LinearLayout rows;
        private View folderRow;
        private LinearLayout otherPanel;
        private ScrollView otherScrollView;
        private LinearLayout otherRows;
        private WindowManager.LayoutParams otherParams;
        private boolean otherAttached;
        private int otherPanelHeight;
        private final ArrayList<SidebarApp> apps = new ArrayList<>();
        private final ArrayList<View> rowViews = new ArrayList<>();
        private WindowManager.LayoutParams params;
        private boolean attached;
        private boolean dismissing;
        // Generation tokens prevent stale animation end-actions from removing a
        // panel that has already been reopened.
        private int panelGeneration;
        private int otherGeneration;
        private boolean left;
        private boolean showingOtherApps;
        private int selected = -1;
        private int topOnScreen;
        private int panelHeight;
        private int rowHeight;
        private int visibleAppCount = 5;
        private int pageHeight;
        private float lastTouchY = -1f;

        SidebarOverlay(Context context) {
            this.context = context;
            manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            packageManager = context.getPackageManager();
            panel = new LinearLayout(context);
            panel.setTag("water_sidebar_overlay");
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(3), dp(3), dp(3), dp(3));
            panel.setBackground(sidebarBackground(0xee202127, 18));
            panel.setElevation(dp(12));
            // WATCH_OUTSIDE_TOUCH lets the rail observe an outside tap without
            // consuming the touch intended for the app underneath it.
            panel.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    if (isOtherPanelPoint(event.getRawX(), event.getRawY())) return true;
                    // Outside taps are delivered to the underlying app as well;
                    // remove the SystemUI window immediately to avoid overlapping
                    // its delayed removal with the app-launch transition.
                    dismiss();
                    return true;
                }
                return false;
            });
            scrollView = new ScrollView(context);
            scrollView.setFillViewport(false);
            scrollView.setVerticalScrollBarEnabled(false);
            scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            rows = new LinearLayout(context);
            rows.setOrientation(LinearLayout.VERTICAL);
            scrollView.addView(rows, new ScrollView.LayoutParams(-1, -2));
            panel.addView(scrollView, new LinearLayout.LayoutParams(-1, 0, 1f));
        }

        private int dp(float value) {
            float scale = 1.0f;
            try {
                android.content.SharedPreferences prefs = remotePrefs;
                if (prefs != null) scale = Math.max(0.70f, Math.min(1.30f,
                        prefs.getInt("sidebar_size_percent", 100) / 100f));
            } catch (Throwable ignored) { }
            return (int) (value * scale * context.getResources().getDisplayMetrics().density + 0.5f);
        }

        private GradientDrawable sidebarBackground(int color, int radius) {
            GradientDrawable drawable = new GradientDrawable();
            drawable.setColor(color);
            drawable.setCornerRadius(dp(radius));
            return drawable;
        }

        void show(boolean fromLeft, int count) {
            dismiss();
            left = fromLeft;
            showingOtherApps = false;
            visibleAppCount = Math.max(3, Math.min(8, count));
            selected = -1;
            lastTouchY = -1f;
            apps.clear();
            rowViews.clear();
            rows.removeAllViews();
            scrollView.scrollTo(0, 0);
            loadRecentApps();
            buildMainRail();
            rowHeight = dp(43);
            panelHeight = Math.max(dp(90), (Math.min(visibleAppCount, apps.size()) + 1) * rowHeight + dp(8));
            panelHeight = Math.min(panelHeight, dp(420));
            attachPanel(dp(58), panelHeight);
        }

        private void attachPanel(int width, int height) {
            panelGeneration++;
            android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            panelHeight = height;
            topOnScreen = Math.max(dp(12), (metrics.heightPixels - panelHeight) / 2);
            params = new WindowManager.LayoutParams(
                    width, panelHeight, WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            params.gravity = (left ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
            params.x = 0;
            params.y = topOnScreen;
            try {
                manager.addView(panel, params);
                attached = true;
                dismissing = false;
                panel.setAlpha(0f);
                panel.setScaleX(0.94f);
                panel.setScaleY(0.97f);
                panel.setPivotX(left ? 0f : width);
                panel.setTranslationX(left ? -dp(14) : dp(14));
                panel.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(new DecelerateInterpolator()).start();
                // Soft, staggered icon entrance; no layout movement while animating.
                for (int i = 0; i < rows.getChildCount(); i++) {
                    View child = rows.getChildAt(i);
                    child.setAlpha(0f);
                    child.setScaleX(0.88f);
                    child.setScaleY(0.88f);
                    child.animate().alpha(1f).scaleX(1f).scaleY(1f)
                            .setStartDelay(i * 22L).setDuration(190L)
                            .setInterpolator(new OvershootInterpolator(0.72f)).start();
                }
            } catch (Throwable error) {
                attached = false;
                Log.w(TAG, "Could not attach gesture sidebar", error);
            }
        }

        private void buildMainRail() {
            rows.removeAllViews();
            rowViews.clear();
            rowHeight = dp(43);
            // Keep every app in the scrollable rail; the viewport still shows
            // the configured number of rows at once.
            for (int i = 0; i < apps.size(); i++) addCompactAppRow(apps.get(i), i);
            if (folderRow != null && folderRow.getParent() == panel) panel.removeView(folderRow);
            folderRow = createOtherAppsFolder();
            panel.addView(folderRow, new LinearLayout.LayoutParams(-1, rowHeight));
        }

        private void addCompactAppRow(SidebarApp app, int index) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER);
            row.setBackground(sidebarBackground(0x00202127, 12));
            ImageView icon = new ImageView(context);
            icon.setImageDrawable(app.icon);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(icon, new LinearLayout.LayoutParams(dp(31), dp(31)));
            rows.addView(row, new LinearLayout.LayoutParams(-1, rowHeight));
            rowViews.add(row);
            row.setContentDescription(app.label);
            row.setOnClickListener(v -> launchFullscreen(app));
        }

        private View createOtherAppsFolder() {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER);
            row.setBackground(sidebarBackground(0x00202127, 12));
            AppsFolderIcon icon = new AppsFolderIcon(context);
            row.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(30)));
            row.setContentDescription("其他应用");
            row.setOnClickListener(v -> {
                if (otherAttached) closeOtherApps();
                else showOtherApps();
            });
            return row;
        }

        private void showOtherApps() {
            if (otherAttached) {
                closeOtherApps();
                return;
            }
            if (!attached) return;
            if (otherPanel == null) {
                otherPanel = new LinearLayout(context);
                otherPanel.setTag("water_sidebar_overlay");
                otherPanel.setOrientation(LinearLayout.VERTICAL);
                otherPanel.setPadding(dp(7), dp(7), dp(7), dp(7));
                otherPanel.setBackground(sidebarBackground(0xee202127, 18));
                otherPanel.setElevation(dp(12));
                otherScrollView = new ScrollView(context);
                otherScrollView.setFillViewport(false);
                otherScrollView.setVerticalScrollBarEnabled(false);
                otherScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
                otherRows = new LinearLayout(context);
                otherRows.setOrientation(LinearLayout.VERTICAL);
                otherScrollView.addView(otherRows, new ScrollView.LayoutParams(-1, -2));
                otherPanel.addView(otherScrollView, new LinearLayout.LayoutParams(-1, -1));
                otherPanel.setOnTouchListener((v, event) -> {
                    if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                        if (containsMainPanelPoint(event.getRawX(), event.getRawY())) return true;
                        dismiss();
                        return true;
                    }
                    return false;
                });
            }
            otherRows.removeAllViews();
            ArrayList<SidebarApp> rest = new ArrayList<>();
            for (int i = Math.min(visibleAppCount, apps.size()); i < apps.size(); i++) {
                rest.add(apps.get(i));
            }
            int pageCount = Math.max(1, (rest.size() + 8) / 9);
            pageHeight = dp(3 * 66);
            for (int page = 0; page < pageCount; page++) {
                LinearLayout pageLayout = new LinearLayout(context);
                pageLayout.setOrientation(LinearLayout.VERTICAL);
                for (int r = 0; r < 3; r++) {
                    LinearLayout line = new LinearLayout(context);
                    line.setGravity(Gravity.CENTER);
                    for (int c = 0; c < 3; c++) {
                        int index = page * 9 + r * 3 + c;
                        LinearLayout cell = new LinearLayout(context);
                        cell.setOrientation(LinearLayout.VERTICAL);
                        cell.setGravity(Gravity.CENTER);
                        if (index < rest.size()) {
                            SidebarApp app = rest.get(index);
                            ImageView image = new ImageView(context);
                            image.setImageDrawable(app.icon);
                            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            cell.addView(image, new LinearLayout.LayoutParams(dp(31), dp(31)));
                            TextView label = new TextView(context);
                            label.setText(app.label);
                            label.setTextSize(9);
                            label.setTextColor(0xfff4f0fa);
                            label.setGravity(Gravity.CENTER);
                            label.setSingleLine(true);
                            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                            cell.addView(label, new LinearLayout.LayoutParams(-1, dp(16)));
                            cell.setContentDescription(app.label);
                            cell.setOnClickListener(v -> launchFullscreen(app));
                        }
                        line.addView(cell, new LinearLayout.LayoutParams(0, dp(66), 1f));
                    }
                    pageLayout.addView(line, new LinearLayout.LayoutParams(-1, dp(66)));
                }
                otherRows.addView(pageLayout, new LinearLayout.LayoutParams(-1, pageHeight));
            }
            otherPanelHeight = Math.min(dp(250), Math.max(dp(132), pageHeight));
            int width = dp(188);
            otherParams = new WindowManager.LayoutParams(
                    width, otherPanelHeight, WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            otherParams.gravity = (left ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
            otherParams.x = dp(58);
            otherParams.y = topOnScreen;
            otherGeneration++;
            try {
                manager.addView(otherPanel, otherParams);
                otherAttached = true;
                otherPanel.setAlpha(0f);
                otherPanel.setScaleX(0.96f);
                otherPanel.setScaleY(0.98f);
                otherPanel.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(190L).setInterpolator(new DecelerateInterpolator()).start();
                otherScrollView.setOnTouchListener(new View.OnTouchListener() {
                    private float downY;
                    @Override public boolean onTouch(View v, MotionEvent event) {
                        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) downY = event.getY();
                        else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                            float delta = event.getY() - downY;
                            if (Math.abs(delta) > dp(36)) {
                                int current = Math.round(otherScrollView.getScrollY() / (float) pageHeight);
                                int next = delta < 0 ? Math.min(pageCount - 1, current + 1)
                                        : Math.max(0, current - 1);
                                otherScrollView.post(() -> otherScrollView.smoothScrollTo(0, next * pageHeight));
                            }
                        }
                        return false;
                    }
                });
            } catch (Throwable error) {
                otherAttached = false;
                Log.w(TAG, "Could not attach other-apps grid", error);
            }
        }

        private void closeOtherApps() {
            if (!otherAttached || otherPanel == null) return;
            final int generation = ++otherGeneration;
            otherPanel.animate().cancel();
            otherPanel.animate().alpha(0f).scaleX(0.97f).scaleY(0.98f)
                    .setDuration(150L).setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (generation != otherGeneration || !otherAttached) return;
                        try {
                            if (otherPanel.getParent() != null) manager.removeViewImmediate(otherPanel);
                        } catch (Throwable error) {
                            Log.w(TAG, "Could not close other-apps grid", error);
                        }
                        otherAttached = false;
                    }).start();
        }

        private boolean isOtherPanelPoint(float rawX, float rawY) {
            if (!otherAttached) return false;
            float width = context.getResources().getDisplayMetrics().widthPixels;
            float leftEdge = left ? dp(58) : width - dp(58) - dp(188);
            return rawX >= leftEdge && rawX <= leftEdge + dp(188)
                    && rawY >= topOnScreen && rawY <= topOnScreen + otherPanelHeight;
        }

        private boolean containsMainPanelPoint(float rawX, float rawY) {
            if (!attached) return false;
            float width = context.getResources().getDisplayMetrics().widthPixels;
            float leftEdge = left ? 0f : width - dp(58);
            return rawX >= leftEdge && rawX <= leftEdge + dp(58)
                    && rawY >= topOnScreen && rawY <= topOnScreen + panelHeight;
        }

        private void loadRecentApps() {
            try {
                ActivityManager activityManager =
                        (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                java.util.Map<String, Integer> backgroundOrder = new java.util.LinkedHashMap<>();
                if (activityManager != null) {
                    try {
                        List<ActivityManager.RunningTaskInfo> running =
                                activityManager.getRunningTasks(64);
                        boolean launcherIsTop = false;
                        if (running != null && !running.isEmpty()) {
                            ActivityManager.RunningTaskInfo top = running.get(0);
                            ComponentName topComponent = top.topActivity != null
                                    ? top.topActivity : top.baseActivity;
                            launcherIsTop = topComponent != null
                                    && "com.android.launcher3".equals(topComponent.getPackageName());
                        }
                        boolean skippedForegroundApp = launcherIsTop;
                        int recentRank = 0;
                        if (running != null) for (ActivityManager.RunningTaskInfo task : running) {
                            ComponentName component = task.topActivity != null
                                    ? task.topActivity : task.baseActivity;
                            if (component == null) continue;
                            String pkg = component.getPackageName();
                            if (pkg == null || pkg.equals(MODULE)
                                    || pkg.equals("com.android.systemui")
                                    || pkg.equals("com.android.launcher3")) continue;
                            if (!skippedForegroundApp) {
                                skippedForegroundApp = true;
                                continue;
                            }
                            if (!backgroundOrder.containsKey(pkg)) {
                                backgroundOrder.put(pkg, recentRank++);
                            }
                        }
                    } catch (Throwable runningError) {
                        Log.w(TAG, "Background task priority unavailable", runningError);
                    }
                }

                Set<String> notifiedPackages = new java.util.HashSet<>();
                try {
                    android.app.NotificationManager notificationManager =
                            (android.app.NotificationManager) context.getSystemService(
                                    Context.NOTIFICATION_SERVICE);
                    if (notificationManager != null) {
                        android.service.notification.StatusBarNotification[] active =
                                notificationManager.getActiveNotifications();
                        if (active != null) {
                            for (android.service.notification.StatusBarNotification item : active) {
                                if (item != null && item.getPackageName() != null) {
                                    notifiedPackages.add(item.getPackageName());
                                }
                            }
                        }
                    }
                } catch (Throwable notificationError) {
                    Log.i(TAG, "Notification priority unavailable", notificationError);
                }

                ArrayList<SidebarApp> backgroundApps = new ArrayList<>();
                ArrayList<SidebarApp> frequentApps = new ArrayList<>();
                ArrayList<SidebarApp> notifiedApps = new ArrayList<>();
                ArrayList<SidebarApp> ordinaryApps = new ArrayList<>();
                Set<String> seen = new java.util.HashSet<>();
                Intent launcherQuery = new Intent(Intent.ACTION_MAIN);
                launcherQuery.addCategory(Intent.CATEGORY_LAUNCHER);
                List<android.content.pm.ResolveInfo> launchables =
                        packageManager.queryIntentActivities(launcherQuery, 0);
                for (android.content.pm.ResolveInfo info : launchables) {
                    if (info == null || info.activityInfo == null) continue;
                    String packageName = info.activityInfo.packageName;
                    if (packageName == null || packageName.equals(MODULE)
                            || packageName.equals("com.android.systemui")
                            || packageName.equals("com.android.launcher3")
                            || !seen.add(packageName)) continue;
                    // Build an explicit Android-11 launcher intent from the exact
                    // ResolveInfo entry. getLaunchIntentForPackage() can return null or
                    // a different activity on ROMs with multiple launcher aliases.
                    Intent launch = new Intent(Intent.ACTION_MAIN);
                    launch.addCategory(Intent.CATEGORY_LAUNCHER);
                    launch.setComponent(new ComponentName(packageName, info.activityInfo.name));
                    launch.setPackage(packageName);
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    try {
                        Drawable icon = packageManager.getApplicationIcon(packageName);
                        CharSequence appLabel = info.loadLabel(packageManager);
                        String label = appLabel == null ? packageName : appLabel.toString();
                        int clicks = remotePrefs == null ? 0
                                : remotePrefs.getInt("sidebar_clicks_" + packageName, 0);
                        SidebarApp app = new SidebarApp(packageName, label, icon, launch,
                                clicks, notifiedPackages.contains(packageName));
                        if (backgroundOrder.containsKey(packageName)) backgroundApps.add(app);
                        else if (clicks > 0) frequentApps.add(app);
                        else if (app.hasNotification) notifiedApps.add(app);
                        else ordinaryApps.add(app);
                    } catch (PackageManager.NameNotFoundException ignored) { }
                }
                java.util.Comparator<SidebarApp> byLabel =
                        (a, b) -> a.label.compareToIgnoreCase(b.label);
                java.util.Collections.sort(backgroundApps, (a, b) ->
                        Integer.compare(backgroundOrder.containsKey(a.packageName)
                                        ? backgroundOrder.get(a.packageName) : Integer.MAX_VALUE,
                                backgroundOrder.containsKey(b.packageName)
                                        ? backgroundOrder.get(b.packageName) : Integer.MAX_VALUE));
                java.util.Collections.sort(frequentApps, (a, b) -> {
                    int byCount = Integer.compare(b.clickCount, a.clickCount);
                    return byCount != 0 ? byCount : byLabel.compare(a, b);
                });
                java.util.Collections.sort(notifiedApps, byLabel);
                java.util.Collections.sort(ordinaryApps, byLabel);
                apps.addAll(backgroundApps);
                apps.addAll(frequentApps);
                apps.addAll(notifiedApps);
                apps.addAll(ordinaryApps);
                Log.i(TAG, "Sidebar app list: all=" + apps.size()
                        + ", background=" + backgroundApps.size()
                        + ", frequent=" + frequentApps.size()
                        + ", notified=" + notifiedApps.size()
                        + ", ordinary=" + ordinaryApps.size());
            } catch (Throwable error) {
                Log.w(TAG, "Could not build full app list for gesture sidebar", error);
            }
        }

        boolean containsRawPoint(float rawX, float rawY) {
            return containsMainPanelPoint(rawX, rawY) || isOtherPanelPoint(rawX, rawY);
        }

        void selectAt(float rawX, float rawY) {
            if (!containsMainPanelPoint(rawX, rawY) || apps.isEmpty()) return;
            if (lastTouchY >= 0f) {
                scrollView.scrollBy(0, Math.round(rawY - lastTouchY));
            }
            lastTouchY = rawY;
            float localY = rawY - topOnScreen + scrollView.getScrollY();
            int index = (int) ((localY - dp(3)) / Math.max(1, rowHeight));
            if (index < 0 || index >= Math.min(visibleAppCount, apps.size())) index = -1;
            selected = index;
        }

        void finishGestureAt(float rawX, float rawY) {
            // Releasing over empty space deliberately leaves the rail open.
            if (!containsMainPanelPoint(rawX, rawY)) return;
            float localY = rawY - topOnScreen - dp(3) + scrollView.getScrollY();
            int index = (int) (localY / Math.max(1, rowHeight));
            if (index >= 0 && index < Math.min(visibleAppCount, apps.size())) {
                launchFullscreen(apps.get(index));
            }
            // Folder and blank space remain open; the folder is activated by a tap.
        }

        private void launchFullscreen(SidebarApp app) {
            if (app == null || app.intent == null || app.intent.getComponent() == null) return;
            final Intent launch = new Intent(app.intent);
            launch.setAction(Intent.ACTION_MAIN);
            launch.addCategory(Intent.CATEGORY_LAUNCHER);
            launch.setComponent(new ComponentName(app.packageName,
                    app.intent.getComponent().getClassName()));
            launch.setPackage(app.packageName);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            // Remove SystemUI-owned windows before starting an explicit launcher activity.
            dismiss();
            Handler handler = mainHandler != null ? mainHandler : new Handler(Looper.getMainLooper());
            handler.postDelayed(() -> {
                Throwable launchError = null;
                try {
                    context.startActivity(launch);
                    recordSidebarLaunch(app);
                    Log.i(TAG, "Sidebar launch accepted: " + launch.getComponent());
                    return;
                } catch (Throwable error) {
                    launchError = error;
                    Log.w(TAG, "Direct explicit launch failed; trying PendingIntent: "
                            + launch.getComponent(), error);
                }
                try {
                    android.app.PendingIntent pending = android.app.PendingIntent.getActivity(
                            context, app.packageName.hashCode(), launch,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                    | android.app.PendingIntent.FLAG_IMMUTABLE);
                    pending.send();
                    recordSidebarLaunch(app);
                    Log.i(TAG, "Sidebar PendingIntent launch accepted: " + launch.getComponent());
                    return;
                } catch (Throwable pendingError) {
                    if (launchError != null) pendingError.addSuppressed(launchError);
                    Log.e(TAG, "Both launch paths failed for " + launch.getComponent(), pendingError);
                    try {
                        Toast.makeText(context, "无法打开：" + app.label + "（"
                                + pendingError.getClass().getSimpleName() + "）",
                                Toast.LENGTH_LONG).show();
                    } catch (Throwable toastError) {
                        Log.w(TAG, "Could not show app launch error", toastError);
                    }
                }
            }, 48L);
        }

        private void recordSidebarLaunch(SidebarApp app) {
            try {
                if (remotePrefs == null || app == null) return;
                String key = "sidebar_clicks_" + app.packageName;
                int oldCount = remotePrefs.getInt(key, 0);
                remotePrefs.edit().putInt(key, Math.min(1000000, oldCount + 1)).apply();
            } catch (Throwable error) {
                Log.w(TAG, "Could not persist sidebar launch count for "
                        + (app == null ? "unknown" : app.packageName), error);
            }
        }

        boolean isAttached() {
            return attached && panel.getParent() != null;
        }

        void dismissAnimated() {
            if (otherAttached) closeOtherApps();
            if (!attached || dismissing) return;
            final int generation = panelGeneration;
            dismissing = true;
            panel.animate().cancel();
            for (int i = 0; i < rows.getChildCount(); i++) {
                rows.getChildAt(i).animate().cancel();
            }
            panel.animate().alpha(0f).scaleX(0.96f).scaleY(0.98f)
                    .translationX(left ? -dp(12) : dp(12))
                    .setDuration(180L).setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (generation != panelGeneration || !dismissing) return;
                        try {
                            if (panel.getParent() != null) manager.removeViewImmediate(panel);
                        } catch (Throwable error) {
                            Log.w(TAG, "Could not remove dismissed sidebar", error);
                        }
                        attached = false;
                        dismissing = false;
                    }).start();
        }

        void dismiss() {
            // Invalidate pending animation callbacks before removing either window.
            panelGeneration++;
            otherGeneration++;
            if (otherPanel != null) {
                try {
                    otherPanel.animate().cancel();
                    if (otherPanel.getParent() != null) manager.removeViewImmediate(otherPanel);
                } catch (Throwable error) {
                    Log.w(TAG, "Immediate grid cleanup failed", error);
                }
            }
            otherAttached = false;
            if (panel != null) {
                try {
                    panel.animate().cancel();
                    for (int i = 0; i < rows.getChildCount(); i++) {
                        rows.getChildAt(i).animate().cancel();
                    }
                    if (folderRow != null) folderRow.animate().cancel();
                    if (panel.getParent() != null) manager.removeViewImmediate(panel);
                } catch (Throwable error) {
                    Log.w(TAG, "Immediate sidebar cleanup failed", error);
                }
            }
            attached = false;
            dismissing = false;
            lastTouchY = -1f;
            selected = -1;
        }

        private static final class SidebarApp {
            final String packageName;
            final String label;
            final Drawable icon;
            final Intent intent;
            final int clickCount;
            final boolean hasNotification;
            SidebarApp(String packageName, String label, Drawable icon, Intent intent,
                       int clickCount, boolean hasNotification) {
                this.packageName = packageName;
                this.label = label;
                this.icon = icon;
                this.intent = intent;
                this.clickCount = clickCount;
                this.hasNotification = hasNotification;
            }
        }

        private final class AppsFolderIcon extends View {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            AppsFolderIcon(Context context) { super(context); }
            @Override protected void onDraw(Canvas canvas) {
                float size = Math.min(getWidth(), getHeight()) * 0.82f;
                float cell = size * 0.38f;
                float gap = size * 0.12f;
                float startX = (getWidth() - (cell * 2 + gap)) / 2f;
                float startY = (getHeight() - (cell * 2 + gap)) / 2f;
                paint.setColor(0xffe7e0ef);
                paint.setStyle(Paint.Style.FILL);
                for (int y = 0; y < 2; y++) {
                    for (int x = 0; x < 2; x++) {
                        float l = startX + x * (cell + gap);
                        float t = startY + y * (cell + gap);
                        canvas.drawRoundRect(l, t, l + cell, t + cell, cell * 0.24f,
                                cell * 0.24f, paint);
                    }
                }
            }
        }
    }

    /**
     * Sidebar windows are owned by this module. Their children are added one by one
     * while the edge gesture is being handled; sending every insertion through the
     * generic SystemUI tree scanner repeatedly walks the growing app grid on the
     * SystemUI main thread and can cause an input-dispatch ANR. Keep those windows
     * out of the generic styling traversal.
     */
    private static boolean isSidebarOverlayView(View view) {
        View current = view;
        for (int depth = 0; current != null && depth < 20; depth++) {
            if ("water_sidebar_overlay".equals(current.getTag())) return true;
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /**
     * 2.4.22: per-icon status-bar tinting.
     *
     * 2.4.21 hooked only DarkIconDispatcher.getTint(Rect, View, int), a single
     * static overload that on this ROM is used only by the LTE/mobile view --
     * hence the "only LTE changed colour" report. Every status-bar icon actually
     * receives its colour through DarkReceiver.onDarkChanged(Rect, float, int tint).
     * We now hook that callback on each known icon view class, classify the actual
     * view object by class name, and swap the tint argument for that category's
     * colour:
     *   - battery -> battery colour (static or dynamic by charge level)
     *   - mobile / wifi / clock / notification -> their own fixed colour
     * Categories are independent with their own on/off switches; unknown icon
     * classes are left untouched. As a safety net we still hook every getTint
     * overload that carries a View and classify by that view too. With the master
     * switch off every hook returns the untouched original colour.
     */
    private static final String[] STATUS_ICON_VIEW_CLASSES = {
            "com.android.systemui.battery.BatteryMeterView",
            "com.android.systemui.statusbar.BatteryMeterView",
            "com.android.systemui.statusbar.StatusBarMobileView",
            "com.android.systemui.statusbar.StatusBarWifiView",
            "com.android.systemui.statusbar.StatusBarIconView",
            "com.android.systemui.statusbar.policy.Clock",
            "com.android.systemui.statusbar.views.Clock",
            "com.android.systemui.statusbar.phone.StatusBarIconView"
    };

    private void hookStatusBarIconTint(ClassLoader loader) {
        int hooked = 0;
        // (1) Reliable entry point: each icon view's onDarkChanged callback.
        java.util.Set<Method> hookedMethods = new java.util.LinkedHashSet<>();
        for (String className : STATUS_ICON_VIEW_CLASSES) {
            try {
                Class<?> type = loader.loadClass(className);
                for (Method method : type.getMethods()) {
                    if (!"onDarkChanged".equals(method.getName())) continue;
                    Class<?>[] p = method.getParameterTypes();
                    // ROMs differ: onDarkChanged(Rect,float,int) in AOSP, but some
                    // add extra args. Find the LAST int/Integer parameter as the tint.
                    int tintIndex = -1;
                    for (int i = 0; i < p.length; i++) {
                        if (p[i] == int.class || p[i] == Integer.class) tintIndex = i;
                    }
                    if (tintIndex < 0) continue;
                    if (!hookedMethods.add(method)) continue;
                    final int tintPos = tintIndex;
                    try {
                        method.setAccessible(true);
                        hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    try {
                                        Object self = chain.getThisObject();
                                        String cat = self == null ? null
                                                : classifyStatusIcon(self.getClass().getName());
                                        Integer tint = computeIconTintForCategory(cat);
                                        if (tint == null) return chain.proceed();
                                        Object[] args = chain.getArgs().toArray();
                                        if (tintPos >= args.length) return chain.proceed();
                                        args[tintPos] = tint;
                                        return chain.proceed(args);
                                    } catch (Throwable ignored) {
                                        return chain.proceed();
                                    }
                                });
                        hooked++;
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) {
                // Class name varies by ROM; other candidates still apply.
            }
        }
        // (2) Safety net: any static getTint overload that carries a View.
        String[] dispatcherNames = {
                "com.android.systemui.plugins.DarkIconDispatcher",
                "com.android.systemui.statusbar.policy.DarkIconDispatcher"
        };
        for (String className : dispatcherNames) {
            try {
                Class<?> type = loader.loadClass(className);
                for (Method method : type.getDeclaredMethods()) {
                    if (!"getTint".equals(method.getName())) continue;
                    if (!java.lang.reflect.Modifier.isStatic(method.getModifiers())) continue;
                    Class<?> ret = method.getReturnType();
                    if (ret != int.class && ret != Integer.class) continue;
                    Class<?>[] params = method.getParameterTypes();
                    boolean hasView = false;
                    for (Class<?> p : params) if (View.class.isAssignableFrom(p)) { hasView = true; break; }
                    if (!hasView) continue;
                    try {
                        method.setAccessible(true);
                        hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    Object raw = chain.proceed();
                                    try {
                                        String category = null;
                                        for (Object a : chain.getArgs()) {
                                            if (a instanceof View) {
                                                category = classifyStatusIcon(a.getClass().getName());
                                                break;
                                            }
                                        }
                                        Integer tint = category == null ? null
                                                : computeIconTintForCategory(category);
                                        return tint == null ? raw : tint;
                                    } catch (Throwable ignored) {
                                        return raw;
                                    }
                                });
                        hooked++;
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
        }
        installedHooks += hooked;
        LockscreenDiag.record(remotePrefs,
                "statusbar icon tint: onDarkChanged + getTint hooks=" + hooked);
        Log.i(TAG, "Statusbar icon tint hooks installed=" + hooked);
    }

    /**
     * System-native fake 5G (Android 11+). AOSP SystemUI's MobileSignalController
     * picks the status-bar icon from TelephonyDisplayInfo: getIconKey() checks
     * getOverrideNetworkType(); OVERRIDE_NETWORK_TYPE_NR_NSA (3) maps to the
     * stock "5G" key -> TelephonyIcons.NR_5G, and NR_NSA_MMWAVE (4) -> "5G_Plus".
     * By returning those values we make SystemUI draw its OWN 5G icon (glyph,
     * colour, content-description and animation), independent of whether the
     * modem/radio actually supports NR. Two independent hooks are installed:
     *   (1) the framework getter TelephonyDisplayInfo.getOverrideNetworkType();
     *   (2) the SystemUI MobileSignalController.getIconKey() as a ROM-agnostic
     *       fallback (older / vendor SystemUI may copy the display info).
     * Everything is guarded by fakeNrSystemMode: 0 = pass through untouched.
     */
    private void hookFakeNrSystem(ClassLoader loader) {
        int hooked = 0;
        // (1) Framework getter. Use Class.forName via the SystemUI loader so the
        // boot classloader's android.telephony class is resolved in this process.
        try {
            Class<?> tdi = Class.forName("android.telephony.TelephonyDisplayInfo", false, loader);
            for (Method method : tdi.getDeclaredMethods()) {
                if (!"getOverrideNetworkType".equals(method.getName())) continue;
                if (method.getParameterTypes().length != 0) continue;
                if (method.getReturnType() != int.class) continue;
                try {
                    method.setAccessible(true);
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                int mode = fakeNrSystemMode;
                                if (mode == 0) return chain.proceed();
                                return mode == 4 ? 4 : 3;
                            });
                    hooked++;
                } catch (Throwable ignored) { }
            }
        } catch (Throwable error) {
            Log.w(TAG, "fake NR system getter hook unavailable", error);
        }
        // (2) SystemUI fallback: some ROMs re-implement getIconKey / ignore the
        // display-info getter, so force the icon key directly as well.
        String[] controllers = {
                "com.android.systemui.statusbar.policy.MobileSignalController",
                "com.android.systemui.statusbar.policy.mobile.MobileSignalController"
        };
        for (String className : controllers) {
            try {
                Class<?> type = loader.loadClass(className);
                for (Method method : type.getDeclaredMethods()) {
                    if (!"getIconKey".equals(method.getName())) continue;
                    if (method.getParameterTypes().length != 0) continue;
                    if (method.getReturnType() != String.class) continue;
                    try {
                        method.setAccessible(true);
                        hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    int mode = fakeNrSystemMode;
                                    if (mode == 0) return chain.proceed();
                                    return mode == 4 ? "5G_Plus" : "5G";
                                });
                        hooked++;
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
        }
        installedHooks += hooked;
        LockscreenDiag.record(remotePrefs, "fake 5G/NR system hooks=" + hooked);
        Log.i(TAG, "Fake NR system hooks installed=" + hooked);
    }

    /**
     * 2.4.24: fake 5G/NR network-type label.
     *
     * Hook TextView.setText overloads that take a CharSequence and, only on
     * views that live inside a mobile/signal view, rewrite the carrier text
     * (LTE / LTE+ / 4G / 4G+) into the configured label (5G / NR / custom).
     * A volatile master switch keeps the hot setText path cheap when off, and
     * an optional colour can be applied to the rewritten text independently of
     * the general icon-tint feature.
     */
    private void hookFakeNrLabel(ClassLoader loader) {
        int hooked = 0;
        try {
            java.util.Set<Method> seen = new java.util.LinkedHashSet<>();
            for (Method method : android.widget.TextView.class.getDeclaredMethods()) {
                if (!"setText".equals(method.getName())) continue;
                Class<?>[] params = method.getParameterTypes();
                if (params.length < 1 || params[0] != CharSequence.class) continue;
                if (params.length > 2) continue;
                if (!seen.add(method)) continue;
                try {
                    method.setAccessible(true);
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                try {
                                    if (!fakeNrEnabled) return chain.proceed();
                                    TextView view = (TextView) chain.getThisObject();
                                    Object[] args = chain.getArgs().toArray();
                                    Object raw = args.length > 0 ? args[0] : null;
                                    if (!(raw instanceof CharSequence)) return chain.proceed();
                                    String mapped = mapFakeNrLabel(raw.toString());
                                    if (mapped == null) return chain.proceed();
                                    if (!isNetworkTypeView(view)) return chain.proceed();
                                    args[0] = mapped;
                                    Object result = chain.proceed(args);
                                    if (fakeNrColorEnabled) {
                                        try { view.setTextColor(fakeNrColor); } catch (Throwable ignored) { }
                                    }
                                    return result;
                                } catch (Throwable ignored) {
                                    return chain.proceed();
                                }
                            });
                    hooked++;
                } catch (Throwable ignored) { }
            }
        } catch (Throwable error) {
            Log.w(TAG, "fake NR label hook unavailable", error);
        }
        installedHooks += hooked;
        LockscreenDiag.record(remotePrefs, "fake 5G/NR label hooks=" + hooked);
        Log.i(TAG, "Fake NR label hooks installed=" + hooked);
    }

    /** True when the view is inside a mobile / signal status-bar icon. */
    private static boolean isNetworkTypeView(View view) {
        View current = view;
        for (int depth = 0; current != null && depth < 8; depth++) {
            String name = current.getClass().getName();
            if (name.contains("Mobile") || name.contains("Signal")) return true;
            android.view.ViewParent parent = current.getParent();
            if (!(parent instanceof View)) break;
            current = (View) parent;
        }
        return false;
    }

    /** Return the fake label when the text is a carrier type we should rewrite. */
    private static String mapFakeNrLabel(String text) {
        if (text == null) return null;
        String t = text.trim().toUpperCase(java.util.Locale.ROOT);
        boolean lte = fakeNrMatchLte && (t.equals("LTE") || t.equals("LTE+")
                || t.equals("LTE-A") || t.equals("4G+"));
        boolean g4 = fakeNrMatch4g && t.equals("4G");
        if (!lte && !g4) return null;
        String label = fakeNrLabel;
        return (label == null || label.length() == 0) ? "5G" : label;
    }

    /** Refresh cached fake-network settings from remote preferences. */
    private static void refreshFakeNrCache() {
        android.content.SharedPreferences prefs = remotePrefs;
        if (prefs == null) return;
        fakeNrEnabled = prefs.getBoolean("fake_nr_enabled", false);
        fakeNrMatchLte = prefs.getBoolean("fake_nr_match_lte", true);
        fakeNrMatch4g = prefs.getBoolean("fake_nr_match_4g", true);
        fakeNrLabel = prefs.getString("fake_nr_label", "5G");
        fakeNrColorEnabled = prefs.getBoolean("fake_nr_color_enabled", false);
        fakeNrColor = parseColorSafe(prefs.getString("fake_nr_color", "#FFFFFFFF"));
        fakeNrSystemMode = prefs.getInt("fake_nr_system_mode", 0);
    }

    /** Map a SystemUI view class name to a tint category, or null to leave it alone. */
    private static String classifyStatusIcon(String cls) {
        if (cls == null) return null;
        if (cls.contains("BatteryMeter") || cls.contains("BatteryView")
                || cls.contains("battery.Battery")) return "battery";
        if (cls.contains("Mobile") || cls.contains("Signal")) return "mobile";
        if (cls.contains("Wifi") || cls.contains("WIFI")) return "wifi";
        if (cls.contains("Clock")) return "clock";
        if (cls.contains("StatusBarIconView")) return "notification";
        return null;
    }

    /** Per-category tint. Battery reuses the dynamic-by-level logic; others are fixed. */
    private static Integer computeIconTintForCategory(String category) {
        android.content.SharedPreferences prefs = remotePrefs;
        if (prefs == null || category == null
                || !prefs.getBoolean("statusbar_icon_tint_enabled", false)) return null;
        try {
            if ("battery".equals(category)) return computeStatusBarIconTint();
            if (!prefs.getBoolean("statusbar_icon_tint_" + category + "_enabled", false)) return null;
            return parseColorSafe(prefs.getString(
                    "statusbar_icon_tint_" + category + "_color", "#FFFFFFFF"));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Battery icon colour: static, or dynamic by charge level (low/mid/high +
     * HSV interpolation, optional charging colour). Only used for the battery
     * category; other icon categories have independent fixed colours.
     */
    private static Integer computeStatusBarIconTint() {
        android.content.SharedPreferences prefs = remotePrefs;
        if (prefs == null || !prefs.getBoolean("statusbar_icon_tint_enabled", false)) return null;
        try {
            boolean dynamic = prefs.getBoolean("statusbar_icon_tint_dynamic", false);
            if (!dynamic) {
                return parseColorSafe(prefs.getString("statusbar_icon_tint_color", "#FFFFFFFF"));
            }
            int chargeColor = parseColorSafe(
                    prefs.getString("statusbar_icon_tint_charging_color", "#FF4CAF50"));
            if (statusBarBatteryCharging
                    && !prefs.getBoolean("statusbar_icon_tint_charge_follows", false)) {
                return chargeColor;
            }
            int level = statusBarBatteryLevel;
            if (level < 0) level = readBatteryLevelNow();
            int low = parseColorSafe(prefs.getString("statusbar_icon_tint_low_color", "#FFF44336"));
            int mid = parseColorSafe(prefs.getString("statusbar_icon_tint_mid_color", "#FFFFC107"));
            int high = parseColorSafe(prefs.getString("statusbar_icon_tint_high_color", "#FF4CAF50"));
            int lowAt = prefs.getInt("statusbar_icon_tint_low_at", 20);
            int highAt = prefs.getInt("statusbar_icon_tint_high_at", 80);
            boolean smooth = prefs.getBoolean("statusbar_icon_tint_smooth", true);
            if (!smooth) return level <= lowAt ? low : (level < highAt ? mid : high);
            // Midpoint ramp (same as the lockscreen battery tile 2.4.16): no dead
            // zone at either end, every 1% step is visible, both sliders matter.
            float midPoint = Math.max(1f, Math.min(99f, (lowAt + highAt) / 2f));
            float t = level <= midPoint ? (level / midPoint) * 0.5f
                    : 0.5f + ((level - midPoint) / Math.max(1f, 100f - midPoint)) * 0.5f;
            t = Math.max(0f, Math.min(1f, t));
            return t <= 0.5f ? lerpHsv(low, mid, t * 2f) : lerpHsv(mid, high, (t - 0.5f) * 2f);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int parseColorSafe(String value) {
        try { return android.graphics.Color.parseColor(value); }
        catch (Throwable ignored) { return 0xFFFFFFFF; }
    }

    /** HSV interpolation keeps saturated colours (no muddy grey mid-transition). */
    private static int lerpHsv(int a, int b, float t) {
        float[] ha = new float[3], hb = new float[3];
        android.graphics.Color.colorToHSV(a, ha);
        android.graphics.Color.colorToHSV(b, hb);
        float dh = hb[0] - ha[0];
        if (dh > 180f) dh -= 360f; else if (dh < -180f) dh += 360f;
        float h = (ha[0] + dh * t) % 360f;
        if (h < 0) h += 360f;
        float[] hsv = {h, ha[1] + (hb[1] - ha[1]) * t, ha[2] + (hb[2] - ha[2]) * t};
        int rgb = android.graphics.Color.HSVToColor(hsv);
        int aa = Math.round(((a >>> 24) & 0xFF)
                + (((b >>> 24) & 0xFF) - ((a >>> 24) & 0xFF)) * t);
        return (aa << 24) | (rgb & 0x00FFFFFF);
    }

    private static void registerStatusBarBatteryReceiver(Context context) {
        if (context == null || statusBarBatteryReceiver != null) return;
        synchronized (FingerprintFxEntry.class) {
            if (statusBarBatteryReceiver != null) return;
            try {
                android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context c, android.content.Intent intent) {
                        applyBatteryIntent(intent);
                    }
                };
                android.content.Intent sticky = context.registerReceiver(receiver,
                        new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                if (sticky != null) applyBatteryIntent(sticky);
                statusBarBatteryReceiver = receiver;
            } catch (Throwable error) {
                Log.w(TAG, "Statusbar battery receiver unavailable", error);
            }
        }
    }

    /**
     * 2.4.24: colour ONLY the battery circle drawable (the round meter / bolt),
     * never the sibling percentage TextView. Standard SystemUI builds a battery
     * meter from an ImageView (the drawn circle) plus a separate TextView (the
     * percent). Recolouring the whole view tinted the number too; here we walk
     * the battery container and set a PorterDuff filter on each image drawable,
     * leaving every TextView untouched. Charging uses the charging colour
     * (default yellow); otherwise the normal battery colour logic applies.
     */
    private static void applyBatteryCircleTint(View view, android.content.SharedPreferences prefs) {
        if (view == null || prefs == null) return;
        boolean batteryMeter = hasViewType(view, "BatteryMeter")
                || hasViewType(view, "BatteryView")
                || hasViewType(view, "battery.Battery");
        if (!batteryMeter) return;
        boolean enabled = prefs.getBoolean("statusbar_icon_tint_enabled", false);
        Integer tint = enabled ? computeStatusBarIconTint() : null;
        ArrayList<View> q = new ArrayList<>();
        q.add(view);
        for (int i = 0; i < q.size() && i < 24; i++) {
            View cur = q.get(i);
            if (cur instanceof ImageView) {
                android.graphics.drawable.Drawable dr = ((ImageView) cur).getDrawable();
                if (dr != null) {
                    if (tint == null) {
                        android.graphics.PorterDuffColorFilter orig = originalBatteryCircleFilters.get(dr);
                        if (orig != null) dr.setColorFilter(orig);
                    } else {
                        if (!originalBatteryCircleFilters.containsKey(dr)) {
                            android.graphics.ColorFilter cf = dr.getColorFilter();
                            originalBatteryCircleFilters.put(dr,
                                    cf instanceof android.graphics.PorterDuffColorFilter
                                            ? (android.graphics.PorterDuffColorFilter) cf : null);
                        }
                        dr.setColorFilter(new android.graphics.PorterDuffColorFilter(
                                tint, android.graphics.PorterDuff.Mode.SRC_IN));
                    }
                }
            }
            // Deliberately do NOT touch TextView children (the percentage number).
            if (cur instanceof android.view.ViewGroup) {
                android.view.ViewGroup g = (android.view.ViewGroup) cur;
                for (int c = 0; c < g.getChildCount(); c++) q.add(g.getChildAt(c));
            }
        }
    }

    /** Force a re-scan of all observed SystemUI roots so battery tint updates now. */
    private static void refreshBatteryCircleTints() {
        android.content.SharedPreferences prefs = remotePrefs;
        if (prefs == null || !prefs.getBoolean("statusbar_icon_tint_enabled", false)) return;
        ArrayList<View> roots;
        synchronized (observedSystemUiRoots) {
            roots = new ArrayList<>(observedSystemUiRoots.keySet());
        }
        for (View root : roots) {
            if (root != null) scheduleSystemUiCustomization(root);
        }
    }

    private static void applyBatteryIntent(android.content.Intent intent) {
        if (intent == null) return;
        try {
            int level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                statusBarBatteryLevel = Math.round(level * 100f / scale);
            }
            int plugged = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0);
            statusBarBatteryCharging = plugged != 0;
        } catch (Throwable ignored) { }
        // Charging state may have flipped: redraw battery circle tint now.
        refreshBatteryCircleTints();
    }

    private static int readBatteryLevelNow() {
        try {
            if (appContext == null) return 50;
            android.os.BatteryManager bm = (android.os.BatteryManager)
                    appContext.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return 50;
            int q = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return (q >= 0 && q <= 100) ? q : 50;
        } catch (Throwable ignored) {
            return 50;
        }
    }

    private void hookSystemUiCustomization(ClassLoader loader) {
        try {
            Method addView = android.view.ViewGroup.class.getDeclaredMethod(
                    "addView", View.class, int.class, android.view.ViewGroup.LayoutParams.class);
            addView.setAccessible(true);
            hook(addView).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object child = chain.getArg(0);
                        if (child instanceof View && !isSidebarOverlayView((View) child)
                                && !isWidgetComposerView((View) child)) {
                            ensureDiagnosticsBootstrapped(((View) child).getContext());
                            // Never traverse a SystemUI hierarchy inside addView itself.
                            // Queue one scan per root so bursts of child insertions coalesce.
                            scheduleSystemUiCustomization((View) child);
                        }
                        return result;
                    });
            // Some SystemUI surfaces (dialogs, overlays) are added straight to
            // WindowManagerGlobal and never pass through a ViewGroup.addView
            // subtree, so observe that path too for the remaining hooks.
            Class<?> wmg = loader.loadClass("android.view.WindowManagerGlobal");
            int windowHooks = 0;
            for (Method method : wmg.getDeclaredMethods()) {
                if (!"addView".equals(method.getName()) || method.getParameterTypes().length < 2
                        || !View.class.isAssignableFrom(method.getParameterTypes()[0])) continue;
                method.setAccessible(true);
                hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object result = chain.proceed();
                            Object root = chain.getArg(0);
                            if (root instanceof View && !isSidebarOverlayView((View) root)
                                    && !isWidgetComposerView((View) root)) {
                                ensureDiagnosticsBootstrapped(((View) root).getContext());
                                scheduleSystemUiCustomization((View) root);
                            }
                            return result;
                        });
                windowHooks++;
            }
            Log.i(TAG, "SystemUI addView hooks installed; windowAddView=" + windowHooks);
        } catch (Throwable error) {
            Log.w(TAG, "SystemUI view styling hook unavailable", error);
        }
    }

    /**
     * Observe the SystemUI media pipeline after it updates its active session.
     * The island reads the existing MediaMetadata/MediaController; it does not
     * register a second notification listener or request notification access.
     */
    private void hookSuperIslandMedia(ClassLoader loader) {
        try {
            Class<?> manager = loader.loadClass(
                    "com.android.systemui.statusbar.NotificationMediaManager");
            int count = 0;
            for (Method method : manager.getDeclaredMethods()) {
                String name = method.getName();
                if (!"dispatchUpdateMediaMetaData".equals(name)
                        && !"findAndUpdateMediaNotifications".equals(name)
                        && !"onNotificationRemoved".equals(name)
                        && !"clearCurrentMediaNotification".equals(name)) continue;
                method.setAccessible(true);
                hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object owner = chain.getThisObject();
                            Object result = chain.proceed();
                            Handler handler = mainHandler;
                            Runnable update = () -> updateSuperIsland(owner);
                            if (handler != null) handler.post(update);
                            else update.run();
                            return result;
                        });
                count++;
            }
            Log.i(TAG, "Super Island media hooks installed=" + count);
        } catch (Throwable error) {
            Log.w(TAG, "Super Island media hook unavailable", error);
        }
    }

    private void hookSuperIslandNotifications(ClassLoader loader) {
        String[] candidates = new String[]{
                "com.android.systemui.statusbar.notification.NotificationEntryManager",
                "com.android.systemui.statusbar.notification.collection.NotificationEntryManager"
        };
        for (String className : candidates) {
            try {
                Class<?> type = loader.loadClass(className);
                int count = 0;
                for (Method method : type.getDeclaredMethods()) {
                    String name = method.getName();
                    if (!"addNotification".equals(name) && !"updateNotification".equals(name)
                            && !"removeNotification".equals(name)
                            && !"removeNotificationInternal".equals(name)) continue;
                    method.setAccessible(true);
                    hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                List<Object> args = chain.getArgs();
                                Object result = chain.proceed();
                                Handler handler = mainHandler;
                                Runnable update = () -> {
                                    if (name.startsWith("remove")) {
                                        if (superIslandOverlay != null) superIslandOverlay.clearNotification();
                                    } else {
                                        for (Object arg : args) {
                                            android.service.notification.StatusBarNotification sbn =
                                                    findStatusBarNotification(arg);
                                            if (sbn != null) {
                                                showSuperIslandNotification(sbn);
                                                break;
                                            }
                                        }
                                    }
                                };
                                if (handler != null) handler.post(update); else update.run();
                                return result;
                            });
                    count++;
                }
                if (count > 0) {
                    Log.i(TAG, "Super Island notification hooks installed=" + count
                            + " on " + className);
                    return;
                }
            } catch (Throwable error) {
                Log.w(TAG, "Notification manager hook unavailable: " + className, error);
            }
        }
        Log.w(TAG, "No compatible NotificationEntryManager hook found");
    }

    private static android.service.notification.StatusBarNotification
            findStatusBarNotification(Object candidate) {
        if (candidate == null) return null;
        if (candidate instanceof android.service.notification.StatusBarNotification) {
            return (android.service.notification.StatusBarNotification) candidate;
        }
        Class<?> type = candidate.getClass();
        while (type != null) {
            try {
                Method getter = type.getDeclaredMethod("getSbn");
                getter.setAccessible(true);
                Object value = getter.invoke(candidate);
                if (value instanceof android.service.notification.StatusBarNotification) {
                    return (android.service.notification.StatusBarNotification) value;
                }
            } catch (Throwable ignored) { }
            for (String fieldName : new String[]{"mSbn", "sbn", "mStatusBarNotification"}) {
                try {
                    Field field = type.getDeclaredField(fieldName);
                    field.setAccessible(true);
                    Object value = field.get(candidate);
                    if (value instanceof android.service.notification.StatusBarNotification) {
                        return (android.service.notification.StatusBarNotification) value;
                    }
                } catch (Throwable ignored) { }
            }
            type = type.getSuperclass();
        }
        return null;
    }

    private static void showSuperIslandNotification(
            android.service.notification.StatusBarNotification sbn) {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || !prefs.getBoolean("super_island_enabled", false)
                    || !prefs.getBoolean("super_island_notifications_enabled", true)) return;
            Context context = appContext;
            if (context == null) context = findContext(sbn);
            if (context == null) return;
            android.app.Notification notification = sbn.getNotification();
            if (notification == null || notification.extras == null) return;
            CharSequence title = notification.extras.getCharSequence(
                    android.app.Notification.EXTRA_TITLE);
            CharSequence text = notification.extras.getCharSequence(
                    android.app.Notification.EXTRA_BIG_TEXT);
            if (TextUtils.isEmpty(text)) text = notification.extras.getCharSequence(
                    android.app.Notification.EXTRA_TEXT);
            if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) return;
            String appName = sbn.getPackageName();
            try {
                android.content.pm.ApplicationInfo info =
                        context.getPackageManager().getApplicationInfo(sbn.getPackageName(), 0);
                CharSequence label = context.getPackageManager().getApplicationLabel(info);
                if (!TextUtils.isEmpty(label)) appName = label.toString();
            } catch (Throwable ignored) { }
            Drawable icon = null;
            try {
                if (notification.getSmallIcon() != null) {
                    icon = notification.getSmallIcon().loadDrawable(context);
                }
            } catch (Throwable ignored) { }
            if (superIslandOverlay == null) superIslandOverlay = new SuperIslandOverlay(context);
            superIslandOverlay.updateNotification(appName,
                    title == null ? "" : title.toString(),
                    text == null ? "" : text.toString(), icon, prefs);
        } catch (Throwable error) {
            Log.w(TAG, "Super Island notification update skipped", error);
        }
    }

    private static void updateSuperIsland(Object manager) {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || !prefs.getBoolean("super_island_enabled", false)
                    || !prefs.getBoolean("super_island_media_enabled", true)) {
                if (superIslandOverlay != null) superIslandOverlay.hide();
                return;
            }
            Context context = appContext;
            if (context == null) context = findContext(manager);
            if (context == null) return;
            if (superIslandOverlay == null) superIslandOverlay = new SuperIslandOverlay(context);

            android.media.MediaMetadata metadata = null;
            android.media.session.MediaController controller = null;
            Class<?> type = manager == null ? null : manager.getClass();
            while (type != null) {
                try {
                    Field field = type.getDeclaredField("mMediaMetadata");
                    field.setAccessible(true);
                    Object value = field.get(manager);
                    if (value instanceof android.media.MediaMetadata) {
                        metadata = (android.media.MediaMetadata) value;
                    }
                } catch (NoSuchFieldException ignored) { }
                try {
                    Field field = type.getDeclaredField("mMediaController");
                    field.setAccessible(true);
                    Object value = field.get(manager);
                    if (value instanceof android.media.session.MediaController) {
                        controller = (android.media.session.MediaController) value;
                    }
                } catch (NoSuchFieldException ignored) { }
                type = type.getSuperclass();
            }
            int state = android.media.session.PlaybackState.STATE_NONE;
            if (controller != null) {
                android.media.session.PlaybackState playback = controller.getPlaybackState();
                if (playback != null) state = playback.getState();
            }
            superIslandOverlay.update(metadata, controller, state, prefs);
        } catch (Throwable error) {
            Log.w(TAG, "Super Island update skipped", error);
        }
    }

    private static boolean isWidgetComposerView(View view) {
        // Widget children are nested below a tagged overlay container. Ignore the
        // entire subtree, not only the container itself, or each child insertion
        // can enqueue another full SystemUI hierarchy scan.
        View current = view;
        for (int depth = 0; current != null && depth < 20; depth++) {
            String name = current.getClass().getName();
            if (name.startsWith("com.example.fingerprintfx.LockscreenWidgetComposer$")) {
                return true;
            }
            Object tag = current.getTag();
            if (tag instanceof String
                    && ((String) tag).startsWith("water_lockscreen_widget_layer|")) {
                return true;
            }
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static void scheduleSystemUiCustomization(View view) {
        if (view == null) return;
        View root = view.getRootView();
        final View target = root == null ? view : root;
        synchronized (pendingSystemUiRoots) {
            if (pendingSystemUiRoots.containsKey(target)) return;
            pendingSystemUiRoots.put(target, Boolean.TRUE);
        }
        Handler handler = mainHandler;
        Runnable scan = new Runnable() {
            @Override public void run() {
                try {
                    long now = android.os.SystemClock.uptimeMillis();
                    Long last = lastSystemUiScanUptime.get(target);
                    if (last != null && now - last < 320L && handler != null) {
                        handler.postDelayed(this, 320L - (now - last));
                        return;
                    }
                    synchronized (pendingSystemUiRoots) { pendingSystemUiRoots.remove(target); }
                    lastSystemUiScanUptime.put(target, now);
                    applySystemUiCustomizationTree(target);
                } catch (Throwable error) {
                    synchronized (pendingSystemUiRoots) { pendingSystemUiRoots.remove(target); }
                    Log.w(TAG, "Deferred SystemUI view scan failed", error);
                }
            }
        };
        if (handler != null) handler.postDelayed(scan, 90L);
        else scan.run();
    }

    private static void refreshObservedLockscreenWidgetRoots() {
        ArrayList<View> roots;
        synchronized (observedSystemUiRoots) {
            roots = new ArrayList<>(observedSystemUiRoots.keySet());
        }
        for (View root : roots) {
            if (root == null) continue;
            View actualRoot = root.getRootView();
            if (actualRoot != null && actualRoot.isAttachedToWindow()) {
                applyLockscreenWidgetTree(actualRoot);
            }
        }
    }

    /** Only the first scan dumps class names; a per-frame census would spam the log. */
    private static boolean keyguardCensusDone;

    private static void applyLockscreenWidgetTree(View root) {
        android.content.SharedPreferences prefs = remotePrefs;
        if (root == null || prefs == null) return;
        if (!root.isAttachedToWindow()) return;
        if (!prefs.getBoolean("lockscreen_widgets_enabled", false)) {
            // Cheap enough to log here: this is the usual reason nothing appears.
            if (!keyguardCensusDone) {
                LockscreenDiag.record(prefs, "scan skipped: lockscreen_widgets_enabled=false");
            }
            return;
        }
        if (!LockscreenWidgetComposer.allowsRecoveryScan(prefs)) return;
        ArrayList<View> pending = new ArrayList<>();
        pending.add(root);
        int visited = 0, found = 0;
        StringBuilder census = new StringBuilder();
        final int maxViews = 256;
        for (int index = 0; index < pending.size() && visited < maxViews; index++) {
            View current = pending.get(index);
            if (current == null) continue;
            visited++;
            String className = current.getClass().getName();
            if (!keyguardCensusDone && census.length() < 700
                    && (className.contains("Keyguard") || className.contains("Shade")
                    || className.contains("Bouncer"))) {
                if (census.length() > 0) census.append(" | ");
                census.append(className.substring(className.lastIndexOf('.') + 1));
            }
            if (LockscreenWidgetComposer.looksLikeKeyguardAnchor(current)) {
                found++;
                LockscreenWidgetComposer.apply(current, prefs);
                // The widget host is below this node; no need to walk unrelated shade/QS trees.
                continue;
            }
            if (current instanceof android.view.ViewGroup) {
                android.view.ViewGroup group = (android.view.ViewGroup) current;
                int childCount = group.getChildCount();
                for (int child = 0; child < childCount && pending.size() < maxViews; child++) {
                    pending.add(group.getChildAt(child));
                }
            }
        }
        if (!keyguardCensusDone) {
            keyguardCensusDone = true;
            LockscreenDiag.record(prefs, "scan root=" + root.getClass().getSimpleName()
                    + " visited=" + visited + " keyguardStatusViews=" + found
                    + " candidates=[" + census + "]");
            if (found == 0) {
                LockscreenDiag.record(prefs,
                        "no KeyguardStatusView under this root: the ROM likely uses another class name");
            }
        }
    }

    private static void applySystemUiCustomizationTree(View root) {
        if (root == null) return;
        View actualRoot = root.getRootView();
        observedSystemUiRoots.put(actualRoot == null ? root : actualRoot, Boolean.TRUE);
        android.content.SharedPreferences prefs = remotePrefs;
        if (prefs == null) return;
        boolean anyCustomizationEnabled = prefs.getBoolean("status_clock_bg_enabled", false)
                || prefs.getBoolean("status_clock_text_bold", false)
                || prefs.getBoolean("status_clock_text_color_enabled", false)
                || prefs.getInt("status_clock_text_size", 100) != 100
                || prefs.getBoolean("notification_enabled", false)
                || prefs.getBoolean("lockscreen_enabled", false)
                || prefs.getBoolean("hyper_clock_enabled", false)
                || prefs.getBoolean("lockscreen_tiles_enabled", false)
                || prefs.getBoolean("qs_enabled", false)
                || prefs.getBoolean("lockscreen_widgets_enabled", false)
                || prefs.getBoolean("lockscreen_hide_native_clock", false)
                || prefs.getBoolean("statusbar_icon_tint_enabled", false)
                || LockscreenWidgetComposer.hasAnyLayer();
        if (!anyCustomizationEnabled && styledSystemUiViews.isEmpty()
                && originalStatusClockTextSizes.isEmpty()
                && originalNotificationOutlineProviders.isEmpty()) return;

        // Iterative and bounded traversal avoids recursion depth issues and caps
        // the cost of a large container being inserted into SystemUI.
        ArrayList<View> pending = new ArrayList<>();
        pending.add(root);
        int visited = 0;
        final int maxViews = 384;
        for (int index = 0; index < pending.size() && visited < maxViews; index++) {
            View current = pending.get(index);
            if (current == null) continue;
            visited++;
            applySystemUiCustomization(current);
            applyBatteryCircleTint(current, prefs);
            if (LockscreenWidgetComposer.looksLikeKeyguardAnchor(current)) {
                LockscreenWidgetComposer.apply(current, prefs);
            }
            if (current instanceof android.view.ViewGroup) {
                android.view.ViewGroup group = (android.view.ViewGroup) current;
                int childCount = group.getChildCount();
                for (int child = 0; child < childCount && pending.size() < maxViews; child++) {
                    pending.add(group.getChildAt(child));
                }
            }
        }
    }

    private static boolean hasViewType(View view, String token) {
        Class<?> type = view.getClass();
        while (type != null) {
            String name = type.getName();
            String simple = type.getSimpleName();
            if (name.contains(token) || simple.contains(token)) return true;
            type = type.getSuperclass();
        }
        return false;
    }

    private static void applySystemUiCustomization(View view) {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || view == null) return;
            boolean quickTile = hasViewType(view, "QSTileView")
                    || hasViewType(view, "QSTileViewImpl");
            boolean notification = hasViewType(view, "ExpandableNotificationRow")
                    || hasViewType(view, "NotificationRow");
            boolean lockscreenClock = hasViewType(view, "KeyguardClockSwitch")
                    || hasViewType(view, "KeyguardStatusView");
            boolean lockscreenShortcut = hasViewType(view, "KeyguardBottomAreaView");
            boolean statusClock = view instanceof TextView && isStatusClockView(view);
            if (statusClock) {
                if (hasStatusClockCustomization(prefs)) {
                    applyStatusClockBackground((TextView) view, prefs);
                } else {
                    restoreStatusClockStyle((TextView) view);
                }
                return;
            }
            if (!notification && !lockscreenClock && !lockscreenShortcut && !quickTile) return;

            boolean enabled;
            int alphaPercent;
            int scalePercent;
            boolean animate;
            int duration;
            int style = 0;
            String kind;
            boolean lockscreenTiles = quickTile
                    && prefs.getBoolean("lockscreen_tiles_enabled", false);
            if (quickTile) {
                enabled = prefs.getBoolean("qs_enabled", false) || lockscreenTiles;
                alphaPercent = lockscreenTiles
                        ? prefs.getInt("lockscreen_tile_alpha", 100)
                        : prefs.getInt("qs_alpha", 100);
                scalePercent = lockscreenTiles
                        ? prefs.getInt("lockscreen_tile_scale", 100)
                        : prefs.getInt("qs_tile_size", 100);
                animate = lockscreenTiles
                        ? prefs.getBoolean("lockscreen_tile_animation", false)
                        : prefs.getBoolean("qs_animation", false);
                duration = lockscreenTiles
                        ? prefs.getInt("lockscreen_tile_duration", 260)
                        : prefs.getInt("qs_animation_duration", 260);
                style = lockscreenTiles
                        ? prefs.getInt("lockscreen_tile_style", 0)
                        : prefs.getInt("qs_animation_style", 0);
                kind = lockscreenTiles ? "lockscreen-qs-tile" : "qs";
            } else if (notification) {
                enabled = prefs.getBoolean("notification_enabled", false);
                alphaPercent = prefs.getInt("notification_alpha", 100);
                scalePercent = prefs.getInt("notification_scale", 100);
                animate = prefs.getBoolean("notification_animation", false);
                duration = prefs.getInt("notification_animation_duration", 240);
                style = prefs.getInt("notification_animation_style", 0);
                kind = "notification";
            } else {
                enabled = prefs.getBoolean("lockscreen_enabled", false)
                        || (lockscreenClock && prefs.getBoolean("hyper_clock_enabled", false));
                boolean clock = lockscreenClock;
                alphaPercent = prefs.getInt(clock ? "lockscreen_clock_alpha" : "lockscreen_shortcut_alpha", 100);
                scalePercent = prefs.getInt(clock ? "lockscreen_clock_scale" : "lockscreen_shortcut_scale", 100);
                animate = prefs.getBoolean("lockscreen_animation", false);
                duration = prefs.getInt("lockscreen_duration", 280);
                kind = clock ? "lockscreen-clock" : "lockscreen-shortcuts";
            }
            if (notification) applyNotificationCornerRadius(view, prefs, enabled);
            String signature = kind + "|" + enabled + "|" + alphaPercent + "|" + scalePercent
                    + "|" + (notification ? prefs.getInt("notification_radius", 24) : 24)
                    + "|" + animate + "|" + duration + "|" + style
                    + "|" + (lockscreenClock ? prefs.getInt("lockscreen_clock_size", 100) : 100)
                    + "|" + (lockscreenClock ? prefs.getBoolean("lockscreen_clock_color_enabled", false) : false)
                    + "|" + (lockscreenClock ? prefs.getString("lockscreen_clock_color", "#FFFFFFFF") : "")
                    + "|" + (lockscreenClock ? prefs.getBoolean("lockscreen_clock_bg_enabled", false) : false)
                    + "|" + (lockscreenClock ? prefs.getString("lockscreen_clock_bg_color", "#80333333") : "")
                    + "|" + (lockscreenClock ? prefs.getInt("lockscreen_clock_bg_alpha", 45) : 45)
                    + "|" + (lockscreenClock ? prefs.getInt("lockscreen_clock_bg_radius", 20) : 20)
                    + "|" + (lockscreenClock ? prefs.getBoolean("hyper_clock_enabled", false) : false)
                    + "|" + (lockscreenClock ? prefs.getInt("hyper_clock_style", 0) : 0)
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_font_uri", "") : "")
                    + "|" + (lockscreenClock ? prefs.getInt("hyper_clock_size", 100) : 100)
                    + "|" + (lockscreenClock ? prefs.getInt("hyper_clock_weight", 650) : 650)
                    + "|" + (lockscreenClock ? prefs.getInt("hyper_clock_spacing", 0) : 0)
                    + "|" + (lockscreenClock ? prefs.getBoolean("hyper_clock_multicolor", false) : false)
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_color", "#FFFFFFFF") : "")
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_date_color", "#CCFFFFFF") : "")
                    + "|" + (lockscreenClock ? prefs.getBoolean("hyper_clock_gradient_enabled", false) : false)
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_gradient_start", "#FF78D8FF") : "")
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_gradient_end", "#FFA99BFF") : "")
                    + "|" + (lockscreenClock ? prefs.getInt("hyper_clock_rhombus_layout", 0) : 0)
                    + "|" + (lockscreenClock ? prefs.getBoolean("hyper_clock_show_date", true) : true)
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_signature", "") : "")
                    + "|" + (lockscreenClock ? prefs.getString("hyper_clock_signature_color", "#CCFFFFFF") : "")
                    + "|" + (lockscreenClock ? prefs.getInt("hyper_clock_signature_position", 4) : 4)
                    + "|" + (lockscreenClock ? prefs.getBoolean("lockscreen_hide_native_clock", false) : false);
            String previous = styledSystemUiViews.get(view);
            if (signature.equals(previous)) return;
            if (lockscreenClock) {
                boolean hideNative = prefs.getBoolean("lockscreen_hide_native_clock", false)
                        && hasViewType(view, "KeyguardClockSwitch");
                if (hideNative) {
                    view.setVisibility(View.GONE);
                    styledSystemUiViews.put(view, signature);
                    return;
                } else if (hasViewType(view, "KeyguardClockSwitch") && view.getVisibility() == View.GONE) {
                    view.setVisibility(View.VISIBLE);
                }
            }
            if (!enabled) {
                if (previous != null) {
                    view.animate().cancel();
                    view.setAlpha(1f);
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                    view.setTranslationY(0f);
                }
                styledSystemUiViews.put(view, signature);
                return;
            }
            float targetAlpha = Math.max(0.15f, Math.min(1f, alphaPercent / 100f));
            float targetScale = Math.max(0.75f, Math.min(1.25f, scalePercent / 100f));
            if (view.getWidth() > 0) view.setPivotX(view.getWidth() / 2f);
            if (view.getHeight() > 0) view.setPivotY(view.getHeight() / 2f);
            view.animate().cancel();
            if (!animate) {
                view.setAlpha(targetAlpha);
                view.setScaleX(targetScale);
                view.setScaleY(targetScale);
            } else {
                duration = Math.max(100, Math.min(1200, duration));
                view.setAlpha(0f);
                view.setScaleX(targetScale * 0.96f);
                view.setScaleY(targetScale * 0.96f);
                view.animate().alpha(targetAlpha).scaleX(targetScale).scaleY(targetScale)
                        .translationY(0f).setDuration(duration)
                        .setInterpolator(new DecelerateInterpolator(1.4f)).start();
            }
            if (lockscreenClock) applyLockscreenClockStyle(view, prefs, enabled);
            styledSystemUiViews.put(view, signature);
            Log.d(TAG, "Applied " + kind + " styling to " + view.getClass().getName()
                    + " alpha=" + alphaPercent + " scale=" + scalePercent);
        } catch (Throwable error) {
            Log.w(TAG, "Could not style SystemUI view " + view.getClass().getName(), error);
        }
    }



    private static void applyLockscreenClockStyle(View root,
            android.content.SharedPreferences prefs, boolean enabled) {
        if (root == null || prefs == null) return;
        try {
            if (!enabled) {
                if (originalLockscreenClockBackgrounds.containsKey(root)) {
                    root.setBackground(originalLockscreenClockBackgrounds.remove(root));
                }
            } else if (prefs.getBoolean("lockscreen_clock_bg_enabled", false)) {
                if (!originalLockscreenClockBackgrounds.containsKey(root)) {
                    originalLockscreenClockBackgrounds.put(root, root.getBackground());
                }
                int color = android.graphics.Color.parseColor(
                        prefs.getString("lockscreen_clock_bg_color", "#80333333"));
                int alpha = Math.max(10, Math.min(100,
                        prefs.getInt("lockscreen_clock_bg_alpha", 45)));
                color = (color & 0x00ffffff) | (Math.round(255f * alpha / 100f) << 24);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(color);
                float density = root.getResources().getDisplayMetrics().density;
                bg.setCornerRadius(Math.max(0, Math.min(40,
                        prefs.getInt("lockscreen_clock_bg_radius", 20))) * density);
                root.setBackground(bg);
            } else if (originalLockscreenClockBackgrounds.containsKey(root)) {
                root.setBackground(originalLockscreenClockBackgrounds.remove(root));
            }
            if (!(root instanceof android.view.ViewGroup)) return;
            boolean keyguardStatusRoot = hasViewType(root, "KeyguardStatusView");
            boolean hyperClockEnabled = prefs.getBoolean("hyper_clock_enabled", false);
            // Restore/capture the native hierarchy before the generic lockscreen size/color
            // adjustments below. The selected HyperOS typography is applied again afterwards.
            if (keyguardStatusRoot) HyperOsClockStyler.apply(root, prefs, false);
            ArrayList<View> stack = new ArrayList<>();
            stack.add(root);
            int scale = enabled ? Math.max(75, Math.min(140,
                    prefs.getInt("lockscreen_clock_size", 100))) : 100;
            boolean customColor = enabled && prefs.getBoolean("lockscreen_clock_color_enabled", false);
            int color = customColor ? android.graphics.Color.parseColor(
                    prefs.getString("lockscreen_clock_color", "#FFFFFFFF")) : 0;
            for (int i = 0; i < stack.size() && i < 96; i++) {
                View child = stack.get(i);
                if (child instanceof TextView) {
                    TextView text = (TextView) child;
                    if (!originalLockscreenClockSizes.containsKey(text)) {
                        originalLockscreenClockSizes.put(text, text.getTextSize());
                        originalLockscreenClockColors.put(text, text.getTextColors());
                    }
                    Float size = originalLockscreenClockSizes.get(text);
                    if (size != null) text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                            size * scale / 100f);
                    if (customColor) text.setTextColor(color);
                    else if (originalLockscreenClockColors.containsKey(text)) {
                        text.setTextColor(originalLockscreenClockColors.get(text));
                    }
                    if (!enabled) {
                        originalLockscreenClockSizes.remove(text);
                        originalLockscreenClockColors.remove(text);
                    }
                }
                if (child instanceof android.view.ViewGroup) {
                    android.view.ViewGroup group = (android.view.ViewGroup) child;
                    for (int n = 0; n < group.getChildCount() && stack.size() < 96; n++) {
                        stack.add(group.getChildAt(n));
                    }
                }
            }
            if (keyguardStatusRoot && hyperClockEnabled) {
                HyperOsClockStyler.apply(root, prefs, true);
            }
        } catch (Throwable error) {
            Log.w(TAG, "Lockscreen clock styling skipped", error);
        }
    }

    private static boolean isStatusClockView(View view) {
        try {
            int id = view.getId();
            if (id == View.NO_ID) return false;
            String name = view.getResources().getResourceEntryName(id);
            return "clock".equalsIgnoreCase(name) || "clock_view".equalsIgnoreCase(name)
                    || "status_bar_clock".equalsIgnoreCase(name);
        } catch (Throwable ignored) { return false; }
    }

    private static final java.util.WeakHashMap<TextView, Float> originalStatusClockTextSizes =
            new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<TextView, android.graphics.Typeface> originalStatusClockTypefaces =
            new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<TextView, android.content.res.ColorStateList> originalStatusClockTextColors =
            new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<TextView, Drawable> originalStatusClockBackgrounds =
            new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<TextView, int[]> originalStatusClockPaddings =
            new java.util.WeakHashMap<>();

    private static boolean hasStatusClockCustomization(android.content.SharedPreferences prefs) {
        return prefs.getBoolean("status_clock_bg_enabled", false)
                || prefs.getBoolean("status_clock_text_bold", false)
                || prefs.getBoolean("status_clock_text_color_enabled", false)
                || prefs.getInt("status_clock_text_size", 100) != 100;
    }

    private static void restoreStatusClockStyle(TextView clock) {
        if (clock == null || !originalStatusClockTextSizes.containsKey(clock)) return;
        try {
            Float size = originalStatusClockTextSizes.remove(clock);
            if (size != null) clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
            clock.setTypeface(originalStatusClockTypefaces.remove(clock));
            android.content.res.ColorStateList colors = originalStatusClockTextColors.remove(clock);
            if (colors != null) clock.setTextColor(colors);
            if (originalStatusClockBackgrounds.containsKey(clock)) {
                clock.setBackground(originalStatusClockBackgrounds.remove(clock));
            }
            int[] padding = originalStatusClockPaddings.remove(clock);
            if (padding != null) clock.setPadding(padding[0], padding[1], padding[2], padding[3]);
        } catch (Throwable error) {
            Log.w(TAG, "Status clock restore skipped", error);
        }
    }

    private static void applyStatusClockBackground(TextView clock,
            android.content.SharedPreferences prefs) {
        if (!originalStatusClockTextSizes.containsKey(clock)) {
            originalStatusClockTextSizes.put(clock, clock.getTextSize());
            originalStatusClockTypefaces.put(clock, clock.getTypeface());
            originalStatusClockTextColors.put(clock, clock.getTextColors());
            originalStatusClockBackgrounds.put(clock, clock.getBackground());
            originalStatusClockPaddings.put(clock, new int[]{
                    clock.getPaddingLeft(), clock.getPaddingTop(),
                    clock.getPaddingRight(), clock.getPaddingBottom()});
        }
        boolean backgroundEnabled = prefs.getBoolean("status_clock_bg_enabled", false);
        boolean bold = prefs.getBoolean("status_clock_text_bold", false);
        boolean customColor = prefs.getBoolean("status_clock_text_color_enabled", false);
        try {
            if (!backgroundEnabled) {
                clock.setBackground(originalStatusClockBackgrounds.get(clock));
                int[] padding = originalStatusClockPaddings.get(clock);
                if (padding != null) clock.setPadding(padding[0], padding[1], padding[2], padding[3]);
            } else {
                int base = android.graphics.Color.parseColor(
                        prefs.getString("status_clock_bg_color", "#80333333"));
                int alpha = Math.max(10, Math.min(100, prefs.getInt("status_clock_bg_alpha", 55)));
                int color = (base & 0x00ffffff) | (Math.round(255f * alpha / 100f) << 24);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(color);
                float density = clock.getResources().getDisplayMetrics().density;
                bg.setCornerRadius(Math.max(0, Math.min(30,
                        prefs.getInt("status_clock_bg_radius", 12))) * density);
                clock.setBackground(bg);
                int pad = Math.max(0, Math.min(20,
                        prefs.getInt("status_clock_bg_padding", 6))) * (int) density;
                clock.setPadding(pad, clock.getPaddingTop(), pad, clock.getPaddingBottom());
            }
            float originalSize = originalStatusClockTextSizes.get(clock);
            int sizePercent = Math.max(75, Math.min(125,
                    prefs.getInt("status_clock_text_size", 100)));
            clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                    originalSize * sizePercent / 100f);
            android.graphics.Typeface originalTypeface = originalStatusClockTypefaces.get(clock);
            clock.setTypeface(bold
                    ? android.graphics.Typeface.create(originalTypeface, android.graphics.Typeface.BOLD)
                    : originalTypeface);
            if (customColor) {
                clock.setTextColor(android.graphics.Color.parseColor(
                        prefs.getString("status_clock_text_color", "#FFFFFFFF")));
            } else {
                android.content.res.ColorStateList originalColors = originalStatusClockTextColors.get(clock);
                if (originalColors != null) clock.setTextColor(originalColors);
            }
        } catch (Throwable error) { Log.w(TAG, "Status clock styling skipped", error); }
    }

    private static final java.util.WeakHashMap<View, android.view.ViewOutlineProvider>
            originalNotificationOutlineProviders = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<View, Boolean> originalNotificationClipStates =
            new java.util.WeakHashMap<>();

    private static void applyNotificationCornerRadius(View view,
            android.content.SharedPreferences prefs, boolean enabled) {
        if (view == null || prefs == null) return;
        try {
            if (!enabled) {
                if (originalNotificationOutlineProviders.containsKey(view)) {
                    view.setOutlineProvider(originalNotificationOutlineProviders.remove(view));
                    Boolean clipped = originalNotificationClipStates.remove(view);
                    view.setClipToOutline(Boolean.TRUE.equals(clipped));
                    view.invalidateOutline();
                }
                return;
            }
            if (!originalNotificationOutlineProviders.containsKey(view)) {
                originalNotificationOutlineProviders.put(view, view.getOutlineProvider());
                originalNotificationClipStates.put(view, view.getClipToOutline());
            }
            final float radius = Math.max(0, Math.min(48,
                    prefs.getInt("notification_radius", 24)))
                    * view.getResources().getDisplayMetrics().density;
            view.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View target, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, target.getWidth(), target.getHeight(), radius);
                }
            });
            view.setClipToOutline(true);
            view.invalidateOutline();
        } catch (Throwable error) { Log.w(TAG, "Notification corner styling skipped", error); }
    }

    private static View dockCapsuleView;
    private static android.view.ViewGroup dockCapsuleParent;
    private static String dockLayoutSignature = "";

    private static void collectDockIcons(View root, ArrayList<View> icons) {
        if (root == null || icons.size() >= 32) return;
        String simple = root.getClass().getSimpleName();
        Object tag = root.getTag();
        String tagName = tag == null ? "" : tag.getClass().getName();
        boolean icon = simple.contains("BubbleTextView") || simple.contains("FolderIcon")
                || simple.contains("PredictedAppIcon") || simple.contains("IconTextView")
                || tagName.contains("WorkspaceItemInfo") || tagName.contains("FolderInfo");
        if (icon && root.getVisibility() == View.VISIBLE && root.getWidth() > 0
                && root.getHeight() > 0) {
            icons.add(root);
            return;
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount() && icons.size() < 32; i++) {
                collectDockIcons(group.getChildAt(i), icons);
            }
        }
    }

    private static void restoreDockIcon(View icon) {
        if (icon == null) return;
        float[] original = originalDockIconTransforms.remove(icon);
        if (original == null) return;
        icon.setScaleX(original[0]);
        icon.setScaleY(original[1]);
        icon.setAlpha(original[2]);
        icon.setTranslationX(original[3]);
        icon.setTranslationY(original[4]);
    }

    private static void removeDockCapsule() {
        try {
            if (dockCapsuleView != null && dockCapsuleParent != null) {
                dockCapsuleParent.removeView(dockCapsuleView);
            }
        } catch (Throwable ignored) { }
        dockCapsuleView = null;
        dockCapsuleParent = null;
    }

    private static void restoreAllDockIcons() {
        synchronized (originalDockIconTransforms) {
            ArrayList<View> tracked = new ArrayList<>(originalDockIconTransforms.keySet());
            for (View icon : tracked) restoreDockIcon(icon);
        }
    }

    private static void clearDockGuard() {
        dockGuardEnabled = false;
        synchronized (dockIconTargets) { dockIconTargets.clear(); }
        try {
            android.view.ViewTreeObserver observer = dockGuardObserver;
            android.view.ViewTreeObserver.OnPreDrawListener listener = dockGuardListener;
            if (observer != null && listener != null && observer.isAlive()) {
                observer.removeOnPreDrawListener(listener);
            }
        } catch (Throwable ignored) { }
        dockGuardObserver = null;
        dockGuardListener = null;
    }

    /**
     * Sums getLeft()/getTop() up to (but excluding) the ancestor. Layout coordinates
     * ignore translation, so unlike getLocationOnScreen they stay stable while a
     * launcher transition animation moves the icons around.
     */
    private static void offsetToAncestor(View view, View ancestor, int[] out) {
        out[0] = 0; out[1] = 0;
        View cur = view;
        while (cur != null && cur != ancestor) {
            out[0] += cur.getLeft();
            out[1] += cur.getTop();
            android.view.ViewParent parent = cur.getParent();
            if (!(parent instanceof View)) break;
            cur = (View) parent;
        }
    }

    /**
     * Re-asserts the dock translations on every draw. Launcher plays a "fly back to
     * the old cells" transition when returning home with gesture navigation; this
     * cancels that animator for dock icons so the arranged position is never undone.
     */
    private static void installDockGuard(Activity activity) {
        try {
            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (decor == null) return;
            android.view.ViewTreeObserver vto = decor.getViewTreeObserver();
            if (!vto.isAlive()) return;
            if (vto == dockGuardObserver && dockGuardListener != null) return;
            if (dockGuardObserver != null && dockGuardListener != null && dockGuardObserver.isAlive()) {
                dockGuardObserver.removeOnPreDrawListener(dockGuardListener);
            }
            android.view.ViewTreeObserver.OnPreDrawListener listener = () -> {
                if (!dockGuardEnabled) return true;
                try {
                    synchronized (dockIconTargets) {
                        for (java.util.Map.Entry<View, float[]> entry : dockIconTargets.entrySet()) {
                            View icon = entry.getKey();
                            float[] target = entry.getValue();
                            if (icon == null || target == null || !icon.isAttachedToWindow()) continue;
                            if (Math.abs(icon.getTranslationX() - target[0]) > 0.5f
                                    || Math.abs(icon.getTranslationY() - target[1]) > 0.5f) {
                                icon.animate().cancel();
                                icon.setTranslationX(target[0]);
                                icon.setTranslationY(target[1]);
                            }
                            // 2.4.18: a cancelled fly-in animator used to leave Dock icons
                            // invisible (alpha=0) or shrunk (scale~0.6). Repair those two
                            // states every frame; legitimate press animations stay untouched.
                            if (target.length >= 5) {
                                if (icon.getAlpha() < 0.05f && target[4] > 0.05f) {
                                    icon.animate().cancel();
                                    icon.setAlpha(target[4]);
                                }
                                if (icon.getScaleX() < target[2] * 0.75f
                                        || icon.getScaleY() < target[3] * 0.75f) {
                                    icon.animate().cancel();
                                    icon.setScaleX(target[2]);
                                    icon.setScaleY(target[3]);
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) { }
                return true;
            };
            vto.addOnPreDrawListener(listener);
            dockGuardObserver = vto;
            dockGuardListener = listener;
            dockGuardEnabled = true;
        } catch (Throwable error) {
            Log.w(TAG, "Dock guard unavailable: " + error);
        }
    }

    private static android.view.ViewGroup findLauncherDragLayer(View hotseat) {
        android.view.ViewParent parent = hotseat == null ? null : hotseat.getParent();
        while (parent instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) parent;
            String name = group.getClass().getName();
            if (name.contains("DragLayer") && group instanceof android.widget.FrameLayout) {
                return group;
            }
            parent = group.getParent();
        }
        return null;
    }

    private static void applyDockGlass(Activity activity) {
        try {
            android.content.SharedPreferences prefs = launcherPrefs;
            if (activity == null || prefs == null) return;
            int id = activity.getResources().getIdentifier(
                    "hotseat", "id", activity.getPackageName());
            View hotseat = id == 0 ? null : activity.findViewById(id);
            if (!(hotseat instanceof android.view.ViewGroup)) return;

            ArrayList<View> icons = new ArrayList<>();
            collectDockIcons(hotseat, icons);
            java.util.Collections.sort(icons, (a, b) -> {
                int[] pa = new int[2], pb = new int[2];
                a.getLocationOnScreen(pa);
                b.getLocationOnScreen(pb);
                return Integer.compare(pa[0] + a.getWidth() / 2,
                        pb[0] + b.getWidth() / 2);
            });
            if (icons.size() > 4) {
                ArrayList<View> four = new ArrayList<>();
                int start = Math.max(0, (icons.size() - 4) / 2);
                for (int i = start; i < start + 4; i++) four.add(icons.get(i));
                icons = four;
            }

            boolean floating = prefs.getBoolean("dock_glass_enabled", false);
            boolean tuneIcons = prefs.getBoolean("desktop_icon_tuning_enabled", false);
            if (icons.isEmpty()) {
                clearDockGuard();
                removeDockCapsule();
                restoreAllDockIcons();
                return;
            }

            android.view.ViewGroup dragLayer = floating ? findLauncherDragLayer(hotseat) : null;
            if (floating && dragLayer == null) {
                Log.w(TAG, "Launcher DragLayer not found; dock icons will remain in their original positions");
                floating = false;
            }

            // Restore any icons which left the active four-icon dock selection.
            synchronized (originalDockIconTransforms) {
                ArrayList<View> stale = new ArrayList<>();
                for (View tracked : originalDockIconTransforms.keySet()) {
                    if (tracked != null && !icons.contains(tracked)) stale.add(tracked);
                }
                for (View tracked : stale) restoreDockIcon(tracked);
            }

            float density = activity.getResources().getDisplayMetrics().density;
            int[] hotseatLocation = new int[2];
            hotseat.getLocationOnScreen(hotseatLocation);
            float hotseatCenterX = hotseatLocation[0] + hotseat.getWidth() / 2f;

            float groupCenterY = 0f;
            float[] originalCentersX = new float[icons.size()];
            float[] originalCentersY = new float[icons.size()];
            int[] iconWidths = new int[icons.size()];
            int totalIconWidth = 0;
            for (int i = 0; i < icons.size(); i++) {
                View icon = icons.get(i);
                // 2.4.18: discard a poisoned baseline captured while a cancelled
                // fly-in animator had left the icon transparent / shrunk.
                float[] baseline = originalDockIconTransforms.get(icon);
                if (baseline != null && (baseline[2] < 0.05f
                        || baseline[0] < 0.75f || baseline[1] < 0.75f)) {
                    originalDockIconTransforms.remove(icon);
                }
                if (!originalDockIconTransforms.containsKey(icon)) {
                    float capturedScaleX = icon.getScaleX();
                    float capturedScaleY = icon.getScaleY();
                    float capturedAlpha = icon.getAlpha();
                    if (capturedScaleX < 0.75f) capturedScaleX = 1f;
                    if (capturedScaleY < 0.75f) capturedScaleY = 1f;
                    if (capturedAlpha < 0.05f) capturedAlpha = 1f;
                    originalDockIconTransforms.put(icon, new float[]{
                            capturedScaleX, capturedScaleY, capturedAlpha,
                            icon.getTranslationX(), icon.getTranslationY()});
                }
                // Derive the resting centre from layout coordinates, NOT from the current
                // on-screen position. Launcher transition animations rewrite translationX/Y;
                // back-solving from getLocationOnScreen made the dock drift a little more
                // on every pass, which looked like a random position jump.
                int[] rel = new int[2];
                offsetToAncestor(icon, hotseat, rel);
                originalCentersX[i] = hotseatLocation[0] + rel[0] + icon.getWidth() / 2f;
                originalCentersY[i] = hotseatLocation[1] + rel[1] + icon.getHeight() / 2f;
                iconWidths[i] = icon.getWidth();
                totalIconWidth += iconWidths[i];
                groupCenterY += originalCentersY[i];
            }
            groupCenterY /= icons.size();

            int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
            // Every geometry value is signed: a negative offset moves the capsule up or to
            // the left, and may take it past the screen edge on purpose. The icon gap now
            // reaches -300dp as requested. A very negative gap is bounded only by the icon
            // width so the row stays forward-ordered instead of collapsing into a negative
            // group width, which previously broke the whole dock layout ("too low = broken").
            int gapDp = Math.max(-300, Math.min(120,
                    prefs.getInt("dock_glass_icon_gap", 8)));
            int gapPx = Math.round(gapDp * density);
            int widestIcon = 1;
            for (int i = 0; i < icons.size(); i++) widestIcon = Math.max(widestIcon, iconWidths[i]);
            int minStep = Math.max(2, Math.round(2 * density));
            gapPx = Math.max(minStep - widestIcon, gapPx);
            int groupWidth = totalIconWidth + gapPx * Math.max(0, icons.size() - 1);
            int paddingH = Math.max(-300, Math.min(200,
                    prefs.getInt("dock_glass_padding_h", 8)));
            int paddingV = Math.max(-300, Math.min(160,
                    prefs.getInt("dock_glass_padding_v", 8)));
            int customWidth = Math.max(1, Math.min(1200,
                    prefs.getInt("dock_glass_width", 180)));
            int customHeight = Math.max(1, Math.min(400,
                    prefs.getInt("dock_glass_height", 64)));
            int offsetX = Math.max(-600, Math.min(600,
                    prefs.getInt("dock_glass_offset_x", 0)));
            int offsetY = Math.max(-800, Math.min(800,
                    prefs.getInt("dock_glass_offset_y", -10)));
            int iconOffsetY = Math.max(-400, Math.min(400,
                    prefs.getInt("dock_glass_icon_offset_y", 0)));
            int widthMode = Math.max(0, Math.min(2,
                    prefs.getInt("dock_glass_width_mode", 0)));
            int widthPercent = Math.max(20, Math.min(100,
                    prefs.getInt("dock_glass_width_percent", 78)));
            // Base capsule size is decided by the width/height mode and NEVER depends on
            // padding. Padding is then applied as an INDEPENDENT, ALWAYS-EFFECTIVE delta
            // in every mode and at every value, including the whole -300..0 range.
            // The old formula hid the delta behind a hard floor/ceiling:
            //   min(max(fitWidth, customWidth*density), screenWidth)
            // so as soon as a low/negative padding pushed fitWidth below the width-slider
            // floor, the capsule froze and every further notch looked like "no change at
            // all". Fixed-width and screen-percent modes ignored padding entirely. Both
            // are fixed here: no floor or screen clamp can swallow the padding delta.
            int baseWidth;
            if (widthMode == 2) {
                baseWidth = Math.max(1, Math.round(screenWidth * widthPercent / 100f));
            } else if (widthMode == 1) {
                baseWidth = Math.max(1, Math.round(customWidth * density));
            } else {
                // Fitted: hug the icon group, but still honour the width slider as a floor.
                baseWidth = Math.max(groupWidth, Math.round(customWidth * density));
            }
            int baseHeight = Math.max(1, Math.max(icons.get(0).getHeight(),
                    Math.round(customHeight * density)));
            // Positive padding widens the capsule linearly (2 * dp on both sides).
            // Negative padding shrinks it PROPORTIONALLY instead of subtracting raw
            // pixels: -300dp removes at most 90% of the base size, so every notch from
            // -1 down to -300 still gives a visible, strictly monotonic change and
            // never collapses into the minimum-width clamp after a few steps.
            final float PAD_NEGATIVE_SPAN = 300f;
            final float MAX_NEGATIVE_SHRINK = 0.90f;
            int padPxH = paddingH >= 0
                    ? Math.round(2 * paddingH * density)
                    : -Math.round(baseWidth * MAX_NEGATIVE_SHRINK
                            * ((-paddingH) / PAD_NEGATIVE_SPAN));
            int padPxV = paddingV >= 0
                    ? Math.round(2 * paddingV * density)
                    : -Math.round(baseHeight * MAX_NEGATIVE_SHRINK
                            * ((-paddingV) / PAD_NEGATIVE_SPAN));
            int minBar = Math.max(1, Math.round(2 * density));
            int maxBar = Math.max(minBar, screenWidth * 3);
            int barWidth = Math.max(minBar, Math.min(maxBar, baseWidth + padPxH));
            int barHeight = Math.max(minBar, baseHeight + padPxV);
            float capsuleCenterY = groupCenterY + offsetY * density;
            float targetCenterY = capsuleCenterY + iconOffsetY * density;
            StringBuilder signatureBuilder = new StringBuilder();
            signatureBuilder.append(floating).append('|').append(tuneIcons).append('|')
                    .append(customWidth).append('|').append(customHeight).append('|')
                    .append(gapDp).append('|').append(offsetY).append('|')
                    .append(offsetX).append('|').append(iconOffsetY).append('|')
                    .append(widthMode).append('|').append(widthPercent).append('|')
                    .append(paddingH).append('|').append(paddingV).append('|')
                    .append(prefs.getInt("dock_glass_radius", 32)).append('|')
                    .append(prefs.getInt("dock_glass_alpha", 68)).append('|')
                    .append(prefs.getInt("dock_glass_stroke_alpha", 34)).append('|')
                    .append(prefs.getInt("dock_glass_stroke_width", 1)).append('|')
                    .append(prefs.getInt("dock_glass_shade", 8)).append('|')
                    .append(hotseat.getWidth()).append('x').append(hotseat.getHeight())
                    .append('@').append(hotseat.getLeft()).append(',').append(hotseat.getTop());
            for (View icon : icons) {
                signatureBuilder.append('|').append(System.identityHashCode(icon))
                        .append(':').append(icon.getLeft()).append(',').append(icon.getTop())
                        .append(':').append(icon.getWidth()).append('x').append(icon.getHeight());
            }
            String signature = signatureBuilder.toString();
            boolean animateDock = !signature.equals(dockLayoutSignature);
            dockLayoutSignature = signature;

            // Actually pull the four app views together and lift them onto the capsule.
            float targetLeft = hotseatCenterX + offsetX * density - groupWidth / 2f;
            int cursor = 0;
            synchronized (dockIconTargets) {
                ArrayList<View> staleTargets = new ArrayList<>();
                for (View tracked : dockIconTargets.keySet()) {
                    if (tracked != null && !icons.contains(tracked)) staleTargets.add(tracked);
                }
                for (View tracked : staleTargets) dockIconTargets.remove(tracked);
            }
            for (int i = 0; i < icons.size(); i++) {
                View icon = icons.get(i);
                float[] original = originalDockIconTransforms.get(icon);
                int scale = tuneIcons ? Math.max(1, Math.min(180,
                        prefs.getInt("desktop_icon_scale", 100))) : 100;
                int alpha = tuneIcons ? Math.max(0, Math.min(100,
                        prefs.getInt("desktop_icon_alpha", 100))) : 100;
                icon.setScaleX(original[0] * scale / 100f);
                icon.setScaleY(original[1] * scale / 100f);
                icon.setAlpha(original[2] * alpha / 100f);
                if (floating) {
                    float targetCenterX = targetLeft + cursor + iconWidths[i] / 2f;
                    float targetX = original[3] + targetCenterX - originalCentersX[i];
                    float targetY = original[4] + targetCenterY - originalCentersY[i];
                    // Apply the final coordinates directly. The previous delayed
                    // overshoot could leave icons spread across the original hotseat
                    // when Launcher relaid out during the animation.
                    icon.animate().cancel();
                    icon.setTranslationX(targetX);
                    icon.setTranslationY(targetY);
                    synchronized (dockIconTargets) {
                        dockIconTargets.put(icon, new float[]{targetX, targetY,
                                icon.getScaleX(), icon.getScaleY(), icon.getAlpha()});
                    }
                } else {
                    icon.animate().cancel();
                    icon.setTranslationX(original[3]);
                    icon.setTranslationY(original[4]);
                    if (!tuneIcons) restoreDockIcon(icon);
                }
                cursor += iconWidths[i] + gapPx;
            }
            if (floating) {
                installDockGuard(activity);
            } else {
                clearDockGuard();
            }

            if (!floating) {
                dockLayoutSignature = "";
                removeDockCapsule();
                if (!tuneIcons) {
                    for (View icon : new ArrayList<>(icons)) restoreDockIcon(icon);
                }
                return;
            }

            if (dragLayer == null) {
                removeDockCapsule();
                return;
            }
            int[] dragLocation = new int[2];
            dragLayer.getLocationOnScreen(dragLocation);
            int left = Math.round(hotseatCenterX + offsetX * density - barWidth / 2f - dragLocation[0]);
            int top = Math.round(capsuleCenterY - barHeight / 2f - dragLocation[1]);

            int base = android.graphics.Color.parseColor(
                    prefs.getString("dock_glass_color", "#E6FFFFFF"));
            int rgb = base & 0x00ffffff;
            int alpha = Math.max(0, Math.min(100, prefs.getInt("dock_glass_alpha", 68)));
            int fillAlpha = Math.round(255f * alpha / 100f);
            int shade = Math.max(0, Math.min(60, prefs.getInt("dock_glass_shade", 8)));
            int topAlpha = Math.min(255, fillAlpha + Math.round(255f * shade / 100f));
            GradientDrawable capsule = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{(topAlpha << 24) | rgb, (fillAlpha << 24) | rgb});
            capsule.setCornerRadius(Math.max(0, Math.min(200,
                    prefs.getInt("dock_glass_radius", 32))) * density);
            int strokeWidth = Math.max(0, Math.min(8,
                    prefs.getInt("dock_glass_stroke_width", 1)));
            if (strokeWidth > 0) {
                int strokeAlpha = Math.max(0, Math.min(100,
                        prefs.getInt("dock_glass_stroke_alpha", 34)));
                capsule.setStroke(Math.max(1, Math.round(strokeWidth * density)),
                        (strokeAlpha * 255 / 100 << 24) | rgb);
            }

            if (dockCapsuleView == null || dockCapsuleParent != dragLayer) {
                removeDockCapsule();
                dockCapsuleView = new View(activity);
                dockCapsuleView.setClickable(false);
                dockCapsuleView.setFocusable(false);
                dockCapsuleView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                dockCapsuleView.setElevation(0f);
                dockCapsuleView.setAlpha(0f);
                android.widget.FrameLayout.LayoutParams lp =
                        new android.widget.FrameLayout.LayoutParams(barWidth, barHeight);
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                lp.leftMargin = left;
                lp.topMargin = top;
                dragLayer.addView(dockCapsuleView, 0, lp);
                dockCapsuleParent = dragLayer;
            } else {
                android.widget.FrameLayout.LayoutParams lp =
                        (android.widget.FrameLayout.LayoutParams) dockCapsuleView.getLayoutParams();
                lp.width = barWidth;
                lp.height = barHeight;
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                lp.leftMargin = left;
                lp.topMargin = top;
                dockCapsuleView.setLayoutParams(lp);
            }
            dockCapsuleView.setBackground(capsule);
            if (animateDock) {
                dockCapsuleView.animate().cancel();
                dockCapsuleView.setAlpha(0f);
                dockCapsuleView.animate().alpha(1f).setStartDelay(260L)
                        .setDuration(180L).start();
            }
            // Keep the capsule behind launcher content; index zero is the background layer.
            if (dockCapsuleParent.getChildAt(0) != dockCapsuleView) {
                dockCapsuleParent.removeView(dockCapsuleView);
                dockCapsuleParent.addView(dockCapsuleView, 0,
                        new android.widget.FrameLayout.LayoutParams(barWidth, barHeight));
                android.widget.FrameLayout.LayoutParams lp =
                        (android.widget.FrameLayout.LayoutParams) dockCapsuleView.getLayoutParams();
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                lp.leftMargin = left;
                lp.topMargin = top;
                dockCapsuleView.setLayoutParams(lp);
            }
        } catch (Throwable error) {
            Log.w(TAG, "Floating Dock layout skipped safely", error);
        }
    }

    private static void scheduleDockGlass(Activity activity) {
        if (activity == null) return;
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null) return;
        decor.post(() -> {
            applyDockGlass(activity);
            decor.post(() -> applyDockGlass(activity));
        });
    }

    private static void showBottomIndicator(Object owner, boolean visible) {
        try {
            Context context = findContext(owner);
            if (context == null) context = appContext;
            if (context == null) return;
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || !prefs.getBoolean("bottom_enabled", false)
                    || prefs.getBoolean("auto_disabled", false)) visible = false;
            if (bottomOverlay == null && !visible) return;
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
                            scheduleDockGlass((Activity) owner);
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
                        launcherActivity = new WeakReference<>((Activity) owner);
                        applyDockGlass((Activity) owner);
                        // Returning from an app or from Keyguard does not always re-enter
                        // onResume, so the dock pass is refreshed on focus as well.
                        View focusDecor = ((Activity) owner).getWindow() == null
                                ? null : ((Activity) owner).getWindow().getDecorView();
                        if (focusDecor != null) {
                            focusDecor.post(() -> applyDockGlass((Activity) owner));
                        }
                    }
                    return result;
                });
            Method leaveHint = activityClass.getDeclaredMethod("onUserLeaveHint");
            leaveHint.setAccessible(true);
            hook(leaveHint).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object owner = chain.getThisObject();
                        if (launcher.isInstance(owner) && owner instanceof Activity) {
                            Activity activity = (Activity) owner;
                            android.content.SharedPreferences prefs = launcherPrefs;
                            // Legacy Launcher transition animation removed.
                        }
                        return chain.proceed();
                    });
            log(Log.INFO, TAG, "Launcher animation hooks installed: onResume=" + resumeHooks
                    + ", onWindowFocusChanged=true, onUserLeaveHint=true");
        } catch (Throwable error) {
            log(Log.WARN, TAG, "Launcher icon animation hook unavailable", error);
        }
    }

    private static void scheduleAppTransitionEnter(Activity activity) {
        try {
            android.content.SharedPreferences prefs = launcherPrefs;
            if (activity == null || prefs == null
                    || !prefs.getBoolean("transition_enabled", false)
                    || prefs.getBoolean("auto_disabled", false)) return;
            long stamp = prefs.getLong("last_app_transition_leave", 0L);
            long now = System.currentTimeMillis();
            if (stamp <= lastAppTransitionEnter || stamp == pendingAppTransitionEnter
                    || now < stamp || now - stamp > 12000L) return;
            pendingAppTransitionEnter = stamp;
            Handler handler = mainHandler;
            if (handler != null) handler.post(() -> runAppTransitionEnter(activity, prefs, stamp, 0));
            else pendingAppTransitionEnter = 0L;
        } catch (Throwable error) {
            pendingAppTransitionEnter = 0L;
            Log.w(TAG, "Could not schedule app-return transition", error);
        }
    }

    /**
     * onResume may happen before Workspace has its first visible frame. Wait briefly
     * for measured Launcher roots instead of consuming the event and dropping animation.
     */
    private static void runAppTransitionEnter(Activity activity,
            android.content.SharedPreferences prefs, long stamp, int attempt) {
        try {
            if (stamp != pendingAppTransitionEnter || activity == null
                    || activity.isFinishing() || activity.isDestroyed()) {
                if (stamp == pendingAppTransitionEnter) pendingAppTransitionEnter = 0L;
                return;
            }
            int style = Math.max(0, Math.min(4, prefs.getInt("transition_style", 0)));
            if (style == 0 || animateLauncherTransition(activity, prefs, true)) {
                lastAppTransitionEnter = stamp;
                pendingAppTransitionEnter = 0L;
                if (style != 0) Log.i(TAG, "Launcher app-return transition started; style="
                        + style + ", frameAttempt=" + attempt);
                return;
            }
            if (attempt < 18 && mainHandler != null) {
                mainHandler.postDelayed(() -> runAppTransitionEnter(
                        activity, prefs, stamp, attempt + 1), 16L);
                return;
            }
            pendingAppTransitionEnter = 0L;
            Log.w(TAG, "App-return transition skipped: Launcher roots not ready after "
                    + (attempt + 1) + " frame checks");
        } catch (Throwable error) {
            pendingAppTransitionEnter = 0L;
            Log.w(TAG, "Could not start app-return transition", error);
        }
    }

    /**
     * Launcher-side continuity motion for leaving/returning to an app.
     * This safe fallback animates Workspace and Hotseat only; the ROM retains
     * control of actual app-window and SystemUI transitions.
     */
    private static boolean animateLauncherTransition(Activity activity,
            android.content.SharedPreferences prefs, boolean entering) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
            int style = Math.max(0, Math.min(4, prefs.getInt("transition_style", 0)));
            if (style == 0) return true;
            android.content.res.Resources resources = activity.getResources();
            String packageName = activity.getPackageName();
            View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            if (decor == null) return false;
            int workspaceId = resources.getIdentifier("workspace", "id", packageName);
            int hotseatId = resources.getIdentifier("hotseat", "id", packageName);
            ArrayList<View> roots = new ArrayList<>();
            View workspace = workspaceId == 0 ? null : decor.findViewById(workspaceId);
            View hotseat = hotseatId == 0 ? null : decor.findViewById(hotseatId);
            if (workspace != null) roots.add(workspace);
            if (hotseat != null && hotseat != workspace) roots.add(hotseat);
            if (roots.isEmpty()) {
                Log.w(TAG, "Transition skipped: Launcher Workspace/Hotseat roots not found");
                return false;
            }

            float density = resources.getDisplayMetrics().density;
            long duration;
            float startScale, startAlpha, startY;
            android.animation.TimeInterpolator interpolator;
            switch (style) {
                case 1:
                    duration = 360L; startScale = 0.93f; startAlpha = 0.92f; startY = 8f * density;
                    interpolator = entering ? new OvershootInterpolator(0.38f)
                            : new CubicBezierInterpolator(0.25f, 0.1f, 0.25f, 1f);
                    break;
                case 2:
                    duration = 430L; startScale = 0.88f; startAlpha = 0.78f; startY = 14f * density;
                    interpolator = new CubicBezierInterpolator(0.22f, 0.08f, 0.18f, 1f);
                    break;
                case 3:
                    duration = 390L; startScale = 0.90f; startAlpha = 0.84f; startY = 6f * density;
                    interpolator = entering ? new OvershootInterpolator(0.42f)
                            : new CubicBezierInterpolator(0.2f, 0f, 0f, 1f);
                    break;
                default:
                    duration = 330L; startScale = 0.95f; startAlpha = 0.90f; startY = 3f * density;
                    interpolator = new CubicBezierInterpolator(0.18f, 0f, 0f, 1f);
                    break;
            }

            int animatedRoots = 0;
            for (View root : roots) {
                if (root == null || !root.isAttachedToWindow()
                        || root.getWidth() <= 0 || root.getHeight() <= 0) continue;
                root.animate().cancel();
                animatedRoots++;
                root.setPivotX(root.getWidth() * 0.5f);
                root.setPivotY(root.getHeight() * 0.5f);
                if (entering) {
                    root.setAlpha(startAlpha);
                    root.setScaleX(startScale);
                    root.setScaleY(startScale);
                    root.setTranslationY(startY);
                    root.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                            .setDuration(duration).setInterpolator(interpolator).start();
                } else {
                    root.animate().alpha(startAlpha).scaleX(startScale).scaleY(startScale)
                            .translationY(startY).setDuration(Math.min(220L, duration))
                            .setInterpolator(new CubicBezierInterpolator(0.4f, 0f, 1f, 1f))
                            .start();
                }
            }
            Log.i(TAG, "Launcher-side transition started: style=" + style
                    + ", entering=" + entering + ", roots=" + animatedRoots);
            return animatedRoots > 0;
        } catch (Throwable error) {
            Log.w(TAG, "Launcher-side transition failed safely", error);
            return false;
        }
    }

    private static void scheduleDesktopAnimation(Activity activity) {
        try {
            android.content.SharedPreferences prefs = launcherPrefs;
            if (activity == null || activity.isFinishing() || activity.isDestroyed()
                    || prefs == null || !prefs.getBoolean("desktop_enabled", false)
                    || prefs.getBoolean("auto_disabled", false)) {
                desktopAnimationPending = false;
                return;
            }
            if (desktopAnimationPending) return;

            long recorded = prefs.getLong("last_screen_unlock", 0L);
            long stamp = recorded > lastDesktopAnimation
                    ? recorded : Math.max(System.currentTimeMillis(), lastDesktopAnimation + 1L);
            Handler handler = mainHandler;
            if (handler == null) {
                desktopAnimationPending = false;
                Log.w(TAG, "Desktop animation not scheduled: Launcher main Handler unavailable");
                return;
            }

            desktopAnimationPending = true;
            boolean posted = handler.postDelayed(
                    () -> runDesktopAnimation(activity, prefs, stamp, 0), 48L);
            if (!posted) {
                desktopAnimationPending = false;
                Log.w(TAG, "Desktop animation not scheduled: Launcher Handler rejected callback");
                return;
            }
            Log.i(TAG, "Desktop workspace fly-in scheduled; event=" + stamp);
        } catch (Throwable error) {
            desktopAnimationPending = false;
            Log.w(TAG, "Could not schedule desktop animation", error);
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
                Log.i(TAG, "Desktop animation completed; event=" + stamp);
                return;
            }
            if (attempt < 30) {
                Handler handler = mainHandler;
                if (handler != null) {
                    handler.postDelayed(() -> runDesktopAnimation(activity, prefs, stamp, attempt + 1), 32L);
                    return;
                }
            }
            desktopAnimationPending = false;
            Log.w(TAG, "No eligible Launcher icons found; animation skipped");
        } catch (Throwable error) {
            desktopAnimationPending = false;
            Log.w(TAG, "Desktop animation pipeline failed safely", error);
        }
    }

    private static View findLauncherHotseat(Activity activity) {
        try {
            int id = activity.getResources().getIdentifier(
                    "hotseat", "id", activity.getPackageName());
            if (id == 0 || activity.getWindow() == null) return null;
            return activity.getWindow().getDecorView().findViewById(id);
        } catch (Throwable ignored) { return null; }
    }

    private static boolean isViewDescendantOf(View view, View ancestor) {
        if (view == null || ancestor == null) return false;
        if (view == ancestor) return true;
        android.view.ViewParent parent = view.getParent();
        while (parent != null) {
            if (parent == ancestor) return true;
            if (!(parent instanceof View)) break;
            parent = parent.getParent();
        }
        return false;
    }

    private static boolean animateDesktopIcons(Activity activity,
            android.content.SharedPreferences prefs) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()
                    || !prefs.getBoolean("desktop_enabled", false)) return false;

            ArrayList<View> icons = new ArrayList<>();
            // Follow Android 11 Launcher3's actual workspace structure first:
            // Workspace -> CellLayout -> ShortcutAndWidgetContainer, plus Hotseat.
            collectAospWorkspaceIcons(activity, icons);
            if (icons.isEmpty()) collectLauncherIcons(activity.getWindow().getDecorView(), icons);

            // 2.4.18: Dock/Hotseat icons are owned by the Dock layout engine.
            // Feeding them through the fly-in set alpha=0, scale~0.6 and
            // translation=0, which made them invisible when the animator was
            // cancelled, sent them back to their PRE-SHRINK positions (the
            // "split" look on gesture navigation) and left them shrunk.
            // Only workspace icons take part in the reveal now.
            View hotseat = findLauncherHotseat(activity);
            if (hotseat != null) {
                for (int i = icons.size() - 1; i >= 0; i--) {
                    if (isViewDescendantOf(icons.get(i), hotseat)) icons.remove(i);
                }
            }

            // Discard duplicate, detached and not-yet-laid-out views before animating.
            java.util.Set<View> unique = java.util.Collections.newSetFromMap(
                    new java.util.IdentityHashMap<View, Boolean>());
            ArrayList<View> visibleIcons = new ArrayList<>();
            for (View icon : icons) {
                if (icon != null && unique.add(icon) && icon.isAttachedToWindow()
                        && icon.getVisibility() == View.VISIBLE
                        && icon.getWidth() > 0 && icon.getHeight() > 0) {
                    visibleIcons.add(icon);
                }
            }
            if (visibleIcons.isEmpty()) {
                Log.w(TAG, "Workspace reveal skipped: no attached Launcher icon views found");
                return false;
            }

            int duration = Math.max(120, Math.min(1600, prefs.getInt("desktop_duration", 480)));
            float density = activity.getResources().getDisplayMetrics().density;
            float centerX = activity.getResources().getDisplayMetrics().widthPixels * 0.5f;
            float centerY = activity.getResources().getDisplayMetrics().heightPixels - 72f * density;
            float distance = Math.max(0, Math.min(160, prefs.getInt("desktop_distance", 48))) * density;
            float startScale = Math.max(30, Math.min(100, prefs.getInt("desktop_start_scale", 60))) / 100f;
            float startAlpha = Math.max(0, Math.min(100, prefs.getInt("desktop_start_alpha", 0))) / 100f;
            float targetAlpha = Math.max(10, Math.min(100, prefs.getInt("desktop_alpha", 100))) / 100f;
            int style = Math.max(0, Math.min(5, prefs.getInt("desktop_style", 0)));
            int stagger = Math.max(0, Math.min(100, prefs.getInt("desktop_stagger_delay", 22)));
            boolean staggerEnabled = prefs.getBoolean("desktop_stagger", true);
            android.animation.TimeInterpolator curve = desktopInterpolator(prefs);
            android.animation.TimeInterpolator styleCurve = style == 4
                    ? new OvershootInterpolator(0.58f)
                    : style == 5 ? new CubicBezierInterpolator(0.22f, 0.08f, 0.18f, 1f) : curve;

            // AOSP StaggeredWorkspaceAnim reveals items bottom-up, row by row.
            // Sort by on-screen Y instead of relying on view-tree traversal order.
            java.util.Collections.sort(visibleIcons, (left, right) -> {
                int[] a = new int[2], b = new int[2];
                left.getLocationOnScreen(a);
                right.getLocationOnScreen(b);
                return Integer.compare(b[1], a[1]);
            });
            int medianIconHeight = visibleIcons.get(visibleIcons.size() / 2).getHeight();
            float rowTolerance = Math.max(18f * density, medianIconHeight * 0.55f);
            float previousRowY = Float.NaN;
            int rowIndex = -1;
            int animated = 0;
            long maxDelay = 0L;

            // Launcher3 temporarily disables clipping on Workspace/CellLayout/Hotseat
            // while icons travel outside their cells. Restore every original flag afterward.
            java.util.IdentityHashMap<android.view.ViewGroup, boolean[]> clipState =
                    new java.util.IdentityHashMap<>();
            for (View icon : visibleIcons) {
                android.view.ViewParent parent = icon.getParent();
                while (parent instanceof android.view.ViewGroup) {
                    android.view.ViewGroup group = (android.view.ViewGroup) parent;
                    if (!clipState.containsKey(group)) {
                        clipState.put(group, new boolean[]{group.getClipChildren(), group.getClipToPadding()});
                        group.setClipChildren(false);
                        group.setClipToPadding(false);
                    }
                    parent = group.getParent();
                }
            }

            for (View icon : visibleIcons) {
                int[] xy = new int[2];
                icon.getLocationOnScreen(xy);
                float x = xy[0] + icon.getWidth() * 0.5f;
                float y = xy[1] + icon.getHeight() * 0.5f;
                if (Float.isNaN(previousRowY) || Math.abs(previousRowY - y) > rowTolerance) {
                    rowIndex++;
                    previousRowY = y;
                }

                icon.animate().cancel();
                icon.setAlpha(startAlpha);
                icon.setScaleX(startScale);
                icon.setScaleY(startScale);

                // Style 0 is the AOSP-style bottom-up workspace fly-in.
                // Style 2 keeps the radial-from-bottom-center variant.
                if (style == 2) {
                    float dx = centerX - x, dy = centerY - y;
                    float norm = Math.max(1f, Math.abs(dx) + Math.abs(dy));
                    icon.setTranslationX(dx * (distance / norm));
                    icon.setTranslationY(Math.min(distance * 2f, Math.max(8f * density, dy)));
                } else if (style == 4) {
                    // HyperOS-inspired: compact lift, quick scale-up and a restrained spring landing.
                    icon.setTranslationX((centerX - x) * 0.035f);
                    icon.setTranslationY(Math.max(24f * density, distance * 0.72f));
                    icon.setScaleX(Math.min(startScale, 0.76f));
                    icon.setScaleY(Math.min(startScale, 0.76f));
                } else if (style == 5) {
                    // HarmonyOS/iOS-inspired one-take container motion from the lower-center anchor.
                    float dx = centerX - x;
                    float dy = centerY - y;
                    float maxX = activity.getResources().getDisplayMetrics().widthPixels * 0.55f;
                    float maxY = activity.getResources().getDisplayMetrics().heightPixels * 0.42f;
                    icon.setTranslationX(Math.max(-maxX, Math.min(maxX, dx * 0.52f)));
                    icon.setTranslationY(Math.max(-maxY, Math.min(maxY, dy * 0.52f)));
                    icon.setScaleX(Math.min(startScale, 0.42f));
                    icon.setScaleY(Math.min(startScale, 0.42f));
                } else {
                    icon.setTranslationX(0f);
                    icon.setTranslationY(style == 1 ? 12f * density : distance);
                }

                long delay = staggerEnabled ? Math.min(1200L, (long) rowIndex * stagger) : 0L;
                maxDelay = Math.max(maxDelay, delay);
                icon.animate().alpha(targetAlpha).scaleX(1f).scaleY(1f)
                        .translationX(0f).translationY(0f)
                        .setDuration(duration).setStartDelay(delay).setInterpolator(styleCurve).start();
                animated++;
            }

            // 2.4.18: Launcher can cancel or rebind icons mid-flight, and
            // ViewPropertyAnimator never restores alpha/scale in that case.
            // Force the resting transform once the longest possible animation
            // has finished, but only for icons still stuck near the start state.
            final long settledDelay = duration + maxDelay + 200L;
            final ArrayList<View> animatedIcons = new ArrayList<>(visibleIcons);
            Handler handler = mainHandler;
            if (handler != null) {
                handler.postDelayed(() -> {
                    for (View icon : animatedIcons) {
                        if (icon == null || !icon.isAttachedToWindow()) continue;
                        if (icon.getAlpha() <= startAlpha + 0.02f
                                || icon.getScaleX() < 0.75f || icon.getScaleY() < 0.75f) {
                            icon.animate().cancel();
                            icon.setAlpha(targetAlpha);
                            icon.setScaleX(1f);
                            icon.setScaleY(1f);
                            icon.setTranslationX(0f);
                            icon.setTranslationY(0f);
                        }
                    }
                }, settledDelay);
            }
            if (handler != null && !clipState.isEmpty()) {
                handler.postDelayed(() -> {
                    for (java.util.Map.Entry<android.view.ViewGroup, boolean[]> entry : clipState.entrySet()) {
                        android.view.ViewGroup group = entry.getKey();
                        boolean[] flags = entry.getValue();
                        if (group != null) {
                            group.setClipChildren(flags[0]);
                            group.setClipToPadding(flags[1]);
                        }
                    }
                }, duration + maxDelay + 120L);
            } else {
                for (java.util.Map.Entry<android.view.ViewGroup, boolean[]> entry : clipState.entrySet()) {
                    entry.getKey().setClipChildren(entry.getValue()[0]);
                    entry.getKey().setClipToPadding(entry.getValue()[1]);
                }
            }

            Log.i(TAG, "AOSP-style workspace fly-in started: icons=" + animated
                    + ", rows=" + (rowIndex + 1) + ", duration=" + duration
                    + ", rowStagger=" + stagger + ", curve=" + prefs.getInt("desktop_curve", 1)
                    + ", alpha=" + targetAlpha);
            return animated > 0;
        } catch (Throwable error) {
            Log.w(TAG, "Desktop icon animation failed safely", error);
            return false;
        }
    }

    private static android.animation.TimeInterpolator desktopInterpolator(
            android.content.SharedPreferences prefs) {
        int curve = Math.max(0, Math.min(6, prefs.getInt("desktop_curve", 1)));
        switch (curve) {
            case 0: return new android.view.animation.LinearInterpolator();
            case 1: return new DecelerateInterpolator(1.6f);
            case 2: return new AccelerateDecelerateInterpolator();
            case 3: return new android.view.animation.AccelerateInterpolator(1.5f);
            case 4: return new OvershootInterpolator(0.8f);
            case 5: return new android.view.animation.BounceInterpolator();
            default:
                return new CubicBezierInterpolator(
                        prefs.getInt("desktop_curve_x1", 20) / 100f,
                        prefs.getInt("desktop_curve_y1", 0) / 100f,
                        prefs.getInt("desktop_curve_x2", 20) / 100f,
                        prefs.getInt("desktop_curve_y2", 100) / 100f);
        }
    }

    private static final class CubicBezierInterpolator implements android.animation.TimeInterpolator {
        private final float x1, y1, x2, y2;
        CubicBezierInterpolator(float x1, float y1, float x2, float y2) {
            this.x1 = clamp(x1); this.y1 = clamp(y1);
            this.x2 = clamp(x2); this.y2 = clamp(y2);
        }
        private static float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }
        private float sample(float t, float a, float b) {
            float u = 1f - t;
            return 3f * u * u * t * a + 3f * u * t * t * b + t * t * t;
        }
        private float slope(float t, float a, float b) {
            return 3f * (1f - t) * (1f - t) * a
                    + 6f * (1f - t) * t * (b - a) + 3f * t * t * (1f - b);
        }
        @Override public float getInterpolation(float input) {
            float x = clamp(input), t = x;
            for (int i = 0; i < 6; i++) {
                float error = sample(t, x1, x2) - x;
                float derivative = slope(t, x1, x2);
                if (Math.abs(error) < 0.001f || Math.abs(derivative) < 0.001f) break;
                t = clamp(t - error / derivative);
            }
            float low = 0f, high = 1f;
            for (int i = 0; i < 8 && Math.abs(sample(t, x1, x2) - x) > 0.001f; i++) {
                t = (low + high) * 0.5f;
                if (sample(t, x1, x2) < x) low = t; else high = t;
            }
            return sample(t, y1, y2);
        }
    }

    private static void collectAospWorkspaceIcons(Activity activity, java.util.List<View> output) {
        if (activity == null || activity.getWindow() == null) return;
        try {
            View decor = activity.getWindow().getDecorView();
            String packageName = activity.getPackageName();
            android.content.res.Resources resources = activity.getResources();
            int workspaceId = resources.getIdentifier("workspace", "id", packageName);
            int hotseatId = resources.getIdentifier("hotseat", "id", packageName);
            View workspace = workspaceId == 0 ? null : decor.findViewById(workspaceId);
            View hotseat = hotseatId == 0 ? null : decor.findViewById(hotseatId);
            if (workspace != null) collectLauncherIcons(workspace, output);
            if (hotseat != null && hotseat != workspace) collectLauncherIcons(hotseat, output);
            Log.i(TAG, "AOSP Launcher3 roots: workspace=" + (workspace != null)
                    + ", hotseat=" + (hotseat != null) + ", icons=" + output.size());
        } catch (Throwable error) {
            Log.w(TAG, "Could not resolve AOSP Workspace/Hotseat roots", error);
        }
    }

    private static boolean isLauncherIconView(View view) {
        Class<?> type = view == null ? null : view.getClass();
        while (type != null) {
            String name = type.getName();
            String simple = type.getSimpleName();
            if (name.contains("BubbleTextView") || simple.contains("BubbleTextView")
                    || simple.equals("FolderIcon") || simple.equals("PredictedAppIcon")
                    || simple.contains("AppIconView") || simple.contains("ShortcutIconView")) {
                return true;
            }
            type = type.getSuperclass();
        }
        return false;
    }

    private static void collectLauncherIcons(View root, java.util.List<View> output) {
        if (root == null || output.size() >= 512) return;
        ArrayList<View> pending = new ArrayList<>();
        pending.add(root);
        for (int index = 0; index < pending.size() && output.size() < 512; index++) {
            View view = pending.get(index);
            if (view == null) continue;
            if (isLauncherIconView(view)) {
                output.add(view);
                continue;
            }
            if (view instanceof android.view.ViewGroup) {
                android.view.ViewGroup group = (android.view.ViewGroup) view;
                for (int i = 0; i < group.getChildCount() && pending.size() < 512; i++) {
                    pending.add(group.getChildAt(i));
                }
            }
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
            if (prefs == null || !visible) {
                if (view != null) {
                    view.animate().cancel();
                    if (prefs == null) {
                        view.setVisibility(View.GONE);
                    } else if (view.getVisibility() == View.VISIBLE) {
                        view.animate().alpha(0f).setDuration(160L)
                                .withEndAction(() -> view.setVisibility(View.GONE)).start();
                    } else {
                        view.setVisibility(View.GONE);
                    }
                    view.stopBreathing();
                }
                return;
            }
            if (view == null) view = new BottomFingerprintView(context);
            int size = Math.max(32, Math.min(76, prefs.getInt("bottom_size", 48)));
            int alpha = Math.max(20, Math.min(100, prefs.getInt("bottom_alpha", 72)));
            view.setIndicatorAlpha(alpha);
            view.setIndicatorStyle(prefs.getInt("breath_style", 0));
            view.setIndicatorColor(prefs.getInt("bottom_color", 0));
            view.setIndicatorFillEnabled(prefs.getBoolean("bottom_fill_enabled", false));
            view.setIndicatorFillCircleSize(prefs.getInt("bottom_fill_circle_size", 115));
            view.setIndicatorStrokeWidth(prefs.getInt("bottom_stroke", 2));
            int breathSpeed = Math.max(700, Math.min(3000, prefs.getInt("breath_speed", 1350)));
            int px = Math.round(size * context.getResources().getDisplayMetrics().density);
            int position = Math.max(0, Math.min(2, prefs.getInt("position", 2)));
            int screenHeight = context.getResources().getDisplayMetrics().heightPixels;
            float centerRatio = position == 0 ? 0.66f : position == 1 ? 0.75f : 0.82f;
            int topY = Math.max(0, Math.round(screenHeight * centerRatio - px * 0.5f));
            if (!attached) {
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        px, px, WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.y = topY;
                manager.addView(view, lp);
                attached = true;
            } else {
                try {
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) view.getLayoutParams();
                    lp.width = px;
                    lp.height = px;
                    lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                    lp.y = topY;
                    manager.updateViewLayout(view, lp);
                } catch (Throwable ignored) { }
            }
            if (visible) {
                boolean wasVisible = view.getVisibility() == View.VISIBLE;
                view.animate().cancel();
                if (!wasVisible) view.setAlpha(0f);
                view.setVisibility(View.VISIBLE);
                view.animate().alpha(1f).setDuration(wasVisible ? 120L : 220L).start();
                view.startBreathing(breathSpeed);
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
        private int indicatorStyle = 0;
        private int indicatorColor = 0xffffffff;
        private boolean indicatorFillEnabled;
        private float indicatorFillCircleSize = 1.15f;
        private float indicatorStrokeWidth = 2.1f;
        private ValueAnimator breathing;
        private int breathingDuration;

        BottomFingerprintView(Context context) {
            super(context);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        void setIndicatorAlpha(int value) { indicatorAlpha = value; invalidate(); }
        void setIndicatorStyle(int value) { indicatorStyle = Math.max(0, Math.min(4, value)); invalidate(); }
        void setIndicatorFillEnabled(boolean enabled) { indicatorFillEnabled = enabled; invalidate(); }
        void setIndicatorFillCircleSize(int percent) {
            indicatorFillCircleSize = Math.max(105, Math.min(140, percent)) / 100f;
            invalidate();
        }
        void setIndicatorColor(int theme) {
            switch (Math.max(0, Math.min(3, theme))) {
                case 1: indicatorColor = 0xff8bdcff; break;
                case 2: indicatorColor = 0xffc5a2ff; break;
                case 3: indicatorColor = 0xff8cf0c2; break;
                default: indicatorColor = 0xffffffff; break;
            }
            invalidate();
        }
        void setIndicatorStrokeWidth(int dpValue) {
            indicatorStrokeWidth = Math.max(1, Math.min(5, dpValue))
                    * getResources().getDisplayMetrics().density;
            invalidate();
        }

        void startBreathing(int durationMs) {
            int safeDuration = Math.max(700, Math.min(3000, durationMs));
            if (breathing != null && breathing.isRunning() && breathingDuration == safeDuration) return;
            if (breathing != null) breathing.cancel();
            breathingDuration = safeDuration;
            breathing = ValueAnimator.ofFloat(0.72f, 1f);
            breathing.setDuration(safeDuration);
            breathing.setRepeatMode(ValueAnimator.REVERSE);
            breathing.setRepeatCount(ValueAnimator.INFINITE);
            breathing.setInterpolator(new AccelerateDecelerateInterpolator());
            breathing.addUpdateListener(a -> { pulse = (float) a.getAnimatedValue(); invalidate(); });
            breathing.start();
        }

        void stopBreathing() {
            if (breathing != null) {
                breathing.cancel();
                breathing = null;
            }
            breathingDuration = 0;
            pulse = 1f;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float scale = Math.min(getWidth(), getHeight()) / 64f;
            int a = Math.round(225f * indicatorAlpha / 100f * pulse);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);

            // Draw a separate solid white disc behind the fingerprint, not a
            // widened white stroke on top of every ridge. Its diameter is adjustable.
            if (indicatorFillEnabled) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xffffffff);
                paint.setAlpha(Math.round(255f * indicatorAlpha / 100f * pulse));
                canvas.drawCircle(cx, cy, 23f * scale * indicatorFillCircleSize, paint);
            }

            paint.setColor((a << 24) | (indicatorColor & 0x00ffffff));
            paint.setStrokeWidth(indicatorStrokeWidth);
            drawIndicatorShape(canvas, cx, cy, scale);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy + 14f * scale, 2.2f * scale, paint);
        }

        private void drawIndicatorShape(Canvas canvas, float cx, float cy, float scale) {
            paint.setStyle(Paint.Style.STROKE);
            if (indicatorStyle == 1) {
                for (int i = 0; i < 4; i++) {
                    float radius = (7f + i * 5f) * scale;
                    canvas.drawCircle(cx, cy, radius, paint);
                }
            } else if (indicatorStyle == 2) {
                for (int i = 0; i < 4; i++) {
                    float y = cy - 12f * scale + i * 8f * scale;
                    float width = (10f + i * 5f) * scale;
                    canvas.drawLine(cx - width, y, cx + width, y, paint);
                }
            } else if (indicatorStyle == 3) {
                for (int i = 0; i < 5; i++) {
                    float radius = (8f + i * 3.5f) * scale;
                    RectF arc = new RectF(cx-radius, cy-radius, cx+radius, cy+radius);
                    canvas.drawArc(arc, 205f + i * 5f, 130f - i * 8f, false, paint);
                }
            } else if (indicatorStyle == 4) {
                // AOSP-inspired lockscreen fingerprint: nested open ridges and a
                // short central stem, drawn with the same restrained line language.
                Path outer = new Path();
                outer.moveTo(cx - 17f * scale, cy + 9f * scale);
                outer.cubicTo(cx - 20f * scale, cy - 15f * scale,
                        cx + 20f * scale, cy - 15f * scale, cx + 17f * scale, cy + 9f * scale);
                canvas.drawPath(outer, paint);

                Path middle = new Path();
                middle.moveTo(cx - 12f * scale, cy + 9f * scale);
                middle.cubicTo(cx - 14f * scale, cy - 8f * scale,
                        cx + 14f * scale, cy - 8f * scale, cx + 12f * scale, cy + 9f * scale);
                canvas.drawPath(middle, paint);

                Path inner = new Path();
                inner.moveTo(cx - 7f * scale, cy + 8f * scale);
                inner.cubicTo(cx - 8f * scale, cy - 2f * scale,
                        cx + 8f * scale, cy - 2f * scale, cx + 7f * scale, cy + 8f * scale);
                canvas.drawPath(inner, paint);

                Path left = new Path();
                left.moveTo(cx - 17f * scale, cy + 3f * scale);
                left.cubicTo(cx - 18f * scale, cy + 12f * scale,
                        cx - 15f * scale, cy + 17f * scale, cx - 11f * scale, cy + 20f * scale);
                canvas.drawPath(left, paint);

                Path right = new Path();
                right.moveTo(cx + 17f * scale, cy + 3f * scale);
                right.cubicTo(cx + 18f * scale, cy + 12f * scale,
                        cx + 15f * scale, cy + 17f * scale, cx + 11f * scale, cy + 20f * scale);
                canvas.drawPath(right, paint);

                canvas.drawLine(cx, cy + 1f * scale, cx, cy + 17f * scale, paint);
            } else {
                for (int i = 0; i < 5; i++) {
                    float w = (7f + i * 3.8f) * scale;
                    float top = cy - (13f + (i % 2) * 2f) * scale;
                    Path path = new Path();
                    path.moveTo(cx - w, cy + 12f * scale);
                    path.cubicTo(cx - w * 1.15f, top, cx + w * 1.15f, top, cx + w, cy + 12f * scale);
                    canvas.drawPath(path, paint);
                }
            }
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
                            // The diagnostic bridge must exist even when no lockscreen
                            // scan ever runs; otherwise the panel stays empty and the
                            // user cannot tell "no events" from "broken channel".
                            LockscreenDiag.attach(appContext);
                            LockscreenDiag.record(remotePrefs,
                                    "module: SystemUI attached, diagnostic bridge ready");
                            LockscreenDiag.flush(remotePrefs);
                            Looper looper = Looper.getMainLooper();
                            if (looper != null) mainHandler = new Handler(looper);
                            // Second, view-tree based bootstrap in case this attach
                            // hook was the only initializer that actually fired.
                            ensureDiagnosticsBootstrapped(appContext);
                            if ("com.android.systemui".equals(packageName)) {
                                // Create the fingerprint overlay lazily, only when requested.
                                if (overlay == null) overlay = new Overlay(appContext);
                                registerSystemUiScreenReceiver(appContext);
                            } else if ("com.android.launcher3".equals(packageName)) {
                                registerLauncherUnlockReceiver(appContext);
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

    /**
     * ACTION_USER_PRESENT is delivered after keyguard dismissal. Launcher3 commonly
     * remains resumed underneath Keyguard, so onResume/onWindowFocusChanged alone
     * are not reliable unlock signals.
     */
    private static void registerLauncherUnlockReceiver(Context context) {
        if (context == null || launcherUnlockReceiver != null) return;
        synchronized (FingerprintFxEntry.class) {
            if (launcherUnlockReceiver != null) return;
            try {
                android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context receiverContext, Intent intent) {
                        if (intent == null || !Intent.ACTION_USER_PRESENT.equals(intent.getAction())) return;
                        Handler handler = mainHandler;
                        if (handler == null) return;
                        handler.post(() -> {
                            try {
                                WeakReference<Activity> reference = launcherActivity;
                                Activity activity = reference == null ? null : reference.get();
                                android.content.SharedPreferences prefs = launcherPrefs;
                                if (activity == null || activity.isFinishing() || activity.isDestroyed()
                                        || prefs == null || !prefs.getBoolean("desktop_enabled", false)
                                        || prefs.getBoolean("auto_disabled", false)) {
                                    Log.i(TAG, "Unlock broadcast received; desktop animation is unavailable or disabled");
                                    return;
                                }
                                long recorded = prefs.getLong("last_screen_unlock", 0L);
                                long stamp = recorded > lastDesktopAnimation
                                        ? recorded : Math.max(System.currentTimeMillis(), lastDesktopAnimation + 1L);
                                Log.i(TAG, "Launcher received ACTION_USER_PRESENT; starting workspace reveal immediately");
                                scheduleDesktopAnimation(activity);
                            } catch (Throwable error) {
                                Log.w(TAG, "Could not start desktop animation after user-present broadcast", error);
                            }
                        });
                    }
                };
                context.registerReceiver(receiver, new android.content.IntentFilter(Intent.ACTION_USER_PRESENT));
                launcherUnlockReceiver = receiver;
                Log.i(TAG, "Launcher ACTION_USER_PRESENT receiver registered");
            } catch (Throwable error) {
                Log.w(TAG, "Could not register Launcher unlock receiver", error);
            }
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
            if (prefs == null || !prefs.getBoolean("enabled", false)
                    || prefs.getBoolean("auto_disabled", false)
                    || (success && !prefs.getBoolean("success", false))
                    || (!success && !prefs.getBoolean("failure", false))) return;
            boolean text = prefs.getBoolean("text", false);
            int style = prefs == null ? (success ? 0 : 1)
                    : prefs.getInt(success ? "success_style" : "failure_style", success ? 0 : 1);
            try {
                prepare();
                if (view == null || !attached) return;
                view.configure(duration, alpha, size, position, text, style,
                        prefs.getInt("color_theme", 0), prefs.getInt("glow", 65),
                        prefs.getInt("text_size", 10), prefs.getInt("motion_curve", 1),
                        prefs.getBoolean("enabled", false)
                                && prefs.getBoolean("fingerprint_blur_enabled", false)
                                ? prefs.getInt("fingerprint_blur", 0) : 0);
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
