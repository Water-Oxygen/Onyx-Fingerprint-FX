package com.example.fingerprintfx;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.GridLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Switch;
import android.widget.SeekBar;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.provider.Settings;
import android.widget.Toast;
import android.content.res.ColorStateList;


public class SettingsActivity extends Activity {
    private int BG, SURFACE, SURFACE_LOW, SURFACE_HIGH, PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER, ON_SURFACE, MUTED, OUTLINE;
    private void applyPalette() {
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (dark) { BG=0xff141218; SURFACE=0xff1d1b20; SURFACE_LOW=0xff211f26; SURFACE_HIGH=0xff2b2930; PRIMARY=0xffd0bcff; PRIMARY_CONTAINER=0xff4f378b; ON_PRIMARY_CONTAINER=0xffeaddff; ON_SURFACE=0xffe6e0e9; MUTED=0xffcac4d0; OUTLINE=0xff938f99; }
        else { BG=0xfff7f2fa; SURFACE=0xfffff7ff; SURFACE_LOW=0xfff3edf7; SURFACE_HIGH=0xffece6f0; PRIMARY=0xff6750a4; PRIMARY_CONTAINER=0xffeaddff; ON_PRIMARY_CONTAINER=0xff21005d; ON_SURFACE=0xff1d1b20; MUTED=0xff49454f; OUTLINE=0xff79747e; }
    }
    private SharedPreferences prefs;
    private LinearLayout root;
    private LinearLayout content;
    private LinearLayout navigationBar;
    private int page = 0;
    private int settingsSection = -1;
    private TextView activationStatus;
    private BroadcastReceiver statusReceiver;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        applyPalette();
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        prefs = getSharedPreferences("fingerprint_fx", MODE_PRIVATE);
        setContentView(buildShell());
        statusReceiver = new BroadcastReceiver() { @Override public void onReceive(android.content.Context c, Intent i) { refreshActivationStatus(); } };
        registerReceiver(statusReceiver, new IntentFilter("com.example.fingerprintfx.MODULE_LOADED"));
        showPage(0);
    }

    @Override protected void onResume() {
        super.onResume();
        // The manifest receiver may persist the signal after the Activity's
        // dynamic receiver has already refreshed the screen. Always re-read
        // persisted state when the app returns to the foreground.
        refreshActivationStatus();
    }

    private View buildShell() {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        LinearLayout appBar = new LinearLayout(this); appBar.setGravity(Gravity.CENTER_VERTICAL); appBar.setPadding(dp(24),dp(22),dp(20),dp(18));
        LinearLayout brand = new LinearLayout(this); brand.setOrientation(LinearLayout.VERTICAL);
        TextView top = new TextView(this); top.setText("Water"); top.setTextColor(ON_SURFACE); top.setTextSize(28); top.setTypeface(null,Typeface.BOLD);
        TextView subtitle = new TextView(this); subtitle.setText("Android Visual Experience"); subtitle.setTextColor(MUTED); subtitle.setTextSize(13);
        brand.addView(top); brand.addView(subtitle); appBar.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        TextView version = new TextView(this); version.setText("1.2Dev"); version.setTextColor(ON_PRIMARY_CONTAINER); version.setTextSize(12); version.setTypeface(null,Typeface.BOLD); version.setPadding(dp(13),dp(8),dp(13),dp(8)); version.setBackground(round(PRIMARY_CONTAINER,50)); appBar.addView(version); root.addView(appBar);
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(16),dp(4),dp(16),dp(20)); scroll.addView(content); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout nav = new LinearLayout(this); navigationBar=nav; nav.setGravity(Gravity.CENTER); nav.setPadding(dp(8),dp(8),dp(8),dp(8)); nav.setBackgroundColor(SURFACE);
        String[] labels={"状态","功能","关于"}; String[] symbols={"status","tune","info"};
        for(int i=0;i<3;i++){ final int index=i; LinearLayout item=new LinearLayout(this); item.setOrientation(LinearLayout.VERTICAL); item.setGravity(Gravity.CENTER); item.setPadding(dp(8),dp(5),dp(8),dp(5));
            IconView icon=new IconView(this,symbols[i],PRIMARY); item.addView(icon,new LinearLayout.LayoutParams(dp(24),dp(24)));
            TextView label=new TextView(this); label.setText(labels[i]); label.setTextSize(12); label.setTypeface(null,Typeface.BOLD); label.setTextColor(ON_SURFACE); item.addView(label);
            nav.addView(item,new LinearLayout.LayoutParams(0,dp(58),1)); item.setOnClickListener(v->showPage(index)); }
        root.addView(nav); return root;
    }
    private void showPage(int selected) {
        page=selected;
        content.removeAllViews();
        if(navigationBar!=null){for(int i=0;i<navigationBar.getChildCount();i++){View item=navigationBar.getChildAt(i);item.setBackground(i==selected?round(PRIMARY_CONTAINER,50):round(Color.TRANSPARENT,50));}}
        if (page==0) activationPage();
        else if (page==1) settingsPage();
        else aboutPage();
    }

    private void activationPage() {
        title("激活状态");
        activationStatus = new TextView(this);
        activationStatus.setTextSize(18);
        activationStatus.setTypeface(null, Typeface.BOLD);
        activationStatus.setPadding(dp(20), dp(22), dp(20), dp(22));
        activationStatus.setBackground(round(PRIMARY_CONTAINER, 28));
        content.addView(activationStatus, new LinearLayout.LayoutParams(-1, -2));
        refreshActivationStatus();
        TextView restart = new TextView(this);
        restart.setText("重启作用域（重启 System UI）");
        restart.setTextColor(Color.WHITE);
        restart.setTextSize(15);
        restart.setGravity(Gravity.CENTER);
        restart.setTypeface(null, Typeface.BOLD);
        restart.setPadding(dp(18), dp(15), dp(18), dp(15));
        restart.setBackground(round(PRIMARY, 50));
        restart.setElevation(dp(2));
        restart.setOnClickListener(v -> restartSystemUI());
        LinearLayout.LayoutParams restartLp = new LinearLayout.LayoutParams(-1, -2);
        restartLp.setMargins(0, dp(12), 0, dp(12));
        content.addView(restart, restartLp);
        card("模块版本", "Water 1.2Dev");
        card("作用进程", "SystemUI · com.android.systemui\ncrDroid Launcher · com.android.launcher3");
        card("显示场景", "仅锁屏指纹验证成功 / 失败时显示");
        card("LSPosed 作用域", "请在 LSPosed 管理器中分别勾选 SystemUI（com.android.systemui）和 crDroid Launcher（com.android.launcher3）。此项由管理器控制。");
        SharedPreferences p = getSharedPreferences("fingerprint_fx", MODE_PRIVATE);
        card("保护状态", p.getBoolean("auto_disabled", false) ? "已触发自动保护：特效已禁用。请检查 LSPosed 日志和模块设置，确认稳定后手动解除。" : "自动保护状态正常。");
        card("状态说明", "入口加载、Hook 安装数量和 Launcher3 作用域分别报告。状态只代表收到本次开机的诊断信号，不等于所有视觉功能都已验证。");
    }

    private void refreshActivationStatus() {
        if (activationStatus == null) return;
        SharedPreferences state = getSharedPreferences("fingerprint_fx_status", MODE_PRIVATE);
        int currentBoot;
        try { currentBoot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT); }
        catch (Throwable e) { currentBoot = -1; }

        long currentMarker = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        int savedBoot = state.getInt("boot_count", -1);
        long systemMarker = state.getLong("boot_marker_ms", 0L);
        boolean systemSameBoot = currentBoot >= 0 && savedBoot >= 0
                ? currentBoot == savedBoot
                : systemMarker > 0L && Math.abs(currentMarker - systemMarker) <= 120000L;
        boolean systemLoaded = state.getBoolean("loaded", false) && systemSameBoot;
        int systemHooks = state.getInt("com.android.systemui_hook_count", 0);

        long launcherMarker = state.getLong("com.android.launcher3_boot_marker_ms", 0L);
        boolean launcherLoaded = state.getBoolean("com.android.launcher3_entry_loaded", false)
                && launcherMarker > 0L && Math.abs(currentMarker - launcherMarker) <= 120000L;

        boolean autoDisabled = getSharedPreferences("fingerprint_fx", MODE_PRIVATE)
                .getBoolean("auto_disabled", false);
        String systemLine = systemLoaded
                ? "SystemUI：已加载 · Hook 计数 " + systemHooks
                : "SystemUI：未检测到本次开机的加载报告";
        String launcherLine = launcherLoaded
                ? "Launcher3：入口已运行"
                : "Launcher3：未检测到本次开机的加载报告";

        if (autoDisabled) {
            activationStatus.setText("⚠ 特效已自动禁用\n" + systemLine + "\n" + launcherLine);
            activationStatus.setTextColor(0xffb3261e);
        } else if (systemLoaded && systemHooks > 1) {
            activationStatus.setText("● SystemUI 入口与 Hook 已报告\n" + systemLine + "\n" + launcherLine);
            activationStatus.setTextColor(0xff18794e);
        } else if (systemLoaded) {
            activationStatus.setText("△ SystemUI 入口已报告，但 Hook 数量不足\n" + systemLine + "\n" + launcherLine);
            activationStatus.setTextColor(0xffb26a00);
        } else {
            activationStatus.setText("○ 尚未检测到 SystemUI 加载\n" + systemLine + "\n" + launcherLine);
            activationStatus.setTextColor(0xffb3261e);
        }
    }

    private void restartSystemUI() {
        Toast.makeText(this, "正在请求 Root 重启 System UI…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "kill $(pidof com.android.systemui)"});
                int code = p.waitFor();
                runOnUiThread(() -> Toast.makeText(this,
                        code == 0 ? "已发送重启命令；等待 System UI 自动启动" : "重启失败，请确认 Root 授权及 su 可用",
                        Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this, "无法执行 Root 命令，请检查 Magisk 授权", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override protected void onDestroy() {
        if (statusReceiver != null) { try { unregisterReceiver(statusReceiver); } catch (Throwable ignored) {} }
        super.onDestroy();
    }

    private void settingsPage() {
        if (settingsSection < 0) {
            title("Water · 功能中心");
            TextView hint = new TextView(this);
            hint.setText("选择功能模块 · 每页 4 个大图标");
            hint.setTextSize(13);
            hint.setTextColor(MUTED);
            hint.setPadding(dp(8), 0, 0, dp(14));
            content.addView(hint);

            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(2);
            grid.setUseDefaultMargins(false);
            int tileSize = Math.max(dp(140), (getResources().getDisplayMetrics().widthPixels - dp(48)) / 2);
            categoryCard(grid, tileSize, "指纹特效", "成功与失败反馈", "fingerprint", 0);
            categoryCard(grid, tileSize, "底部指纹", "锁屏底部指纹提示", "fingerprint", 1);
            categoryCard(grid, tileSize, "解锁动画", "星环光晕、呼吸波与流光", "spark", 2);
            categoryCard(grid, tileSize, "桌面动画", "图标飞入与渐显", "apps", 3);
            categoryCard(grid, tileSize, "视觉外观", "颜色、大小与透明度", "palette", 4);
            categoryCard(grid, tileSize, "安全保护", "异常保护与状态检查", "shield", 5);
            content.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            card("版本", "Water 1.2Dev");
            return;
        }

        LinearLayout back = new LinearLayout(this);
        back.setGravity(Gravity.CENTER_VERTICAL);
        TextView backButton = new TextView(this);
        backButton.setText("‹   所有功能");
        backButton.setTextSize(15);
        backButton.setTypeface(null, Typeface.BOLD);
        backButton.setTextColor(PRIMARY);
        backButton.setPadding(dp(4), dp(8), dp(8), dp(14));
        backButton.setOnClickListener(v -> { settingsSection = -1; showPage(1); });
        back.addView(backButton);
        content.addView(back);
        switch (settingsSection) {
            case 0:
                title("指纹特效");
                fingerprintSettings();
                break;
            case 1:
                title("底部指纹");
                bottomFingerprintSettings();
                break;
            case 2:
                title("解锁动画");
                animationSettings();
                break;
            case 3:
                title("桌面动画");
                desktopSettings();
                break;
            case 4:
                title("视觉外观");
                appearanceSettings();
                break;
            case 5:
                title("安全保护");
                protectionSettings();
                break;
            default:
                settingsSection = -1;
                settingsPage();
        }
    }

    private void categoryCard(GridLayout grid, int tileSize, String name,
                              String description, String symbol, int section) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(10), dp(12), dp(10), dp(12));
        box.setBackground(round(SURFACE_LOW, 28));
        box.setElevation(dp(1));

        IconView icon = new IconView(this, symbol, PRIMARY);
        icon.setBackground(round(PRIMARY_CONTAINER, 24));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(76), dp(76));
        iconLp.bottomMargin = dp(12);
        box.addView(icon, iconLp);

        TextView heading = new TextView(this);
        heading.setText(name);
        heading.setTextSize(16);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(ON_SURFACE);
        heading.setGravity(Gravity.CENTER);
        box.addView(heading);

        TextView summary = new TextView(this);
        summary.setText(description);
        summary.setTextSize(11);
        summary.setTextColor(MUTED);
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0, dp(5), 0, 0);
        box.addView(summary);

        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = tileSize;
        lp.setMargins(dp(5), dp(5), dp(5), dp(7));
        grid.addView(box, lp);
        box.setOnClickListener(v -> { settingsSection = section; showPage(1); });
    }

    private void bottomFingerprintSettings() {
        toggle("启用底部指纹提示", "锁屏时在屏幕底部居中显示呼吸指纹", "bottom_enabled", true);
        seek("指纹图标大小", "bottom_size", 32, 76, 48, " dp");
        seek("指纹图标透明度", "bottom_alpha", 20, 100, 72, "%");
        card("显示逻辑", "仅在 SystemUI 报告锁屏可见时显示；锁屏消失后自动淡出。它是视觉提示，不会替代系统真实指纹传感器图标。");
    }

    private void animationSettings() {
        card("动画参数", "采用柔和光晕、分层光环与流动光弧的解锁反馈动画。");
        seek("动画时长", "duration", 300, 1600, 720, " ms");
        choice("成功动画样式", "success_style", new String[]{"星环流光", "双层呼吸波", "极光扫描", "轻盈脉冲"}, 2);
        choice("失败动画样式", "failure_style", new String[]{"柔和光环", "双层涟漪", "流光弧线", "精致脉冲"}, 1);
    }

    private void appearanceSettings() {
        card("视觉外观", "调整指纹反馈强度与显示位置；默认位置已整体上移。");
        seek("特效透明度", "alpha", 10, 100, 72, "%");
        seek("特效大小", "size", 45, 120, 72, "%");
        choice("特效位置", "position", new String[]{"偏上", "中下", "靠近屏幕下方"}, 2);
        toggle("显示提示文字", "显示解锁成功或失败提示", "text", true);
    }

    private void protectionSettings() {
        toggle("SystemUI 崩溃保护", "短时间内连续检测到 SystemUI 重启时，自动禁用特效 Hook", "auto_disable", false);
        actionCard("解除自动禁用", "清除保护状态并允许重新加载特效", () -> { prefs.edit().putBoolean("auto_disabled", false).putInt("rapid_restart_count", 0).putLong("last_systemui_start_elapsed", 0L).putLong("restart_boot_marker_ms", 0L).apply(); OxygenApplication.syncPreferences(this); Toast.makeText(this, "已解除自动禁用；请重启 SystemUI 后生效", Toast.LENGTH_LONG).show(); });
        card("保护说明", "保护功能默认关闭。开启后依据短时间内 SystemUI 重启次数判断异常循环，并非读取系统崩溃原因。");
        card("安全边界", "Water 只负责视觉反馈，不修改指纹认证结果、不绕过锁屏认证，也不读取或导出指纹数据。");
    }

    private void fingerprintSettings() {
        toggle("启用指纹特效", "总开关", "enabled", true);
        toggle("SystemUI 崩溃保护", "短时间内连续检测到 SystemUI 重启时，自动禁用特效 Hook", "auto_disable", false);
        actionCard("解除自动禁用", "清除保护状态并允许重新加载特效", () -> { prefs.edit().putBoolean("auto_disabled", false).putInt("rapid_restart_count", 0).putLong("last_systemui_start_elapsed", 0L).putLong("restart_boot_marker_ms", 0L).apply(); OxygenApplication.syncPreferences(this); Toast.makeText(this, "已解除自动禁用；请重启 SystemUI 后生效", Toast.LENGTH_LONG).show(); });
        toggle("验证成功特效", "显示蓝色成功动画", "success", true);
        toggle("验证失败特效", "显示红色失败动画", "failure", true);
        toggle("显示提示文字", "显示 FINGERPRINT OK / TRY AGAIN", "text", true);
        seek("动画时长", "duration", 300, 1600, 720, " ms");
        seek("特效透明度", "alpha", 10, 100, 72, "%");
        seek("特效大小", "size", 45, 120, 72, "%");
        choice("特效位置", "position", new String[]{"偏上", "中下", "靠近屏幕下方"}, 2);
        choice("成功动画样式", "success_style", new String[]{"柔和光环", "双层涟漪", "流光弧线", "精致脉冲"}, 2);
        choice("失败动画样式", "failure_style", new String[]{"柔和光环", "双层涟漪", "流光弧线", "精致脉冲"}, 1);
        card("自动保护说明", "保护功能默认关闭。开启后，若 2 分钟内连续出现 3 次 SystemUI 启动，将自动禁用特效；它依据快速重启判断异常循环，并非读取系统崩溃原因。");
        card("锁屏限定", "特效仅在系统报告 Keyguard 锁屏状态时触发；解锁后的普通应用场景不会显示。");
    }

    private void desktopSettings() {
        toggle("启用桌面动画", "指纹解锁成功并回到桌面时触发", "desktop_enabled", false);
        choice("图标飞入风格", "desktop_style",
                new String[]{"HyperOS 柔性弹入", "鸿蒙流畅渐显", "轻盈缩放"}, 0);
        seek("动画时长", "desktop_duration", 180, 900, 420, " ms");
        seek("动画幅度", "desktop_distance", 8, 48, 24, " dp");
        toggle("错开图标入场", "图标按顺序轻微错开出现", "desktop_stagger", true);
        card("桌面兼容性", "目标为 crDroid 默认 Launcher（通常基于 Launcher3）。真实图标原位飞入需要在 LSPosed 中额外勾选实际桌面进程；仅勾选 System UI 不足以驱动桌面图标。仍需针对你的 Launcher 版本验证。");
        card("动画说明", "在收到最近一次指纹验证成功记录后，Launcher3 恢复前台时对桌面图标执行轻量缩放、上移和渐显；仅处理 Launcher3 图标视图，不修改图标数据。");
    }

    private void aboutPage() {
        title("关于 Water");
        card("Water", "Android Visual Experience · 实验性系统视觉增强模块");
        card("版本", "1.2Dev");
        card("运行环境", "Android 11+ · LSPosed Modern API 102 · SystemUI / Launcher3");
        card("说明", "本模块只添加视觉动画，不修改指纹认证结果，不绕过锁屏认证，也不更改指纹数据。不同 ROM 的 SystemUI 实现可能不同。");
        card("项目地址", "github.com/Water-Oxygen/Onyx-Fingerprint-FX");
    }

    private void title(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(24);
        t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setTextColor(ON_SURFACE);
        t.setPadding(dp(8),dp(12),dp(8),dp(18));
        content.addView(t);
    }

    private void card(String heading, String body) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20),dp(18),dp(20),dp(18));
        box.setBackground(round(SURFACE,24));
        box.setElevation(dp(1));
        TextView h = new TextView(this);
        h.setText(heading); h.setTextSize(15); h.setTypeface(null,Typeface.BOLD); h.setTextColor(ON_SURFACE);
        TextView b = new TextView(this);
        b.setText(body); b.setTextSize(14); b.setTextColor(MUTED); b.setPadding(0,dp(7),0,0);
        box.addView(h); box.addView(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(10);
        content.addView(box,lp);
    }

    private void toggle(String heading, String summary, String key, boolean def) {
        LinearLayout box = settingBox();
        LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL);
        TextView h = new TextView(this); h.setText(heading); h.setTextColor(ON_SURFACE); h.setTextSize(15);
        TextView s = new TextView(this); s.setText(summary); s.setTextColor(MUTED); s.setTextSize(12);
        text.addView(h); text.addView(s);
        Switch sw = new Switch(this); sw.setButtonTintList(ColorStateList.valueOf(PRIMARY));
        sw.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{PRIMARY,OUTLINE}));
        sw.setTrackTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{PRIMARY_CONTAINER,SURFACE_HIGH}));
        sw.setChecked(prefs.getBoolean(key,def));
        sw.setOnCheckedChangeListener((button, checked)->save(key,checked));
        box.addView(text,new LinearLayout.LayoutParams(0,-2,1)); box.addView(sw);
        addBox(box);
    }

    private void actionCard(String heading, String summary, Runnable action) {
        LinearLayout box = settingBox();
        LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL);
        TextView h = new TextView(this); h.setText(heading); h.setTextColor(PRIMARY); h.setTextSize(15); h.setTypeface(null, Typeface.BOLD);
        TextView s = new TextView(this); s.setText(summary); s.setTextColor(MUTED); s.setTextSize(12);
        text.addView(h); text.addView(s); box.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        box.setOnClickListener(v -> action.run()); addBox(box);
    }

    private void seek(String heading, String key, int min, int max, int def, String suffix) {
        LinearLayout box=settingBox();
        TextView h=new TextView(this); h.setText(heading); h.setTextColor(ON_SURFACE); h.setTextSize(15);
        TextView value=new TextView(this); value.setTextColor(PRIMARY); value.setTextSize(13);
        int current=prefs.getInt(key,def);
        value.setText(current+suffix);
        SeekBar bar=new SeekBar(this); bar.setMax(max-min); bar.setProgress(current-min);
        bar.setProgressTintList(ColorStateList.valueOf(PRIMARY));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE_HIGH));
        bar.setMinHeight(dp(44));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean user){int v=p+min;value.setText(v+suffix);if(user)save(key,v);}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        box.addView(h); box.addView(value); box.addView(bar);
        addBox(box);
    }

    private void choice(String heading,String key,String[] labels,int def) {
        LinearLayout box=settingBox();
        TextView h=new TextView(this);h.setText(heading);h.setTextColor(ON_SURFACE);h.setTextSize(15);box.addView(h);
        RadioGroup group=new RadioGroup(this);group.setOrientation(RadioGroup.VERTICAL);
        int checked=prefs.getInt(key,def);
        for(int i=0;i<labels.length;i++){RadioButton r=new RadioButton(this);r.setText(labels[i]);r.setTextColor(ON_SURFACE);r.setButtonTintList(ColorStateList.valueOf(PRIMARY));r.setMinHeight(dp(48));r.setId(100+i);group.addView(r);if(i==checked)r.setChecked(true);}
        group.setOnCheckedChangeListener((g,id)->save(key,id-100));
        box.addView(group);addBox(box);
    }

    private LinearLayout settingBox(){
        LinearLayout box=new LinearLayout(this);box.setGravity(Gravity.CENTER_VERTICAL);box.setPadding(dp(20),dp(18),dp(20),dp(18));box.setBackground(round(SURFACE,24));box.setElevation(dp(1));return box;
    }
    private void addBox(LinearLayout box){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(box,lp);}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}

    private final class IconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); private final String kind; private final int tint;
        IconView(android.content.Context context,String kind,int tint){super(context);this.kind=kind;this.tint=tint;setContentDescription(kind.equals("shield")?"安全保护":kind);}
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);float s=Math.min(getWidth(),getHeight())*0.58f;canvas.save();canvas.translate((getWidth()-s)/2f,(getHeight()-s)/2f);canvas.scale(s/48f,s/48f);
            paint.setColor(tint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2.8f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);Path p=new Path();
            if(kind.equals("shield")){p.moveTo(24,3);p.lineTo(41,9);p.lineTo(39,27);p.cubicTo(38,36,31,42,24,45);p.cubicTo(17,42,10,36,9,27);p.lineTo(7,9);p.close();canvas.drawPath(p,paint);p.reset();p.moveTo(16,24);p.lineTo(22,30);p.lineTo(33,18);canvas.drawPath(p,paint);}
            else if(kind.equals("fingerprint")){for(int i=0;i<4;i++){RectF r=new RectF(8+i*3,7+i*3,40-i*3,41-i*3);canvas.drawArc(r,205,130,false,paint);}p.moveTo(24,13);p.cubicTo(13,13,12,25,15,32);canvas.drawPath(p,paint);p.reset();p.moveTo(33,18);p.cubicTo(36,26,34,34,30,40);canvas.drawPath(p,paint);}
            else if(kind.equals("spark")){p.moveTo(24,3);p.lineTo(28,19);p.lineTo(45,24);p.lineTo(28,29);p.lineTo(24,45);p.lineTo(20,29);p.lineTo(3,24);p.lineTo(20,19);p.close();canvas.drawPath(p,paint);}
            else if(kind.equals("apps")){for(int y=0;y<2;y++)for(int x=0;x<2;x++)canvas.drawRoundRect(new RectF(7+x*18,7+y*18,21+x*18,21+y*18),4,4,paint);}
            else if(kind.equals("palette")){canvas.drawCircle(24,24,19,paint);paint.setStyle(Paint.Style.FILL);canvas.drawCircle(17,17,3,paint);canvas.drawCircle(29,14,3,paint);canvas.drawCircle(34,25,3,paint);}
            else if(kind.equals("status")){canvas.drawCircle(24,24,18,paint);p.moveTo(14,24);p.lineTo(21,31);p.lineTo(34,16);canvas.drawPath(p,paint);}
            else if(kind.equals("tune")){p.moveTo(8,14);p.lineTo(40,14);p.moveTo(8,24);p.lineTo(40,24);p.moveTo(8,34);p.lineTo(40,34);canvas.drawPath(p,paint);paint.setStyle(Paint.Style.FILL);canvas.drawCircle(18,14,4,paint);canvas.drawCircle(31,24,4,paint);canvas.drawCircle(22,34,4,paint);}
            else{canvas.drawCircle(24,24,18,paint);paint.setStyle(Paint.Style.FILL);canvas.drawCircle(24,14,2,paint);paint.setStyle(Paint.Style.STROKE);canvas.drawArc(new RectF(13,20,35,38),200,140,false,paint);}canvas.restore();}
    }
    private void save(String key,Object value){
        SharedPreferences.Editor editor = prefs.edit().putString("last_change", key);
        if(value instanceof Boolean) editor.putBoolean(key, (Boolean)value);
        else if(value instanceof Integer) editor.putInt(key, (Integer)value);
        editor.commit();
        OxygenApplication.syncPreferences(this);
    }
}