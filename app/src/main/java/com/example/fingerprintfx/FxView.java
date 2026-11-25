package com.example.fingerprintfx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

public class FxView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean success = true;
    private boolean showText = true;
    private float progress;
    private int duration = 850, alpha = 90, size = 100, position = 2, style = 0;
    private ValueAnimator animator;

    public FxView(Context context) { super(context); setLayerType(View.LAYER_TYPE_SOFTWARE, null); }
    public void setResult(boolean ok) { success = ok; }

    public void configure(int durationMs, int opacity, int scale, int placement, boolean text, int effectStyle) {
        duration = Math.max(300, Math.min(2000, durationMs));
        alpha = Math.max(10, Math.min(100, opacity));
        size = Math.max(60, Math.min(160, scale));
        position = Math.max(0, Math.min(2, placement));
        showText = text;
        style = Math.max(0, Math.min(3, effectStyle));
    }

    public void animateEffect() {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
        animator.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * (position == 0 ? 0.30f : position == 1 ? 0.50f : 0.78f);
        float scale = size / 100f;
        int color = success ? 0xff35aaff : 0xffff3548;
        float fade = (1f - progress) * (alpha / 100f);
        float radius = (18f + progress * 145f) * scale;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth((3f + (1f - progress) * 4f) * scale);

        if (style == 0) {
            circle(canvas, cx, cy, radius, color, 150f * fade);
        } else if (style == 1) {
            circle(canvas, cx, cy, radius * 0.72f, color, 180f * fade);
            circle(canvas, cx, cy, radius * 1.18f, color, 110f * fade);
        } else if (style == 2) {
            circle(canvas, cx, cy, radius * 0.82f, color, 190f * fade);
            circle(canvas, cx, cy, radius * 1.18f, color, 125f * fade);
        } else {
            circle(canvas, cx, cy, radius, color, 175f * fade);
            circle(canvas, cx, cy, radius * 0.58f, color, 100f * fade);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor((color & 0x00ffffff) | (((int) (220f * fade)) << 24));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(42f * scale);
        canvas.drawText(success ? "✓" : "×", cx, cy + 14f * scale, paint);

        if (style == 3) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * scale);
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI * 2d * i / 8d;
                float inner = radius * 0.72f;
                float outer = radius * 1.08f;
                paint.setColor((color & 0x00ffffff) | (((int) (150f * fade)) << 24));
                canvas.drawLine(cx + (float) Math.cos(angle) * inner,
                        cy + (float) Math.sin(angle) * inner,
                        cx + (float) Math.cos(angle) * outer,
                        cy + (float) Math.sin(angle) * outer, paint);
            }
        }
        if (showText) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(13f * scale);
            paint.setAlpha((int) (220f * fade));
            canvas.drawText(success ? "FINGERPRINT OK" : "TRY AGAIN",
                    cx, cy + 65f * scale + progress * 22f * scale, paint);
        }
    }

    private void circle(Canvas canvas, float cx, float cy, float radius, int color, float opacity) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor((color & 0x00ffffff) | (((int) Math.max(0f, Math.min(255f, opacity))) << 24));
        canvas.drawCircle(cx, cy, radius, paint);
    }
}
