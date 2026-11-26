package com.example.fingerprintfx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.BlurMaskFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

public class FxView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringBounds = new RectF();
    private boolean success = true;
    private boolean showText = false;
    private float progress;
    private int duration = 920, alpha = 78, size = 88, position = 2, style = 0;
    private int colorTheme = 0, glow = 65, textSize = 10, motionCurve = 1, blurRadius = 0;
    private ValueAnimator animator;

    public FxView(Context context) {
        super(context);
        // Keep hardware acceleration enabled for smooth gradients and arcs.
        setLayerType(View.LAYER_TYPE_NONE, null);
    }

    public void setResult(boolean ok) { success = ok; }

    public void configure(int durationMs, int opacity, int scale, int placement,
                          boolean text, int effectStyle, int palette, int glowStrength,
                          int labelSize, int curve, int blur) {
        duration = Math.max(300, Math.min(1800, durationMs));
        alpha = Math.max(10, Math.min(100, opacity));
        size = Math.max(45, Math.min(120, scale));
        position = Math.max(0, Math.min(2, placement));
        showText = text;
        style = Math.max(0, Math.min(3, effectStyle));
        colorTheme = Math.max(0, Math.min(4, palette));
        glow = Math.max(0, Math.min(100, glowStrength));
        textSize = Math.max(8, Math.min(16, labelSize));
        motionCurve = Math.max(0, Math.min(2, curve));
        blurRadius = Math.max(0, Math.min(32, blur));
    }

    public void animateEffect() {
        ValueAnimator previous = animator;
        animator = null;
        if (previous != null) previous.cancel();
        progress = 0f;
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        animator = next;
        next.setDuration(duration);
        if (motionCurve == 1) next.setInterpolator(new AccelerateDecelerateInterpolator());
        else if (motionCurve == 2) next.setInterpolator(new DecelerateInterpolator(1.5f));
        else next.setInterpolator(new LinearInterpolator());
        next.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (animator != animation) return;
                progress = 1f;
                invalidate();
                setVisibility(View.GONE);
            }
        });
        next.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (progress >= 1f) return;

        float scale = size / 100f;
        float cx = getWidth() * 0.5f;
        // Lift the complete effect cluster upward from the previous build.
        // Default is 82% of screen height instead of 86%.
        float cy = getHeight() * (position == 0 ? 0.66f : position == 1 ? 0.75f : 0.82f);
        int primary;
        int secondary;
        if (!success) {
            primary = 0xffff8b91;
            secondary = 0xffffbd78;
        } else {
            switch (colorTheme) {
                case 1: primary = 0xff67e8c3; secondary = 0xff62c8ff; break;
                case 2: primary = 0xffc6a4ff; secondary = 0xff8e9dff; break;
                case 3: primary = 0xffffb36b; secondary = 0xffff7fa8; break;
                case 4: primary = 0xfff3f5ff; secondary = 0xff9fcfff; break;
                default: primary = 0xff79dcff; secondary = 0xff9b8cff; break;
            }
        }
        float t = progress;
        float fadeIn = smooth(0f, 0.14f, t);
        float fadeOut = 1f - smooth(0.72f, 1f, t);
        float opacity = (alpha / 100f) * fadeIn * fadeOut;
        float glowFactor = glow / 65f;
        float bloom = (1f - smooth(0.05f, 0.55f, t)) * scale;
        float radius = (26f + 66f * smooth(0.08f, 0.88f, t)) * scale;

        // Soft two-tone bloom: a luminous center fading naturally into the lock screen.
        paint.setStyle(Paint.Style.FILL);
        paint.setMaskFilter(blurRadius > 0
                ? new BlurMaskFilter(blurRadius * scale, BlurMaskFilter.Blur.NORMAL) : null);
        paint.setShader(new RadialGradient(cx, cy, (92f + 28f * bloom) * scale,
                new int[]{withAlpha(primary, 74f * opacity * glowFactor),
                        withAlpha(secondary, 24f * opacity * glowFactor), 0x00000000},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, (92f + 28f * bloom) * scale, paint);
        paint.setShader(null);
        paint.setMaskFilter(null);

        // A quiet center glow and a thin outer pulse, avoiding the old flat badge look.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(primary, 20f * opacity * glowFactor));
        canvas.drawCircle(cx, cy, (18f + 8f * bloom) * scale, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.8f * scale);
        paint.setColor(withAlpha(primary, 158f * opacity));
        canvas.drawCircle(cx, cy, radius, paint);

        // Three offset arcs rotate around the fingerprint point like a flowing light ring.
        float rotation = 360f * t;
        float arcRadius = (radius - 9f * scale);
        ringBounds.set(cx - arcRadius, cy - arcRadius, cx + arcRadius, cy + arcRadius);
        paint.setStrokeWidth(3.2f * scale);
        paint.setColor(withAlpha(primary, 225f * opacity));
        canvas.drawArc(ringBounds, rotation - 40f, 92f, false, paint);
        paint.setStrokeWidth(2.2f * scale);
        paint.setColor(withAlpha(secondary, 195f * opacity));
        canvas.drawArc(ringBounds, rotation + 145f, 58f, false, paint);
        paint.setStrokeWidth(1.6f * scale);
        paint.setColor(withAlpha(primary, 145f * opacity));
        canvas.drawArc(ringBounds, rotation + 245f, 34f, false, paint);

        if (style == 1 || style == 2) {
            float inner = (radius * 0.63f);
            ringBounds.set(cx - inner, cy - inner, cx + inner, cy + inner);
            paint.setStrokeWidth(1.5f * scale);
            paint.setColor(withAlpha(secondary, 115f * opacity));
            canvas.drawArc(ringBounds, -rotation * 0.72f + 15f, 150f, false, paint);
        }

        // Small orbiting light points add depth without covering the sensor.
        for (int i = 0; i < 4; i++) {
            float angle = (float) Math.toRadians(rotation * (i % 2 == 0 ? 1 : -0.7f) + i * 90f);
            float orbit = radius + (i % 2 == 0 ? 7f : -5f) * scale;
            float px = cx + (float) Math.cos(angle) * orbit;
            float py = cy + (float) Math.sin(angle) * orbit;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(i % 2 == 0 ? primary : secondary, 220f * opacity));
            canvas.drawCircle(px, py, (1.8f + (i % 2) * 0.8f) * scale, paint);
        }

        // A small glass-like result glyph fades in after the light ring forms.
        float glyphAlpha = smooth(0.30f, 0.55f, t) * fadeOut;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(2.6f * scale);
        paint.setColor(withAlpha(primary, 245f * opacity * glyphAlpha));
        Path glyph = new Path();
        if (success) {
            float draw = smooth(0.38f, 0.66f, t);
            glyph.moveTo(cx - 7f * scale, cy + 0.5f * scale);
            glyph.lineTo(cx - 2f * scale + 5f * scale * draw,
                    cy + 5f * scale - 5f * scale * draw);
            glyph.lineTo(cx + 9f * scale * draw, cy - 6f * scale * draw);
        } else {
            float draw = smooth(0.38f, 0.66f, t);
            glyph.moveTo(cx - 6f * scale, cy - 6f * scale);
            glyph.lineTo(cx - 6f * scale + 12f * scale * draw,
                    cy - 6f * scale + 12f * scale * draw);
            glyph.moveTo(cx + 6f * scale, cy - 6f * scale);
            glyph.lineTo(cx + 6f * scale - 12f * scale * draw,
                    cy - 6f * scale + 12f * scale * draw);
        }
        canvas.drawPath(glyph, paint);

        if (showText) {
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(textSize * scale);
            paint.setColor(withAlpha(primary, 205f * opacity * glyphAlpha));
            canvas.drawText(success ? "UNLOCKED" : "TRY AGAIN",
                    cx, cy + 47f * scale, paint);
        }
    }

    private float smooth(float start, float end, float value) {
        float x = Math.max(0f, Math.min(1f, (value - start) / (end - start)));
        return x * x * (3f - 2f * x);
    }

    private int withAlpha(int color, float opacity) {
        int a = Math.max(0, Math.min(255, Math.round(opacity)));
        return (color & 0x00ffffff) | (a << 24);
    }
}
