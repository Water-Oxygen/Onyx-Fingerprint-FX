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
            } catch (Throwable error) {
                log(Log.WARN, TAG, "Remote preferences unavailable; using safe defaults: " + error);
            }
            if (remotePrefs == null || !remotePrefs.getBoolean("auto_disabled", false)) {
                hookNamedMethods(loader, "com.android.keyguard.KeyguardUpdateMonitor",
                        new String[]{"handleFingerprintAuthenticated", "handleFingerprintAuthFailed"});
                hookNamedMethods(loader, "com.android.keyguard.KeyguardUpdateMonitorCallback",
                        new String[]{"onBiometricAuthenticated", "onBiometricAuthFailed"});
                hookKeyguardVisibility(loader);
                hookKeyguardDone(loader);
                hookSystemUiCustomization(loader);
                hookVolumeDialogImpl(loader);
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
            } catch (Throwable error) { log(Log.WARN, TAG, "Launcher3 remote preferences unavailable", error); }
            hookApplicationAttach(loader, targetPackage);
            hookLauncherResume(loader);
            log(Log.INFO, TAG, "Launcher3 desktop icon choreography hooks installed");
        } else {
            detach();
        }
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
                        showBottomIndicator(owner, visible);
                        if (!visible) recordUnlockForDesktop();
                    });
                    Log.i(TAG, "Keyguard monitor visibility changed: visible=" + visible);
                    return result;
                });
            Log.i(TAG, "KeyguardUpdateMonitor.onKeyguardVisibilityChanged hooked");
        } catch (Throwable error) {
            log(Log.WARN, TAG, "Keyguard monitor visibility hook unavailable", error);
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
                                recordUnlockForDesktop();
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

    private void hookSystemUiCustomization(ClassLoader loader) {
        try {
            Method addView = android.view.ViewGroup.class.getDeclaredMethod(
                    "addView", View.class, int.class, android.view.ViewGroup.LayoutParams.class);
            addView.setAccessible(true);
            hook(addView).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object child = chain.getArg(0);
                        if (child instanceof View) applySystemUiCustomizationTree((View) child);
                        return result;
                    });
            // VolumeDialog is shown in its own Window, not necessarily under a
            // SystemUI ViewGroup.addView subtree. Observe WindowManagerGlobal too.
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
                            if (root instanceof View && mainHandler != null) {
                                View target = (View) root;
                                mainHandler.post(() -> applySystemUiCustomizationTree(target));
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
     * Style only VolumeDialogImpl.mDialogView. Do not touch Dialog/Window flags,
     * touchable regions, handler messages, timeout scheduling or dismissal logic.
     * Android 11's own VolumeDialogImpl owns those behaviours.
     */
    private void hookVolumeDialogImpl(ClassLoader loader) {
        try {
            Class<?> type = loader.loadClass("com.android.systemui.volume.VolumeDialogImpl");
            int count = 0;
            for (Method method : type.getDeclaredMethods()) {
                String name = method.getName();
                if (!"initDialog".equals(name) && !"showH".equals(name)
                        && !"addRow".equals(name) && !"initRow".equals(name)
                        && !"updateRowsH".equals(name)
                        && !"updateVolumeRowSliderH".equals(name)
                        && !"updateVolumeRowSlider".equals(name)) continue;
                method.setAccessible(true);
                hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object owner = chain.getThisObject();
                            Object result = chain.proceed();
                            Runnable apply = () -> applyVolumeDialogGlass(owner);
                            Handler handler = mainHandler;
                            if (handler != null) {
                                if (Looper.myLooper() == Looper.getMainLooper()) apply.run();
                                else handler.post(apply);
                            }
                            return result;
                        });
                count++;
            }
            Log.i(TAG, "VolumeDialogImpl safe view hooks installed=" + count);
        } catch (Throwable error) {
            Log.w(TAG, "VolumeDialogImpl safe glass hook unavailable", error);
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

    private static final java.util.WeakHashMap<View, Drawable> originalVolumeChildBackgrounds =
            new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<android.widget.SeekBar, Drawable>
            originalVolumeProgressDrawables = new java.util.WeakHashMap<>();

    /**
     * A track-only glass drawable. It paints translucent depth, a soft upper
     * reflection and restrained edge highlights inside the native track bounds.
     * It deliberately does not draw a surrounding container or button surface.
     */
    private static final class VolumeGlassDrawable extends Drawable {
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int baseColor;
        private final int strokeColor;
        private final float requestedRadius;
        private final float density;
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Path clipPath = new android.graphics.Path();
        private android.graphics.ColorFilter colorFilter;

        VolumeGlassDrawable(int baseColor, int strokeAlpha, float radius, float density) {
            this.baseColor = baseColor;
            this.strokeColor = (Math.max(0, Math.min(255, strokeAlpha)) << 24) | 0x00ffffff;
            this.requestedRadius = radius;
            this.density = Math.max(0.5f, density);
        }

        private int withAlpha(int color, int alpha) {
            return (color & 0x00ffffff) | (Math.max(0, Math.min(255, alpha)) << 24);
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            rect.set(bounds.left + 0.5f, bounds.top + 0.5f,
                    bounds.right - 0.5f, bounds.bottom - 0.5f);
            float radius = Math.min(requestedRadius,
                    Math.min(rect.width(), rect.height()) * 0.5f);
            if (rect.width() <= 0f || rect.height() <= 0f) return;

            int alpha = android.graphics.Color.alpha(baseColor);
            int rgb = baseColor & 0x00ffffff;
            float[] positions = new float[]{0f, 0.48f, 1f};
            int[] fillColors = new int[]{
                    withAlpha(rgb, Math.min(255, Math.round(alpha * 0.92f))),
                    withAlpha(rgb, Math.round(alpha * 0.62f)),
                    withAlpha(rgb, Math.round(alpha * 0.78f))
            };
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setShader(new android.graphics.LinearGradient(
                    rect.left, rect.top, rect.left, rect.bottom,
                    fillColors, positions, android.graphics.Shader.TileMode.CLAMP));
            paint.setColorFilter(colorFilter);
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setShader(null);

            int save = canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW);
            canvas.clipPath(clipPath);

            // Broad, low-opacity reflection gives the track a glass-like surface
            // without creating a second pill or an outer border.
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setShader(new android.graphics.LinearGradient(
                    rect.left, rect.top, rect.left, rect.top + Math.max(1f, rect.height() * 0.58f),
                    new int[]{0x36ffffff, 0x12ffffff, 0x00ffffff},
                    new float[]{0f, 0.42f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setShader(null);

            // A small side reflection adds a liquid highlight while remaining
            // clipped to the exact native seekbar track bounds.
            paint.setShader(new android.graphics.LinearGradient(
                    rect.left, rect.top, rect.right, rect.top,
                    new int[]{0x18ffffff, 0x00ffffff, 0x0affffff},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setShader(null);

            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(0.7f,
                    getResourcesDensity() * 0.65f));
            paint.setColor(strokeColor);
            canvas.drawRoundRect(rect, radius, radius, paint);

            paint.setStrokeWidth(Math.max(0.7f, getResourcesDensity() * 0.55f));
            paint.setColor(0x24ffffff);
            float inset = Math.max(1f, getResourcesDensity());
            if (rect.height() > inset * 2f) {
                canvas.drawLine(rect.left + radius * 0.72f, rect.top + inset,
                        rect.right - radius * 0.72f, rect.top + inset, paint);
            }
            canvas.restoreToCount(save);
            paint.setShader(null);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColorFilter(null);
        }

        private float getResourcesDensity() {
            return density;
        }

        @Override protected void onBoundsChange(android.graphics.Rect bounds) {
            super.onBoundsChange(bounds);
        }
        @Override public void setAlpha(int alpha) {
            paint.setAlpha(Math.max(0, Math.min(255, alpha)));
            invalidateSelf();
        }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) {
            colorFilter = filter;
            paint.setColorFilter(filter);
            invalidateSelf();
        }
        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    private static Drawable createVolumeGlassDrawable(View target,
            android.content.SharedPreferences prefs, boolean compact) {
        int base = android.graphics.Color.parseColor(
                prefs.getString("volume_glass_color", "#B820242C"));
        int alphaPercent = Math.max(10, Math.min(100,
                prefs.getInt("volume_glass_alpha", 72)));
        int fill = (base & 0x00ffffff)
                | (Math.round(android.graphics.Color.alpha(base) * alphaPercent / 100f) << 24);
        int edgePercent = Math.max(0, Math.min(100,
                prefs.getInt("volume_glass_stroke_alpha", 42)));
        int edgeAlpha = Math.round(255f * edgePercent / 100f);
        float density = target.getResources().getDisplayMetrics().density;
        float radius = Math.max(8, Math.min(64,
                prefs.getInt("volume_glass_radius", 28))) * density;
        return new VolumeGlassDrawable(fill, edgeAlpha,
                compact ? Math.min(radius, dpFor(target, 22)) : radius, density);
    }

    private static int dpFor(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }

    private static void applyVolumeGlassToSeekBar(android.widget.SeekBar seek,
            android.content.SharedPreferences prefs) {
        try {
            if (!originalVolumeProgressDrawables.containsKey(seek)) {
                originalVolumeProgressDrawables.put(seek, seek.getProgressDrawable());
            }
            Drawable original = originalVolumeProgressDrawables.get(seek);
            if (original == null) {
                Log.w(TAG, "Volume SeekBar has no progress drawable; id="
                        + seek.getId());
                return;
            }
            Drawable.ConstantState state = original.getConstantState();
            Drawable working = state != null
                    ? state.newDrawable(seek.getResources()).mutate() : original.mutate();
            if (!(working instanceof android.graphics.drawable.LayerDrawable)) {
                Log.w(TAG, "Volume SeekBar progress drawable is not a LayerDrawable: "
                        + working.getClass().getName());
                return;
            }

            android.graphics.drawable.LayerDrawable layers =
                    (android.graphics.drawable.LayerDrawable) working;

            // The supplied Android 11 resource volume_dialog_seekbar.xml has ONE
            // layer and its ID is android.R.id.progress (0x0102000d), not
            // android.R.id.background. Its child is a ClipDrawable. Looking up
            // android.R.id.background made the old implementation return early
            // every time, so no glass was ever drawn.
            int layerIndex = layers.findIndexByLayerId(android.R.id.progress);
            int layerId = android.R.id.progress;
            if (layerIndex < 0) {
                // Keep compatibility with ROMs that use a conventional seekbar
                // background layer instead of AOSP's clipped progress-only track.
                layerIndex = layers.findIndexByLayerId(android.R.id.background);
                layerId = android.R.id.background;
            }
            if (layerIndex < 0) {
                Log.w(TAG, "No supported volume track layer; layerCount="
                        + layers.getNumberOfLayers() + " seekId=" + seek.getId());
                return;
            }

            Drawable layer = layers.getDrawable(layerIndex);
            Drawable glass = createVolumeGlassDrawable(seek, prefs, true);
            Drawable wrapper = layer;
            int unwrapCount = 0;
            while (wrapper instanceof android.graphics.drawable.InsetDrawable
                    && unwrapCount++ < 4) {
                wrapper = ((android.graphics.drawable.InsetDrawable) wrapper).getDrawable();
            }

            if (wrapper instanceof android.graphics.drawable.ClipDrawable) {
                // Preserve AOSP's original ClipDrawable instance, gravity,
                // orientation and level. Replacing only its child keeps the
                // volume-dependent fill length and touch/progress behaviour.
                ((android.graphics.drawable.ClipDrawable) wrapper).setDrawable(glass);
            } else if (layer instanceof android.graphics.drawable.InsetDrawable) {
                // Some ROMs wrap the track directly in an inset drawable.
                ((android.graphics.drawable.InsetDrawable) layer).setDrawable(glass);
            } else {
                // A non-clipped progress layer is safe to replace directly:
                // LayerDrawable continues forwarding its current level/state.
                layers.setDrawable(layerIndex, glass);
            }

            seek.setProgressDrawable(layers);
            seek.invalidate();
            Log.i(TAG, "Volume glass applied to layerId=0x"
                    + Integer.toHexString(layerId) + " layerIndex=" + layerIndex
                    + " child=" + wrapper.getClass().getSimpleName()
                    + " seekId=" + seek.getId());
        } catch (Throwable error) {
            Log.w(TAG, "Could not apply glass to native volume track", error);
        }
    }

    private static void styleVolumeTree(View root,
            android.content.SharedPreferences prefs, boolean isRoot) {
        styleVolumeTree(root, prefs, isRoot, 0);
    }

    private static void styleVolumeTree(View root,
            android.content.SharedPreferences prefs, boolean isRoot, int depth) {
        if (root == null || depth > 32) return;

        // The row layout supplied with this ROM marks each volume row's outer
        // FrameLayout with android:tag="row". Remove only that container surface;
        // keep icon/accessory-button backgrounds native and never add glass to them.
        Object tag = root.getTag();
        if ("row".equals(tag)) {
            if (!originalVolumeChildBackgrounds.containsKey(root)) {
                originalVolumeChildBackgrounds.put(root, root.getBackground());
            }
            root.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }

        // The glass is applied only to the actual SeekBar's clipped progress
        // track. Parent row backgrounds are kept transparent, not glass-skinned.
        if (root instanceof android.widget.SeekBar) {
            applyVolumeGlassToSeekBar((android.widget.SeekBar) root, prefs);
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                styleVolumeTree(group.getChildAt(i), prefs, false, depth + 1);
            }
        }
    }

    private static void restoreVolumeTree(View root) {
        if (root == null) return;
        if (root instanceof android.widget.SeekBar
                && originalVolumeProgressDrawables.containsKey((android.widget.SeekBar) root)) {
            android.widget.SeekBar seek = (android.widget.SeekBar) root;
            seek.setProgressDrawable(originalVolumeProgressDrawables.remove(seek));
        }
        if (originalVolumeChildBackgrounds.containsKey(root)) {
            root.setBackground(originalVolumeChildBackgrounds.remove(root));
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) restoreVolumeTree(group.getChildAt(i));
        }
    }

    private static void applyVolumeDialogGlass(Object owner) {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (owner == null || prefs == null) return;
            View dialog = null;
            View rows = null;
            Class<?> type = owner.getClass();
            while (type != null) {
                try {
                    Field field = type.getDeclaredField("mDialogView");
                    field.setAccessible(true);
                    Object value = field.get(owner);
                    if (value instanceof View) dialog = (View) value;
                } catch (NoSuchFieldException ignored) { }
                try {
                    Field field = type.getDeclaredField("mDialogRowsView");
                    field.setAccessible(true);
                    Object value = field.get(owner);
                    if (value instanceof View) rows = (View) value;
                } catch (NoSuchFieldException ignored) { }
                type = type.getSuperclass();
            }
            if (dialog == null) {
                Log.w(TAG, "VolumeDialogImpl.mDialogView not found");
                return;
            }
            if (!prefs.getBoolean("volume_glass_enabled", false)) {
                restoreVolumeTree(dialog);
                if (originalVolumeBackgrounds.containsKey(dialog)) {
                    dialog.setBackground(originalVolumeBackgrounds.remove(dialog));
                }
                return;
            }
            // Keep the outer VolumeDialog and all row/button containers completely
            // unskinned. The only glass drawable is attached to the SeekBar itself.
            if (!originalVolumeBackgrounds.containsKey(dialog)) {
                originalVolumeBackgrounds.put(dialog, dialog.getBackground());
            }
            dialog.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            dialog.setClipToOutline(false);
            // mDialogView is the whole dialog; mDialogRowsView is the exact
            // AOSP row host. Prefer the latter so media-output and accessory
            // controls are never accidentally treated as volume sliders.
            styleVolumeTree(rows != null ? rows : dialog, prefs, true);
            dialog.invalidate();
        } catch (Throwable error) {
            Log.w(TAG, "Volume glass styling skipped", error);
        }
    }

    private static void applySystemUiCustomizationTree(View root) {
        if (root == null) return;
        android.content.SharedPreferences prefs = remotePrefs;
        if (prefs == null) return;
        boolean anyCustomizationEnabled = prefs.getBoolean("volume_glass_enabled", false)
                || prefs.getBoolean("status_clock_bg_enabled", false)
                || prefs.getBoolean("status_clock_text_bold", false)
                || prefs.getBoolean("status_clock_text_color_enabled", false)
                || prefs.getInt("status_clock_text_size", 100) != 100
                || prefs.getBoolean("notification_enabled", false)
                || prefs.getBoolean("lockscreen_enabled", false)
                || prefs.getBoolean("lockscreen_tiles_enabled", false)
                || prefs.getBoolean("qs_enabled", false);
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
            // VolumeDialog is styled only through its exact mDialogView field hook.
            // Never paint arbitrary VolumeRow/child views from the generic window scan.
            boolean statusClock = view instanceof TextView && isStatusClockView(view);
            if (statusClock) {
                applyStatusClockBackground((TextView) view, prefs);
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
                enabled = prefs.getBoolean("lockscreen_enabled", false);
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
                    + "|" + (lockscreenClock ? prefs.getInt("lockscreen_clock_bg_radius", 20) : 20);
            String previous = styledSystemUiViews.get(view);
            if (signature.equals(previous)) return;
            if (lockscreenClock) applyLockscreenClockStyle(view, prefs, enabled);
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
            if (lockscreenClock) applyLockscreenClockStyle(view, prefs, true);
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
        } catch (Throwable error) {
            Log.w(TAG, "Lockscreen clock styling skipped", error);
        }
    }

    private static boolean isVolumePanelView(View view) {
        if (view == null) return false;
        if (hasViewType(view, "VolumeDialog")) return true;
        try {
            int id = view.getId();
            if (id == View.NO_ID) return false;
            String name = view.getResources().getResourceEntryName(id).toLowerCase(java.util.Locale.ROOT);
            return name.contains("volume_dialog") || name.contains("volume_panel")
                    || name.equals("volume_dialog_container") || name.equals("volume_rows");
        } catch (Throwable ignored) { return false; }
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

    private static void applyStatusClockBackground(TextView clock,
            android.content.SharedPreferences prefs) {
        if (!originalStatusClockTextSizes.containsKey(clock)) {
            originalStatusClockTextSizes.put(clock, clock.getTextSize());
            originalStatusClockTypefaces.put(clock, clock.getTypeface());
            originalStatusClockTextColors.put(clock, clock.getTextColors());
        }
        boolean backgroundEnabled = prefs.getBoolean("status_clock_bg_enabled", false);
        boolean bold = prefs.getBoolean("status_clock_text_bold", false);
        boolean customColor = prefs.getBoolean("status_clock_text_color_enabled", false);
        try {
            if (!backgroundEnabled) {
                clock.setBackground(null);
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

    private static final java.util.WeakHashMap<View, Drawable> originalVolumeBackgrounds =
            new java.util.WeakHashMap<>();

    private static void applyGlassBackground(View target,
            android.content.SharedPreferences prefs) {
        if (target == null || prefs == null) return;
        if (!prefs.getBoolean("volume_glass_enabled", false)) {
            if (originalVolumeBackgrounds.containsKey(target)) {
                target.setBackground(originalVolumeBackgrounds.remove(target));
            }
            return;
        }
        try {
            if (!originalVolumeBackgrounds.containsKey(target)) {
                originalVolumeBackgrounds.put(target, target.getBackground());
            }
            int base = android.graphics.Color.parseColor(
                    prefs.getString("volume_glass_color", "#B820242C"));
            int alpha = Math.max(10, Math.min(100, prefs.getInt("volume_glass_alpha", 72)));
            int fill = (base & 0x00ffffff) | (Math.round(255f * alpha / 100f) << 24);
            int edgeAlpha = Math.max(0, Math.min(100,
                    prefs.getInt("volume_glass_stroke_alpha", 42)));
            int stroke = (Math.round(255f * edgeAlpha / 100f) << 24) | 0x00ffffff;
            float density = target.getResources().getDisplayMetrics().density;
            float radius = Math.max(8, Math.min(40,
                    prefs.getInt("volume_glass_radius", 24))) * density;
            GradientDrawable glass = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{fill | 0x08000000, fill, fill});
            glass.setCornerRadius(radius);
            glass.setStroke(0, android.graphics.Color.TRANSPARENT);
            target.setBackground(glass);
            // Keep the platform's original window, touch-region and timeout behaviour intact.
            target.invalidate();
        } catch (Throwable error) { Log.w(TAG, "Volume glass styling skipped", error); }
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
                if (!originalDockIconTransforms.containsKey(icon)) {
                    originalDockIconTransforms.put(icon, new float[]{
                            icon.getScaleX(), icon.getScaleY(), icon.getAlpha(),
                            icon.getTranslationX(), icon.getTranslationY()});
                }
                float[] original = originalDockIconTransforms.get(icon);
                int[] loc = new int[2];
                icon.getLocationOnScreen(loc);
                float currentDx = icon.getTranslationX() - original[3];
                float currentDy = icon.getTranslationY() - original[4];
                originalCentersX[i] = loc[0] + icon.getWidth() / 2f - currentDx;
                originalCentersY[i] = loc[1] + icon.getHeight() / 2f - currentDy;
                iconWidths[i] = icon.getWidth();
                totalIconWidth += iconWidths[i];
                groupCenterY += originalCentersY[i];
            }
            groupCenterY /= icons.size();

            int gapDp = Math.max(0, Math.min(80,
                    prefs.getInt("dock_glass_icon_gap", 8)));
            int gapPx = Math.round(gapDp * density);
            int groupWidth = totalIconWidth + gapPx * Math.max(0, icons.size() - 1);
            int paddingH = Math.max(0, Math.min(96,
                    prefs.getInt("dock_glass_padding_h", 8)));
            int paddingV = Math.max(0, Math.min(80,
                    prefs.getInt("dock_glass_padding_v", 8)));
            int customWidth = Math.max(1, Math.min(800,
                    prefs.getInt("dock_glass_width", 180)));
            int customHeight = Math.max(1, Math.min(240,
                    prefs.getInt("dock_glass_height", 64)));
            int offsetY = Math.max(-200, Math.min(200,
                    prefs.getInt("dock_glass_offset_y", -10)));
            // Keep the capsule tightly fitted around the clustered icons by default.
            // A user-selected width may enlarge it, but never force a screen-wide bar.
            int desiredWidth = Math.max(groupWidth + Math.round(2 * paddingH * density),
                    Math.round(customWidth * density));
            int maxUsefulWidth = Math.max(groupWidth + Math.round(2 * paddingH * density),
                    Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.78f));
            int barWidth = Math.min(desiredWidth, maxUsefulWidth);
            int barHeight = Math.max(Math.round(customHeight * density),
                    icons.get(0).getHeight() + Math.round(2 * paddingV * density));
            float targetCenterY = groupCenterY + offsetY * density;
            StringBuilder signatureBuilder = new StringBuilder();
            signatureBuilder.append(floating).append('|').append(tuneIcons).append('|')
                    .append(customWidth).append('|').append(customHeight).append('|')
                    .append(gapDp).append('|').append(offsetY).append('|')
                    .append(paddingH).append('|').append(paddingV).append('|')
                    .append(prefs.getInt("dock_glass_radius", 32)).append('|')
                    .append(prefs.getInt("dock_glass_alpha", 68)).append('|')
                    .append(prefs.getInt("dock_glass_stroke_alpha", 34)).append('|')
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
            float targetLeft = hotseatCenterX - groupWidth / 2f;
            int cursor = 0;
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
                } else {
                    icon.animate().cancel();
                    icon.setTranslationX(original[3]);
                    icon.setTranslationY(original[4]);
                    if (!tuneIcons) restoreDockIcon(icon);
                }
                cursor += iconWidths[i] + gapPx;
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
            int left = Math.round(hotseatCenterX - barWidth / 2f - dragLocation[0]);
            int top = Math.round(targetCenterY - barHeight / 2f - dragLocation[1]);

            int base = android.graphics.Color.parseColor(
                    prefs.getString("dock_glass_color", "#B820242C"));
            int alpha = Math.max(10, Math.min(100, prefs.getInt("dock_glass_alpha", 68)));
            int fill = (base & 0x00ffffff) | (Math.round(255f * alpha / 100f) << 24);
            GradientDrawable capsule = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{fill | 0x10000000, fill});
            capsule.setCornerRadius(Math.max(4, Math.min(100,
                    prefs.getInt("dock_glass_radius", 32))) * density);
            capsule.setStroke(Math.max(1, Math.round(density)),
                    (Math.max(0, Math.min(100,
                            prefs.getInt("dock_glass_stroke_alpha", 34))) * 255 / 100 << 24)
                            | 0x00ffffff);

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
    private static void recordUnlockForDesktop() {
        try {
            android.content.SharedPreferences prefs = remotePrefs;
            if (prefs == null || !prefs.getBoolean("desktop_enabled", false)
                    || prefs.getBoolean("auto_disabled", false)) return;
            long stamp = System.currentTimeMillis();
            prefs.edit().putLong("last_screen_unlock", stamp).commit();
            Log.i(TAG, "Desktop unlock event recorded: " + stamp);
        } catch (Throwable error) {
            Log.w(TAG, "Could not record desktop unlock event", error);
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

            Handler handler = mainHandler;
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
        private float indicatorStrokeWidth = 2.1f;
        private ValueAnimator breathing;
        private int breathingDuration;

        BottomFingerprintView(Context context) {
            super(context);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        void setIndicatorAlpha(int value) { indicatorAlpha = value; invalidate(); }
        void setIndicatorStyle(int value) { indicatorStyle = Math.max(0, Math.min(3, value)); invalidate(); }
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
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(indicatorStrokeWidth);
            int a = Math.round(225f * indicatorAlpha / 100f * pulse);
            paint.setColor((a << 24) | (indicatorColor & 0x00ffffff));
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
                                // Create the fingerprint overlay lazily, only when requested.
                                if (overlay == null) overlay = new Overlay(appContext);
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
