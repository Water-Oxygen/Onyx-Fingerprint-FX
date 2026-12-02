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

    /**
     * Fade-in / fade-out for the widget layer. A per-view generation token makes a
     * pending fade-out end action harmless when a newer fade-in has already taken
     * over the same view (bouncer left, screen relocked, ...). Unlock paths keep
     * using an instant hide so no widget can linger on the home screen.
     */
    private static final java.util.Map<View, Long> fadeTokens =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<View, Long>());
    private static final java.util.concurrent.atomic.AtomicLong fadeSequence =
            new java.util.concurrent.atomic.AtomicLong();

    private static boolean fadeEnabled(SharedPreferences prefs) {
        return prefs == null || prefs.getBoolean("lockscreen_fade_enabled", true);
    }

    private static int fadeDuration(SharedPreferences prefs) {
        int ms = prefs == null ? 280 : prefs.getInt("lockscreen_fade_duration", 280);
        return Math.max(60, Math.min(1600, ms));
    }

    private static void fadeIn(View layer, SharedPreferences prefs) {
        if (layer == null) return;
        long token = fadeSequence.incrementAndGet();
        fadeTokens.put(layer, token);
        layer.animate().cancel();
        if (!fadeEnabled(prefs)) {
            layer.setAlpha(1f);
            layer.setVisibility(View.VISIBLE);
            layer.invalidate();
            return;
        }
        boolean wasVisible = layer.getVisibility() == View.VISIBLE;
        if (wasVisible && layer.getAlpha() >= 0.99f) return;
        if (!wasVisible) {
            layer.setAlpha(0f);
            layer.setVisibility(View.VISIBLE);
        }
        layer.animate().alpha(1f).setDuration(fadeDuration(prefs))
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
        layer.invalidate();
        LockscreenDiag.record(prefs, "fade in: duration=" + fadeDuration(prefs) + "ms");
    }

    private static void fadeOut(View layer, SharedPreferences prefs) {
        if (layer == null) return;
        long token = fadeSequence.incrementAndGet();
        fadeTokens.put(layer, token);
        layer.animate().cancel();
        if (!fadeEnabled(prefs) || layer.getVisibility() != View.VISIBLE) {
            layer.setAlpha(0f);
            layer.setVisibility(View.INVISIBLE);
            return;
        }
        layer.animate().alpha(0f).setDuration(fadeDuration(prefs))
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> {
                    Long current = fadeTokens.get(layer);
                    if (current != null && current == token) {
                        layer.setAlpha(0f);
                        layer.setVisibility(View.INVISIBLE);
                    }
                }).start();
        LockscreenDiag.record(prefs, "fade out: duration=" + fadeDuration(prefs) + "ms");
    }

    /**
     * 2.4.19: actual window type used for the singleton keyguard window.
     * Only TYPE_KEYGUARD_DIALOG can draw above the keyguard; the
     * TYPE_APPLICATION_OVERLAY fallback is covered by the keyguard and must
     * leave the shade-tree layer as the visible fallback.
     */
    private static volatile int diagWindowType = -1;

    /** 2.4.19: true when the standalone keyguard window owns the widgets. */
    private static boolean primaryWindowActive() {
        FrameLayout window = diagWindow;
        return window != null && window.isAttachedToWindow()
                && diagWindowType
                == android.view.WindowManager.LayoutParams.TYPE_KEYGUARD_DIALOG;
    }

    /**
     * 2.4.23: true whenever the standalone diag window is mounted and therefore
     * rendering the widgets. Unlike primaryWindowActive() this is independent of
     * the window type: on ROMs that reject TYPE_KEYGUARD_DIALOG we fall back to
     * TYPE_APPLICATION_OVERLAY, but the window STILL renders the widgets. Counting
     * only KEYGUARD_DIALOG let the injected shade layers fade back in beside it,
     * so every widget was drawn twice ("one hidden, one visible, looks split").
     */
    private static boolean windowOwnsWidgets() {
        FrameLayout window = diagWindow;
        return window != null && window.isAttachedToWindow();
    }

    /** 2.4.19: keep an injected layer empty and invisible so no widget is
     *  ever drawn a second time. Safe to call from a layout callback. */
    private static void suppressShadeLayer(FrameLayout layer) {
        if (layer == null) return;
        try {
            layer.animate().cancel();
            if (layer.getChildCount() > 0) layer.removeAllViews();
            layer.setTag("water_lockscreen_widget_layer|pending");
            layer.setAlpha(0f);
            layer.setVisibility(View.INVISIBLE);
        } catch (Throwable ignored) { }
    }

    /** 2.4.19: apply the single-renderer rule to every injected layer. */
    private static void suppressAllShadeLayers() {
        if (!windowOwnsWidgets()) return;
        java.util.ArrayList<FrameLayout> layers = new java.util.ArrayList<>();
        synchronized (LAYERS) {
            for (WeakReference<FrameLayout> ref : LAYERS.values()) {
                FrameLayout layer = ref == null ? null : ref.get();
                if (layer != null && layer != diagWindow) layers.add(layer);
            }
        }
        for (FrameLayout layer : layers) suppressShadeLayer(layer);
    }

    /** Force toggles the debug frame, so it must invalidate the cached window. */
    private static String windowSignature(String raw, SharedPreferences prefs) {
        return raw + "|force=" + (prefs != null
                && prefs.getBoolean("lockscreen_force_draw", false))
                + "|nobg=" + (prefs != null
                && prefs.getBoolean("lockscreen_widget_no_background", false))
                + outlineSignature(prefs);
    }

    /** Slider values belong to the cache key: without them dragging a slider
     *  rebuilds nothing and the change looks like "no effect". */
    private static String outlineSignature(SharedPreferences prefs) {
        if (prefs == null) return "|outline=off";
        return "|outline=" + prefs.getBoolean("lockscreen_widget_outline", false)
                + "|ow=" + prefs.getInt("lockscreen_widget_outline_width", 2)
                + "|oa=" + prefs.getInt("lockscreen_widget_outline_alpha", 70);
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
        // 2.4.19: the keyguard window is a singleton. Destroying and re-adding
        // it on every preference change (and on unlock) could leave an orphan
        // window behind whenever removeViewImmediate() failed, so the next lock
        // mounted a SECOND window and every widget appeared twice. Reuse the
        // existing view and only redraw its contents instead.
        if (diagWindow != null && diagWindow.isAttachedToWindow()) {
            if (!signature.equals(diagWindowRaw)) {
                diagWindowRaw = signature;
                final FrameLayout existing = diagWindow;
                existing.post(() -> {
                    if (diagWindow != existing) return;
                    try {
                        rebuild(existing, existing, raw, prefs, true);
                    } catch (Throwable error) {
                        LockscreenDiag.record(prefs, "window redraw failed: " + error);
                    }
                });
            }
            return;
        }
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
            // Transparent on mount: the first fadeIn() then eases widgets in.
            windowLayer.setAlpha(0f);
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
                    diagWindowType = type;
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
            // 2.4.19: the window now owns the widgets; make sure no injected
            // shade-tree layer is still holding a duplicate set on this frame.
            suppressAllShadeLayers();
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
    // Must stay longer than fadeDuration() (280 ms by default): every
    // fadeIn()/fadeOut() cancels the running animator, so a faster tick would
    // restart the fade forever and leave the layer half transparent.
    private static final long HEARTBEAT_MS = 500L;
    /** Explicit signal from the SystemUI bouncer transition hook. */
    private static volatile boolean bouncerSignal;
    private static volatile long bouncerSignalUptime;
    private static volatile long bouncerHiddenUptime;
    private static volatile boolean bouncerSignalExpiredLogged;
    private static volatile Boolean lastBouncerActive;
    private static volatile java.lang.reflect.Method bouncerQueryMethod;
    private static volatile boolean bouncerQueryTried;
    /** A stale "shown" hook must never hide the clock page forever. */
    private static final long BOUNCER_SIGNAL_TTL_MS = 60000L;
    /** 2.4.18: short sticky hide so a flickering hook signal cannot reveal widgets. */
    private static volatile long bouncerHideLatchUntil;
    private static final long BOUNCER_HIDE_LATCH_MS = 1500L;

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
        // "Feature off" and "credential page" are visual transitions the user can
        // actually watch, so both fade out instead of blinking away.
        if (!force && !enabled) {
            fadeOut(window, prefs);
            return;
        }
        // Pattern / PIN / password entry: only hide when the switch is on. Users who
        // want the widgets on the credential page can disable it and nothing hides.
        // Returning to the lockscreen clock page restores them either way.
        if (bouncer && hideOnBouncer) {
            fadeOut(window, prefs);
            setLayersHidden(true, prefs);
            // Keep the "shown" signal alive while the credential page is up, and
            // hold a short latch so a lost/flickering hook callback cannot make
            // the widgets flash back during the swipe transition.
            long now = android.os.SystemClock.uptimeMillis();
            if (bouncerSignal) bouncerSignalUptime = now;
            bouncerHideLatchUntil = now + BOUNCER_HIDE_LATCH_MS;
            return;
        }
        // 2.1 clock rule: KeyguardManager is the only gate. Unlock MUST hide instantly:
        // a fade-out here would leave widgets visible on the home screen for a few
        // hundred milliseconds after unlocking, which is the exact bug we fixed.
        if (!force && !locked) {
            if (window != null) {
                window.animate().cancel();
                window.setAlpha(0f);
                window.setVisibility(View.INVISIBLE);
            }
            // 2.4.18: this path also proves the credential page is gone.
            bouncerSignal = false;
            bouncerHideLatchUntil = 0L;
            return;
        }
        String raw = prefs.getString("lockscreen_widget_layout", "[]");
        ensureDiagnosticWindow(context, raw, prefs);
        FrameLayout current = diagWindow;
        if (current != null && (current.getVisibility() != View.VISIBLE
                || current.getAlpha() < 0.99f)) {
            fadeIn(current, prefs);
            // 2.4.19: the layout is usually edited while the device is unlocked.
            // A redraw requested at that time is refused by rebuild() (the
            // standalone path requires a locked keyguard), so force one now that
            // the window is becoming visible again; otherwise edits made inside
            // the app would not appear until another preference change.
            try {
                current.setTag("water_lockscreen_widget_layer|pending");
                rebuild(current, current, raw, prefs, true);
            } catch (Throwable error) {
                LockscreenDiag.record(prefs, "window relock redraw failed: " + error);
            }
        }
        setLayersHidden(false, prefs);
    }

    /** 2.4.18: apply the bouncer visibility to EVERY renderer, not just the
     *  standalone window. apply() draws per-host overlays into LAYERS; those
     *  were previously left visible on the pattern / PIN page. */
    private static void setLayersHidden(boolean hidden, SharedPreferences prefs) {
        // 2.4.19: when the standalone keyguard window is active it is the ONLY
        // renderer. Fading the injected shade-tree layers in here made every
        // widget appear twice ("each widget cloned once"). Keep them empty and
        // invisible instead; they are used only as a fallback when no usable
        // keyguard-layer window could be mounted.
        if (!hidden && windowOwnsWidgets()) {
            suppressAllShadeLayers();
            return;
        }
        java.util.ArrayList<FrameLayout> layers = new java.util.ArrayList<>();
        synchronized (LAYERS) {
            for (WeakReference<FrameLayout> ref : LAYERS.values()) {
                FrameLayout layer = ref == null ? null : ref.get();
                if (layer != null) layers.add(layer);
            }
        }
        for (FrameLayout layer : layers) {
            try {
                if (hidden) fadeOut(layer, prefs);
                else fadeIn(layer, prefs);
            } catch (Throwable ignored) { }
        }
    }

    /** Called from the SystemUI bouncer (pattern / PIN / password) transition hook. */
    static void onBouncerVisibilityChanged(boolean showing, SharedPreferences prefs) {
        long now = android.os.SystemClock.uptimeMillis();
        if (showing) {
            bouncerSignal = true;
            bouncerSignalUptime = now;
        } else {
            bouncerSignal = false;
            bouncerHiddenUptime = now;
            // An explicit "back to clock page" callback clears the sticky hide
            // immediately, so widgets come back without waiting for the latch.
            bouncerHideLatchUntil = 0L;
        }
        bouncerSignalExpiredLogged = false;
        LockscreenDiag.record(null, "bouncer: " + (showing ? "shown" : "hidden")
                + " (hide-on-bouncer is user configurable)");
        // Apply right away instead of waiting up to one heartbeat cycle.
        if (prefs != null) {
            try { updateStandaloneWindow(prefs); }
            catch (Throwable ignored) { }
        }
    }

    /**
     * Only hide when a bouncer is positively detected. The old mBouncer-field gate
     * hid the clock permanently on ROMs where that field was absent; here a missing
     * hook, a failed reflection or an expired signal all fall back to "not showing".
     */
    private static boolean isBouncerActive() {
        long now = android.os.SystemClock.uptimeMillis();
        boolean fresh = bouncerSignal && (now - bouncerSignalUptime) < BOUNCER_SIGNAL_TTL_MS;
        if (fresh) return true;
        if (now < bouncerHideLatchUntil && bouncerHiddenUptime <= bouncerSignalUptime) return true;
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
        diagWindowType = -1;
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
                // Start transparent so fadeIn() actually animates the first frame
                // instead of the layer blinking into existence at full opacity.
                layer.setAlpha(0f);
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
                    // 2.4.19: the standalone window is the only renderer. Never
                    // fade an injected shade-tree layer in alongside it, or every
                    // widget is drawn twice ("each widget cloned once").
                    if (windowOwnsWidgets()) {
                        suppressShadeLayer(target);
                        LockscreenDiag.record(prefs,
                                "shade layer suppressed: primary window active");
                        return;
                    }
                    // 2.4.18: a recovery scan can run while the credential page is
                    // up. Never reveal the overlay in that case, otherwise hiding
                    // works only for the standalone window and looks intermittent.
                    if (prefs.getBoolean("lockscreen_hide_on_bouncer", true)
                            && isBouncerActive()) {
                        fadeOut(target, prefs);
                    } else {
                        fadeIn(target, prefs);
                    }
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
                        // 2.4.19: never destroy the singleton window here;
                        // updateStandaloneWindow() fades it out instead.
                        FrameLayout w = diagWindow;
                        if (w != null) {
                            try {
                                w.animate().cancel();
                                w.setAlpha(0f);
                                w.setVisibility(View.INVISIBLE);
                            } catch (Throwable ignored) { }
                        }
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
        // 2.4.18: never let a bouncer "shown" signal survive an unlock, or the
        // next lock screen is mistaken for the credential page and widgets stay
        // hidden until the 60s signal TTL expires.
        bouncerSignal = false;
        bouncerHiddenUptime = android.os.SystemClock.uptimeMillis();
        bouncerHideLatchUntil = 0L;
        lastBouncerActive = Boolean.FALSE;
        lastUnlockUptime = android.os.SystemClock.uptimeMillis();
        LockscreenDiag.record(null, "unlock: latch set, widgets removed for this session");
        // 2.4.19: keep the singleton keyguard window alive. Destroying it here
        // could leave an orphan view on screen if removeViewImmediate() failed,
        // and the next relock would mount a second window with a full duplicate
        // set of widgets. Hiding is enough (FLAG_NOT_TOUCHABLE + INVISIBLE).
        FrameLayout window = diagWindow;
        if (window != null) {
            try {
                window.animate().cancel();
                window.setAlpha(0f);
                window.setVisibility(View.INVISIBLE);
                // Keep diagWindowRaw: a preference change already changes the
                // window signature and triggers a redraw on the next lock, so
                // clearing it here would only cause a pointless extra rebuild
                // while the device is unlocked (force-draw mode).
            } catch (Throwable ignored) { }
        }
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
        // 2.4.19: injected layers must stay empty whenever the standalone
        // keyguard window is the active renderer. apply()'s layout listener
        // and the recovery scan call rebuild() directly, so this guard is
        // required in addition to the render-callback guard below.
        if (!standalone && windowOwnsWidgets()) {
            suppressShadeLayer(layer);
            return;
        }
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
        String renderSignature = "water_lockscreen_widget_layer|v5|" + raw + "|"
                + rootW + "x" + rootH + "|force="
                + prefs.getBoolean("lockscreen_force_draw", false)
                + "|nobg=" + prefs.getBoolean("lockscreen_widget_no_background", false)
                + outlineSignature(prefs);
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
            // Fractional coordinates: the arrow-key nudge pad moves widgets in 0.5%
            // steps, so x/y must be read as doubles instead of truncating to int.
            double x = Math.max(0.0, Math.min(100.0, o.optDouble("x", 8)));
            double y = Math.max(0.0, Math.min(100.0, o.optDouble("y", 8)));
            int w = clamp(o.optInt("w", 84), 4, 100), h = clamp(o.optInt("h", 16), 4, 100);
            int color = color(o.optString("color", "#FFFFFFFF"), Color.WHITE);
            int bg = color(o.optString("background", "#00000000"), Color.TRANSPARENT);
            // Global "no dark panel" switch: normalise the plate colour once here so
            // every downstream onDraw() fallback automatically draws nothing.
            if (prefs != null && prefs.getBoolean("lockscreen_widget_no_background", false)) {
                bg = stripDarkBackground(bg);
            }
            int size = clamp(o.optInt("size", 28), 8, 120);
            int alpha = clamp(o.optInt("alpha", 100), 0, 100);
            int radius = clamp(o.optInt("radius", 18), 0, 80);
            int style = clamp(o.optInt("style", 0), 0, 16);
            View widget;
            try { widget = make(host, type, value, color, bg, size, alpha, radius, style, o, prefs); }
            catch (Throwable error) {
                android.util.Log.w(TAG, "Skipping invalid widget index=" + i, error);
                continue;
            }
            if (widget == null) continue;
            // 2.4.15: white highlight outline. Foreground keeps the edge above
            // every widget's own onDraw() content, so it works with or without the
            // "no dark panel" switch and is never covered by a coloured plate.
            if (prefs != null && prefs.getBoolean("lockscreen_widget_outline", false)) {
                try {
                    int ow = Math.max(1, dp(host,
                            prefs.getInt("lockscreen_widget_outline_width", 2)));
                    int oa = Math.max(0, Math.min(100,
                            prefs.getInt("lockscreen_widget_outline_alpha", 70)));
                    widget.setForeground(buildHighlightOutline(ow, oa,
                            Math.max(1f, dp(host, radius))));
                } catch (Throwable ignored) { }
            }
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
            lp.leftMargin = Math.round(canvasLeft + (float)(canvasW * x / 100.0)
                    - (actualW-baseW)/2f);
            lp.topMargin = Math.round(canvasTop + (float)(canvasH * y / 100.0)
                    - (actualH-baseH)/2f);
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
                || "ring".equals(type) || "week".equals(type) || "greeting".equals(type)
                || "dayprogress".equals(type) || "quote".equals(type) || "music".equals(type)
                || "divider".equals(type) || "nextalarm".equals(type)
                || "countdown".equals(type) || "netspeed".equals(type)
                || "fingerprint".equals(type);
    }

    /**
     * Strict renderer dispatch. Keep each visual implementation unchanged, but never
     * let an unknown/malformed type fall through into a generic view implementation.
     * ClockStyleView has exactly one creation path: the explicit "clock" case below.
     */
    private static View make(ViewGroup host,String type,String value,int color,int bg,
            int size,int alpha,int radius,int style,JSONObject o,SharedPreferences prefs) {
        if ("clock".equals(type)) {
            int hourColor = color(o.optString("hourColor", "#FFD9DEE8"), color);
            int minuteColor = color(o.optString("minuteColor", "#FFE39BC4"), color);
            int dateColor = color(o.optString("dateColor", "#FFD9DEE8"), color);
            int dateSize = clamp(o.optInt("dateSize", 12), 6, 40);
            boolean autoDate = o.optBoolean("autoDate", true);
            String dateText = o.optString("dateText", "");
            return new ClockStyleView(host.getContext(),color,bg,alpha,style,size,
                    hourColor,minuteColor,dateColor,dateSize,autoDate,dateText);
        }
        if ("fingerprint".equals(type)) {
            int fpStyle = clamp(o.optInt("fingerStyle", 0), 0, 3);
            return new FingerprintView(host.getContext(), color, bg, alpha, fpStyle);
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
                    color(o.optString("batteryTextColor", o.optString("color","#FFFFFFFF")), Color.WHITE),
                    o.optBoolean("batteryDynamic",false),
                    o.optBoolean("batteryDynSmooth",false),
                    color(o.optString("batteryDynLow","#FFEF5350"),0xFFEF5350),
                    color(o.optString("batteryDynMid","#FFFFD180"),0xFFFFD180),
                    color(o.optString("batteryDynHigh","#FF69F0AE"),0xFF69F0AE),
                    clamp(o.optInt("batteryDynLowAt",20),1,99),
                    clamp(o.optInt("batteryDynHighAt",60),2,100),
                    o.optBoolean("batteryDynTextFollows",false),
                    o.optBoolean("batteryDynChargeFollows",false),
                    o.optBoolean("batteryRealtime",false));
        }
        if ("calendar".equals(type)) return new CalendarTile(host.getContext(),color,bg,alpha,style);
        if ("weather".equals(type)) return new WeatherTile(host.getContext(),color,bg,alpha,style,value);
        if ("week".equals(type) || "greeting".equals(type) || "dayprogress".equals(type)
                || "quote".equals(type) || "music".equals(type) || "divider".equals(type)) {
            return new ExtraTile(host.getContext(),type,value,color,bg,alpha,style,size);
        }
        if ("nextalarm".equals(type) || "countdown".equals(type) || "netspeed".equals(type)) {
            return new DataTile(host.getContext(),type,value,color,bg,alpha,style,size);
        }
        if (!"date".equals(type) && !"text".equals(type)
                && !"pill".equals(type) && !"button".equals(type)) return null;
        TextView t;
        if("date".equals(type)) {
            TextClock c=new TextClock(host.getContext());
            String[] dateFormats={"EEEE, MMM d","MMM d","yyyy.MM.dd","EEE  ·  MMM d","MMMM",
                    "MM.dd","dd / MM","EEE","MMM d, yyyy","EEEE"};
            String f=o.optString("format",dateFormats[Math.min(style,dateFormats.length-1)]);
            c.setFormat12Hour(f); c.setFormat24Hour(f);
            Typeface[] dateFaces={Typeface.create("sans-serif",0),Typeface.create("sans-serif-light",0),
                    Typeface.create("monospace",0),Typeface.create("sans-serif-medium",0),
                    Typeface.create("serif",Typeface.BOLD),Typeface.create("sans-serif-thin",0),
                    Typeface.create("serif",Typeface.ITALIC),Typeface.create("sans-serif-black",0),
                    Typeface.create("sans-serif-condensed",0),Typeface.create("sans-serif-medium",Typeface.ITALIC)};
            c.setTypeface(dateFaces[Math.min(style,dateFaces.length-1)]);
            if(style==4||style==8)c.setLetterSpacing(.05f);
            if(style==6)c.setTextScaleX(1.12f);
            t=c;
        } else {
            t=new TextView(host.getContext()); t.setText(value);
            Typeface[] faces={Typeface.create("sans-serif",0),Typeface.create("sans-serif-light",0),
                    Typeface.create("sans-serif-condensed",Typeface.BOLD),Typeface.create("serif",0),
                    Typeface.create("monospace",0),Typeface.create("sans-serif-thin",0),
                    Typeface.create("serif",Typeface.BOLD_ITALIC),Typeface.create("sans-serif-black",Typeface.ITALIC),
                    Typeface.create("sans-serif-medium",0),Typeface.create("sans-serif-light",Typeface.ITALIC)};
            t.setTypeface(faces[Math.min(style,faces.length-1)]);
            if(style==6||style==7)t.setLetterSpacing(.10f);
            if(style==5)t.setTextScaleX(1.18f);
            if(style==9)t.setShadowLayer(dp(host,2),0,dp(host,1),0x66000000);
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

    /** Decorative fingerprint glyph (concentric arcs) for lockscreen layouts. */
    private static final class FingerprintView extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color,bg,alpha,fpStyle;
        FingerprintView(android.content.Context c,int color,int bg,int alpha,int fpStyle){
            super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.fpStyle=fpStyle;
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);float w=getWidth(),h=getHeight(),cx=w/2f,cy=h/2f;
            float rr=Math.min(w,h)*0.46f;
            p.setColor(color);p.setAlpha(Math.round(alpha*2.55f));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            float stroke=Math.max(dp(this,1.3f),rr*0.055f);
            p.setStrokeWidth(stroke);
            // Central core
            c.drawCircle(cx,cy+rr*0.30f,rr*0.10f,p);
            drawArc(c,cx,cy,rr*0.30f,255,30,p);
            drawArc(c,cx,cy,rr*0.48f,242,56,p);
            drawArc(c,cx,cy,rr*0.66f,228,84,p);
            drawArc(c,cx,cy,rr*0.86f,214,112,p);
            if(fpStyle>=1){
                // Inner ridges
                p.setStrokeWidth(stroke*0.8f);
                drawArc(c,cx,cy,rr*0.40f,258,24,p);
                drawArc(c,cx,cy,rr*0.58f,246,48,p);
            }
            if(fpStyle>=2){
                // Outer sweep ridges
                p.setStrokeWidth(stroke*0.8f);
                drawArc(c,cx,cy,rr*0.98f,206,128,p);
            }
            if(fpStyle>=3){
                // subtle glow
                p.setStyle(Paint.Style.FILL);p.setAlpha(Math.round(alpha*0.5f));
                c.drawCircle(cx,cy,rr*0.12f,p);
            }
        }
        private void drawArc(Canvas c,float cx,float cy,float r,float start,float sweep,Paint p){
            android.graphics.RectF box=new android.graphics.RectF(cx-r,cy-r,cx+r,cy+r);
            c.drawArc(box,start,sweep,false,p);
        }
    }

    /** Ten distinct clock compositions, not merely ten font substitutions. */
    private static final class ClockStyleView extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color,bg,alpha,style,size;
        final int hourColor,minuteColor,dateColor,dateSize;
        final boolean autoDate;
        final String dateText;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){invalidate();if(isAttachedToWindow())handler.postDelayed(this,1000);}};
        ClockStyleView(android.content.Context c,int color,int bg,int alpha,int style,int size){this(c,color,bg,alpha,style,size,color,color,color,12,true,"");}
        ClockStyleView(android.content.Context c,int color,int bg,int alpha,int style,int size,
                int hourColor,int minuteColor,int dateColor,int dateSize,boolean autoDate,String dateText){
            super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;this.size=size;
            this.hourColor=hourColor;this.minuteColor=minuteColor;this.dateColor=dateColor;
            this.dateSize=dateSize;this.autoDate=autoDate;this.dateText=dateText;
        }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        void drawText(Canvas c,String t,float x,float y,float z,String family,int weight,Paint.Align align){
            drawText(c,t,x,y,z,family,weight,align,color);
        }
        void drawText(Canvas c,String t,float x,float y,float z,String family,int weight,Paint.Align align,int ink){
            p.setColor(ink);p.setAlpha(Math.round(alpha*2.55f));p.setTextSize(z);p.setTypeface(Typeface.create(family,weight));p.setTextAlign(align);p.setStyle(Paint.Style.FILL);p.clearShadowLayer();c.drawText(t,x,y,p);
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
                case 16: { // Android 12+ style oversized clock: date on top, huge hour line, huge minute line.
                    String date;
                    if (autoDate || dateText == null || dateText.isEmpty()) {
                        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("EEE  M月d日", java.util.Locale.CHINA);
                        date = sdf.format(n.getTime());
                    } else date = dateText;
                    float dateZ = dp(this, dateSize);
                    drawText(c, date, x, y - h*0.34f, dateZ, "sans-serif-medium", 0, Paint.Align.CENTER, dateColor);
                    float bigZ = h*0.42f;
                    drawText(c, hh, x, y + h*0.02f, bigZ, "sans-serif-light", 0, Paint.Align.CENTER, hourColor);
                    drawText(c, mm, x, y + h*0.46f, bigZ, "sans-serif-light", 0, Paint.Align.CENTER, minuteColor);
                    break;
                }
                default: drawText(c,hh+":"+mm,x,y+h*.16f,h*.62f,"sans-serif-black",0,Paint.Align.CENTER);drawText(c,"TIME",x,y+h*.43f,h*.12f,"sans-serif-medium",Typeface.BOLD,Paint.Align.CENTER);break;
            }
        }
    }
    /** Eight genuinely different analog dial compositions, selected by style. */
    private static final class AnalogClock extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG); final int color,bg,alpha,style;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){invalidate();if(isAttachedToWindow())handler.postDelayed(this,1000L);}};
        AnalogClock(android.content.Context c,int color,int bg,int alpha,int style){super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;}
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        @Override protected void onDraw(Canvas canvas){
            float cx=getWidth()/2f,cy=getHeight()/2f,r=Math.min(getWidth(),getHeight())*.43f;
            int st=Math.max(0,Math.min(7,style));
            int a=Math.round(alpha*2.55f);
            java.util.Calendar now=java.util.Calendar.getInstance();
            double hour=(now.get(java.util.Calendar.HOUR)%12+now.get(java.util.Calendar.MINUTE)/60.0)*Math.PI/6-Math.PI/2;
            double minute=(now.get(java.util.Calendar.MINUTE)+now.get(java.util.Calendar.SECOND)/60.0)*Math.PI/30-Math.PI/2;
            double second=now.get(java.util.Calendar.SECOND)*Math.PI/30-Math.PI/2;
            p.setAlpha(a);p.setStyle(Paint.Style.FILL);
            if(st==6){
                p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
                canvas.drawRoundRect(cx-r*1.12f,cy-r*1.12f,cx+r*1.12f,cy+r*1.12f,dp(this,14),dp(this,14),p);
            }else if(st==7){
                p.setColor(bg==Color.TRANSPARENT?0x44222222:bg);
                canvas.drawCircle(cx,cy,r*1.14f,p);
            }else if(bg!=Color.TRANSPARENT&&st!=3&&st!=4){
                p.setColor(bg);canvas.drawCircle(cx,cy,r*1.05f,p);
            }
            p.setColor(color);p.setAlpha(a);p.setStyle(Paint.Style.STROKE);
            if(st!=4){
                p.setStrokeWidth(st==1||st==6?Math.max(2,r*.07f):Math.max(1,r*.035f));
                canvas.drawCircle(cx,cy,r,p);
                if(st==1||st==2||st==7){p.setStrokeWidth(Math.max(1,r*.02f));canvas.drawCircle(cx,cy,r*.86f,p);}
            }
            if(st==0||st==6){
                for(int i=0;i<12;i++){double q=Math.PI*i/6-Math.PI/2;float inner=r*(i%3==0?.78f:.88f);p.setStrokeWidth(i%3==0?dp(this,2):dp(this,1));canvas.drawLine(cx+(float)Math.cos(q)*inner,cy+(float)Math.sin(q)*inner,cx+(float)Math.cos(q)*r*.94f,cy+(float)Math.sin(q)*r*.94f,p);}
            }else if(st==1||st==7){
                String[] roman={"XII","I","II","III","IV","V","VI","VII","VIII","IX","X","XI"};
                p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(r*.20f);p.setTypeface(Typeface.create("serif",Typeface.BOLD));
                for(int i=0;i<12;i++){double q=Math.PI*i/6-Math.PI/2;canvas.drawText(roman[i],cx+(float)Math.cos(q)*r*.74f,cy+(float)Math.sin(q)*r*.74f+r*.07f,p);}
            }else if(st==2){
                String[] nums={"12","1","2","3","4","5","6","7","8","9","10","11"};
                p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(r*.19f);p.setTypeface(Typeface.create("sans-serif-medium",0));
                for(int i=0;i<12;i++){double q=Math.PI*i/6-Math.PI/2;canvas.drawText(nums[i],cx+(float)Math.cos(q)*r*.70f,cy+(float)Math.sin(q)*r*.70f+r*.065f,p);}
            }else if(st==3){
                p.setStrokeWidth(Math.max(2,r*.10f));p.setStrokeCap(Paint.Cap.BUTT);
                for(int i=0;i<12;i++){double q=Math.PI*i/6-Math.PI/2;canvas.drawLine(cx+(float)Math.cos(q)*r*.80f,cy+(float)Math.sin(q)*r*.80f,cx+(float)Math.cos(q)*r*.95f,cy+(float)Math.sin(q)*r*.95f,p);}
            }else if(st==5){
                p.setStyle(Paint.Style.FILL);
                for(int i=0;i<60;i++){double q=Math.PI*i/30-Math.PI/2;canvas.drawCircle(cx+(float)Math.cos(q)*r*.90f,cy+(float)Math.sin(q)*r*.90f,i%5==0?dp(this,1.8f):dp(this,1f),p);}
            }
            p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);p.setColor(color);p.setAlpha(a);
            p.setStrokeWidth(Math.max(2,r*(st==3?.12f:.07f)));
            canvas.drawLine(cx,cy,cx+(float)Math.cos(hour)*r*.48f,cy+(float)Math.sin(hour)*r*.48f,p);
            p.setStrokeWidth(Math.max(1,r*(st==3?.08f:.035f)));
            canvas.drawLine(cx,cy,cx+(float)Math.cos(minute)*r*.72f,cy+(float)Math.sin(minute)*r*.72f,p);
            if(st==1||st==2||st==7){p.setStrokeWidth(Math.max(1,r*.018f));canvas.drawLine(cx,cy,cx+(float)Math.cos(second)*r*.78f,cy+(float)Math.sin(second)*r*.78f,p);}
            p.setStyle(Paint.Style.FILL);canvas.drawCircle(cx,cy,dp(this,st==4?4f:3f),p);
        }
    }
    private static final class BatteryTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color,bg,alpha,style,barColor,boltColor,chargingBarColor,trackColor,textColor;
        final boolean dynEnabled,dynSmooth,dynTextFollows,dynChargeFollows,realtime;
        final int dynLow,dynMid,dynHigh,dynLowAt,dynHighAt;
        int level=50;
        boolean charging=false;
        int tempC=0,currentMa=0,chargeMin=-1,voltageMv=0;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable poll=new Runnable(){public void run(){
            try{android.os.BatteryManager bm=(android.os.BatteryManager)getContext().getSystemService(android.content.Context.BATTERY_SERVICE);
                if(bm!=null){int q=bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);if(q>=0&&q<=100&&q!=level){level=q;invalidate();}}
            }catch(Throwable ignored){}
            if(realtime){readRealtime(getContext());invalidate();}
            if(isAttachedToWindow())handler.postDelayed(this,2000L);
        }};
        final android.content.BroadcastReceiver batteryReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, android.content.Intent intent) {
                if (intent != null) updateBattery(intent);
            }
        };
        BatteryTile(android.content.Context c,int color,int bg,int alpha,int style,int barColor,
                int boltColor,int chargingBarColor,int trackColor,int textColor,
                boolean dynEnabled,boolean dynSmooth,int dynLow,int dynMid,int dynHigh,
                int dynLowAt,int dynHighAt,boolean dynTextFollows,boolean dynChargeFollows,
                boolean realtime){
            super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;
            this.barColor=barColor;this.boltColor=boltColor;this.chargingBarColor=chargingBarColor;
            this.trackColor=trackColor;this.textColor=textColor;
            this.dynEnabled=dynEnabled;this.dynSmooth=dynSmooth;
            this.dynLow=dynLow;this.dynMid=dynMid;this.dynHigh=dynHigh;
            this.dynLowAt=dynLowAt;this.dynHighAt=dynHighAt;
            this.dynTextFollows=dynTextFollows;this.dynChargeFollows=dynChargeFollows;
            this.realtime=realtime;
            try {
                android.os.BatteryManager bm=(android.os.BatteryManager)c.getSystemService(android.content.Context.BATTERY_SERVICE);
                if(bm!=null){int q=bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);if(q>=0&&q<=100)level=q;}
            } catch(Throwable ignored){}
            readRealtime(c);
        }
        private void readRealtime(android.content.Context c){
            if(!realtime)return;
            try{
                android.os.BatteryManager bm=(android.os.BatteryManager)c.getSystemService(android.content.Context.BATTERY_SERVICE);
                if(bm==null)return;
                long ua=bm.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if(ua!=Long.MIN_VALUE)currentMa=(int)(ua/1000L);
                try{long ms=bm.computeChargeTimeRemaining();chargeMin=ms>0?(int)(ms/60000L):-1;}
                catch(Throwable ignored){chargeMin=-1;}
            }catch(Throwable ignored){}
        }
        private void updateBattery(android.content.Intent intent) {
            int scale=intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE,100);
            int raw=intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,level);
            level=Math.max(0,Math.min(100,scale>0?Math.round(raw*100f/scale):raw));
            int status=intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS,android.os.BatteryManager.BATTERY_STATUS_UNKNOWN);
            charging=status==android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || status==android.os.BatteryManager.BATTERY_STATUS_FULL;
            tempC=Math.round(intent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,tempC*10)/10f);
            voltageMv=intent.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE,voltageMv);
            readRealtime(getContext());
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
        private int fill(){return dynColor();}
        private int ink(){return dynTextFollows&&dynEnabled?dynColor():textColor;}
        private int dynColor(){
            if(!dynEnabled)return charging?chargingBarColor:barColor;
            if(charging&&!dynChargeFollows)return chargingBarColor;
            if(!dynSmooth)return level<=dynLowAt?dynLow:(level<dynHighAt?dynMid:dynHigh);
            // Smooth mode still honours both thresholds: their midpoint decides where
            // the middle colour sits, so every 1% step stays visible (no dead zone
            // below/above the thresholds) and moving a slider always changes the ramp.
            float mid=Math.max(1f,Math.min(99f,(dynLowAt+dynHighAt)/2f));
            float t=level<=mid?(level/Math.max(1f,mid))*.5f
                    :.5f+((level-mid)/Math.max(1f,100f-mid))*.5f;
            t=Math.max(0f,Math.min(1f,t));
            return t<=.5f?lerpColor(dynLow,dynMid,t*2f):lerpColor(dynMid,dynHigh,(t-.5f)*2f);
        }
        /** HSV interpolation keeps saturated colours instead of turning muddy grey. */
        private static int lerpColor(int a,int b,float t){
            float[] ha=new float[3],hb=new float[3];
            Color.colorToHSV(a,ha);Color.colorToHSV(b,hb);
            float dh=hb[0]-ha[0];
            if(dh>180f)dh-=360f;else if(dh<-180f)dh+=360f;
            float h=(ha[0]+dh*t)%360f;if(h<0)h+=360f;
            float[] hsv={h,ha[1]+(hb[1]-ha[1])*t,ha[2]+(hb[2]-ha[2])*t};
            int rgb=Color.HSVToColor(hsv);
            int aa=Math.round(((a>>>24)&0xFF)+(((b>>>24)&0xFF)-((a>>>24)&0xFF))*t);
            return (aa<<24)|(rgb&0x00FFFFFF);
        }
        private String realtimeLine(){
            StringBuilder s=new StringBuilder();
            if(charging){
                float watts=Math.abs(currentMa)/1000f*Math.max(1,voltageMv)/1000f;
                if(watts>0.05f)s.append(String.format(java.util.Locale.getDefault(),"⚡ %.1fW",watts));
                else if(currentMa!=0)s.append("⚡ ").append(Math.abs(currentMa)).append("mA");
                else s.append("⚡ 充电中");
            }else{
                s.append(currentMa!=0?Math.abs(currentMa)+"mA":"放电中");
            }
            s.append(" · ").append(tempC).append("℃");
            if(charging&&chargeMin>=0)s.append(" · 约").append(chargeMin).append("分充满");
            return s.toString();
        }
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
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,14),h*.44f));
                    p.setTypeface(Typeface.create("sans-serif-light",0));p.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText(level+"%",pad,h*.55f,p);
                    float t=h*.72f,b=h*.80f,l=pad,r=w-pad;
                    p.setColor(trackColor);p.setAlpha(a(.5f));canvas.drawRoundRect(l,t,r,b,dp(this,4),dp(this,4),p);
                    p.setColor(fill());p.setAlpha(a());canvas.drawRoundRect(l,t,l+(r-l)*level/100f,b,dp(this,4),dp(this,4),p);
                    if(charging)drawBolt(canvas,w,h);
                    break;
                }
                case 2: { // Minimal percentage only, no track.
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,16),h*.62f));
                    p.setTypeface(Typeface.create("sans-serif-thin",0));p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(level+"%",w/2f,h*.62f,p);
                    p.setTextSize(Math.max(dp(this,9),h*.16f));p.setAlpha(a(.7f));
                    canvas.drawText(charging?"CHARGING":"BATTERY",w/2f,h*.84f,p);
                    break;
                }
                case 3: { // Vertical bar on the right with a big number on the left.
                    panel(canvas,w,h,14);
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,14),h*.40f));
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
                    p.setStyle(Paint.Style.FILL);p.setColor(ink());p.setAlpha(a());
                    p.setTextSize(r*.9f);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(String.valueOf(level),cx,cy+r*.30f,p);
                    if(charging){p.setColor(boltColor);p.setAlpha(a());p.setTextSize(r*.42f);canvas.drawText("ϟ",cx,cy-r*.62f,p);}
                    break;
                }
                case 5: { // Segmented ticks.
                    panel(canvas,w,h,12);
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,11),h*.30f));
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
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,12),h*.44f));
                    p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(level+"%",w/2f,h*.66f,p);
                    break;
                }
                case 7: { // Thin double-line gauge with a charging pulse dot.
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,12),h*.34f));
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
                case 8: { // Realtime charging dashboard: level, live power/temp/ETA, bar.
                    panel(canvas,w,h,16);
                    p.setColor(ink());p.setAlpha(a());p.setTextAlign(Paint.Align.LEFT);
                    p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                    p.setTextSize(Math.max(dp(this,13),h*.40f));
                    canvas.drawText(level+"%",pad,h*.48f,p);
                    float t=h*.72f,b=h*.82f,l=pad,r=w-pad;
                    p.setColor(trackColor);p.setAlpha(a(.5f));p.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(l,t,r,b,dp(this,4),dp(this,4),p);
                    p.setColor(fill());p.setAlpha(a());
                    canvas.drawRoundRect(l,t,l+(r-l)*level/100f,b,dp(this,4),dp(this,4),p);
                    p.setTypeface(Typeface.create("sans-serif",0));
                    p.setTextSize(Math.max(dp(this,8),h*.15f));p.setTextAlign(Paint.Align.RIGHT);
                    p.setColor(ink());p.setAlpha(a(.85f));
                    String line=realtimeLine();
                    if(line.length()>34)line=line.substring(0,33)+"…";
                    canvas.drawText(line,w-pad,h*.60f,p);
                    break;
                }
                default: { // Classic horizontal bar (style 0).
                    panel(canvas,w,h,12);
                    p.setColor(ink());p.setAlpha(a());p.setTextSize(Math.max(dp(this,12),h*.34f));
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
            int st=Math.max(0,Math.min(5,style%6));
            java.util.Calendar n=java.util.Calendar.getInstance();
            if("divider".equals(type)){
                float y=h/2f;p.setStyle(Paint.Style.FILL);p.setColor(color);
                if(st==0){p.setAlpha(a(.4f));canvas.drawRoundRect(pad,y-dp(this,.5f),w-pad,y+dp(this,.5f),dp(this,1),dp(this,1),p);}
                else if(st==1){p.setAlpha(a(.6f));for(float x=pad;x<w-pad;x+=dp(this,10))canvas.drawCircle(x,y,dp(this,1.2f),p);}
                else if(st==2){p.setAlpha(a(.7f));canvas.drawRoundRect(pad,y-dp(this,1),w-pad,y,dp(this,1),dp(this,1),p);canvas.drawRoundRect(pad,y+dp(this,3),w-pad,y+dp(this,4),dp(this,1),dp(this,1),p);}
                else if(st==3){p.setAlpha(a());p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(this,3));canvas.drawLine(pad,y,w-pad,y,p);}
                else if(st==4){p.setAlpha(a());p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1.5f)));canvas.drawLine(pad,y,w*.42f,y,p);canvas.drawLine(w*.58f,y,w-pad,y,p);p.setStyle(Paint.Style.FILL);canvas.drawCircle(w/2f,y,dp(this,2.5f),p);}
                else{p.setAlpha(a(.55f));for(float x=pad;x<w-pad;x+=dp(this,18))canvas.drawRoundRect(x,y-dp(this,1f),Math.min(x+dp(this,9),w-pad),y+dp(this,1f),dp(this,1),dp(this,1),p);}
                p.setStyle(Paint.Style.FILL);
                return;
            }
            boolean outline="quote".equals(type)&&st==5;
            if(outline){p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1.2f)));p.setColor(color);p.setAlpha(a());canvas.drawRoundRect(dp(this,2),dp(this,2),w-dp(this,2),h-dp(this,2),dp(this,14),dp(this,14),p);}
            else panel(canvas,w,h,st==1?22:(st==4?8:14));
            p.setStyle(Paint.Style.FILL);
            if("week".equals(type)){
                String[] zh={"日","一","二","三","四","五","六"};
                String[] en={"S","M","T","W","T","F","S"};
                String[] days=st==3?en:zh;
                int today=n.get(java.util.Calendar.DAY_OF_WEEK)-1;
                float cell=(w-pad*2)/7f;
                for(int i=0;i<7;i++){
                    float cx=pad+cell*(i+.5f);
                    if(i==today){
                        p.setColor(color);p.setAlpha(a());
                        if(st==1)canvas.drawRoundRect(cx-cell*.42f,h*.20f,cx+cell*.42f,h*.62f,dp(this,8),dp(this,8),p);
                        else if(st==4)canvas.drawRoundRect(cx-cell*.40f,h*.14f,cx+cell*.40f,h*.88f,dp(this,5),dp(this,5),p);
                        else if(st==0)canvas.drawCircle(cx,h*.36f,Math.min(cell*.42f,h*.18f),p);
                        else if(st==2)canvas.drawCircle(cx,h*.34f,Math.min(cell*.30f,h*.14f),p);
                        else if(st==3)canvas.drawCircle(cx,h*.30f,Math.min(cell*.40f,h*.17f),p);
                        else canvas.drawRoundRect(cx-cell*.44f,h*.24f,cx+cell*.44f,h*.56f,dp(this,4),dp(this,4),p);
                    }
                    p.setAlpha(i==today?a():a(.6f));p.setColor(i==today?bg:color);
                    p.setTextSize(Math.min(cell*.5f,h*.28f));p.setTextAlign(Paint.Align.CENTER);
                    p.setTypeface(Typeface.create("sans-serif-medium",i==today?Typeface.BOLD:0));
                    canvas.drawText(days[i],cx,h*.44f,p);
                    if(st==2){p.setColor(color);p.setAlpha(a(.4f));canvas.drawCircle(cx,h*.70f,dp(this,2),p);}
                    else if(st==5){p.setColor(color);p.setAlpha(i==today?a():a(.5f));p.setTextSize(Math.max(dp(this,7),h*.16f));
                        canvas.drawText(String.valueOf(i+1),cx,h*.82f,p);}
                }
            }else if("greeting".equals(type)){
                int hour=n.get(java.util.Calendar.HOUR_OF_DAY);
                String greet=hour<6?"夜深了":hour<11?"早上好":hour<14?"中午好":hour<18?"下午好":"晚上好";
                if(st==1)greet=greet+" ✦";
                else if(st==2)greet="✦ "+greet;
                else if(st==3)greet=greet.toUpperCase(java.util.Locale.getDefault());
                boolean left=st==2||st==4;
                p.setColor(color);p.setAlpha(a());p.setTextAlign(left?Paint.Align.LEFT:Paint.Align.CENTER);
                if(st==5){p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1f)));}
                p.setTextSize(Math.max(dp(this,12),h*(st==4?.40f:.44f)));
                p.setTypeface(Typeface.create(st==3?"serif":"sans-serif-medium",st==3?0:Typeface.BOLD));
                canvas.drawText(greet,left?pad:w/2f,h*.58f,p);
                p.setStyle(Paint.Style.FILL);p.setAlpha(a(.6f));p.setTextSize(Math.max(dp(this,8),h*.16f));
                String sub=st==4?new java.text.SimpleDateFormat("HH:mm  ·  EEEE",java.util.Locale.CHINA).format(n.getTime())
                        :new java.text.SimpleDateFormat("MM月dd日 EEEE",java.util.Locale.CHINA).format(n.getTime());
                canvas.drawText(sub,left?pad:w/2f,h*.82f,p);
            }else if("dayprogress".equals(type)){
                int min=n.get(java.util.Calendar.HOUR_OF_DAY)*60+n.get(java.util.Calendar.MINUTE);
                float ratio=min/1440f;
                p.setColor(color);p.setAlpha(a());p.setTextAlign(Paint.Align.LEFT);
                if(st==3){
                    p.setTextSize(Math.max(dp(this,20),h*.62f));p.setTypeface(Typeface.create("sans-serif-light",0));
                    p.setTextAlign(Paint.Align.CENTER);canvas.drawText(Math.round(ratio*100)+"%",w/2f,h*.60f,p);
                    p.setAlpha(a(.55f));p.setTextSize(Math.max(dp(this,8),h*.14f));
                    canvas.drawText("今日已过",w/2f,h*.84f,p);
                }else if(st==5){
                    float cx=w/2f,cy=h*.52f,rr=Math.min(w,h)*.30f;
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(2,rr*.16f));p.setAlpha(a(.25f));
                    canvas.drawCircle(cx,cy,rr,p);
                    p.setAlpha(a());canvas.drawArc(cx-rr,cy-rr,cx+rr,cy+rr,-90,360*ratio,false,p);
                    p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(Math.max(dp(this,9),h*.22f));
                    canvas.drawText(Math.round(ratio*100)+"%",cx,cy+h*.07f,p);
                }else{
                    p.setTextSize(Math.max(dp(this,10),h*(st==2?.22f:.30f)));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                    canvas.drawText(Math.round(ratio*100)+"% 今日",pad,h*.40f,p);
                    float t=st==2?h*.70f:h*.62f,bb=st==2?h*.73f:h*.78f,l=pad,r=w-pad;
                    if(st==4){
                        float seg=(r-l)/10f;
                        for(int k=0;k<10;k++){p.setAlpha(k<ratio*10?a():a(.2f));canvas.drawRoundRect(l+seg*k+dp(this,1),t,l+seg*(k+1)-dp(this,1),bb,dp(this,2),dp(this,2),p);}
                    }else{
                        p.setAlpha(a(.25f));canvas.drawRoundRect(l,t,r,bb,dp(this,5),dp(this,5),p);
                        p.setAlpha(a());canvas.drawRoundRect(l,t,l+(r-l)*ratio,bb,dp(this,5),dp(this,5),p);
                        if(st==1){p.setColor(bg==Color.TRANSPARENT?Color.WHITE:bg);canvas.drawCircle(l+(r-l)*ratio,(t+bb)/2,dp(this,3),p);}
                    }
                }
            }else if("quote".equals(type)){
                String text=label.isEmpty()?"Stay hungry, stay foolish.":label;
                int max=st==1?12:18;if(text.length()>max)text=text.substring(0,max-1)+"…";
                boolean center=st==4;
                p.setColor(color);p.setAlpha(center?a():a(.55f));p.setTextAlign(Paint.Align.LEFT);
                if(!center){p.setTextSize(h*.52f);p.setTypeface(Typeface.create("serif",Typeface.BOLD));canvas.drawText("“",pad,h*.42f,p);}
                p.setAlpha(a());p.setTextAlign(center?Paint.Align.CENTER:Paint.Align.LEFT);
                p.setTextSize(Math.max(dp(this,10),h*(st==1?.34f:st==4?.26f:.24f)));
                p.setTypeface(Typeface.create(st==2?"monospace":"serif",st==3?Typeface.ITALIC:0));
                canvas.drawText(text,center?w/2f:pad+h*.18f,center?h*.52f:h*.60f,p);
                if(st==2||st==3||st==5){p.setAlpha(a(.5f));p.setTextSize(Math.max(dp(this,8),h*.14f));
                    p.setTextAlign(Paint.Align.RIGHT);canvas.drawText("— WATER",w-pad,h*.86f,p);}
            }else if("music".equals(type)){
                String title=label.isEmpty()?"Not Playing":label;
                int max=14;if(title.length()>max)title=title.substring(0,max-1)+"…";
                p.setColor(color);p.setAlpha(a());p.setTextAlign(Paint.Align.LEFT);
                if(st==4){
                    float side=Math.min(w*.34f,h*.76f);
                    p.setAlpha(Math.round(a(.35f)));canvas.drawRoundRect(pad,h*.14f,pad+side,h*.14f+side,dp(this,10),dp(this,10),p);
                    p.setAlpha(a());p.setTextSize(side*.46f);p.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText("♫",pad+side/2f,h*.14f+side*.68f,p);
                    p.setTextAlign(Paint.Align.LEFT);p.setTextSize(Math.max(dp(this,9),h*.20f));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                    canvas.drawText(title,pad+side+dp(this,10),h*.50f,p);
                    p.setAlpha(a(.55f));p.setTextSize(Math.max(dp(this,8),h*.13f));p.setTypeface(Typeface.create("sans-serif",0));
                    canvas.drawText("WATER MUSIC",pad+side+dp(this,10),h*.72f,p);
                }else{
                    p.setTextSize(h*(st==3?.44f:.40f));p.setTypeface(Typeface.create("sans-serif",0));
                    canvas.drawText(st==1?"♫":"▶",pad,h*.52f,p);
                    if(st!=3){
                        p.setTextSize(Math.max(dp(this,10),h*(st==5?.30f:.26f)));p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                        canvas.drawText(title,pad+h*.34f,h*(st==5?.46f:.50f),p);
                        float t=h*.70f,bb=h*.76f,l=pad+h*.34f,r=w-pad;
                        p.setAlpha(a(.3f));canvas.drawRoundRect(l,t,r,bb,dp(this,3),dp(this,3),p);
                        p.setAlpha(a());canvas.drawRoundRect(l,t,l+(r-l)*.35f,bb,dp(this,3),dp(this,3),p);
                        if(st==2||st==5){p.setAlpha(a(.7f));p.setTextSize(Math.max(dp(this,8),h*.14f));p.setTextAlign(Paint.Align.RIGHT);
                            canvas.drawText("1:23 / 3:45",r,h*.92f,p);}
                    }
                }
            }
        }
    }
    /** Eight distinct calendar compositions, not just eight font sizes. */
    /** Live-data widgets: next alarm, day countdown, realtime network speed. */
    private static final class DataTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final String type,label;
        final int color,bg,alpha,style,size;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        long lastRx,lastTx,lastAt;
        String speed="—";
        final Runnable tick=new Runnable(){public void run(){
            if("netspeed".equals(type))measureSpeed();
            invalidate();
            if(isAttachedToWindow())handler.postDelayed(this,2000L);
        }};
        DataTile(android.content.Context c,String type,String value,int color,int bg,
                int alpha,int style,int size){
            super(c);this.type=type;this.label=value==null?"":value;
            this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;this.size=size;
            try{
                lastRx=android.net.TrafficStats.getTotalRxBytes();
                lastTx=android.net.TrafficStats.getTotalTxBytes();
                lastAt=android.os.SystemClock.elapsedRealtime();
            }catch(Throwable ignored){lastAt=android.os.SystemClock.elapsedRealtime();}
        }
        private void measureSpeed(){
            try{
                long rx=android.net.TrafficStats.getTotalRxBytes();
                long tx=android.net.TrafficStats.getTotalTxBytes();
                long now=android.os.SystemClock.elapsedRealtime();
                long dt=Math.max(1,now-lastAt);
                long down=Math.max(0,rx-lastRx),up=Math.max(0,tx-lastTx);
                lastRx=rx;lastTx=tx;lastAt=now;
                speed="↓ "+fmt(down*1000f/dt)+"  ↑ "+fmt(up*1000f/dt);
            }catch(Throwable ignored){speed="—";}
        }
        private String fmt(float bytesPerSec){
            if(bytesPerSec>=1024f*1024f)
                return String.format(java.util.Locale.getDefault(),"%.1f MB/s",bytesPerSec/(1024f*1024f));
            return String.format(java.util.Locale.getDefault(),"%.0f KB/s",bytesPerSec/1024f);
        }
        private String alarmText(){
            try{
                android.app.AlarmManager am=(android.app.AlarmManager)getContext()
                        .getSystemService(android.content.Context.ALARM_SERVICE);
                if(am==null)return "未设置闹钟";
                android.app.AlarmManager.AlarmClockInfo info=am.getNextAlarmClock();
                if(info==null)return "未设置闹钟";
                java.util.Calendar cal=java.util.Calendar.getInstance();
                cal.setTimeInMillis(info.getTriggerTime());
                return String.format(java.util.Locale.getDefault(),"%02d:%02d",
                        cal.get(java.util.Calendar.HOUR_OF_DAY),cal.get(java.util.Calendar.MINUTE));
            }catch(Throwable ignored){return "未设置闹钟";}
        }
        private String countdownText(){
            try{
                java.text.SimpleDateFormat f=new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.getDefault());
                f.setLenient(false);
                java.util.Date target=f.parse(label.trim());
                if(target==null)return "点编辑填日期";
                java.util.Calendar t=java.util.Calendar.getInstance();t.setTime(target);
                t.set(java.util.Calendar.HOUR_OF_DAY,0);t.set(java.util.Calendar.MINUTE,0);
                t.set(java.util.Calendar.SECOND,0);t.set(java.util.Calendar.MILLISECOND,0);
                java.util.Calendar n=java.util.Calendar.getInstance();
                long days=Math.round((t.getTimeInMillis()-n.getTimeInMillis())/86400000f);
                if(days>0)return "还有 "+days+" 天";
                if(days==0)return "就是今天";
                return "已过去 "+(-days)+" 天";
            }catch(Throwable ignored){return "点编辑填日期";}
        }
        private String value(){
            if("nextalarm".equals(type))return alarmText();
            if("countdown".equals(type))return countdownText();
            return speed;
        }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();handler.post(tick);}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
        private int a(){return Math.round(alpha*2.55f);}
        private int a(float k){return Math.round(alpha*2.55f*k);}
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight();float pad=dp(this,10);
            int st=Math.max(0,Math.min(5,style%6));
            p.setStyle(Paint.Style.FILL);
            if(bg!=Color.TRANSPARENT&&st!=2){
                p.setAlpha(a());p.setColor(bg);
                canvas.drawRoundRect(0,0,w,h,dp(this,14),dp(this,14),p);
            }
            String value=value();
            String caption="nextalarm".equals(type)?"下次闹钟":"countdown".equals(type)?"倒计时":"实时网速";
            p.setColor(color);p.setAlpha(a());
            if(st==1){
                p.setTypeface(Typeface.create("sans-serif-light",0));p.setTextAlign(Paint.Align.LEFT);
                p.setTextSize(Math.max(dp(this,10),h*.34f));
                canvas.drawText(caption,pad,h*.42f,p);
                p.setTextSize(Math.max(dp(this,12),h*.44f));p.setAlpha(a(.85f));
                canvas.drawText(value,pad,h*.82f,p);
            }else if(st==2){
                p.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(Math.max(dp(this,12),h*.52f));
                canvas.drawText(value,w/2f,h*.62f,p);
            }else if(st==3){
                p.setTypeface(Typeface.create("sans-serif-medium",0));p.setTextAlign(Paint.Align.LEFT);
                p.setTextSize(Math.max(dp(this,11),h*.36f));
                canvas.drawText("⦿ "+value,pad,h*.62f,p);
            }else if(st==4){
                p.setTypeface(Typeface.create("monospace",0));p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(Math.max(dp(this,9),h*.30f));
                canvas.drawText(value,w/2f,h*.48f,p);
                p.setAlpha(a(.6f));p.setTextSize(Math.max(dp(this,7),h*.16f));
                canvas.drawText(caption,w/2f,h*.80f,p);
            }else if(st==5){
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(this,1));p.setAlpha(a(.7f));
                canvas.drawRoundRect(pad,h*.24f,w-pad,h*.78f,dp(this,10),dp(this,10),p);
                p.setStyle(Paint.Style.FILL);p.setTypeface(Typeface.create("sans-serif",0));
                p.setTextAlign(Paint.Align.CENTER);p.setTextSize(Math.max(dp(this,10),h*.30f));
                canvas.drawText(value,w/2f,h*.62f,p);
            }else{
                p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                p.setTextAlign(Paint.Align.CENTER);p.setTextSize(Math.max(dp(this,11),h*.38f));
                canvas.drawText(value,w/2f,h*.52f,p);
                p.setAlpha(a(.65f));p.setTextSize(Math.max(dp(this,7),h*.17f));
                canvas.drawText(caption,w/2f,h*.82f,p);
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
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight();
            int st=Math.max(0,Math.min(7,style));
            int a=Math.round(alpha*2.55f);
            java.util.Calendar n=java.util.Calendar.getInstance();
            int day=n.get(java.util.Calendar.DAY_OF_MONTH);
            String month=new java.text.SimpleDateFormat("MMM",java.util.Locale.getDefault()).format(n.getTime()).toUpperCase(java.util.Locale.getDefault());
            String week=new java.text.SimpleDateFormat("EEE",java.util.Locale.getDefault()).format(n.getTime()).toUpperCase(java.util.Locale.getDefault());
            String fullMonth=new java.text.SimpleDateFormat("MMMM",java.util.Locale.getDefault()).format(n.getTime());
            int weekNo=n.get(java.util.Calendar.WEEK_OF_YEAR);
            p.setAlpha(a);p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);
            if(st==0||st==1||st==2||st==4||st==5||st==6){
                p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
                canvas.drawRoundRect(0,0,w,h,dp(this,st==4?24f:14f),dp(this,st==4?24f:14f),p);
            }
            if(st==3){
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1.5f)));p.setColor(color);
                canvas.drawRoundRect(dp(this,2),dp(this,2),w-dp(this,2),h-dp(this,2),dp(this,14),dp(this,14),p);
            }
            p.setStyle(Paint.Style.FILL);p.setAlpha(a);p.setColor(color);
            if(st==0){
                p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setTextSize(h*.48f);
                canvas.drawText(String.valueOf(day),w*.5f,h*.58f,p);
                p.setTextSize(h*.17f);p.setTypeface(Typeface.create("sans-serif-medium",0));
                canvas.drawText(week+" · "+month,w*.5f,h*.82f,p);
            }else if(st==1){
                p.setTextSize(Math.max(dp(this,7),h*.12f));p.setTypeface(Typeface.create("sans-serif-medium",0));
                String[] heads={"S","M","T","W","T","F","S"};
                float cell=w/7f;
                for(int k=0;k<7;k++)canvas.drawText(heads[k],cell*(k+.5f),h*.22f,p);
                int first=n.get(java.util.Calendar.DAY_OF_WEEK)-1;
                int days=n.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
                for(int d=1;d<=days;d++){
                    int col=(first+d-1)%7,row=(first+d-1)/7;
                    float dx=cell*(col+.5f),dy=h*.38f+row*h*.11f;
                    if(d==day){p.setAlpha(a);canvas.drawCircle(dx,dy-h*.03f,Math.min(cell*.36f,h*.055f),p);p.setColor(bg==Color.TRANSPARENT||bg==NO_WIDGET_BG?Color.BLACK:bg);}
                    else p.setAlpha(Math.round(a*.75f));
                    canvas.drawText(String.valueOf(d),dx,dy,p);
                    if(d==day)p.setColor(color);
                }
            }else if(st==2){
                p.setTypeface(Typeface.create("sans-serif-light",0));p.setTextSize(h*.34f);
                canvas.drawText(fullMonth,w*.5f,h*.44f,p);
                p.setTextSize(h*.28f);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                canvas.drawText(String.valueOf(day),w*.5f,h*.80f,p);
            }else if(st==3){
                p.setTypeface(Typeface.create("sans-serif",0));p.setTextSize(h*.52f);
                canvas.drawText(String.valueOf(day),w*.5f,h*.62f,p);
                p.setTextSize(h*.14f);p.setTypeface(Typeface.create("sans-serif-medium",0));
                canvas.drawText(month,w*.5f,h*.84f,p);
            }else if(st==4){
                float badge=Math.min(w,h)*.38f;float bx=w*.26f,by=h*.50f;
                p.setAlpha(Math.round(a*.85f));canvas.drawCircle(bx,by,badge,p);
                p.setColor(bg==Color.TRANSPARENT||bg==NO_WIDGET_BG?Color.BLACK:bg);p.setAlpha(a);
                p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setTextSize(badge*.85f);
                canvas.drawText(String.valueOf(day),bx,by+badge*.30f,p);
                p.setColor(color);p.setTextAlign(Paint.Align.LEFT);p.setTextSize(Math.max(dp(this,9),h*.20f));
                p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                canvas.drawText(week,w*.52f,h*.46f,p);
                p.setAlpha(Math.round(a*.7f));p.setTextSize(Math.max(dp(this,8),h*.14f));
                canvas.drawText(fullMonth,w*.52f,h*.68f,p);
            }else if(st==5){
                p.setAlpha(Math.round(a*.8f));canvas.drawRoundRect(dp(this,4),h*.12f,dp(this,9),h*.88f,dp(this,3),dp(this,3),p);
                p.setAlpha(a);p.setTextAlign(Paint.Align.LEFT);p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
                p.setTextSize(h*.50f);canvas.drawText(String.valueOf(day),w*.20f,h*.58f,p);
                p.setTypeface(Typeface.create("sans-serif-medium",0));p.setTextSize(h*.17f);
                canvas.drawText(week+"  "+month,w*.20f,h*.82f,p);
            }else if(st==6){
                p.setTextAlign(Paint.Align.LEFT);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                p.setTextSize(h*.30f);canvas.drawText(String.valueOf(day)+"  "+month,w*.10f,h*.44f,p);
                p.setAlpha(Math.round(a*.65f));p.setTextSize(h*.16f);p.setTypeface(Typeface.create("sans-serif",0));
                canvas.drawText(week+"   ·   第 "+weekNo+" 周",w*.10f,h*.74f,p);
            }else{
                p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setTextSize(h*.84f);
                canvas.drawText(String.valueOf(day),w*.5f,h*.80f,p);
            }
        }
    }
    /** Eight distinct weather compositions. */
    private static final class WeatherTile extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);final int color,bg,alpha,style;final String label;
        WeatherTile(android.content.Context c,int color,int bg,int alpha,int style,String label){super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;this.label=label==null?"天气":label;}
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight();
            int st=Math.max(0,Math.min(7,style));
            int a=Math.round(alpha*2.55f);
            String icon="☼";
            String temp=label.isEmpty()?"26°":label;
            p.setAlpha(a);p.setStyle(Paint.Style.FILL);
            if(st!=2&&st!=7&&st!=3){
                p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
                canvas.drawRoundRect(0,0,w,h,dp(this,14),dp(this,14),p);
            }
            if(st==6){
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1.2f)));p.setColor(color);
                canvas.drawRoundRect(dp(this,2),dp(this,2),w-dp(this,2),h-dp(this,2),dp(this,14),dp(this,14),p);
            }
            p.setStyle(Paint.Style.FILL);p.setAlpha(a);p.setColor(color);p.setTextAlign(Paint.Align.LEFT);
            if(st==0){
                p.setTextSize(h*.48f);canvas.drawText(icon,dp(this,10),h*.58f,p);
                p.setTextSize(h*.20f);p.setTypeface(Typeface.create("sans-serif-medium",0));canvas.drawText(label,dp(this,10),h*.83f,p);
            }else if(st==1){
                p.setTextSize(h*.46f);canvas.drawText(icon,dp(this,12),h*.52f,p);
                p.setTextAlign(Paint.Align.RIGHT);p.setTextSize(h*.40f);p.setTypeface(Typeface.create("sans-serif-light",0));
                canvas.drawText(temp,w-dp(this,12),h*.52f,p);
                p.setTextAlign(Paint.Align.LEFT);p.setAlpha(Math.round(a*.7f));p.setTextSize(h*.14f);
                p.setTypeface(Typeface.create("sans-serif-medium",0));canvas.drawText("晴 ·  H:29°  L:18°",dp(this,12),h*.82f,p);
            }else if(st==2){
                p.setTextSize(h*.26f);p.setTypeface(Typeface.create("sans-serif-light",0));
                canvas.drawText(label,dp(this,6),h*.56f,p);
                p.setAlpha(Math.round(a*.45f));p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1f)));
                canvas.drawLine(dp(this,6),h*.70f,w-dp(this,6),h*.70f,p);
            }else if(st==3){
                p.setTextAlign(Paint.Align.CENTER);p.setTextSize(h*.86f);canvas.drawText(icon,w*.5f,h*.76f,p);
            }else if(st==4){
                p.setTextSize(h*.52f);canvas.drawText(icon,dp(this,12),h*.62f,p);
                p.setTextSize(h*.22f);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                canvas.drawText(temp,w*.36f,h*.46f,p);
                p.setAlpha(Math.round(a*.7f));p.setTextSize(h*.15f);p.setTypeface(Typeface.create("sans-serif",0));
                canvas.drawText("晴转多云",w*.36f,h*.72f,p);
            }else if(st==5){
                p.setTextAlign(Paint.Align.CENTER);p.setTypeface(Typeface.create("sans-serif-light",0));p.setTextSize(h*.62f);
                canvas.drawText(temp,w*.5f,h*.64f,p);
                p.setAlpha(Math.round(a*.65f));p.setTextSize(h*.14f);p.setTypeface(Typeface.create("sans-serif-medium",0));
                canvas.drawText(label,w*.5f,h*.86f,p);
            }else if(st==6){
                p.setTextSize(h*.42f);canvas.drawText(icon,dp(this,12),h*.56f,p);
                p.setTextSize(h*.20f);p.setTypeface(Typeface.create("sans-serif-medium",0));canvas.drawText(label,dp(this,10)+h*.45f,h*.83f,p);
            }else{
                p.setTextSize(h*.40f);canvas.drawText(icon,dp(this,10),h*.58f,p);
                p.setAlpha(Math.round(a*.5f));p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,dp(this,1f)));
                canvas.drawLine(w*.38f,h*.28f,w*.38f,h*.74f,p);
                p.setStyle(Paint.Style.FILL);p.setAlpha(a);p.setTextSize(h*.24f);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                canvas.drawText(temp,w*.44f,h*.52f,p);
                p.setAlpha(Math.round(a*.7f));p.setTextSize(h*.14f);p.setTypeface(Typeface.create("sans-serif",0));
                canvas.drawText(label,w*.44f,h*.76f,p);
            }
        }
    }
    /** Ten distinct decorative ring compositions. */
    private static final class Ring extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int c,b,a,s;
        Ring(android.content.Context x,int color,int bg,int alpha,int style){
            super(x);c=color;b=bg;a=alpha;s=style;
        }
        @Override protected void onDraw(Canvas canvas){
            float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(getWidth(),getHeight())*.42f;
            int st=Math.max(0,Math.min(9,s));
            int al=Math.round(a*2.55f);
            p.setAlpha(al);
            if((st==3||st==8)&&b!=Color.TRANSPARENT){p.setColor(b);p.setStyle(Paint.Style.FILL);canvas.drawCircle(x,y,r*1.06f,p);}
            p.setColor(c);p.setStyle(Paint.Style.STROKE);
            if(st==0){p.setStrokeWidth(Math.max(1,r*.045f));canvas.drawCircle(x,y,r,p);}
            else if(st==1){p.setStrokeWidth(Math.max(2,r*.14f));canvas.drawCircle(x,y,r,p);}
            else if(st==2){p.setStrokeWidth(Math.max(1,r*.04f));canvas.drawCircle(x,y,r,p);p.setAlpha(Math.round(al*.5f));canvas.drawCircle(x,y,r*.68f,p);}
            else if(st==3){p.setStrokeWidth(Math.max(1,r*.035f));canvas.drawCircle(x,y,r,p);p.setAlpha(Math.round(al*.55f));canvas.drawCircle(x,y,r*.72f,p);}
            else if(st==4){p.setStrokeWidth(Math.max(1,r*.035f));canvas.drawCircle(x,y,r,p);p.setStrokeWidth(Math.max(2,r*.10f));canvas.drawArc(x-r,y-r,x+r,y+r,205,110,false,p);}
            else if(st==5){p.setStrokeWidth(Math.max(2,r*.09f));canvas.drawArc(x-r,y-r,x+r,y+r,-90,290,false,p);}
            else if(st==6){p.setStrokeWidth(Math.max(2,r*.11f));canvas.drawCircle(x,y,r,p);p.setAlpha(Math.round(al*.55f));p.setStrokeWidth(Math.max(1,r*.05f));canvas.drawCircle(x,y,r*.70f,p);}
            else if(st==7){
                p.setStyle(Paint.Style.FILL);
                for(int i=0;i<36;i++){double q=Math.PI*2*i/36-Math.PI/2;canvas.drawCircle(x+(float)Math.cos(q)*r,y+(float)Math.sin(q)*r,Math.max(1,r*.045f),p);}
            }
            else if(st==8){p.setStrokeWidth(Math.max(1,r*.035f));canvas.drawCircle(x,y,r,p);p.setAlpha(Math.round(al*.7f));canvas.drawCircle(x,y,r*.76f,p);p.setAlpha(Math.round(al*.4f));canvas.drawCircle(x,y,r*.52f,p);}
            else {p.setStrokeWidth(Math.max(2,r*.10f));canvas.drawArc(x-r,y-r,x+r,y+r,180,180,false,p);p.setAlpha(Math.round(al*.35f));canvas.drawArc(x-r,y-r,x+r,y+r,0,180,false,p);}
            p.setStyle(Paint.Style.FILL);p.setAlpha(al);
            if(st==1||st==6)canvas.drawCircle(x,y,Math.max(1,r*.06f),p);
        }
    }
    /** Fully transparent but NOT Color.TRANSPARENT: downstream `bg != TRANSPARENT`
     *  branches keep their padding while drawing nothing. */
    private static final int NO_WIDGET_BG = 0x00FFFFFF;

    /** With the "no dark panel" switch on, drop the default translucent charcoal
     *  plate (and near-black neutral plates written by style presets), but keep
     *  explicit coloured backgrounds (blue / red / white / ...) intact. */
    private static int stripDarkBackground(int bg) {
        if (bg == Color.TRANSPARENT || Color.alpha(bg) == 0) return NO_WIDGET_BG;
        int r = Color.red(bg), g = Color.green(bg), b = Color.blue(bg);
        boolean neutral = Math.abs(r - g) <= 26 && Math.abs(g - b) <= 26
                && Math.abs(r - b) <= 26;
        boolean dark = Math.max(r, Math.max(g, b)) <= 110;
        return neutral && dark ? NO_WIDGET_BG : bg;
    }

    /** Two-layer white highlight: a wide soft glow plus a crisp inner line. It is
     *  installed as the view FOREGROUND so it stays visible even when a widget
     *  paints its own opaque panel in onDraw(). */
    private static android.graphics.drawable.Drawable buildHighlightOutline(
            int widthPx, int alphaPct, float radiusPx) {
        int a = Math.round(Math.max(0, Math.min(100, alphaPct)) * 255f / 100f);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor(Color.TRANSPARENT);
        glow.setCornerRadius(radiusPx);
        glow.setStroke(Math.max(1, Math.round(widthPx * 2.4f)),
                Color.argb(Math.round(a * 0.30f), 255, 255, 255));
        GradientDrawable line = new GradientDrawable();
        line.setColor(Color.TRANSPARENT);
        line.setCornerRadius(radiusPx);
        line.setStroke(Math.max(1, widthPx), Color.argb(a, 255, 255, 255));
        return new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{glow, line});
    }

    private static int color(String s,int fallback){try{return Color.parseColor(s);}catch(Throwable e){return fallback;}}
    private static int clamp(int n,int a,int b){return Math.max(a,Math.min(b,n));}
    private static int dp(View v,int n){return Math.round(n*v.getResources().getDisplayMetrics().density);}
    private static int dp(View v,float n){return Math.round(n*v.getResources().getDisplayMetrics().density);}
}