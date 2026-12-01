package com.example.fingerprintfx;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextClock;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Map;
import java.util.WeakHashMap;
import java.lang.ref.WeakReference;

/** Lock-screen-only widget overlay manager. Rendering classes below this manager are preserved. */
final class LockscreenWidgetComposer {
    private static final Map<ViewGroup, WeakReference<FrameLayout>> LAYERS =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, View.OnAttachStateChangeListener> ATTACH_RETRIES =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ViewGroup, Runnable> KEYGUARD_RETRIES =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile long unlockGeneration;
    /**
     * Standalone keyguard-layer window. It used to be a force-draw-only diagnostic
     * overlay; 2.4.10 makes it the primary renderer for normal mode too, because
     * injecting into the SystemUI shade tree is covered by the keyguard on many
     * ROMs. Kept on this single verified-visible window type.
     */
    private static volatile FrameLayout diagWindow;
    private static volatile android.view.WindowManager diagWindowManager;
    private static volatile String diagWindowRaw;
    /** SystemUI application context, used for KeyguardManager-only lock checks. */
    private static volatile android.content.Context systemUiContext;
    /**
     * Sticky unlock latch. A completed unlock sets it, and every later attach,
     * retry, shade expansion or QS pull-down is refused while it is set. This is
     * what stops the 2.1 bug where the widgets came back when the notification
     * shade or the control centre was opened after unlocking.
     */
    private static volatile boolean unlockLatched;
    /**
     * Set by ACTION_SCREEN_OFF while latched. Only a screen-off followed by a
     * confirmed locked keyguard clears the latch, so sleep/AOD or an unlocked
     * screen-on can never resurrect the widget layer.
     */
    private static volatile boolean relockArmed;
    /**
     * Uptime of the last confirmed unlock. A relock is only accepted once this
     * window has passed, so the shade / QS surface that briefly still reports a
     * locked keyguard right after unlocking cannot resurrect the widgets.
     */
    private static long lastUnlockUptime;
    private static final long RELOCK_GRACE_MS = 900L;
    private static final String TAG = "WaterWidget";

    private LockscreenWidgetComposer() {}

    private static void removeLayersExcept(ViewGroup activeRoot) {
        java.util.ArrayList<ViewGroup> staleRoots = new java.util.ArrayList<>();
        synchronized (LAYERS) {
            for (ViewGroup root : LAYERS.keySet()) {
                if (root != activeRoot) staleRoots.add(root);
            }
        }
        for (ViewGroup root : staleRoots) removeLayer(root);
    }

    private static boolean containsComposerWidget(View view, int depth) {
        if (view == null || depth > 5) return false;
        String name = view.getClass().getName();
        if (name.startsWith("com.example.fingerprintfx.LockscreenWidgetComposer$")) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsComposerWidget(group.getChildAt(i), depth + 1)) return true;
            }
        }
        return false;
    }

    /**
     * Anchors that can stand in for KeyguardStatusView. OEM skins rename or wrap it
     * (KeyguardRootView, KeyguardClockSwitch); matching only the AOSP name made the
     * whole feature silently inactive on those builds because the scan never found
     * a node to start from.
     */
    static boolean looksLikeKeyguardAnchor(View view) {
        Class<?> type = view == null ? null : view.getClass();
        while (type != null) {
            String name = type.getName();
            if (name.contains("KeyguardStatusView") || name.contains("KeyguardRootView")
                    || name.contains("KeyguardClockSwitch")) return true;
            type = type.getSuperclass();
        }
        return false;
    }

    private static boolean isKeyguardStatusView(View view) {
        return looksLikeKeyguardAnchor(view);
    }

    private static void retryWhenAttached(ViewGroup host, View keyguardStatusView,
                                          SharedPreferences prefs) {
        synchronized (ATTACH_RETRIES) {
            if (ATTACH_RETRIES.containsKey(host)) return;
            WeakReference<ViewGroup> hostRef = new WeakReference<>(host);
            WeakReference<View> statusRef = new WeakReference<>(keyguardStatusView);
            View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    v.removeOnAttachStateChangeListener(this);
                    ViewGroup attachedHost = hostRef.get();
                    View statusView = statusRef.get();
                    if (attachedHost != null) {
                        synchronized (ATTACH_RETRIES) { ATTACH_RETRIES.remove(attachedHost); }
                    }
                    if (statusView != null) apply(statusView, prefs);
                }
                @Override public void onViewDetachedFromWindow(View v) { }
            };
            ATTACH_RETRIES.put(host, listener);
            host.addOnAttachStateChangeListener(listener);
        }
    }

    /**
     * Updated only by the real KeyguardUpdateMonitor visibility transition.
     * Do not infer lockscreen attachment from KeyguardManager: on this ROM it
     * can lag behind the lockscreen surface and prevent the overlay being added.
     */
    private static volatile boolean keyguardVisibleSignal;

    static void onKeyguardVisibilityChanged(boolean visible) {
        // A false visibility callback can mean screen-off, AOD, shade transitions,
        // or a temporary SystemUI surface change. It is not proof of unlock.
        // Keep the last confirmed lockscreen state until dismissForUnlock().
        if (visible) {
            keyguardVisibleSignal = true;
            LockscreenDiag.record(null, "keyguard visible=true (latched=" + unlockLatched
                    + ", armed=" + relockArmed + ")");
        } else {
            LockscreenDiag.record(null, "keyguard visible=false ignored (not an unlock)");
        }
    }

    static boolean isKeyguardVisibleSignal() {
        // Never advertise a lockscreen surface once the session was unlocked: the
        // shade / QS window keeps reporting a keyguard child on several ROMs.
        return keyguardVisibleSignal && !unlockLatched;
    }

    /**
     * Restored 2.1 rule: the lock state comes from KeyguardManager, which is the
     * only check that also held the clock on the screen during keyguard entrance.
     */
    private static boolean isKeyguardLocked(View anchor, SharedPreferences prefs) {
        if (anchor == null) return false;
        // Diagnostic escape hatch: on ROMs whose SystemUI cannot query
        // KeyguardManager this lets the widgets draw while the shade exists, which
        // separates "the gate is wrong" from "the renderer is wrong".
        if (prefs != null && prefs.getBoolean("lockscreen_force_draw", false)) return true;
        try {
            android.app.KeyguardManager manager = (android.app.KeyguardManager)
                    anchor.getContext().getSystemService(android.content.Context.KEYGUARD_SERVICE);
            return manager != null && manager.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Single gate for every render path. Returns true when the caller must not
     * draw anything. The latch is only released after a screen-off plus a
     * confirmed locked keyguard, which is exactly "the next real lockscreen".
     */
    /**
     * A relock needs three independent facts, and no longer needs a screen-off
     * broadcast: the keyguard reports itself visible again, KeyguardManager says
     * the device is locked, and the unlock grace window has expired. Requiring
     * ACTION_SCREEN_OFF used to latch the widgets off permanently on ROMs that
     * never deliver that broadcast to SystemUI (AOD, always-on displays, or a
     * missed registration), which looked exactly like "the clock never shows".
     */
    private static boolean isUnlockBlocking(View anchor, SharedPreferences prefs) {
        // Diagnostic mode means "draw regardless of every gate", latch included.
        // Without this, turning force-draw on after an unlock still refused every
        // attach, which made the switch look completely broken.
        if (prefs != null && prefs.getBoolean("lockscreen_force_draw", false)) return false;
        if (!unlockLatched) return false;
        long sinceUnlock = android.os.SystemClock.uptimeMillis() - lastUnlockUptime;
        // Either truth is enough to call this a new lockscreen session: the monitor's
        // visibility callback, or a screen-off that armed a relock. Requiring both
        // left the latch stuck on ROMs that only deliver one of them.
        boolean newSession = keyguardVisibleSignal || relockArmed;
        if (newSession && sinceUnlock > RELOCK_GRACE_MS
                && isKeyguardLocked(anchor, prefs)) {
            unlockLatched = false;
            relockArmed = false;
            LockscreenDiag.record(prefs, "relock accepted (visible+locked, " + sinceUnlock
                    + "ms after unlock); widgets re-armed");
            return false;
        }
        return true;
    }

    /** Called from the SystemUI screen-off receiver. Never draws by itself. */
    static void onScreenOff() {
        if (unlockLatched) {
            relockArmed = true;
            LockscreenDiag.record(null, "screen off while latched; relock armed");
        }
    }

    static boolean isUnlockLatched() {
        return unlockLatched;
    }

    /**
     * Recovery scans are pointless while the session stays unlocked, but a
     * screen-off must still be allowed to probe once: that probe is what clears
     * the latch on ROMs that never send another keyguard-visible callback.
     */
    /**
     * Recovery scans are the only way apply() gets called on some ROMs. When the
     * latch is held they were skipped entirely, so force-draw never even reached
     * the renderer. Force mode has to open this gate too.
     */
    static boolean allowsRecoveryScan(SharedPreferences prefs) {
        if (prefs != null && prefs.getBoolean("lockscreen_force_draw", false)) return true;
        return !unlockLatched || relockArmed;
    }

    private static boolean isBouncerShowing(View anchor) {
        // Kept for diagnostics only: the restored 2.1 clock rule no longer gates on
        // the bouncer flag, because the reflective field is absent on some ROMs and
        // then hid the clock completely.
        if (anchor == null) return false;
        try {
            ClassLoader loader = anchor.getContext().getClassLoader();
            Class<?> monitorClass = loader.loadClass("com.android.keyguard.KeyguardUpdateMonitor");
            Object monitor = null;
            for (java.lang.reflect.Method method : monitorClass.getDeclaredMethods()) {
                if (!"getInstance".equals(method.getName())
                        || method.getParameterTypes().length != 1
                        || !android.content.Context.class.isAssignableFrom(method.getParameterTypes()[0])) {
                    continue;
                }
                method.setAccessible(true);
                monitor = method.invoke(null, anchor.getContext());
                if (monitor != null) break;
            }
            if (monitor != null) {
                java.lang.reflect.Field bouncer = monitorClass.getDeclaredField("mBouncer");
                bouncer.setAccessible(true);
                return Boolean.TRUE.equals(bouncer.get(monitor));
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /**
     * Retry briefly because KeyguardManager can lag behind the keyguard surface.
     * This avoids depending on another SystemUI hierarchy scan to trigger rendering.
     */
    private static void retryUntilKeyguardLocked(View statusView, ViewGroup host,
                                                  SharedPreferences prefs) {
        synchronized (KEYGUARD_RETRIES) {
            if (KEYGUARD_RETRIES.containsKey(host)) return;
            WeakReference<View> statusRef = new WeakReference<>(statusView);
            WeakReference<ViewGroup> hostRef = new WeakReference<>(host);
            final int[] attempts = {0};
            Runnable[] task = new Runnable[1];
            task[0] = () -> {
                ViewGroup currentHost = hostRef.get();
                View currentStatus = statusRef.get();
                if (currentHost == null || currentStatus == null
                        || !prefs.getBoolean("lockscreen_widgets_enabled", false)
                        || isUnlockBlocking(currentStatus, prefs)) {
                    if (currentHost != null) {
                        synchronized (KEYGUARD_RETRIES) { KEYGUARD_RETRIES.remove(currentHost); }
                    }
                    return;
                }
                if (isKeyguardLocked(currentStatus, prefs)) {
                    synchronized (KEYGUARD_RETRIES) { KEYGUARD_RETRIES.remove(currentHost); }
                    apply(currentStatus, prefs);
                    return;
                }
                if (++attempts[0] >= 40) {
                    synchronized (KEYGUARD_RETRIES) { KEYGUARD_RETRIES.remove(currentHost); }
                    android.util.Log.w(TAG, "Keyguard retry window expired after extended wait; awaiting next visibility event");
                    return;
                }
                currentHost.postDelayed(task[0], 180L);
            };
            KEYGUARD_RETRIES.put(host, task[0]);
            host.postDelayed(task[0], 120L);
        }
    }

    private static void cancelKeyguardRetry(ViewGroup host) {
        Runnable pending;
        synchronized (KEYGUARD_RETRIES) { pending = KEYGUARD_RETRIES.remove(host); }
        if (pending != null) host.removeCallbacks(pending);
    }

    /** Remove overlay containers left by pre-2.2 versions, which were attached to the
     * small KeyguardStatusView and caused duplicate/stray clocks after host changes. */
    private static void purgeLegacyHostLayers(View keyguardStatusView) {
        if (!(keyguardStatusView instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) keyguardStatusView;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child instanceof FrameLayout
                    && !(child.getTag() instanceof String
                    && ((String) child.getTag()).startsWith("water_lockscreen_widget_layer|"))
                    && containsComposerWidget(child, 0)) {
                group.removeView(child);
                android.util.Log.w(TAG, "Removed legacy widget layer from KeyguardStatusView");
            }
        }
    }

    /** Called when SystemUI creates/replaces the full-screen keyguard window. */
    static void onNotificationShadeWindowAttached(View view) {
        if (view == null || !view.isAttachedToWindow()) return;
        android.util.Log.d(TAG, "NotificationShadeWindowView attached; waiting for hierarchy population");
    }

    /** Called when SystemUI destroys/replaces the full-screen keyguard window. */
    static void onNotificationShadeWindowDetached(View view) {
        if (!(view instanceof ViewGroup)) return;
        Class<?> type = view.getClass();
        boolean shadeWindow = false;
        while (type != null) {
            if (type.getName().contains("NotificationShadeWindowView")) {
                shadeWindow = true;
                break;
            }
            type = type.getSuperclass();
        }
        if (!shadeWindow) return;
        ViewGroup host = (ViewGroup) view;
        removeLayer(host);
        android.util.Log.i(TAG, "NotificationShadeWindowView detached; stale widget layer discarded");
    }

    static boolean hasAnyLayer() {
        synchronized (LAYERS) {
            java.util.Iterator<Map.Entry<ViewGroup, WeakReference<FrameLayout>>> it =
                    LAYERS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<ViewGroup, WeakReference<FrameLayout>> entry = it.next();
                FrameLayout layer = entry.getValue() == null ? null : entry.getValue().get();
                if (entry.getKey() == null || layer == null || layer.getParent() == null) it.remove();
                else return true;
            }
            return false;
        }
    }

    /**
     * The KeyguardStatusView is only the discovery anchor, not an overlay host:
     * it participates in the lockscreen's vertical layout and is often only as
     * tall as the clock block. Attach the transparent widget layer to the full-screen
     * NotificationShadeWindowView FrameLayout instead, so it cannot consume layout
     * space or push notifications down.
     */
    private static FrameLayout findNotificationShadeHost(View keyguardStatusView) {
        View current = keyguardStatusView;
        for (int depth = 0; current != null && depth < 24; depth++) {
            if (current instanceof FrameLayout) {
                Class<?> type = current.getClass();
                while (type != null) {
                    if (type.getName().contains("NotificationShadeWindowView")) {
                        return (FrameLayout) current;
                    }
                    type = type.getSuperclass();
                }
            }
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    private static String describe(View view) {
        if (view == null) return "null";
        return view.getClass().getName() + " " + view.getWidth() + "x" + view.getHeight();
    }

    /** Force toggles the debug frame, so it must invalidate the cached window. */
    private static String windowSignature(String raw, SharedPreferences prefs) {
        return raw + "|force=" + (prefs != null
                && prefs.getBoolean("lockscreen_force_draw", false));
    }

    /**
     * The keyguard-layer window is the primary renderer in both modes. On many ROMs
     * a view injected into NotificationShadeWindowView is simply covered by the
     * keyguard window, which is why normal mode stayed blank while force mode (on
     * the standalone window) showed up. Mounting everything on one verified-visible
     * window removes that split behaviour.
     */
    private static void ensureDiagnosticWindow(android.content.Context context,
                                               String raw, SharedPreferences prefs) {
        String signature = windowSignature(raw, prefs);
        if (diagWindow != null && signature.equals(diagWindowRaw)
                && diagWindow.isAttachedToWindow()) return;
        if (diagWindow != null) removeDiagnosticWindow(prefs);
        LockscreenDiag.attach(context);
        try {
            android.view.WindowManager manager = (android.view.WindowManager)
                    context.getSystemService(android.content.Context.WINDOW_SERVICE);
            if (manager == null) {
                LockscreenDiag.record(prefs, "diagnostic window: no WindowManager");
                return;
            }
            FrameLayout windowLayer = new FrameLayout(context);
            windowLayer.setClipChildren(false);
            windowLayer.setClipToPadding(false);
            windowLayer.setClickable(false);
            windowLayer.setFocusable(false);
            windowLayer.setTag("water_lockscreen_widget_layer|window");
            // Root cause of "it only shows after unlocking": TYPE_APPLICATION_OVERLAY
            // sits below the keyguard window, so addView() succeeded while the layer
            // stayed completely covered. Mount on a keyguard-layer type and keep
            // FLAG_SHOW_WHEN_LOCKED on every attempt, with graceful fallbacks for
            // ROMs that reject the higher type.
            int baseFlags = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED;
            int[] windowTypes = new int[]{
                    android.view.WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG,
                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            };
            boolean mounted = false;
            for (int type : windowTypes) {
                try {
                    android.view.WindowManager.LayoutParams params =
                            new android.view.WindowManager.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    type, baseFlags,
                                    android.graphics.PixelFormat.TRANSLUCENT);
                    params.setTitle("Water-Lockscreen-Diagnostic");
                    manager.addView(windowLayer, params);
                    LockscreenDiag.record(prefs, "diagnostic window mounted: type=" + type
                            + ", showWhenLocked=true, mode="
                            + (prefs.getBoolean("lockscreen_force_draw", false) ? "force" : "normal"));
                    mounted = true;
                    break;
                } catch (Throwable error) {
                    LockscreenDiag.record(prefs, "diagnostic window type=" + type
                            + " rejected: " + error);
                }
            }
            if (!mounted) {
                LockscreenDiag.record(prefs, "diagnostic window: every window type failed");
                return;
            }
            diagWindowManager = manager;
            diagWindow = windowLayer;
            diagWindowRaw = signature;
            // rebuild() bails out when the host has no measured size. A freshly
            // added window can still be 0x0 on the first frame, so retry briefly
            // instead of silently never drawing the frame at all.
            final Runnable[] render = new Runnable[1];
            final int[] attempts = {0};
            render[0] = () -> {
                if (diagWindow != windowLayer) return;
                if (windowLayer.getWidth() <= 0 || windowLayer.getHeight() <= 0) {
                    windowLayer.postDelayed(render[0], 60L);
                    return;
                }
                try {
                    rebuild(windowLayer, windowLayer, raw, prefs, true);
                    // KeyguardManager can lag behind the keyguard surface for a few
                    // frames, in which case rebuild() deliberately draws nothing.
                    // Retry briefly so the clock is not lost forever on that ROM.
                    if (windowLayer.getChildCount() == 0 && ++attempts[0] < 20) {
                        windowLayer.postDelayed(render[0], 120L);
                        return;
                    }
                    LockscreenDiag.record(prefs, "diagnostic window rendered: "
                            + windowLayer.getWidth() + "x" + windowLayer.getHeight()
                            + ", children=" + windowLayer.getChildCount());
                    LockscreenDiag.flush(prefs);
                } catch (Throwable error) {
                    LockscreenDiag.record(prefs, "diagnostic window render failed: " + error);
                }
            };
            windowLayer.post(render[0]);
        } catch (Throwable error) {
            LockscreenDiag.record(prefs, "diagnostic window failed: " + error);
        }
    }

    /**
     * Normal mode now uses the very same keyguard-layer window that force mode
     * proved visible, instead of injecting into the SystemUI shade tree (which is
     * covered by the keyguard on this ROM). Runs on SystemUI attach, preference
     * changes, keyguard visibility and screen-on; a light heartbeat covers the rest.
     */
    static void onSystemUiReady(android.content.Context context,
                                SharedPreferences prefs) {
        if (context == null) return;
        LockscreenDiag.attach(context);
        systemUiContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        if (prefs == null) return;
        LockscreenDiag.record(prefs, "window: sync, mode="
                + (prefs.getBoolean("lockscreen_force_draw", false) ? "force" : "normal")
                + ", locked=" + isDeviceLocked() + ", enabled="
                + prefs.getBoolean("lockscreen_widgets_enabled", false));
        updateStandaloneWindow(prefs);
        startLockscreenHeartbeat(prefs);
    }

    /**
     * A 500ms poll of KeyguardManager removes every timing dependency. Broadcasts
     * (screen on/off, user present), the keyguard visibility callback and the
     * Application.attach hook can all be missed on different ROMs; polling cannot.
     * The window itself is kept mounted and only its visibility is toggled, so an
     * unlocked launcher is never covered and a relock needs no re-attach event.
     */
    private static volatile boolean heartbeatRunning;
    private static volatile Boolean lastHeartbeatLocked;
    private static final long HEARTBEAT_MS = 500L;
    /** Explicit signal from the SystemUI bouncer transition hook. */
    private static volatile boolean bouncerSignal;
    private static volatile long bouncerSignalUptime;
    private static volatile boolean bouncerSignalExpiredLogged;
    private static volatile Boolean lastBouncerActive;
    private static volatile java.lang.reflect.Method bouncerQueryMethod;
    private static volatile boolean bouncerQueryTried;
    /** A stale "shown" hook must never hide the clock page forever. */
    private static final long BOUNCER_SIGNAL_TTL_MS = 20000L;

    private static void startLockscreenHeartbeat(final SharedPreferences prefs) {
        if (heartbeatRunning) return;
        synchronized (LockscreenWidgetComposer.class) {
            if (heartbeatRunning) return;
            heartbeatRunning = true;
        }
        final android.os.Handler handler =
                new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            try { updateStandaloneWindow(prefs); }
            catch (Throwable ignored) { }
            handler.postDelayed(tick[0], HEARTBEAT_MS);
        };
        handler.postDelayed(tick[0], HEARTBEAT_MS);
        LockscreenDiag.record(prefs, "heartbeat started (500ms KeyguardManager poll)");
    }

    private static void updateStandaloneWindow(SharedPreferences prefs) {
        android.content.Context context = systemUiContext;
        if (context == null || prefs == null) return;
        boolean force = prefs.getBoolean("lockscreen_force_draw", false);
        boolean enabled = prefs.getBoolean("lockscreen_widgets_enabled", false);
        // "lockscreen_hide_on_bouncer" is a user-facing switch (default on). When
        // it is off, widgets keep showing on the pattern / PIN / password page.
        boolean hideOnBouncer = prefs.getBoolean("lockscreen_hide_on_bouncer", true);
        boolean locked = isDeviceLocked();
        boolean bouncer = isBouncerActive();
        // Log only transitions, never every tick, so the ring buffer stays useful
        // and the user can see exactly when the device locked / unlocked and when
        // the pattern / PIN page was entered or left.
        Boolean previous = lastHeartbeatLocked;
        Boolean previousBouncer = lastBouncerActive;
        if (previous == null || previous.booleanValue() != locked
                || previousBouncer == null || previousBouncer.booleanValue() != bouncer) {
            lastHeartbeatLocked = Boolean.valueOf(locked);
            lastBouncerActive = Boolean.valueOf(bouncer);
            LockscreenDiag.record(prefs, "heartbeat: keyguard locked=" + locked
                    + ", bouncer=" + bouncer + ", hideOnBouncer=" + hideOnBouncer
                    + ", mode=" + (force ? "force" : "normal"));
        }
        FrameLayout window = diagWindow;
        if (!force && !enabled) {
            if (window != null) window.setVisibility(View.INVISIBLE);
            return;
        }
        // Pattern / PIN / password entry: only hide when the switch is on. Users who
        // want the widgets on the credential page can disable it and nothing hides.
        // Returning to the lockscreen clock page restores them either way.
        if (bouncer && hideOnBouncer) {
            if (window != null) window.setVisibility(View.INVISIBLE);
            return;
        }
        // 2.1 clock rule: KeyguardManager is the only gate. In force mode the
        // diagnostic window stays visible regardless, as before.
        if (!force && !locked) {
            if (window != null) window.setVisibility(View.INVISIBLE);
            return;
        }
        String raw = prefs.getString("lockscreen_widget_layout", "[]");
        ensureDiagnosticWindow(context, raw, prefs);
        FrameLayout current = diagWindow;
        if (current != null && current.getVisibility() != View.VISIBLE) {
            current.setVisibility(View.VISIBLE);
            current.invalidate();
        }
    }

    /** Called from the SystemUI bouncer (pattern / PIN / password) transition hook. */
    static void onBouncerVisibilityChanged(boolean showing) {
        bouncerSignal = showing;
        bouncerSignalUptime = android.os.SystemClock.uptimeMillis();
        bouncerSignalExpiredLogged = false;
        LockscreenDiag.record(null, "bouncer: " + (showing ? "shown" : "hidden")
                + " (hide-on-bouncer is user configurable)");
    }

    /**
     * Only hide when a bouncer is positively detected. The old mBouncer-field gate
     * hid the clock permanently on ROMs where that field was absent; here a missing
     * hook, a failed reflection or an expired signal all fall back to "not showing".
     */
    private static boolean isBouncerActive() {
        boolean fresh = bouncerSignal
                && (android.os.SystemClock.uptimeMillis() - bouncerSignalUptime)
                < BOUNCER_SIGNAL_TTL_MS;
        if (fresh) return true;
        if (bouncerSignal && !bouncerSignalExpiredLogged) {
            bouncerSignalExpiredLogged = true;
            LockscreenDiag.record(null,
                    "bouncer: hook signal expired, falling back to reflection / visible");
        }
        Boolean reflected = reflectBouncerState();
        return reflected != null && reflected.booleanValue();
    }

    /** Reflect a real-time bouncer query on KeyguardUpdateMonitor, if the ROM has one. */
    private static Boolean reflectBouncerState() {
        android.content.Context context = systemUiContext;
        if (context == null) return null;
        try {
            Class<?> monitorClass = context.getClassLoader().loadClass(
                    "com.android.keyguard.KeyguardUpdateMonitor");
            Object monitor = null;
            for (java.lang.reflect.Method method : monitorClass.getDeclaredMethods()) {
                if ("getInstance".equals(method.getName())
                        && method.getParameterTypes().length == 1
                        && android.content.Context.class.isAssignableFrom(
                                method.getParameterTypes()[0])) {
                    method.setAccessible(true);
                    monitor = method.invoke(null, context);
                    if (monitor != null) break;
                }
            }
            if (monitor == null) return null;
            java.lang.reflect.Method query = bouncerQueryMethod;
            if (query == null) {
                if (bouncerQueryTried) return null;
                for (java.lang.reflect.Method method : monitorClass.getDeclaredMethods()) {
                    String name = method.getName().toLowerCase(java.util.Locale.US);
                    if (method.getParameterTypes().length == 0
                            && (method.getReturnType() == boolean.class
                                || method.getReturnType() == Boolean.class)
                            && name.contains("bouncer")) {
                        method.setAccessible(true);
                        query = method;
                        break;
                    }
                }
                bouncerQueryMethod = query;
                bouncerQueryTried = true;
            }
            if (query == null) return null;
            Object value = query.invoke(monitor);
            return value instanceof Boolean ? (Boolean) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 2.1 clock rule, independent of any SystemUI anchor view. */
    private static boolean isDeviceLocked() {
        android.content.Context context = systemUiContext;
        if (context == null) return false;
        try {
            android.app.KeyguardManager manager = (android.app.KeyguardManager)
                    context.getSystemService(android.content.Context.KEYGUARD_SERVICE);
            return manager != null && manager.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void removeDiagnosticWindow(SharedPreferences prefs) {
        FrameLayout windowLayer = diagWindow;
        android.view.WindowManager manager = diagWindowManager;
        diagWindow = null;
        diagWindowManager = null;
        diagWindowRaw = null;
        if (windowLayer == null || manager == null) return;
        try {
            manager.removeViewImmediate(windowLayer);
            LockscreenDiag.record(prefs, "diagnostic window removed");
        } catch (Throwable error) {
            LockscreenDiag.record(prefs, "diagnostic window removal failed: " + error);
        }
    }

    /**
     * The shade window is the ideal host because it is full screen and outside the
     * keyguard's vertical layout. Some ROMs rename it or nest it differently, and
     * refusing to draw in that case made the feature look completely broken; fall
     * back to the window root instead, which is still absolute-positioned.
     */
    private static FrameLayout resolveHost(View keyguardStatusView, SharedPreferences prefs) {
        FrameLayout shade = findNotificationShadeHost(keyguardStatusView);
        if (shade != null) return shade;
        View root = keyguardStatusView.getRootView();
        if (root instanceof FrameLayout && root != keyguardStatusView
                && root.getWidth() > 0 && root.getHeight() > 0) {
            LockscreenDiag.record(prefs, "shade host missing; falling back to window root "
                    + describe(root));
            return (FrameLayout) root;
        }
        LockscreenDiag.record(prefs, "shade host missing and root unusable: " + describe(root));
        return null;
    }

    static void apply(View view, SharedPreferences prefs) {
        if (view == null || prefs == null || !isKeyguardStatusView(view)) return;
        try {
            purgeLegacyHostLayers(view);
            final FrameLayout host = resolveHost(view, prefs);
            if (host == null) {
                LockscreenDiag.record(prefs, "no host found; root="
                        + describe(view.getRootView()));
                return;
            }
            removeLayersExcept(host);
            final android.content.Context context = view.getContext();
            LockscreenDiag.attach(context);
            // The standalone keyguard-layer window is now the primary renderer and
            // is owned by onSystemUiReady(). Never tear it down from the shade-host
            // path, which is only a secondary best-effort host on other ROMs.
            if (!prefs.getBoolean("lockscreen_widgets_enabled", false)) {
                removeLayer(host);
                LockscreenDiag.record(prefs, "apply skipped: lockscreen_widgets_enabled=false");
                return;
            }
            // Sticky unlock latch: once this session unlocked, every later open of
            // the shade / control centre is refused instead of redrawn.
            if (isUnlockBlocking(view, prefs)) {
                removeLayer(host);
                LockscreenDiag.record(prefs, "apply refused: unlock latch held (latched=true, "
                        + "armed=" + relockArmed + ", visible=" + keyguardVisibleSignal + ")");
                return;
            }
            // During keyguard entrance, SystemUI can attach KeyguardStatusView a little
            // before KeyguardManager flips to locked. Defer instead of destroying the layer.
            if (!isKeyguardLocked(view, prefs)) {
                FrameLayout existing = getLayer(host);
                if (existing != null) existing.setVisibility(View.INVISIBLE);
                retryUntilKeyguardLocked(view, host, prefs);
                LockscreenDiag.record(prefs, "apply deferred: isKeyguardLocked=false (bounded retry)");
                return;
            }
            cancelKeyguardRetry(host);

            final String raw = prefs.getString("lockscreen_widget_layout", "[]");
            final JSONArray array;
            try { array = new JSONArray(raw); }
            catch (Throwable error) { removeLayer(host); return; }

            boolean hasRenderable = false;
            StringBuilder types = new StringBuilder();
            for (int i = 0; i < Math.min(array.length(), 32); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null || !item.optBoolean("enabled", true)) continue;
                String type = item.optString("type", "").trim();
                if (types.length() > 0) types.append(',');
                types.append(type.isEmpty() ? "<empty>" : type);
                if (isSupportedType(type)) hasRenderable = true;
            }
            LockscreenDiag.record(prefs, "apply: host=" + describe(host)
                    + ", items=" + array.length() + ", types=[" + types + "]");
            if (!hasRenderable) {
                removeLayer(host);
                LockscreenDiag.record(prefs, "nothing renderable: no enabled widget of a known type");
                return;
            }

            FrameLayout layer = getLayer(host);
            if (layer == null || layer.getParent() != host) {
                if (layer != null && layer.getParent() instanceof ViewGroup) {
                    ((ViewGroup) layer.getParent()).removeView(layer);
                }
                layer = new FrameLayout(context);
                layer.setClipChildren(false);
                layer.setClipToPadding(false);
                layer.setClickable(false);
                layer.setFocusable(false);
                layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                layer.setTag("water_lockscreen_widget_layer|pending");
                FrameLayout.LayoutParams overlayParams = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Gravity.TOP | Gravity.START);
                host.addView(layer, overlayParams);
                final FrameLayout measuredLayer = layer;
                measuredLayer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or_,ob) -> {
                    if (r > l && b > t && measuredLayer.getChildCount() == 0) {
                        rebuild(host, measuredLayer, raw, prefs, false);
                    }
                });
                synchronized (LAYERS) { LAYERS.put(host, new WeakReference<>(layer)); }
                LockscreenDiag.record(prefs, "layer attached: parent="
                        + host.getClass().getSimpleName() + ", host=" + describe(host));
            }

            final FrameLayout target = layer;
            final long renderGeneration = unlockGeneration;
            host.post(() -> {
                try {
                    if (renderGeneration != unlockGeneration || getLayer(host) != target) {
                        LockscreenDiag.record(prefs, "render aborted: generation/layer mismatch");
                        return;
                    }
                    if (!host.isAttachedToWindow()) {
                        target.setVisibility(View.INVISIBLE);
                        retryWhenAttached(host, view, prefs);
                        LockscreenDiag.record(prefs, "render aborted: host not attached");
                        return;
                    }
                    if (!prefs.getBoolean("lockscreen_widgets_enabled", false)
                            || !raw.equals(prefs.getString("lockscreen_widget_layout", "[]"))) {
                        removeLayer(host);
                        LockscreenDiag.record(prefs, "render aborted: preference changed mid-render");
                        return;
                    }
                    if (isUnlockBlocking(view, prefs)) {
                        removeLayer(host);
                        LockscreenDiag.record(prefs, "render refused: unlock latch held");
                        return;
                    }
                    if (!isKeyguardLocked(view, prefs)) {
                        target.setVisibility(View.INVISIBLE);
                        retryUntilKeyguardLocked(view, host, prefs);
                        LockscreenDiag.record(prefs, "render deferred: keyguard not locked");
                        return;
                    }
                    target.setAlpha(1f);
                    target.setVisibility(View.VISIBLE);
                    // SystemUI can add clock/bouncer/notification children after our
                    // overlay. A matching render signature must not skip z-order repair.
                    target.bringToFront();
                    LockscreenDiag.record(prefs, "render pass: " + describe(host)
                            + ", force=" + prefs.getBoolean("lockscreen_force_draw", false));
                    rebuild(host, target, raw, prefs, false);
                    host.invalidate();
                    if (prefs.getBoolean("lockscreen_force_draw", false)) {
                        ensureDiagnosticWindow(context, raw, prefs);
                    } else if (!prefs.getBoolean("lockscreen_widgets_enabled", false)) {
                        removeDiagnosticWindow(prefs);
                    }
                } catch (Throwable error) {
                    LockscreenDiag.record(prefs, "render threw: " + error);
                    removeLayer(host);
                    android.util.Log.e(TAG, "Lockscreen widget render failed", error);
                }
            });
        } catch (Throwable error) {
            android.util.Log.e(TAG, "Lockscreen widget attach failed", error);
        }
    }

    /** Unlock is the only dismissal rule: immediately remove every widget layer. */
    static void dismissForUnlock() {
        unlockGeneration++;
        // Latch before anything else: every queued or later attach/render is refused
        // until a screen-off plus a locked keyguard clears the latch again.
        unlockLatched = true;
        relockArmed = false;
        keyguardVisibleSignal = false;
        lastUnlockUptime = android.os.SystemClock.uptimeMillis();
        LockscreenDiag.record(null, "unlock: latch set, widgets removed for this session");
        removeDiagnosticWindow(null);
        final java.util.ArrayList<ViewGroup> roots = new java.util.ArrayList<>();
        synchronized (LAYERS) { roots.addAll(LAYERS.keySet()); }
        synchronized (KEYGUARD_RETRIES) {
            for (Map.Entry<ViewGroup, Runnable> entry : KEYGUARD_RETRIES.entrySet()) {
                ViewGroup root = entry.getKey();
                if (root != null && entry.getValue() != null) root.removeCallbacks(entry.getValue());
            }
            KEYGUARD_RETRIES.clear();
        }
        synchronized (ATTACH_RETRIES) {
            for (Map.Entry<View, View.OnAttachStateChangeListener> entry : ATTACH_RETRIES.entrySet()) {
                View host = entry.getKey();
                if (host != null && entry.getValue() != null) {
                    host.removeOnAttachStateChangeListener(entry.getValue());
                }
            }
            ATTACH_RETRIES.clear();
        }
        for (ViewGroup root : roots) {
            if (root == null) continue;
            Runnable remove = () -> removeLayer(root);
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) remove.run();
            else root.post(remove);
        }
        android.util.Log.i(TAG, "Unlock detected: all lockscreen widget layers and retries removed");
    }

    private static FrameLayout getLayer(ViewGroup root) {
        synchronized (LAYERS) {
            WeakReference<FrameLayout> ref = LAYERS.get(root);
            FrameLayout layer = ref == null ? null : ref.get();
            if (layer == null) LAYERS.remove(root);
            return layer;
        }
    }

    private static void removeLayer(ViewGroup root) {
        cancelKeyguardRetry(root);
        View.OnAttachStateChangeListener pendingAttach;
        synchronized (ATTACH_RETRIES) { pendingAttach = ATTACH_RETRIES.remove(root); }
        if (pendingAttach != null) root.removeOnAttachStateChangeListener(pendingAttach);
        FrameLayout old;
        synchronized (LAYERS) {
            WeakReference<FrameLayout> ref = LAYERS.remove(root);
            old = ref == null ? null : ref.get();
        }
        if (old != null) {
            try {
                old.animate().cancel();
                if (old.getParent() instanceof ViewGroup) {
                    ((ViewGroup) old.getParent()).removeView(old);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void rebuild(ViewGroup host, FrameLayout layer, String raw,
                                SharedPreferences prefs, boolean standalone) {
        if ((layer != host && layer.getParent() != host)
                || host.getWidth() <= 0 || host.getHeight() <= 0) return;
        // The standalone window uses the 2.1 rule only: KeyguardManager says locked,
        // show it. The sticky unlock latch belongs to the shade-tree host and used
        // to keep the normal-mode window hidden forever after the first relock.
        if (standalone) {
            if (!isKeyguardLocked(host, prefs)) {
                layer.setVisibility(View.INVISIBLE);
                LockscreenDiag.record(prefs, "window rebuild: keyguard not locked, hidden");
                return;
            }
        } else if (isUnlockBlocking(host, prefs)) {
            // A deferred layout pass or a late preference refresh must not recreate
            // the widgets after the unlock latch was set. Hide instead of detaching:
            // removing a child from inside its own layout pass is not safe.
            layer.setVisibility(View.INVISIBLE);
            LockscreenDiag.record(prefs, "rebuild blocked: unlock latch held");
            return;
        }
        int rootW = host.getWidth(), rootH = host.getHeight();
        String renderSignature = "water_lockscreen_widget_layer|v3|" + raw + "|"
                + rootW + "x" + rootH + "|force="
                + prefs.getBoolean("lockscreen_force_draw", false);
        // Keep the existing widget views when the data and host geometry are unchanged.
        // Clearing before this check made every subsequent apply() erase the whole layer.
        if (renderSignature.equals(layer.getTag())) return;
        LockscreenDiag.record(prefs, "rebuild start: layer=" + layer.getWidth() + "x"
                + layer.getHeight() + ", oldChildren=" + layer.getChildCount()
                + ", visibility=" + layer.getVisibility());
        layer.removeAllViews();
        layer.setClipChildren(false);
        layer.setClipToPadding(false);
        float canvasScale = Math.min(rootW / 408f, rootH / 502f);
        if (canvasScale <= 0f) return;
        float canvasW = 408f * canvasScale, canvasH = 502f * canvasScale;
        float canvasLeft = (rootW - canvasW) / 2f, canvasTop = (rootH - canvasH) / 2f;
        JSONArray array;
        try { array = new JSONArray(raw); } catch (Throwable error) { return; }

        int rendered = 0;
        for (int i = 0; i < Math.min(array.length(), 32); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null || !o.optBoolean("enabled", true)) continue;
            String type = o.optString("type", "").trim();
            if (!isSupportedType(type)) {
                LockscreenDiag.record(prefs, "skipped unknown widget type='" + type
                        + "' at index " + i);
                continue;
            }
            String value = o.optString("text", "Water");
            int x = clamp(o.optInt("x", 8), 0, 100), y = clamp(o.optInt("y", 8), 0, 100);
            int w = clamp(o.optInt("w", 84), 4, 100), h = clamp(o.optInt("h", 16), 4, 100);
            int color = color(o.optString("color", "#FFFFFFFF"), Color.WHITE);
            int bg = color(o.optString("background", "#00000000"), Color.TRANSPARENT);
            int size = clamp(o.optInt("size", 28), 8, 120);
            int alpha = clamp(o.optInt("alpha", 100), 0, 100);
            int radius = clamp(o.optInt("radius", 18), 0, 80);
            int style = clamp(o.optInt("style", 0), 0, 15);
            View widget;
            try { widget = make(host, type, value, color, bg, size, alpha, radius, style, o, prefs); }
            catch (Throwable error) {
                android.util.Log.w(TAG, "Skipping invalid widget index=" + i, error);
                continue;
            }
            if (widget == null) continue;
            if (widget instanceof ClockStyleView) {
                android.util.Log.i(TAG, "Explicit clock rendered at index=" + i);
            }
            float baseW = canvasW * w / 100f, baseH = canvasH * h / 100f;
            float widgetScale = 1f;
            if ("clock".equals(type)) {
                int[] defaults = {52,46,48,42,40,50,48,56,30,68,44,50,54,46,40,58};
                widgetScale = Math.max(.5f, Math.min(2.5f,
                        size / (float) defaults[Math.min(style, defaults.length - 1)]));
            }
            int actualW = Math.max(1, Math.round(baseW * widgetScale));
            int actualH = Math.max(1, Math.round(baseH * widgetScale));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(actualW, actualH);
            lp.leftMargin = Math.round(canvasLeft + canvasW * x / 100f - (actualW-baseW)/2f);
            lp.topMargin = Math.round(canvasTop + canvasH * y / 100f - (actualH-baseH)/2f);
            widget.setTag("water_widget:" + type + ":" + i);
            layer.addView(widget, lp);
            LockscreenDiag.record(prefs, "widget[" + i + "] " + type + " lp="
                    + actualW + "x" + actualH + " @" + lp.leftMargin + "," + lp.topMargin);
            rendered++;
        }
        // In diagnostic mode, draw an unmistakable marker on top of everything.
        // If this frame is visible but the widgets are not, the layer mounted fine
        // and the problem is in the widget views; if even the frame is invisible,
        // the layer is being covered or never laid out.
        if (prefs.getBoolean("lockscreen_force_draw", false)) {
            View marker = new DebugFrameView(host.getContext());
            marker.setTag("water_debug_frame");
            layer.addView(marker, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        layer.bringToFront();
        // Do not cache an empty render: transient SystemUI state must be retried.
        layer.setTag(rendered > 0 ? renderSignature : "water_lockscreen_widget_layer|pending");
        LockscreenDiag.record(prefs, "rebuild: rendered=" + rendered + ", canvas="
                + Math.round(canvasW) + "x" + Math.round(canvasH)
                + ", host=" + rootW + "x" + rootH);
        // One frame later: report what the layout system actually did to the views.
        // A child that collapses to 0x0 here means the parent re-laid it out.
        layer.post(() -> {
            StringBuilder sizes = new StringBuilder();
            for (int i = 0; i < layer.getChildCount(); i++) {
                View child = layer.getChildAt(i);
                if (i > 0) sizes.append(',');
                sizes.append(child.getWidth()).append('x').append(child.getHeight())
                        .append('/').append(child.getVisibility());
            }
            LockscreenDiag.record(prefs, "post-layout: layer=" + layer.getWidth() + "x"
                    + layer.getHeight() + " vis=" + layer.getVisibility()
                    + " shown=" + layer.isShown() + " alpha=" + layer.getAlpha()
                    + " children=[" + sizes + "]");
            LockscreenDiag.flush(prefs);
        });
    }

    /** A bright frame that proves whether the overlay is on screen at all. */
    private static final class DebugFrameView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        DebugFrameView(android.content.Context context) {
            super(context);
            setClickable(false);
            setFocusable(false);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float inset = dp(this, 4);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(this, 4));
            paint.setColor(0xFFFF1744);
            canvas.drawRect(inset, inset, w - inset, h - inset, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33FF1744);
            canvas.drawRect(inset, inset, w - inset, dp(this, 54), paint);
            paint.setColor(0xFFFFFFFF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(this, 17));
            canvas.drawText("WATER · 强制绘制已生效", w / 2f, dp(this, 36), paint);
            paint.setTextSize(dp(this, 12));
            canvas.drawText("看到这个框 = 图层挂载成功；看不到 = 被遮挡或未挂载",
                    w / 2f, dp(this, 84), paint);

            float top = dp(this, 100);
            String snapshot = LockscreenDiag.snapshot();
            String[] lines = snapshot.isEmpty() ? new String[0] : snapshot.split("\n");
            int count = Math.min(10, lines.length);
            float lineHeight = dp(this, 15);
            float boxHeight = lineHeight * (count + 1) + dp(this, 12);
            paint.setColor(0xCC000000);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRect(dp(this, 8), top, w - dp(this, 8), top + boxHeight, paint);
            paint.setColor(0xFF8CF0C2);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(dp(this, 10));
            canvas.drawText("最近判定记录（可直接截图）", dp(this, 14),
                    top + lineHeight, paint);
            paint.setColor(0xFFFFFFFF);
            for (int i = 0; i < count; i++) {
                String line = lines[lines.length - count + i];
                // Keep each row inside the box on narrow screens.
                int max = 46;
                if (line.length() > max) line = line.substring(0, max - 1) + "…";
                canvas.drawText(line, dp(this, 14), top + lineHeight * (i + 2), paint);
            }
            // The ring buffer keeps growing while the lockscreen is up (screen off,
            // keyguard visibility, retries). Without a repaint the on-screen log froze
            // at the first ten lines, which looked exactly like "still no records
            // after I turned the screen off". Force mode only, so the cost is bounded.
            postInvalidateDelayed(400L);
        }
    }

    private static boolean isSupportedType(String type) {
        return "clock".equals(type) || "analog".equals(type) || "date".equals(type)
                || "calendar".equals(type) || "weather".equals(type) || "battery".equals(type)
                || "text".equals(type) || "pill".equals(type) || "button".equals(type)
                || "ring".equals(type);
    }

    /**
     * Strict renderer dispatch. Keep each visual implementation unchanged, but never
     * let an unknown/malformed type fall through into a generic view implementation.
     * ClockStyleView has exactly one creation path: the explicit "clock" case below.
     */
    private static View make(ViewGroup host,String type,String value,int color,int bg,
            int size,int alpha,int radius,int style,JSONObject o,SharedPreferences prefs) {
        if ("clock".equals(type)) {
            return new ClockStyleView(host.getContext(),color,bg,alpha,style,size);
        }
        if ("ring".equals(type)) return new Ring(host.getContext(),color,bg,alpha,style);
        if ("analog".equals(type)) return new AnalogClock(host.getContext(),color,bg,alpha,style);
        if ("battery".equals(type)) {
            int bar = color(o.optString("batteryBarColor", o.optString("color","#FFFFFFFF")), Color.WHITE);
            return new BatteryTile(host.getContext(),color,bg,alpha,style,
                    bar,
                    color(o.optString("batteryBoltColor", o.optString("batteryBarColor", o.optString("color","#FFFFFFFF"))), Color.WHITE),
                    color(o.optString("batteryChargingBarColor", o.optString("batteryBarColor", o.optString("color","#FFFFFFFF"))), bar),
                    color(o.optString("batteryTrackColor", "#66FFFFFF"), 0x66ffffff),
                    color(o.optString("batteryTextColor", o.optString("color","#FFFFFFFF")), Color.WHITE));
        }
        if ("calendar".equals(type)) return new CalendarTile(host.getContext(),color,bg,alpha,style);
        if ("weather".equals(type)) return new WeatherTile(host.getContext(),color,bg,alpha,style,value);
        if ("week".equals(type) || "greeting".equals(type) || "dayprogress".equals(type)
                || "quote".equals(type) || "music".equals(type) || "divider".equals(type)) {
            return new ExtraTile(host.getContext(),type,value,color,bg,alpha,style,size);
        }
        if (!"date".equals(type) && !"text".equals(type)
                && !"pill".equals(type) && !"button".equals(type)) return null;
        TextView t;
        if("date".equals(type)) {
            TextClock c=new TextClock(host.getContext());
            String[] dateFormats={"EEEE, MMM d","MMM d","yyyy.MM.dd","EEE  ·  MMM d","MMMM"};
            String f=o.optString("format",dateFormats[Math.min(style,dateFormats.length-1)]);
            c.setFormat12Hour(f); c.setFormat24Hour(f);
            Typeface[] dateFaces={Typeface.create("sans-serif",0),Typeface.create("sans-serif-light",0),
                    Typeface.create("monospace",0),Typeface.create("sans-serif-medium",0),
                    Typeface.create("serif",Typeface.BOLD)};
            c.setTypeface(dateFaces[Math.min(style,dateFaces.length-1)]); if(style==4)c.setLetterSpacing(.04f);
            t=c;
        } else {
            t=new TextView(host.getContext()); t.setText(value);
            if(style==1)t.setTypeface(Typeface.create("sans-serif-light",0));
            if(style==2)t.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));
            if(style==3)t.setTypeface(Typeface.create("serif",0));
            if(style==4)t.setTypeface(Typeface.create("monospace",0));
        }
        t.setTextColor(color); t.setTextSize(size); t.setAlpha(alpha/100f);
        t.setIncludeFontPadding(false); t.setGravity(o.optInt("gravity",Gravity.CENTER));
        t.setMaxLines(o.optInt("maxLines",2));
        if("pill".equals(type)||"button".equals(type)||bg!=Color.TRANSPARENT) {
            GradientDrawable d=new GradientDrawable();
            d.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
            d.setCornerRadius(dp(host,radius));
            if(o.optBoolean("stroke",false))
                d.setStroke(dp(host,1),color(o.optString("strokeColor","#66FFFFFF"),0x66ffffff));
            t.setBackground(d); t.setPadding(dp(host,8),dp(host,3),dp(host,8),dp(host,3));
        }
        if(o.optBoolean("shadow",false))t.setShadowLayer(dp(host,3),0,dp(host,1),0x88000000);
        return t;
    }

    /** Ten distinct clock compositions, not merely ten font substitutions. */
    private static final class ClockStyleView extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color,bg,alpha,style,size;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){invalidate();if(isAttachedToWindow())handler.postDelayed(this,1000);}};
        ClockStyleView(android.content.Context c,int color,int bg,int alpha,int style,int size){super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;this.size=size;}
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        void drawText(Canvas c,String t,float x,float y,float z,String family,int weight,Paint.Align align){
            p.setColor(color);p.setAlpha(Math.round(alpha*2.55f));p.setTextSize(z);p.setTypeface(Typeface.create(family,weight));p.setTextAlign(align);p.setStyle(Paint.Style.FILL);p.clearShadowLayer();c.drawText(t,x,y,p);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);float w=getWidth(),h=getHeight(),x=w/2f,y=h/2f;
            java.util.Calendar n=java.util.Calendar.getInstance();
            String hh=String.format(java.util.Locale.getDefault(),"%02d",n.get(java.util.Calendar.HOUR_OF_DAY));
            String mm=String.format(java.util.Locale.getDefault(),"%02d",n.get(java.util.Calendar.MINUTE));
            String ss=String.format(java.util.Locale.getDefault(),"%02d",n.get(java.util.Calendar.SECOND));
            String h12=String.valueOf((n.get(java.util.Calendar.HOUR)%12)==0?12:n.get(java.util.Calendar.HOUR)%12);
            String ap=n.get(java.util.Calendar.AM_PM)==0?"AM":"PM";
            // The parent allocates a proportionally larger drawing box for larger clock sizes.
            switch(style){
                case 0: drawText(c,hh,x-w*.43f,y+h*.23f,h*.76f,"sans-serif",Typeface.BOLD,Paint.Align.LEFT);drawText(c,mm,x+w*.13f,y+h*.22f,h*.40f,"sans-serif-medium",0,Paint.Align.LEFT);break;
                case 1: drawText(c,hh+" "+mm,x,y+h*.14f,h*.62f,"sans-serif-light",0,Paint.Align.CENTER);p.setColor(color);p.setAlpha(alpha*2);p.setStrokeWidth(dp(this,1));c.drawLine(x,y-h*.34f,x,y-h*.24f,p);break;
                case 2: drawText(c,hh,x,y-h*.01f,h*.47f,"sans-serif-medium",0,Paint.Align.CENTER);drawText(c,mm,x,y+h*.47f,h*.47f,"sans-serif-light",0,Paint.Align.CENTER);break;
                case 3: drawText(c,hh+":"+mm,x,y+h*.10f,h*.46f,"monospace",Typeface.BOLD,Paint.Align.CENTER);drawText(c,ss,x,y+h*.45f,h*.18f,"monospace",0,Paint.Align.CENTER);break;
                case 4: drawText(c,h12+":"+mm,x,y+h*.10f,h*.50f,"sans-serif-rounded",0,Paint.Align.CENTER);drawText(c,ap,x,y+h*.42f,h*.15f,"sans-serif-medium",Typeface.BOLD,Paint.Align.CENTER);break;
                case 5: drawText(c,hh+" : "+mm,x,y+h*.10f,h*.40f,"sans-serif-light",0,Paint.Align.CENTER);drawText(c,"LOCAL TIME",x,y+h*.42f,h*.11f,"sans-serif-medium",0,Paint.Align.CENTER);break;
                case 6: drawText(c,hh+"."+mm,x,y+h*.10f,h*.52f,"serif",0,Paint.Align.CENTER);p.setColor(color);p.setAlpha(alpha*2);p.setStrokeWidth(dp(this,1));c.drawLine(x-w*.28f,y+h*.23f,x+w*.28f,y+h*.23f,p);drawText(c,new java.text.SimpleDateFormat("EEEE",java.util.Locale.getDefault()).format(n.getTime()).toUpperCase(java.util.Locale.getDefault()),x,y+h*.43f,h*.11f,"serif",Typeface.BOLD,Paint.Align.CENTER);break;
                case 7: drawText(c,hh,x-w*.42f,y+h*.02f,h*.68f,"sans-serif-black",0,Paint.Align.LEFT);drawText(c,mm,x+w*.02f,y+h*.40f,h*.34f,"sans-serif-light",0,Paint.Align.LEFT);break;
                case 8: drawText(c,h12+":"+mm+" "+ap,x,y+h*.10f,h*.27f,"sans-serif-light",0,Paint.Align.CENTER);break;
                case 10: // Outlined poster digits with a thin rule underneath.
                    p.setColor(color);p.setAlpha(Math.round(alpha*2.55f));p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1)));
                    p.setTextSize(h*.66f);p.setTypeface(Typeface.create("sans-serif-black",0));p.setTextAlign(Paint.Align.CENTER);
                    c.drawText(hh+":"+mm,x,y+h*.16f,p);p.setStyle(Paint.Style.FILL);
                    p.setStrokeWidth(dp(this,1));c.drawLine(x-w*.30f,y+h*.34f,x+w*.30f,y+h*.34f,p);break;
                case 11: // Split card: big hour block on the left, minute + weekday on the right.
                    p.setColor(color);p.setAlpha(Math.round(alpha*.30f));p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(x-w*.46f,y-h*.34f,x-w*.04f,y+h*.40f,dp(this,10),dp(this,10),p);
                    drawText(c,hh,x-w*.25f,y+h*.22f,h*.52f,"sans-serif-black",0,Paint.Align.CENTER);
                    drawText(c,mm,x+w*.24f,y+h*.06f,h*.42f,"sans-serif-light",0,Paint.Align.CENTER);
                    drawText(c,new java.text.SimpleDateFormat("EEE",java.util.Locale.getDefault()).format(n.getTime()).toUpperCase(java.util.Locale.getDefault()),x+w*.24f,y+h*.36f,h*.13f,"sans-serif-medium",Typeface.BOLD,Paint.Align.CENTER);break;
                case 12: // Vertical stack: seconds under a colon-free hour/minute pair.
                    drawText(c,hh,x,y-h*.10f,h*.50f,"sans-serif-condensed",Typeface.BOLD,Paint.Align.CENTER);
                    drawText(c,mm,x,y+h*.30f,h*.34f,"sans-serif-light",0,Paint.Align.CENTER);
                    drawText(c,ss,x+w*.34f,y+h*.30f,h*.14f,"monospace",0,Paint.Align.CENTER);break;
                case 13: // Neon double-line: hollow hour, filled minute.
                    p.setColor(color);p.setAlpha(Math.round(alpha*2.55f));p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1)));
                    p.setTextSize(h*.60f);p.setTypeface(Typeface.create("sans-serif-black",0));p.setTextAlign(Paint.Align.LEFT);
                    c.drawText(hh,x-w*.44f,y+h*.22f,p);p.setStyle(Paint.Style.FILL);
                    drawText(c,mm,x+w*.06f,y+h*.22f,h*.60f,"sans-serif-black",0,Paint.Align.LEFT);break;
                case 14: { // Minimal tick clock: tiny digits centred inside a ring.
                    p.setColor(color);p.setAlpha(Math.round(alpha*2.55f));p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1.5f)));
                    float rr=Math.min(w,h)*.40f;c.drawCircle(x,y,rr,p);
                    for(int i=0;i<12;i++){double a=Math.PI*i/6-Math.PI/2;float ix=x+(float)Math.cos(a)*rr*.86f,iy=y+(float)Math.sin(a)*rr*.86f,ox=x+(float)Math.cos(a)*rr*.98f,oy=y+(float)Math.sin(a)*rr*.98f;c.drawLine(ix,iy,ox,oy,p);}
                    drawText(c,hh+":"+mm,x,y+h*.10f,rr*.72f,"sans-serif-medium",0,Paint.Align.CENTER);break;
                }
                case 15: // Wide poster with a full date line.
                    drawText(c,hh+":"+mm,x,y+h*.06f,h*.54f,"sans-serif-thin",0,Paint.Align.CENTER);
                    drawText(c,new java.text.SimpleDateFormat("EEEE · MMM d",java.util.Locale.getDefault()).format(n.getTime()).toUpperCase(java.util.Locale.getDefault()),x,y+h*.38f,h*.11f,"sans-serif-medium",0,Paint.Align.CENTER);break;
                default: drawText(c,hh+":"+mm,x,y+h*.16f,h*.62f,"sans-serif-black",0,Paint.Align.CENTER);drawText(c,"TIME",x,y+h*.43f,h*.12f,"sans-serif-medium",Typeface.BOLD,Paint.Align.CENTER);break;
            }
        }
    }
    private static final class AnalogClock extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG); final int color,bg,alpha,style;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){invalidate();if(isAttachedToWindow())handler.postDelayed(this,1000L);}};
        AnalogClock(android.content.Context c,int color,int bg,int alpha,int style){super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;}
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        @Override protected void onDraw(Canvas canvas){
            float cx=getWidth()/2f,cy=getHeight()/2f,r=Math.min(getWidth(),getHeight())*.43f;
            p.setAlpha(Math.round(alpha*2.55f));p.setStyle(Paint.Style.FILL);
            if(bg!=Color.TRANSPARENT){p.setColor(bg);canvas.drawCircle(cx,cy,r,p);}
            p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,r*.045f));canvas.drawCircle(cx,cy,r,p);
            for(int i=0;i<12;i++){double a=Math.PI*i/6-Math.PI/2;float inner=r*(i%3==0?.78f:.88f);p.setStrokeWidth(i%3==0?dp(this,2):dp(this,1));canvas.drawLine(cx+(float)Math.cos(a)*inner,cy+(float)Math.sin(a)*inner,cx+(float)Math.cos(a)*r*.94f,cy+(float)Math.sin(a)*r*.94f,p);}
            java.util.Calendar now=java.util.Calendar.getInstance();double hour=(now.get(java.util.Calendar.HOUR)%12+now.get(java.util.Calendar.MINUTE)/60.0)*Math.PI/6-Math.PI/2;double minute=(now.get(java.util.Calendar.MINUTE)+now.get(java.util.Calendar.SECOND)/60.0)*Math.PI/30-Math.PI/2;
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeWidth(Math.max(2,r*.07f));canvas.drawLine(cx,cy,cx+(float)Math.cos(hour)*r*.48f,cy+(float)Math.sin(hour)*r*.48f,p);
            p.setStrokeWidth(Math.max(1, r*.035f));canvas.drawLine(cx,cy,cx+(float)Math.cos(minute)*r*.72f,cy+(float)Math.sin(minute)*r*.72f,p);
            p.setStyle(Paint.Style.FILL);canvas.drawCircle(cx,cy,dp(this,3),p);
        }
    }
    private static final class BatteryTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color,bg,alpha,style,barColor,boltColor,chargingBarColor,trackColor,textColor;
        int level=50;
        boolean charging=false;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable poll=new Runnable(){public void run(){
            try{android.os.BatteryManager bm=(android.os.BatteryManager)getContext().getSystemService(android.content.Context.BATTERY_SERVICE);
                if(bm!=null){int q=bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);if(q>=0&&q<=100&&q!=level){level=q;invalidate();}}
            }catch(Throwable ignored){}
            if(isAttachedToWindow())handler.postDelayed(this,2000L);
        }};
        final android.content.BroadcastReceiver batteryReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, android.content.Intent intent) {
                if (intent != null) updateBattery(intent);
            }
        };
        BatteryTile(android.content.Context c,int color,int bg,int alpha,int style,int barColor,
                int boltColor,int chargingBarColor,int trackColor,int textColor){
            super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;
            this.barColor=barColor;this.boltColor=boltColor;this.chargingBarColor=chargingBarColor;
            this.trackColor=trackColor;this.textColor=textColor;
            try {
                android.os.BatteryManager bm=(android.os.BatteryManager)c.getSystemService(android.content.Context.BATTERY_SERVICE);
                if(bm!=null){int q=bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);if(q>=0&&q<=100)level=q;}
            } catch(Throwable ignored){}
        }
        private void updateBattery(android.content.Intent intent) {
            level=Math.max(0,Math.min(100,intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,level)));
            int status=intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS,android.os.BatteryManager.BATTERY_STATUS_UNKNOWN);
            charging=status==android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || status==android.os.BatteryManager.BATTERY_STATUS_FULL;
            invalidate();
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            android.content.IntentFilter filter=new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED);
            android.content.Intent sticky=getContext().registerReceiver(batteryReceiver,filter);
            if(sticky!=null)updateBattery(sticky);
            handler.removeCallbacks(poll);handler.post(poll);
        }
        @Override protected void onDetachedFromWindow(){
            handler.removeCallbacks(poll);
            try{getContext().unregisterReceiver(batteryReceiver);}catch(Throwable ignored){}
            super.onDetachedFromWindow();
        }
        private int a(){return Math.round(alpha*2.55f);}
        private int a(float k){return Math.round(alpha*2.55f*k);}
        private int fill(){return charging?chargingBarColor:barColor;}
        private void panel(Canvas c,float w,float h,float radius){
            p.setAlpha(a());p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
            p.setStyle(Paint.Style.FILL);c.drawRoundRect(0,0,w,h,dp(this,radius),dp(this,radius),p);
        }
        private void boltPath(android.graphics.Path bolt,float bx,float by,float bw,float bh){
            bolt.moveTo(bx+bw*.58f,by);bolt.lineTo(bx+bw*.08f,by+bh*.55f);
            bolt.lineTo(bx+bw*.43f,by+bh*.55f);bolt.lineTo(bx+bw*.25f,by+bh);
            bolt.lineTo(bx+bw*.92f,by+bh*.38f);bolt.lineTo(bx+bw*.56f,by+bh*.38f);bolt.close();
        }
        private void drawBolt(Canvas c,float w,float h){
            float bx=w-dp(this,20),by=h*.30f,bw=dp(this,10),bh=h*.42f;
            android.graphics.Path bolt=new android.graphics.Path();boltPath(bolt,bx,by,bw,bh);
            p.setColor(boltColor);p.setAlpha(a());p.setStyle(Paint.Style.FILL);c.drawPath(bolt,p);
        }
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight();float pad=dp(this,10);
            switch(style){
                case 1: { // Frosted card: larger radius, big number, slim bar at the bottom.
                    panel(canvas,w,h,18);
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,14),h*.44f));
                    p.setTypeface(Typeface.create("sans-serif-light",0));p.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(level+"%",pad,h*.55f,p);
                    float t=h*.72f,b=h*.80f,l=pad,r=w-pad;
                    p.setColor(trackColor);p.setAlpha(a(.5f));canvas.drawRoundRect(l,t,r,b,dp(this,4),dp(this,4),p);
                    p.setColor(fill());p.setAlpha(a());canvas.drawRoundRect(l,t,l+(r-l)*level/100f,b,dp(this,4),dp(this,4),p);
                    if(charging)drawBolt(canvas,w,h);
                    break;
                }
                case 2: { // Minimal percentage only, no track.
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,16),h*.62f));
                    p.setTypeface(Typeface.create("sans-serif-thin",0));p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(level+"%",w/2f,h*.62f,p);
                    p.setTextSize(Math.max(dp(this,9),h*.16f));p.setAlpha(a(.7f));
                    canvas.drawText(charging?"CHARGING":"BATTERY",w/2f,h*.84f,p);
                    break;
                }
                case 3: { // Vertical bar on the right with a big number on the left.
                    panel(canvas,w,h,14);
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,14),h*.40f));
                    p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(level+"%",pad,h*.60f,p);
                    float l=w-dp(this,18),r=w-dp(this,10),t=pad,b=h-pad;
                    p.setColor(trackColor);p.setAlpha(a(.5f));canvas.drawRoundRect(l,t,r,b,dp(this,4),dp(this,4),p);
                    float fh=(b-t)*level/100f;p.setColor(fill());p.setAlpha(a());
                    canvas.drawRoundRect(l,b-fh,r,b,dp(this,4),dp(this,4),p);
                    break;
                }
                case 4: { // Ring gauge with the percentage in the centre.
                    float cx=w/2f,cy=h/2f,r=Math.min(w,h)*.38f;
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(dp(this,3),r*.16f));
                    p.setColor(trackColor);p.setAlpha(a(.45f));canvas.drawCircle(cx,cy,r,p);
                    p.setColor(fill());p.setAlpha(a());canvas.drawArc(cx-r,cy-r,cx+r,cy+r,-90,360f*level/100f,false,p);
                    p.setStyle(Paint.Style.FILL);p.setColor(textColor);p.setAlpha(a());
                    p.setTextSize(r*.9f);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(String.valueOf(level),cx,cy+r*.30f,p);
                    if(charging){p.setColor(boltColor);p.setAlpha(a());p.setTextSize(r*.42f);canvas.drawText("ϟ",cx,cy-r*.62f,p);}
                    break;
                }
                case 5: { // Segmented ticks.
                    panel(canvas,w,h,12);
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,11),h*.30f));
                    p.setTypeface(Typeface.create("sans-serif-medium",0));p.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(level+"%",pad,h*.40f,p);
                    int segs=10;float gap=dp(this,3),sw=(w-pad*2-gap*(segs-1))/segs,t=h*.62f,b=h*.80f;
                    for(int i=0;i<segs;i++){
                        float l=pad+i*(sw+gap);
                        boolean on=level>= (i+1)*100f/segs;
                        p.setColor(on?fill():trackColor);p.setAlpha(on?a():a(.4f));
                        canvas.drawRoundRect(l,t,l+sw,b,dp(this,2),dp(this,2),p);
                    }
                    if(charging)drawBolt(canvas,w,h);
                    break;
                }
                case 6: { // Full-width capsule with the number inside the filled part.
                    float t=h*.18f,b=h*.82f;
                    p.setColor(trackColor);p.setAlpha(a(.5f));canvas.drawRoundRect(0,t,w,b,h/2f,h/2f,p);
                    float fw=w*level/100f;
                    p.setColor(fill());p.setAlpha(a());canvas.drawRoundRect(0,t,Math.max(h,fw),b,h/2f,h/2f,p);
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,12),h*.44f));
                    p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(level+"%",w/2f,h*.66f,p);
                    break;
                }
                case 7: { // Thin double-line gauge with a charging pulse dot.
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,12),h*.34f));
                    p.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));p.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(level+"%",pad,h*.44f,p);
                    float t=h*.68f,l=pad,r=w-pad;
                    p.setColor(trackColor);p.setAlpha(a(.5f));p.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(l,t,r,t+dp(this,2),dp(this,1),dp(this,1),p);
                    p.setColor(fill());p.setAlpha(a());
                    canvas.drawRoundRect(l,t,l+(r-l)*level/100f,t+dp(this,3),dp(this,1),dp(this,1),p);
                    if(charging){p.setColor(boltColor);canvas.drawCircle(l+(r-l)*level/100f,t+dp(this,1.5f),dp(this,3),p);}
                    break;
                }
                default: { // Classic horizontal bar (style 0).
                    panel(canvas,w,h,12);
                    p.setColor(textColor);p.setAlpha(a());p.setTextSize(Math.max(dp(this,12),h*.34f));
                    p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(level+"%",pad,h*.43f,p);
                    float left=pad,top=h*.62f,right=w-pad,bottom=h*.78f;
                    p.setColor(trackColor);p.setAlpha(a(.5f));
                    canvas.drawRoundRect(left,top,right,bottom,dp(this,6),dp(this,6),p);
                    p.setColor(fill());p.setAlpha(a());
                    canvas.drawRoundRect(left,top,left+(right-left)*level/100f,bottom,dp(this,6),dp(this,6),p);
                    if(charging)drawBolt(canvas,w,h);
                    break;
                }
            }
        }
    }
    /** Extra widget families: week strip, greeting, day progress, quote card, music card, divider. */
    private static final class ExtraTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final String type,label;
        final int color,bg,alpha,style,size;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){invalidate();
            if(isAttachedToWindow())handler.postDelayed(this,30000L);}};
        ExtraTile(android.content.Context c,String type,String value,int color,int bg,
                int alpha,int style,int size){
            super(c);this.type=type;this.label=value==null?"":value;this.color=color;
            this.bg=bg;this.alpha=alpha;this.style=style;this.size=size;
        }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        private int a(){return Math.round(alpha*2.55f);}
        private int a(float k){return Math.round(alpha*2.55f*k);}
        private void panel(Canvas c,float w,float h,float radius){
            p.setAlpha(a());p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
            p.setStyle(Paint.Style.FILL);c.drawRoundRect(0,0,w,h,dp(this,radius),dp(this,radius),p);
        }
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight();float pad=dp(this,10);
            java.util.Calendar n=java.util.Calendar.getInstance();
            if("divider".equals(type)){
                float y=h/2f;p.setStyle(Paint.Style.FILL);
                switch(style%4){
                    case 1: p.setColor(color);p.setAlpha(a(.5f));
                        for(float x=pad;x<w-pad;x+=dp(this,10))canvas.drawCircle(x,y,dp(this,1.2f),p);break;
                    case 2: p.setColor(color);p.setAlpha(a(.7f));
                        canvas.drawRoundRect(pad,y-dp(this,1),w-pad,y,dp(this,1),dp(this,1),p);
                        canvas.drawRoundRect(pad,y+dp(this,3),w-pad,y+dp(this,4),dp(this,1),dp(this,1),p);break;
                    case 3: p.setColor(color);p.setAlpha(a());p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(this,2));
                        canvas.drawLine(pad,y,w-pad,y,p);break;
                    default: p.setColor(color);p.setAlpha(a(.4f));
                        canvas.drawRoundRect(pad,y-dp(this,.5f),w-pad,y+dp(this,.5f),dp(this,1),dp(this,1),p);break;
                }
                return;
            }
            panel(canvas,w,h,style==1?18:14);
            p.setStyle(Paint.Style.FILL);
            if("week".equals(type)){
                String[] days={"日","一","二","三","四","五","六"};
                int today=n.get(java.util.Calendar.DAY_OF_WEEK)-1;
                float cell=(w-pad*2)/7f;
                for(int i=0;i<7;i++){
                    float cx=pad+cell*(i+.5f);
                    if(i==today){p.setColor(color);p.setAlpha(a());canvas.drawCircle(cx,h*.36f,Math.min(cell*.42f,h*.18f),p);}
                    p.setAlpha(i==today?a():a(.6f));p.setColor(i==today?bg:color);
                    p.setTextSize(Math.min(cell*.5f,h*.30f));p.setTextAlign(Paint.Align.CENTER);
                    p.setTypeface(Typeface.create("sans-serif-medium",i==today?Typeface.BOLD:0));
                    canvas.drawText(days[i],cx,h*.44f,p);
                    if(style>=2){p.setColor(color);p.setAlpha(a(.35f));canvas.drawCircle(cx,h*.70f,dp(this,2),p);}
                }
            }else if("greeting".equals(type)){
                int hour=n.get(java.util.Calendar.HOUR_OF_DAY);
                String greet=hour<6?"夜深了":hour<11?"早上好":hour<14?"中午好":hour<18?"下午好":"晚上好";
                if(style==1)greet=greet+" ✦";
                else if(style==2)greet="✦ "+greet;
                else if(style==3)greet=greet.toUpperCase(java.util.Locale.getDefault());
                p.setColor(color);p.setAlpha(a());p.setTextAlign(style==2?Paint.Align.LEFT:Paint.Align.CENTER);
                p.setTextSize(Math.max(dp(this,12),h*.44f));
                p.setTypeface(Typeface.create(style==3?"serif":"sans-serif-medium",style==3?0:Typeface.BOLD));
                canvas.drawText(greet,style==2?pad:w/2f,h*.58f,p);
                p.setAlpha(a(.6f));p.setTextSize(Math.max(dp(this,8),h*.16f));
                canvas.drawText(new java.text.SimpleDateFormat("MM月dd日 EEEE",java.util.Locale.CHINA).format(n.getTime()),
                        style==2?pad:w/2f,h*.82f,p);
            }else if("dayprogress".equals(type)){
                int min=n.get(java.util.Calendar.HOUR_OF_DAY)*60+n.get(java.util.Calendar.MINUTE);
                float ratio=min/1440f;
                p.setColor(color);p.setAlpha(a());p.setTextAlign(Paint.Align.LEFT);
                p.setTextSize(Math.max(dp(this,10),h*.30f));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                canvas.drawText(Math.round(ratio*100)+"% 今日",pad,h*.40f,p);
                float t=h*.62f,b=h*.78f,l=pad,r=w-pad;
                p.setColor(color);p.setAlpha(a(.25f));canvas.drawRoundRect(l,t,r,b,dp(this,5),dp(this,5),p);
                p.setColor(color);p.setAlpha(a());canvas.drawRoundRect(l,t,l+(r-l)*ratio,b,dp(this,5),dp(this,5),p);
                if(style>=1){p.setColor(bg==Color.TRANSPARENT?Color.WHITE:bg);canvas.drawCircle(l+(r-l)*ratio,(t+b)/2,dp(this,3),p);}
            }else if("quote".equals(type)){
                String text=label.isEmpty()?"Stay hungry, stay foolish.":label;
                p.setColor(color);p.setAlpha(a(.55f));p.setTextAlign(Paint.Align.LEFT);
                p.setTextSize(h*.52f);p.setTypeface(Typeface.create("serif",Typeface.BOLD));
                canvas.drawText("“",pad,h*.42f,p);
                p.setAlpha(a());p.setTextSize(Math.max(dp(this,10),h*(style==1?.30f:.24f)));
                p.setTypeface(Typeface.create(style==2?"monospace":"serif",style==3?Typeface.ITALIC:0));
                int max=18;if(text.length()>max)text=text.substring(0,max-1)+"…";
                canvas.drawText(text,pad+h*.18f,h*.60f,p);
                if(style>=2){p.setAlpha(a(.5f));p.setTextSize(Math.max(dp(this,8),h*.14f));
                    canvas.drawText("— WATER",pad+h*.18f,h*.84f,p);}
            }else if("music".equals(type)){
                String title=label.isEmpty()?"Not Playing":label;
                p.setColor(color);p.setAlpha(a());p.setTextAlign(Paint.Align.LEFT);
                p.setTextSize(h*.40f);p.setTypeface(Typeface.create("sans-serif",0));
                canvas.drawText(style==1?"♫":"▶",pad,h*.52f,p);
                p.setTextSize(Math.max(dp(this,10),h*.26f));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                int max=16;if(title.length()>max)title=title.substring(0,max-1)+"…";
                canvas.drawText(title,pad+h*.34f,h*.50f,p);
                float t=h*.70f,b=h*.76f,l=pad+h*.34f,r=w-pad;
                p.setAlpha(a(.3f));canvas.drawRoundRect(l,t,r,b,dp(this,3),dp(this,3),p);
                p.setAlpha(a());canvas.drawRoundRect(l,t,l+(r-l)*.35f,b,dp(this,3),dp(this,3),p);
                if(style>=2){p.setAlpha(a(.7f));p.setTextSize(Math.max(dp(this,8),h*.14f));p.setTextAlign(Paint.Align.RIGHT);
                    canvas.drawText("1:23 / 3:45",r,h*.92f,p);}
            }
        }
    }
    private static final class CalendarTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);final int color,bg,alpha,style;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){invalidate();if(isAttachedToWindow())handler.postDelayed(this,30000L);}};
        CalendarTile(android.content.Context c,int color,int bg,int alpha,int style){super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;}
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        @Override protected void onDraw(Canvas canvas){float w=getWidth(),h=getHeight();p.setAlpha(Math.round(alpha*2.55f));p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);p.setStyle(Paint.Style.FILL);canvas.drawRoundRect(0,0,w,h,dp(this,14),dp(this,14),p);java.util.Calendar n=java.util.Calendar.getInstance();p.setColor(color);p.setTextAlign(Paint.Align.CENTER);p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setTextSize(h*.48f);canvas.drawText(String.valueOf(n.get(java.util.Calendar.DAY_OF_MONTH)),w*.5f,h*.58f,p);p.setTextSize(h*.17f);p.setTypeface(Typeface.create("sans-serif-medium",0));canvas.drawText(new java.text.SimpleDateFormat("EEE · MMM",java.util.Locale.getDefault()).format(n.getTime()).toUpperCase(java.util.Locale.getDefault()),w*.5f,h*.82f,p);}
    }
    private static final class WeatherTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);final int color,bg,alpha,style;final String label;
        WeatherTile(android.content.Context c,int color,int bg,int alpha,int style,String label){super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;this.label=label==null?"天气":label;}
        @Override protected void onDraw(Canvas canvas){float w=getWidth(),h=getHeight();p.setAlpha(Math.round(alpha*2.55f));p.setStyle(Paint.Style.FILL);p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);canvas.drawRoundRect(0,0,w,h,dp(this,14),dp(this,14),p);p.setColor(color);p.setTextAlign(Paint.Align.LEFT);p.setTextSize(h*.48f);canvas.drawText("☼",dp(this,10),h*.58f,p);p.setTextSize(h*.2f);p.setTypeface(Typeface.create("sans-serif-medium",0));canvas.drawText(label,dp(this,10),h*.83f,p);}
    }
    private static final class Ring extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int c,b,a,s;
        Ring(android.content.Context x,int color,int bg,int alpha,int style){
            super(x);c=color;b=bg;a=alpha;s=style;
        }
        @Override protected void onDraw(Canvas canvas){
            float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(getWidth(),getHeight())*.42f;
            p.setAlpha(Math.round(a*2.55f));
            if(b!=Color.TRANSPARENT){p.setColor(b);p.setStyle(Paint.Style.FILL);canvas.drawCircle(x,y,r,p);}
            p.setColor(c);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,r*(s==1?.1f:.045f)));
            canvas.drawCircle(x,y,r,p);
            if(s==2||s==3)canvas.drawCircle(x,y,r*.72f,p);
            if(s==4){p.setStrokeWidth(Math.max(1,r*.08f));canvas.drawArc(x-r,y-r,x+r,y+r,205,110,false,p);}
        }
    }
    private static int color(String s,int fallback){try{return Color.parseColor(s);}catch(Throwable e){return fallback;}}
    private static int clamp(int n,int a,int b){return Math.max(a,Math.min(b,n));}
    private static int dp(View v,int n){return Math.round(n*v.getResources().getDisplayMetrics().density);}
    private static int dp(View v,float n){return Math.round(n*v.getResources().getDisplayMetrics().density);}
}