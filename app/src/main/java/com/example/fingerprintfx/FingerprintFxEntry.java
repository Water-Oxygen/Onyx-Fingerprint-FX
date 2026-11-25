package com.example.fingerprintfx;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public class FingerprintFxEntry implements IXposedHookLoadPackage {
    private static final String TAG = "FingerprintFX";
    private static final String MODULE = "com.example.fingerprintfx";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Overlay overlay;
    private static XSharedPreferences preferences;

    @Override public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        XposedBridge.log(TAG + ": loaded in SystemUI " + lpparam.processName);
        try {
            Class<?> appClass = lpparam.classLoader.loadClass("android.app.Application");
            for (Method method : appClass.getDeclaredMethods()) {
                if ("attach".equals(method.getName()) && method.getParameterTypes().length == 1) {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Context app = (Context) param.args[0];
                                int boot;
                                try { boot = android.provider.Settings.Global.getInt(app.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT); }
                                catch (Throwable e) { boot = -1; }
                                app.sendBroadcast(new android.content.Intent("com.example.fingerprintfx.MODULE_LOADED")
                                        .setPackage(MODULE).putExtra("boot_count", boot));
                            } catch (Throwable e) { XposedBridge.log(TAG + ": activation signal failed: " + e); }
                        }
                    });
                }
            }
        } catch (Throwable e) { XposedBridge.log(TAG + ": Application.attach hook failed: " + e); }
        try {\n            android.content.Context app=android.app.AndroidAppHelper.currentApplication();\n            if(app!=null) {\n                int boot; try { boot=android.provider.Settings.Global.getInt(app.getContentResolver(),android.provider.Settings.Global.BOOT_COUNT); } catch(Throwable e) { boot=-1; }\n                app.sendBroadcast(new android.content.Intent("com.example.fingerprintfx.MODULE_LOADED").setPackage(MODULE).putExtra("boot_count", boot));\n                // Record load state in the module app process through its receiver.\n            }\n        } catch(Throwable e) { XposedBridge.log(TAG + ": activation signal failed: " + e); }
        try {
            preferences = new XSharedPreferences(MODULE, "fingerprint_fx");
            preferences.makeWorldReadable();
            preferences.reload();
        } catch (Throwable error) {
            XposedBridge.log(TAG + ": preferences unavailable: " + error);
        }
        hookNamedMethods(lpparam.classLoader,"com.android.keyguard.KeyguardUpdateMonitor",
                new String[]{"handleFingerprintAuthenticated","handleFingerprintAuthFailed"});
        hookNamedMethods(lpparam.classLoader,"com.android.keyguard.KeyguardUpdateMonitorCallback",
                new String[]{"onBiometricAuthenticated","onBiometricAuthFailed"});
    }

    private void hookNamedMethods(ClassLoader loader,String className,String[] names) {
        try {
            Class<?> type=loader.loadClass(className);
            for(Method method:type.getDeclaredMethods()) {
                boolean match=false;
                for(String name:names) if(name.equals(method.getName())) {match=true;break;}
                if(!match) continue;
                method.setAccessible(true);
                XposedBridge.hookMethod(method,new XC_MethodHook(){
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        String name=param.method.getName();
                        boolean success="handleFingerprintAuthenticated".equals(name)||"onBiometricAuthenticated".equals(name);
                        boolean failure="handleFingerprintAuthFailed".equals(name)||"onBiometricAuthFailed".equals(name);
                        if(success||failure) MAIN.post(()->show(param.thisObject,success));
                    }
                });
            }
        } catch(Throwable error) { XposedBridge.log(TAG+": hook lookup "+className+" failed: "+error); }
    }

    private static void show(Object owner,boolean success) {
        try {
            if(preferences!=null) preferences.reload();
            if(preferences!=null && !preferences.getBoolean("enabled",true)) return;
            if(preferences!=null && success && !preferences.getBoolean("success",true)) return;
            if(preferences!=null && !success && !preferences.getBoolean("failure",true)) return;
            Context context=findContext(owner);
            if(context==null) return;
            KeyguardManager keyguard=(KeyguardManager)context.getSystemService(Context.KEYGUARD_SERVICE);
            if(keyguard==null || !keyguard.isKeyguardLocked()) return;
            if(overlay==null) overlay=new Overlay(context);
            overlay.show(success,preferences);
        } catch(Throwable error) { XposedBridge.log(TAG+": overlay unavailable: "+error); }
    }

    private static Context findContext(Object owner) {
        if(owner==null)return null;
        Class<?> type=owner.getClass();
        while(type!=null) {
            try {
                Field field=type.getDeclaredField("mContext");field.setAccessible(true);
                Object value=field.get(owner);if(value instanceof Context)return (Context)value;
            } catch(NoSuchFieldException ignored) {
            } catch(Throwable error) { XposedBridge.log(TAG+": Context lookup failed: "+error);return null; }
            type=type.getSuperclass();
        }
        return null;
    }

    private static final class Overlay {
        private final Context context;
        private final WindowManager windowManager;
        private FxView view;
        private boolean attached;
        Overlay(Context context) {
            this.context=context;
            windowManager=(WindowManager)context.getSystemService(Context.WINDOW_SERVICE);
        }
        void show(boolean success,XSharedPreferences prefs) {
            if(windowManager==null)return;
            if(view==null)view=new FxView(context);
            int duration=prefs==null?850:prefs.getInt("duration",850);
            int alpha=prefs==null?90:prefs.getInt("alpha",90);
            int size=prefs==null?100:prefs.getInt("size",100);
            int position=prefs==null?2:prefs.getInt("position",2);
            boolean text=prefs==null||prefs.getBoolean("text",true);
            view.configure(duration,alpha,size,position,text);
            view.setResult(success);
            if(!attached) {
                WindowManager.LayoutParams params=new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT,
                        2017,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                |WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                params.gravity=Gravity.TOP|Gravity.START;
                windowManager.addView(view,params);attached=true;
            }
            view.animateEffect();
        }
    }
}