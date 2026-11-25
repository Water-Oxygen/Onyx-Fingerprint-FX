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
    private float progress;
    private ValueAnimator animator;

    public FxView(Context context) {
        super(context);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    public void setResult(boolean ok) {
        success = ok;
    }

    public void animateEffect() {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(850);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.78f;
        int color = success ? 0xff35aaff : 0xffff3548;
        float radius = 18f + progress * 145f;

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f + (1f - progress) * 4f);
        paint.setColor((color & 0x00ffffff) | (((int) (150f * (1f - progress))) << 24));
        canvas.drawCircle(cx, cy, radius, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(42f);
        canvas.drawText("◉", cx, cy + 14f, paint);
        paint.setTextSize(13f);
        paint.setAlpha((int) (220f * (1f - progress)));
        canvas.drawText(success ? "FINGERPRINT OK" : "TRY AGAIN",
                cx, cy + 65f + progress * 22f, paint);
    }
}
