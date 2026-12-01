package com.example.fingerprintfx;

import android.view.Choreographer;
import android.view.View;

/**
 * Spring physics motion, modelled on the Material 3 Expressive motion system.
 *
 * M3E replaced fixed-duration easing with springs described by a damping ratio and a
 * stiffness. The animation ends when the spring comes to rest rather than after a set
 * number of milliseconds, and a retarget can inherit the current velocity so an
 * interrupted gesture continues instead of restarting.
 *
 * Two families exist:
 *   spatial  position, size, scale, rotation - may overshoot (damping ratio below 1)
 *   effects  alpha, colour, blur           - never overshoot (damping ratio of 1)
 *
 * Each frame solves the damped harmonic oscillator analytically, so the curve is the
 * real physical one instead of a cubic bezier imitation of it.
 */
public final class M3Motion {

    public interface Callback { void onUpdate(float value); }

    /** A spring token: damping ratio plus stiffness, mass is always 1. */
    public static final class Spec {
        public final float damping;
        public final float stiffness;
        Spec(float damping, float stiffness) { this.damping = damping; this.stiffness = stiffness; }
    }

    // ---- M3 Expressive spatial springs: movement, scale, size. Overshoot is allowed.
    public static final Spec SPATIAL_FAST = new Spec(0.8f, 800f);
    public static final Spec SPATIAL = new Spec(0.8f, 380f);
    public static final Spec SPATIAL_SLOW = new Spec(0.8f, 200f);

    // ---- M3 Expressive effects springs: alpha and colour. Damping of 1, no bounce.
    public static final Spec EFFECTS_FAST = new Spec(1f, 3800f);
    public static final Spec EFFECTS = new Spec(1f, 1600f);
    public static final Spec EFFECTS_SLOW = new Spec(1f, 800f);

    // ---- Expressive character: a visible bounce for press feedback and indicators.
    public static final Spec BOUNCY = new Spec(0.62f, 480f);
    public static final Spec PRESS_DOWN = new Spec(0.9f, 1400f);

    private M3Motion() { }

    public static Animator animate(float from, float to, Spec spec, Callback callback) {
        Animator animator = new Animator(from, to, spec, 0f);
        animator.on(callback);
        return animator;
    }

    public static Animator animate(float from, float to, Spec spec, float velocity, Callback callback) {
        Animator animator = new Animator(from, to, spec, velocity);
        animator.on(callback);
        return animator;
    }

    public static Animator alpha(View view, float to, Spec spec) {
        Animator animator = new Animator(view.getAlpha(), to, spec, 0f);
        animator.on(view::setAlpha);
        return animator;
    }

    public static Animator scale(View view, float to, Spec spec) {
        Animator animator = new Animator(view.getScaleX(), to, spec, 0f);
        animator.on(value -> { view.setScaleX(value); view.setScaleY(value); });
        return animator;
    }

    public static Animator scaleX(View view, float to, Spec spec) {
        Animator animator = new Animator(view.getScaleX(), to, spec, 0f);
        animator.on(view::setScaleX);
        return animator;
    }

    public static Animator translationX(View view, float to, Spec spec) {
        Animator animator = new Animator(view.getTranslationX(), to, spec, 0f);
        animator.on(view::setTranslationX);
        return animator;
    }

    public static Animator translationY(View view, float to, Spec spec) {
        Animator animator = new Animator(view.getTranslationY(), to, spec, 0f);
        animator.on(view::setTranslationY);
        return animator;
    }

    /** Normalised colour mix driven by a spring, for alpha and tint transitions. */
    public static Animator mix(float from, float to, Spec spec, final int fromColor, final int toColor,
                               final ColorSink sink) {
        Animator animator = new Animator(from, to, spec, 0f);
        animator.on(value -> sink.onColor(mixColor(value, fromColor, toColor)));
        return animator;
    }

    public interface ColorSink { void onColor(int color); }

    public static int mixColor(float fraction, int from, int to) {
        float f = fraction < 0f ? 0f : (fraction > 1f ? 1f : fraction);
        int a = (int) (android.graphics.Color.alpha(from) + (android.graphics.Color.alpha(to) - android.graphics.Color.alpha(from)) * f);
        int r = (int) (android.graphics.Color.red(from) + (android.graphics.Color.red(to) - android.graphics.Color.red(from)) * f);
        int g = (int) (android.graphics.Color.green(from) + (android.graphics.Color.green(to) - android.graphics.Color.green(from)) * f);
        int b = (int) (android.graphics.Color.blue(from) + (android.graphics.Color.blue(to) - android.graphics.Color.blue(from)) * f);
        return android.graphics.Color.argb(a, r, g, b);
    }

    /**
     * A single spring driving 0 -> 1 progress through the analytic solution, advanced by
     * the Choreographer so the frame rate of the device decides how often it is sampled.
     */
    public static final class Animator implements Choreographer.FrameCallback {

        private final float from;
        private final float to;
        private final double zeta;
        private final double omega0;
        private final double omegaD;
        private final double coefficient;
        private final double initialVelocity;

        private final java.util.ArrayList<Callback> listeners = new java.util.ArrayList<>(2);
        private Runnable endAction;
        private boolean running;
        private long startNanos;
        private double lastVelocity;

        Animator(float from, float to, Spec spec, float velocity) {
            this.from = from;
            this.to = to;
            this.zeta = Math.max(0.05d, Math.min(1d, spec.damping));
            this.omega0 = Math.sqrt(Math.max(1f, spec.stiffness));
            double delta = to - from;
            this.initialVelocity = Math.abs(delta) < 1e-3d ? 0d : velocity / delta;
            if (zeta < 1d) {
                this.omegaD = omega0 * Math.sqrt(1d - zeta * zeta);
                this.coefficient = (zeta * omega0 - initialVelocity) / omegaD;
            } else {
                this.omegaD = 0d;
                this.coefficient = 0d;
            }
        }

        public Animator on(Callback callback) {
            listeners.add(callback);
            return this;
        }

        /** Runs after the spring reaches rest. Not called when the animation is cancelled. */
        public Animator end(Runnable action) {
            endAction = action;
            return this;
        }

        public Animator start() {
            if (running) return this;
            running = true;
            startNanos = 0L;
            lastVelocity = initialVelocity;
            emit(from);
            Choreographer.getInstance().postFrameCallback(this);
            return this;
        }

        public void cancel() {
            if (!running) return;
            running = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }

        public boolean isRunning() { return running; }

        public float value() {
            return (float) (from + (to - from) * lastPosition);
        }

        /** Current speed in value units per second, for handing over to a retarget. */
        public float velocity() { return (float) (lastVelocity * (to - from)); }

        private double lastPosition;

        private double position(double t) {
            double decay = Math.exp(-zeta * omega0 * t);
            if (omegaD > 0d) {
                return 1d - decay * (Math.cos(omegaD * t) + coefficient * Math.sin(omegaD * t));
            }
            return 1d - decay * (1d + (omega0 - initialVelocity) * t);
        }

        private double speed(double t) {
            double decay = Math.exp(-zeta * omega0 * t);
            if (omegaD > 0d) {
                return decay * ((zeta * omega0 - coefficient * omegaD) * Math.cos(omegaD * t)
                        + (zeta * omega0 * coefficient + omegaD) * Math.sin(omegaD * t));
            }
            double b = omega0 - initialVelocity;
            return decay * (omega0 + omega0 * b * t - b);
        }

        @Override public void doFrame(long frameTimeNanos) {
            if (!running) return;
            if (startNanos == 0L) startNanos = frameTimeNanos;
            double t = (frameTimeNanos - startNanos) / 1_000_000_000d;
            double p = position(t);
            double v = speed(t);
            lastPosition = p;
            lastVelocity = v;
            emit((float) (from + (to - from) * p));
            // At rest: displacement within a quarter percent and speed under 5%/s.
            if ((Math.abs(1d - p) < 0.0025d && Math.abs(v) < 0.05d) || t > 6d) {
                finish();
                return;
            }
            Choreographer.getInstance().postFrameCallback(this);
        }

        private void emit(float value) {
            for (int i = 0; i < listeners.size(); i++) {
                try { listeners.get(i).onUpdate(value); } catch (Throwable ignored) { }
            }
        }

        private void finish() {
            running = false;
            emit(to);
            Runnable action = endAction;
            endAction = null;
            if (action != null) action.run();
        }
    }
}
