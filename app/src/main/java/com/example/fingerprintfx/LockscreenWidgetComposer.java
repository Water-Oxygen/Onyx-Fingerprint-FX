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

/** Reversible custom widgets hosted inside the ROM's keyguard clock/status container. */
final class LockscreenWidgetComposer {
    // The overlay is attached to the window root, not to KeyguardStatusView.
    // Key it by that same root; weak values avoid a root -> layer -> root retention cycle.
    private static final Map<ViewGroup, WeakReference<FrameLayout>> LAYERS =
            java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean shadeHidden;
    private static volatile boolean credentialHidden;
    private LockscreenWidgetComposer() {}

    /**
     * SystemUI may recreate KeyguardStatusView during shade/credential transitions.
     * Keep exactly one live widget layer: an older host can otherwise retain a stale
     * ClockStyleView even after the saved layout contains only a battery tile.
     */
    private static void removeLayersExcept(ViewGroup activeHost) {
        final java.util.ArrayList<ViewGroup> stale = new java.util.ArrayList<>();
        synchronized (LAYERS) {
            java.util.Iterator<Map.Entry<ViewGroup, WeakReference<FrameLayout>>> it =
                    LAYERS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<ViewGroup, WeakReference<FrameLayout>> entry = it.next();
                ViewGroup host = entry.getKey();
                FrameLayout layer = entry.getValue() == null ? null : entry.getValue().get();
                if (host != activeHost) {
                    if (host != null && layer != null && layer.getParent() instanceof ViewGroup) {
                        ((ViewGroup) layer.getParent()).removeView(layer);
                    }
                    it.remove();
                } else if (layer == null || layer.getParent() != host) {
                    it.remove();
                }
            }
        }
    }

    private static FrameLayout getLayer(ViewGroup root) {
        synchronized (LAYERS) {
            WeakReference<FrameLayout> ref = LAYERS.get(root);
            FrameLayout layer = ref == null ? null : ref.get();
            if (layer == null) LAYERS.remove(root);
            return layer;
        }
    }

    private static void putLayer(ViewGroup root, FrameLayout layer) {
        synchronized (LAYERS) { LAYERS.put(root, new WeakReference<>(layer)); }
    }

    static boolean hasAnyLayer() {
        synchronized (LAYERS) {
            java.util.Iterator<Map.Entry<ViewGroup, WeakReference<FrameLayout>>> it =
                    LAYERS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<ViewGroup, WeakReference<FrameLayout>> entry = it.next();
                FrameLayout layer = entry.getValue() == null ? null : entry.getValue().get();
                if (layer == null || layer.getParent() == null) it.remove();
                else return true;
            }
            return false;
        }
    }

    static void setShadeHidden(boolean hidden) {
        shadeHidden = hidden;
        updateLayerVisibility();
    }

    static void setCredentialHidden(boolean hidden) {
        credentialHidden = hidden;
        updateLayerVisibility();
    }

    private static void updateLayerVisibility() {
        final boolean hidden = shadeHidden || credentialHidden;
        final java.util.ArrayList<FrameLayout> layers = new java.util.ArrayList<>();
        synchronized (LAYERS) {
            for (WeakReference<FrameLayout> ref : LAYERS.values()) {
                FrameLayout layer = ref == null ? null : ref.get();
                if (layer != null) layers.add(layer);
            }
        }
        for (FrameLayout layer : layers) {
            Runnable update = () -> {
                if (layer.getParent() == null) return;
                layer.setAlpha(1f);
                layer.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
            };
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) update.run();
            else layer.post(update);
        }
    }

    static void apply(View view, SharedPreferences prefs) {
        if (!(view instanceof ViewGroup) || prefs == null) return;
        try {
        // NotificationPanelView is shared by lockscreen, notification shade and quick settings.
        // Attach only to the dedicated keyguard status/clock container.
        if (!view.getClass().getName().contains("KeyguardStatusView")) return;
        ViewGroup host = (ViewGroup) view;
        // Use the actual keyguard status host rather than the whole SystemUI window.
        // This prevents widgets from being drawn over notification pop-ups and shade windows.
        final ViewGroup coordinateHost = host;
        // Remove stale layers from previously-created KeyguardStatusView instances first.
        removeLayersExcept(coordinateHost);
        FrameLayout old = getLayer(coordinateHost);
        if (!prefs.getBoolean("lockscreen_widgets_enabled", false)) { removeLayer(coordinateHost); return; }
        String raw = prefs.getString("lockscreen_widget_layout", "[]");
        JSONArray array;
        try { array = new JSONArray(raw); } catch (Throwable ignored) { removeLayer(coordinateHost); return; }
        // Parse the saved layout once and fail closed: only explicitly supported
        // widget types may reach the renderer. Battery/weather never fall through
        // to the clock renderer.
        boolean hasRenderable = false;
        StringBuilder layoutTypes = new StringBuilder();
        for (int i = 0; i < Math.min(array.length(), 8); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null || !item.optBoolean("enabled", true)) continue;
            String type = item.optString("type", "").trim();
            if (layoutTypes.length() > 0) layoutTypes.append(',');
            layoutTypes.append(type.isEmpty() ? "<empty>" : type);
            if (isSupportedType(type)) hasRenderable = true;
            else android.util.Log.w("WaterWidget", "Ignoring unsupported widget type at index "
                    + i + ": " + type);
        }
        android.util.Log.i("WaterWidget", "Applying lockscreen layout types=[" + layoutTypes
                + "], entries=" + array.length());
        if (!hasRenderable) { removeLayer(coordinateHost); return; }
        android.app.KeyguardManager km = (android.app.KeyguardManager)
                host.getContext().getSystemService(android.content.Context.KEYGUARD_SERVICE);
        if (km == null || !km.isKeyguardLocked()) { removeLayer(coordinateHost); return; }
        FrameLayout layer = old;
        if (layer == null || layer.getParent() != coordinateHost) {
            if (layer != null && layer.getParent() instanceof ViewGroup) ((ViewGroup) layer.getParent()).removeView(layer);
            layer = new FrameLayout(host.getContext());
            layer.setClipChildren(false); layer.setClipToPadding(false);
            layer.setClickable(false); layer.setFocusable(false);
            layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            coordinateHost.addView(layer, new ViewGroup.LayoutParams(-1, -1));
            putLayer(coordinateHost, layer);
        }
        final FrameLayout target = layer;
        coordinateHost.post(() -> {
            try {
            // Ignore callbacks from obsolete hosts/configurations. This prevents a detached
            // KeyguardStatusView from resurrecting an old clock over the current battery-only layout.
            if (getLayer(coordinateHost) != target || !host.isAttachedToWindow()) return;
            if (!prefs.getBoolean("lockscreen_widgets_enabled", false)
                    || !raw.equals(prefs.getString("lockscreen_widget_layout", "[]"))) {
                removeLayer(coordinateHost); return;
            }
            android.app.KeyguardManager currentKm = (android.app.KeyguardManager)
                    host.getContext().getSystemService(android.content.Context.KEYGUARD_SERVICE);
            if (currentKm == null || !currentKm.isKeyguardLocked()) { removeLayer(coordinateHost); return; }
            target.setAlpha(1f);
            target.setVisibility((shadeHidden || credentialHidden) ? View.INVISIBLE : View.VISIBLE);
            rebuild(coordinateHost, target, raw, prefs);
            } catch (Throwable error) { removeLayer(coordinateHost); android.util.Log.e("WaterWidget", "Lockscreen widget update failed safely", error); }
        });
        } catch (Throwable error) { android.util.Log.e("WaterWidget", "Lockscreen widget hook failed safely", error); }
    }

    /** Fade custom lockscreen widgets out as soon as SystemUI reports unlock. */
    static void dismissForUnlock() {
        final java.util.ArrayList<java.util.Map.Entry<ViewGroup, WeakReference<FrameLayout>>> snapshot =
                new java.util.ArrayList<>();
        shadeHidden = false;
        credentialHidden = false;
        synchronized (LAYERS) { snapshot.addAll(LAYERS.entrySet()); }
        for (java.util.Map.Entry<ViewGroup, WeakReference<FrameLayout>> entry : snapshot) {
            final ViewGroup root = entry.getKey();
            final WeakReference<FrameLayout> ref = entry.getValue();
            final FrameLayout layer = ref == null ? null : ref.get();
            if (root == null || layer == null) continue;
            Runnable fade = () -> {
                if (layer.getParent() == null) { removeLayer(root); return; }
                layer.animate().cancel();
                layer.animate().alpha(0f)
                        .setDuration(90L)
                        .setInterpolator(new android.view.animation.AccelerateInterpolator())
                        .withEndAction(() -> removeLayer(root))
                        .start();
            };
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) fade.run();
            else root.post(fade);
        }
    }

    private static void removeLayer(ViewGroup root) {
        FrameLayout old;
        synchronized (LAYERS) {
            WeakReference<FrameLayout> ref = LAYERS.remove(root);
            old = ref == null ? null : ref.get();
        }
        if (old != null) try {
            if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
        } catch (Throwable ignored) {}
    }
    private static void rebuild(ViewGroup host, FrameLayout layer, String raw,
                                SharedPreferences prefs) {
        if (layer.getParent() != host || host.getWidth() <= 0 || host.getHeight() <= 0) return;
        layer.removeAllViews();
        layer.setClipChildren(false); layer.setClipToPadding(false);
        int rootW=host.getWidth(), rootH=host.getHeight();
        if(rootW<=0 || rootH<=0) return;
        // Match the editor's 408x502 canvas exactly, scaled uniformly to the available lockscreen area.
        float canvasScale=Math.min(rootW/408f,rootH/502f);
        float canvasW=408f*canvasScale, canvasH=502f*canvasScale;
        float canvasLeft=(rootW-canvasW)/2f, canvasTop=(rootH-canvasH)/2f;
        JSONArray array;
        try { array=new JSONArray(raw); } catch(Throwable e) { return; }
        for(int i=0;i<Math.min(array.length(),8);i++) {
            JSONObject o=array.optJSONObject(i);
            if(o==null || !o.optBoolean("enabled",true)) continue;
            String type=o.optString("type","").trim();
            if (!isSupportedType(type)) {
                android.util.Log.w("WaterWidget", "Skipping unsupported widget type at index "
                        + i + ": " + type);
                continue;
            }
            String value=o.optString("text","Water");
            int x=clamp(o.optInt("x",8),0,100), y=clamp(o.optInt("y",8),0,100);
            int w=clamp(o.optInt("w",84),4,100), h=clamp(o.optInt("h",16),4,100);
            int color=color(o.optString("color","#FFFFFFFF"),Color.WHITE);
            int bg=color(o.optString("background","#00000000"),Color.TRANSPARENT);
            int size=clamp(o.optInt("size",28),8,120);
            int alpha=clamp(o.optInt("alpha",100),0,100);
            int radius=clamp(o.optInt("radius",18),0,80);
            int style=clamp(o.optInt("style",0),0,9);
            View v;
            try { v=make(host,type,value,color,bg,size,alpha,radius,style,o,prefs); }
            catch (Throwable error) { android.util.Log.w("WaterWidget", "Skipping invalid widget " + i, error); continue; }
            if(v==null) continue;
            if (v instanceof ClockStyleView) {
                android.util.Log.i("WaterWidget", "ClockStyleView created from explicit clock entry index="
                        + i + ", x=" + x + ", y=" + y);
            }
            float baseW=canvasW*w/100f, baseH=canvasH*h/100f;
            float widgetScale=1f;
            if("clock".equals(type)){
                int[] defaults={52,46,48,42,40,50,48,56,30,68};
                widgetScale=Math.max(.5f,Math.min(2.5f,size/(float)defaults[style]));
            }
            int actualW=Math.max(1,Math.round(baseW*widgetScale));
            int actualH=Math.max(1,Math.round(baseH*widgetScale));
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(actualW,actualH);
            // Keep the widget centered on its editor rectangle while honoring its size setting.
            lp.leftMargin=Math.max(0,Math.round(canvasLeft+canvasW*x/100f-(actualW-baseW)/2f));
            lp.topMargin=Math.max(0,Math.round(canvasTop+canvasH*y/100f-(actualH-baseH)/2f));
            layer.addView(v,lp);
        }
        layer.bringToFront();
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
        if ("battery".equals(type)) return new BatteryTile(host.getContext(),color,bg,alpha,style,
                color(o.optString("batteryBarColor", o.optString("color","#FFFFFFFF")), Color.WHITE),
                color(o.optString("batteryBoltColor", o.optString("batteryBarColor", o.optString("color","#FFFFFFFF"))), Color.WHITE));
        if ("calendar".equals(type)) return new CalendarTile(host.getContext(),color,bg,alpha,style);
        if ("weather".equals(type)) return new WeatherTile(host.getContext(),color,bg,alpha,style,value);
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
        final int color,bg,alpha,style,barColor,boltColor;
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
        BatteryTile(android.content.Context c,int color,int bg,int alpha,int style,int barColor,int boltColor){
            super(c);this.color=color;this.bg=bg;this.alpha=alpha;this.style=style;
            this.barColor=barColor;this.boltColor=boltColor;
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
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight();
            p.setAlpha(Math.round(alpha*2.55f));p.setColor(bg==Color.TRANSPARENT?0x55333333:bg);
            p.setStyle(Paint.Style.FILL);canvas.drawRoundRect(0,0,w,h,dp(this,12),dp(this,12),p);
            p.setColor(color);p.setAlpha(Math.round(alpha*2.55f));p.setTextSize(Math.max(dp(this,12),h*.34f));
            p.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));p.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(level+"%",dp(this,10),h*.43f,p);
            float left=dp(this,10),top=h*.62f,right=w-dp(this,10),bottom=h*.78f;
            p.setColor(barColor);p.setAlpha(Math.round(alpha*2.55f*.25f));
            canvas.drawRoundRect(left,top,right,bottom,dp(this,6),dp(this,6),p);
            p.setAlpha(Math.round(alpha*2.55f));
            canvas.drawRoundRect(left,top,left+(right-left)*level/100f,bottom,dp(this,6),dp(this,6),p);
            if(charging){
                float bx=w-dp(this,20),by=h*.30f,bw=dp(this,10),bh=h*.42f;
                android.graphics.Path bolt=new android.graphics.Path();
                bolt.moveTo(bx+bw*.58f,by);bolt.lineTo(bx+bw*.08f,by+bh*.55f);
                bolt.lineTo(bx+bw*.43f,by+bh*.55f);bolt.lineTo(bx+bw*.25f,by+bh);
                bolt.lineTo(bx+bw*.92f,by+bh*.38f);bolt.lineTo(bx+bw*.56f,by+bh*.38f);bolt.close();
                p.setColor(boltColor);p.setAlpha(Math.round(alpha*2.55f));canvas.drawPath(bolt,p);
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
}