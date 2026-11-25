package com.example.fingerprintfx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

public class FxView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean success = true;
    private boolean showText = false;
    private float progress;
    private int duration = 720, alpha = 72, size = 72, position = 2, style = 0;
    private ValueAnimator animator;

    public FxView(Context context) {
        super(context);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    public void setResult(boolean ok) { success = ok; }

    public void configure(int durationMs, int opacity, int scale, int placement,
                          boolean text, int effectStyle) {
        duration = Math.max(300, Math.min(1600, durationMs));
        alpha = Math.max(10, Math.min(100, opacity));
        size = Math.max(45, Math.min(120, scale));
        position = Math.max(0, Math.min(2, placement));
        showText = text;
        style = Math.max(0, Math.min(3, effectStyle));
    }

    public void animateEffect() {
        if (animator != null) animator.cancel();
        progress = 0f;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = size / 100f;
        float cx = getWidth() * 0.5f;
        // Fingerprint sensors are normally in the lower half of the lock screen.
        // Keep every preset lower than the old implementation and default to 84%.
        float cy = getHeight() * (position == 0 ? 0.70f : position == 1 ? 0.79f : 0.86f);
        int color = success ? 0xff55c7ff : 0xffff6575;
        float fade = (1f - progress) * (alpha / 100f);
        float base = 31f * scale;
        float spread = (progress * 66f) * scale;

        // Soft central bloom.
        paint.clearShadowLayer();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(color, 20f * fade));
        canvas.drawCircle(cx, cy, (base * 1.12f) + spread * 0.18f, paint);

        // A restrained, thin ripple instead of oversized thick rings.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(1.2f, 1.65f * scale));
        if (style == 0) {
            drawRing(canvas, cx, cy, base + spread, color, 125f * fade);
        } else if (style == 1) {
            drawRing(canvas, cx, cy, base * 0.82f + spread, color, 105f * fade);
            drawRing(canvas, cx, cy, base * 1.16f + spread * 0.72f, color, 62f * fade);
        } else if (style == 2) {
            drawArc(canvas, cx, cy, base + spread * 0.86f, color, 145f * fade,
                    28f + progress * 95f);
            drawArc(canvas, cx, cy, base * 0.72f + spread * 0.55f, color, 90f * fade,
                    210f - progress * 80f);
        } else {
            drawRing(canvas, cx, cy, base + spread * 0.9f, color, 112f * fade);
            drawArc(canvas, cx, cy, base * 0.72f, color, 120f * fade,
                    success ? -90f : 45f);
        }

        // Compact glass-like center mark.
        float markRadius = 17f * scale;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.3f * scale);
        paint.setColor(withAlpha(color, 185f * fade));
        canvas.drawCircle(cx, cy, markRadius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.8f * scale);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(withAlpha(color, 245f * fade));
        Path mark = new Path();
        if (success) {
            mark.moveTo(cx - 7f * scale, cy + 0.5f * scale);
            mark.lineTo(cx - 2f * scale, cy + 5f * scale);
            mark.lineTo(cx + 8f * scale, cy - 6f * scale);
        } else {
            mark.moveTo(cx - 5.5f * scale, cy - 5.5f * scale);
            mark.lineTo(cx + 5.5f * scale, cy + 5.5f * scale);
            mark.moveTo(cx + 5.5f * scale, cy - 5.5f * scale);
            mark.lineTo(cx - 5.5f * scale, cy + 5.5f * scale);
        }
        canvas.drawPath(mark, paint);

        if (showText) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(9.5f * scale);
            paint.setColor(withAlpha(color, 190f * fade));
            canvas.drawText(success ? "UNLOCKED" : "TRY AGAIN",
                    cx, cy + 43f * scale + progress * 8f * scale, paint);
        }
    }

    private void drawRing(Canvas canvas, float cx, float cy, float radius,
                          int color, float opacity) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(withAlpha(color, opacity));
        canvas.drawCircle(cx, cy, radius, paint);
    }

    private void drawArc(Canvas canvas, float cx, float cy, float radius,
                         int color, float opacity, float rotation) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(withAlpha(color, opacity));
        android.graphics.RectF rect = new android.graphics.RectF(
                cx - radius, cy - radius, cx + radius, cy + radius);
        canvas.drawArc(rect, rotation, 235f, false, paint);
    }

    private int withAlpha(int color, float opacity) {
        int a = Math.max(0, Math.min(255, Math.round(opacity)));
        return (color & 0x00ffffff) | (a << 24);
    }
}
