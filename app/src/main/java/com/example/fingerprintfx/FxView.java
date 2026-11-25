package com.example.fingerprintfx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

public class FxView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean success=true;
    private boolean showText=true;
    private float progress;
    private int duration=850,alpha=90,size=100,position=2;
    private ValueAnimator animator;

    public FxView(Context context){super(context);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
    public void setResult(boolean ok){success=ok;}
    public void configure(int durationMs,int opacity,int scale,int placement,boolean text){
        duration=Math.max(300,Math.min(2000,durationMs));
        alpha=Math.max(10,Math.min(100,opacity));
        size=Math.max(60,Math.min(160,scale));
        position=Math.max(0,Math.min(2,placement));
        showText=text;
    }
    public void animateEffect(){
        if(animator!=null)animator.cancel();
        animator=ValueAnimator.ofFloat(0f,1f);
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a->{progress=(float)a.getAnimatedValue();invalidate();});
        animator.start();
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        float cx=getWidth()*0.5f;
        float base=position==0?0.30f:position==1?0.50f:0.78f;
        float cy=getHeight()*base;
        float scale=size/100f;
        int color=success?0xff35aaff:0xffff3548;
        float fade=(1f-progress)*(alpha/100f);
        float radius=(18f+progress*145f)*scale;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth((3f+(1f-progress)*4f)*scale);
        paint.setColor((color&0x00ffffff)|(((int)(150f*fade))<<24));
        canvas.drawCircle(cx,cy,radius,paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((color&0x00ffffff)|(((int)(220f*fade))<<24));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(42f*scale);
        canvas.drawText(success?"✓":"×",cx,cy+14f*scale,paint);
        if(showText){
            paint.setTextSize(13f*scale);
            paint.setAlpha((int)(220f*fade));
            canvas.drawText(success?"FINGERPRINT OK":"TRY AGAIN",cx,cy+65f*scale+progress*22f*scale,paint);
        }
    }
}