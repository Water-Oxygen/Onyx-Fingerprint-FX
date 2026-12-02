package com.example.fingerprintfx;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.content.pm.PackageInfo;
import android.net.Uri;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Iterator;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.GridLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.SeekBar;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.content.SharedPreferences;
import android.content.Intent;
import android.widget.Toast;
import android.content.res.ColorStateList;
import android.view.MotionEvent;


public class SettingsActivity extends Activity {

    // ---------------------------------------------------------------- M3E motion
    // All motion is spring based (Material 3 Expressive): stiffness plus damping ratio,
    // ending when the spring rests instead of after a fixed duration.
    private boolean firstPageDrawn;
    private boolean firstResume = true;
    private final float[] pendingPivot = new float[2];
    private boolean hasPendingPivot;
    private int pageTransitionToken;
    private final java.util.ArrayList<M3Motion.Animator> transitions = new java.util.ArrayList<>(6);
    private final java.util.WeakHashMap<View, M3Motion.Animator> pressAnimations = new java.util.WeakHashMap<>();
    private final java.util.ArrayList<View> navPills = new java.util.ArrayList<>(3);
    private final java.util.ArrayList<IconView> navIcons = new java.util.ArrayList<>(3);
    private final java.util.ArrayList<TextView> navLabels = new java.util.ArrayList<>(3);

    private int BG, SURFACE, SURFACE_LOW, SURFACE_HIGH, PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER, ON_SURFACE, MUTED, OUTLINE;
    private void applyPalette() {
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (dark) { BG=0xff0b1220; SURFACE=0xff16202f; SURFACE_LOW=0xff1b2637; SURFACE_HIGH=0xff26344a; PRIMARY=0xffa9c7ff; PRIMARY_CONTAINER=0xff1d3b66; ON_PRIMARY_CONTAINER=0xffd7e6ff; ON_SURFACE=0xffe4ecf8; MUTED=0xffa8b7ca; OUTLINE=0xff7e8fa6; }
        else { BG=0xfff7f9ff; SURFACE=0xffffffff; SURFACE_LOW=0xffedf2fb; SURFACE_HIGH=0xffe1e9f6; PRIMARY=0xff1a73e8; PRIMARY_CONTAINER=0xffd5e3ff; ON_PRIMARY_CONTAINER=0xff001b3e; ON_SURFACE=0xff101b2c; MUTED=0xff46586f; OUTLINE=0xff77899f; }
    }
    private SharedPreferences prefs;
    private LinearLayout root;
    private LinearLayout content;
    private LinearLayout navigationBar;
    private int page = 0;
    private int settingsSection = -1;
    private static final int REQUEST_EXPORT_CONFIG = 7101;
    private static final int REQUEST_IMPORT_CONFIG = 7102;
    private static final int REQUEST_CLOCK_FONT = 7103;
    private static final String PREF_LAST_CHANGELOG_VERSION = "last_changelog_version_code";

    /** 应用内更新日志：启动弹窗与「关于 - 查看更新日志」共用同一份文案，避免两处不一致。 */
    private static final String CHANGELOG_TEXT =
            "Water 2.4.24 更新内容：\n\n"
            + "• 修复「状态栏染色全开了却染不上」：旧版只认固定类名 + 三参数 onDarkChanged 回调，圆形电量图标走自绘 drawable 不经过该路径，且视图树扫描没纳入染色开关，导致开了也常不生效。现在放宽回调参数个数差异，并直接给电量圆圈 drawable 上色。\n"
            + "• 圆形电量图标精细染色：充电时只把圆圈染成黄色（默认 #FFFFC107，可调），中间的充电闪电跟随圆圈；百分比数字保持系统原色不染色，插拔充电器立即刷新。\n"
            + "• 新增「假 5G / NR 标识」：首选「系统原生方案」——直接 hook TelephonyDisplayInfo.getOverrideNetworkType() 返回 NR_NSA，让 SystemUI 自己绘制原生 5G / 5G+ 图标（Android 11 本就支持 5G，只是设备未上报 NR 状态才不显示），与真 5G 完全一致；另保留「文字替换」作旧 ROM 兜底，可把 LTE / 4G 文字换成 5G / NR 或自定义文字。都只改显示，不影响真实网络，默认关闭。\n"
            + "• 锁屏新增「高版本超大时钟」预设与一键套用截图样式：上行灰白大号小时、下行粉紫大号分钟、顶部日期；新增装饰性指纹图标控件。均可在编辑器中单独增删与调色。\n"
            + "• 修复小部件偶发被克隆两份（一隐一显很割裂）：独立窗口回退到 TYPE_APPLICATION_OVERLAY 时不再把注入层再次淡入，统一由已挂载窗口独占渲染。\n"
            + "• 状态栏图标改为逐类染色（2.4.22）：修复「开启染色后只有 LTE 变色的」问题。旧版只 hook 了 getTint 的单个重载，而该机型只有移动信号走这条路径；现在逐类 hook 各图标自身的 onDarkChanged 回调，移动信号 / WiFi / 通知图标 / 时钟各自单独开关与固定色。\n"
            + "• 电量图标单独动态色：动态色只作用于电量图标，不再把所有状态栏图标一起染色。低 / 中 / 高三档与阈值可调，HSV 平滑插值不发灰；充电可单独指定颜色或继续跟随电量。全部默认关闭，关闭即恢复系统原色。\n\n"
            + "—— 以下为 2.4.20 及更早版本的更新 ——\n\n"
            + "• 把实测根本不能用的音量条透明化功能，连同首页卡片和整个设置板块彻底删掉：SystemUI 侧的识别与绘制代码、默认配置项、相关文档和校验一并移除，不留死代码。系统音量面板从此完全交回系统自己管理。\n"
            + "• 修好锁屏编辑器里的方向键：之前按键看着有按压动画，其实根本没用——方向键的触摸监听被通用按压效果覆盖了，坐标一次都没改过。现在方向键独占一个监听器，按压反馈和移动都在里面；单击立即生效，长按连续移动，长按只在松手时保存一次，不会疯狂写配置。\n"
            + "• 精确输入坐标尺寸：点选控件后直接填 X / Y / W / H 百分比，带 0~100 范围校验，不用一格一格按方向键。\n"
            + "• 调整控件层级：选中控件可上移 / 下移一层，解决两个控件重叠时谁盖住谁。\n"
            + "• 布局 JSON 复制与剪贴板导入：一键把整套布局复制成文本方便备份或分享，也能从剪贴板粘贴回来覆盖当前布局。\n"
            + "• 一键清空布局（带确认）与恢复示例布局（时钟 / 日期 / 电量条三个控件）。\n"
            + "• 控制中心 / 通知中心下单独显示小部件：已完成可行性评估，本版暂不实现——它依赖各家 ROM 的内部结构，且会与刚修好的单渲染器仲裁冲突，风险高；需要时再单独开一版。\n\n"
            + "—— 以下为 2.4.19 及更早版本的修复，全部保留 ——\n\n"
            + "• 修好「小部件莫名多叠一层 / 每个小部件都被克隆一份」：根因是锁屏小部件其实能同时存在两套渲染层——独立悬浮窗口（主渲染器）和注入锁屏视图树里的图层（备用层）。心跳每次锁屏都会把备用层也淡入，两套层各自渲染了同一份控件列表，看起来就是每个小部件都多了一个一模一样的。\n"
            + "• 现在改成「单渲染器」：只要独立窗口成功挂在锁屏层（TYPE_KEYGUARD_DIALOG）并且还挂在窗口上，注入层就强制保持空且不可见，绝不参与淡入；备用层只在独立窗口完全挂不上（某些 ROM 只接受会被锁屏盖住的 TYPE_APPLICATION_OVERLAY）时才作为兜底显示。\n"
            + "• 修好更隐蔽的「孤儿窗口」重复源：以前每次改小部件 / 拖滑块、以及每次解锁，都会先销毁再重建独立窗口；一旦 removeViewImmediate 失败，旧窗口留在屏幕上但引用已丢，下次锁屏又挂一个新窗口，两套完整控件同时显示。现在独立窗口全程只创建一次、复用同一个 View，改布局只是重绘内容；解锁只隐藏不销毁，重新锁屏直接复用。\n"
            + "• 三处兜底：注入层的重建函数、锁屏视图的 render 回调、统一淡入函数都会先判断主窗口是否已接管，避免任何一条路径把备用层重新填回控件。\n"
            + "• 上一版 2.4.18 的全部修复保留：解锁飞入动画不再弄坏 Dock 图标、图案 / PIN 页隐藏小部件不再时灵时不灵；更早的 2.4.17 数据小部件、2.4.16 电量动态变色与排版工具等也一律保留。实测不可用的音量条改造已整体移除。\n"
            + "• 修好解锁飞入动画弄坏 Dock 图标：之前解锁 / 手势回桌面时的图标飞入动画把 Dock（Hotseat）图标也当成普通桌面图标，强行设为全透明、缩小并把位移归零，动画一旦被打断就会让 Dock 图标不显示、莫名缩小，飞的位置还是 Dock 收缩前的老位置，看着很割裂。现在 Dock 图标完全不参与飞入动画，只由 Dock 布局自己管。\n"
            + "• 三重兜底：Dock 位置守卫每帧顺带修回被卡住的透明 / 缩小状态；保存 Dock 图标原始状态时不再把动画中间态当成基准；飞入动画结束后对仍停在起始状态的桌面图标强制复位。已经卡住的图标升级后也会自动恢复。\n"
            + "• 修好「图案 / PIN 解锁页隐藏小部件」时灵时不灵：小部件其实有两套渲染层（内嵌在锁屏视图里的图层 + 独立悬浮窗口），之前只隐藏了独立窗口，而 bouncer 触发的恢复扫描又会把内嵌图层重新淡入，所以能不能隐藏取决于当时哪一层在显示。现在两套层一起隐藏 / 一起恢复，恢复扫描在解锁页期间不再反向淡入，并加了 1.5 秒粘性隐藏防止滑动过渡中信号抖动；bouncer 回调也会立即生效，不用等心跳。同时放宽了对各家 ROM bouncer 回调方法的匹配（不再只认单 boolean 参数）。\n"
            + "• 上一版 2.4.17 的其他改进全部保留：下次闹钟 / 纪念日倒计时 / 实时网速三个实时数据小部件；2.4.16 的电量条按电量动态改变颜色（分段 / HSV 平滑渐变、三档色与阈值可调）、实时充电信息卡、四个排版工具；以及白色高光可以调值、新增「无黑色底板」选项、重点修好「左右内边距只要调低就跟没调一样」、淡入淡出、方向键 0.5% 微调等。\n"
            + "• 版本号 2.4.24-Release（Build 95）。\n\n"
            + "说明：有问题请到首页 →「运行日志」→「分享日志」把完整记录发我。";

    @Override protected void onResume() {
        super.onResume();
        // onCreate already painted page 0; only later resumes need a rebuild.
        if (firstResume) { firstResume = false; return; }
        if (page == 0 && content != null) showPage(0);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        applyPalette();
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        prefs = getSharedPreferences("fingerprint_fx", MODE_PRIVATE);
        applySafeDefaults();
        setContentView(buildShell());
        showPage(0);
        // The screen itself enters with the same grow-and-fade language as the tabs.
        try { overridePendingTransition(R.anim.m3_page_in, R.anim.m3_page_out); } catch (Throwable ignored) { }
        showStartupSafetyWarning();
    }

    private void showStartupSafetyWarning() {
        if (prefs.getBoolean("dismiss_startup_safety_warning", false)) {
            showChangelogIfUpdated();
            return;
        }
        TextView warning = new TextView(this);
        warning.setText("该模块修改了SystemUI，launcher，若您使用了其他模块修改这些应用，可能会导致系统崩溃，甚至设备变砖，就算您单独使用这个模块，也有可能导致设备损坏的风险，使用即代表您愿意承担该模块带来的一切后果，若您不同意，请立即退出并卸载模块");
        warning.setTextColor(Color.rgb(255, 110, 110));
        warning.setTextSize(15);
        warning.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable warningBg = new GradientDrawable();
        warningBg.setColor(Color.rgb(65, 12, 16));
        warningBg.setCornerRadius(dp(18));
        warningBg.setStroke(dp(1), Color.rgb(220, 55, 65));
        warning.setBackground(warningBg);
        new M3DialogBuilder()
                .setTitle("❗ 安全警告")
                .setView(warning)
                .setCancelable(false)
                .setPositiveButton("我已了解", (dialog, which) -> showChangelogIfUpdated())
                .show();
    }

    private void showChangelogIfUpdated() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            int versionCode = (int) (Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode);
            if (prefs.getInt(PREF_LAST_CHANGELOG_VERSION, -1) == versionCode) return;
            new M3DialogBuilder()
                    .setTitle("更新日志")
                    .setMessage(CHANGELOG_TEXT)
                    .setPositiveButton("我知道了", (dialog, which) -> prefs.edit().putInt(PREF_LAST_CHANGELOG_VERSION, versionCode).apply())
                    .setOnCancelListener(dialog -> prefs.edit().putInt(PREF_LAST_CHANGELOG_VERSION, versionCode).apply())
                    .show();
        } catch (Throwable ignored) { }
    }

    private void applySafeDefaults() {
        WaterPreferences.ensureSafeDefaults(prefs);
        OxygenApplication.syncPreferences(this);
    }

    private View buildShell() {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        LinearLayout appBar = new LinearLayout(this); appBar.setGravity(Gravity.CENTER_VERTICAL); appBar.setPadding(dp(24),dp(22),dp(20),dp(18));
        LinearLayout brand = new LinearLayout(this); brand.setOrientation(LinearLayout.VERTICAL);
        TextView top = new TextView(this); top.setText("Water"); top.setTextColor(ON_SURFACE); top.setTextSize(28); top.setTypeface(null,Typeface.BOLD);
        TextView subtitle = new TextView(this); subtitle.setText("Android Visual Experience"); subtitle.setTextColor(MUTED); subtitle.setTextSize(13);
        brand.addView(top); brand.addView(subtitle); appBar.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(appBar);
        ScrollView scroll = new ScrollView(this); scroll.setClipToPadding(false); content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(16),dp(4),dp(16),dp(20)); scroll.addView(content); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout nav = new LinearLayout(this); navigationBar=nav; nav.setGravity(Gravity.CENTER); nav.setPadding(dp(8),dp(6),dp(8),dp(6)); nav.setBackgroundColor(SURFACE);
        String[] labels={"状态","功能","关于"}; String[] symbols={"status","tune","info"};
        navPills.clear(); navIcons.clear(); navLabels.clear();
        for(int i=0;i<3;i++){ final int index=i;
            // M3 navigation bar: a 56x28 indicator pill sits behind the icon and expands
            // out of the icon when the item becomes active, rather than the whole cell
            // being tinted. A FrameLayout lets the pill keep its own size and transform.
            FrameLayout item=new FrameLayout(this);
            View pill=new View(this); GradientDrawable pillBg=round(PRIMARY_CONTAINER,14); pill.setBackground(pillBg);
            FrameLayout.LayoutParams pillLp=new FrameLayout.LayoutParams(dp(58),dp(30));
            pillLp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL; pillLp.topMargin=dp(5);
            item.addView(pill,pillLp);
            IconView icon=new IconView(this,symbols[i],OUTLINE);
            FrameLayout.LayoutParams iconLp=new FrameLayout.LayoutParams(dp(24),dp(24));
            iconLp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL; iconLp.topMargin=dp(8);
            item.addView(icon,iconLp);
            TextView label=new TextView(this); label.setText(labels[i]); label.setTextSize(12); label.setTypeface(null,Typeface.BOLD);
            label.setTextColor(MUTED); label.setGravity(Gravity.CENTER); label.setIncludeFontPadding(false);
            FrameLayout.LayoutParams labelLp=new FrameLayout.LayoutParams(-2,-2);
            labelLp.gravity=Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL; labelLp.bottomMargin=dp(6);
            item.addView(label,labelLp);
            navPills.add(pill); navIcons.add(icon); navLabels.add(label);
            nav.addView(item,new LinearLayout.LayoutParams(0,dp(62),1));
            item.setOnClickListener(v->showPage(index)); pressable(item); }
        root.addView(nav); return root;
    }

    /**
     * M3 Expressive page change. Two different transitions are used, matching the spec:
     *   - top level tabs use fade through: no direction, outgoing shrinks and fades fast,
     *     incoming grows from 92% and fades in;
     *   - entering or leaving a settings sub page uses shared axis X, where the two
     *     screens travel along the horizontal axis together.
     */
    private void showPage(int selected) {
        if (!firstPageDrawn) {
            // The first frame must not animate: it would look like the screen is sliding in.
            firstPageDrawn = true;
            page = selected;
            buildPageContent(selected);
            animateNavSelection(selected, false);
            return;
        }
        final int token = ++pageTransitionToken;
        cancelTransitions();
        if (selected != page) {
            fadeThrough(selected, token);
        } else {
            // Same tab means a sub page was pushed or popped; the section decides direction.
            sharedAxisX(selected, settingsSection >= 0 ? 1 : -1, token);
        }
        page = selected;
        animateNavSelection(selected, true);
    }

    private void track(M3Motion.Animator animator) {
        animator.start();
        transitions.add(animator);
    }

    private void cancelTransitions() {
        for (int i = 0; i < transitions.size(); i++) transitions.get(i).cancel();
        transitions.clear();
    }

    /**
     * Fade through for top level tabs. Each tab keeps its own flavour so switching between
     * them never looks like the same animation twice: the feature grid grows in further
     * than the others, and the about tab also rises from the bottom.
     */
    private void fadeThrough(final int target, final int token) {
        final View view = content;
        final float exitScale = target == 1 ? 0.94f : 0.92f;
        track(M3Motion.alpha(view, 0f, M3Motion.EFFECTS_FAST));
        track(M3Motion.scale(view, exitScale, M3Motion.SPATIAL_FAST));
        view.postDelayed(() -> {
            if (token != pageTransitionToken) return;
            buildPageContent(target);
            float enterScale = target == 1 ? 0.94f : 0.90f;
            view.setAlpha(0f);
            view.setScaleX(enterScale); view.setScaleY(enterScale);
            // The about tab additionally slides up a little, so it reads as its own gesture.
            if (target == 2) view.setTranslationY(dp(30));
            track(M3Motion.alpha(view, 1f, M3Motion.EFFECTS));
            track(M3Motion.scale(view, 1f, M3Motion.SPATIAL));
            if (target == 2) track(M3Motion.translationY(view, 0f, M3Motion.SPATIAL));
            staggerIn(70);
        }, 80);
    }

    /**
     * Shared axis X for sub pages: both screens travel horizontally. When the caller came
     * from a category tile, the incoming page scales out of that tile instead of the centre,
     * which gives the container transform feel without reparenting any view.
     */
    private void sharedAxisX(final int target, final int direction, final int token) {
        final View view = content;
        final float travel = dp(28) * direction;
        track(M3Motion.alpha(view, 0f, M3Motion.EFFECTS_FAST));
        track(M3Motion.translationX(view, -travel, M3Motion.SPATIAL_FAST));
        view.postDelayed(() -> {
            if (token != pageTransitionToken) return;
            buildPageContent(target);
            view.setAlpha(0f);
            view.setTranslationX(travel);
            float enterScale = 1f;
            if (hasPendingPivot) {
                view.setPivotX(pendingPivot[0]);
                view.setPivotY(pendingPivot[1]);
                enterScale = 0.86f;
                hasPendingPivot = false;
            }
            if (enterScale < 1f) {
                view.setScaleX(enterScale);
                view.setScaleY(enterScale);
                track(M3Motion.alpha(view, 1f, M3Motion.EFFECTS));
                track(M3Motion.translationX(view, 0f, M3Motion.SPATIAL));
                track(M3Motion.scale(view, 1f, M3Motion.SPATIAL));
            } else {
                track(M3Motion.alpha(view, 1f, M3Motion.EFFECTS));
                track(M3Motion.translationX(view, 0f, M3Motion.SPATIAL));
            }
            staggerIn(55);
        }, 55);
    }

    /** Remembers where the tapped tile sits so the next page can grow out of it. */
    private void markPivot(View source) {
        try {
            if (source == null || content == null) return;
            int[] tile = new int[2];
            int[] base = new int[2];
            source.getLocationOnScreen(tile);
            content.getLocationOnScreen(base);
            pendingPivot[0] = tile[0] + source.getWidth() / 2f - base[0];
            pendingPivot[1] = tile[1] + source.getHeight() / 2f - base[1];
            hasPendingPivot = true;
        } catch (Throwable ignored) { }
    }

    /**
     * M3E list entrance: the cards settle one after another instead of arriving as a block.
     * Only the first few are staggered, otherwise a long settings page would take too long.
     */
    private void staggerIn(int baseDelayMs) {
        if (content == null) return;
        final int count = Math.min(content.getChildCount(), 7);
        for (int i = 0; i < count; i++) {
            final View child = content.getChildAt(i);
            child.setAlpha(0f);
            child.setTranslationY(dp(14));
            child.postDelayed(() -> {
                M3Motion.alpha(child, 1f, M3Motion.EFFECTS).start();
                M3Motion.translationY(child, 0f, M3Motion.SPATIAL).start();
            }, baseDelayMs + i * 26);
        }
    }

    /** Clears and refills the scrolling page body, always from a neutral transform state. */
    private void buildPageContent(int which) {
        content.removeAllViews();
        content.setPivotX(content.getWidth() / 2f);
        content.setPivotY(content.getHeight() / 2f);
        content.setTranslationX(0f);
        content.setTranslationY(0f);
        content.setAlpha(1f);
        content.setScaleX(1f);
        content.setScaleY(1f);
        if (which == 0) activationPage();
        else if (which == 1) settingsPage();
        else aboutPage();
    }

    /**
     * M3 navigation bar behaviour: the indicator pill expands out of the icon, the icon
     * tint and the label colour are crossfaded with an effects spring, and the icon takes
     * a small bounce. No cell background is swapped, so nothing snaps.
     */
    private void animateNavSelection(int selected, boolean animated) {
        if (navPills.isEmpty()) return;
        for (int i = 0; i < navPills.size(); i++) {
            final View pill = navPills.get(i);
            final IconView icon = navIcons.get(i);
            final TextView label = navLabels.get(i);
            final boolean on = i == selected;
            if (!animated) {
                pill.setAlpha(on ? 1f : 0f);
                pill.setScaleX(on ? 1f : 0.34f);
                pill.setScaleY(1f);
                icon.setTint(on ? PRIMARY : OUTLINE);
                label.setTextColor(on ? ON_SURFACE : MUTED);
                icon.setScaleX(1f); icon.setScaleY(1f);
                continue;
            }
            M3Motion.alpha(pill, on ? 1f : 0f, on ? M3Motion.EFFECTS : M3Motion.EFFECTS_FAST).start();
            M3Motion.scaleX(pill, on ? 1f : 0.34f, on ? M3Motion.BOUNCY : M3Motion.SPATIAL_FAST).start();
            final int iconFrom = icon.tint();
            final int iconTo = on ? PRIMARY : OUTLINE;
            final int labelFrom = label.getCurrentTextColor();
            final int labelTo = on ? ON_SURFACE : MUTED;
            M3Motion.animate(0f, 1f, on ? M3Motion.EFFECTS : M3Motion.EFFECTS_FAST, progress -> {
                icon.setTint(M3Motion.mixColor(progress, iconFrom, iconTo));
                label.setTextColor(M3Motion.mixColor(progress, labelFrom, labelTo));
            }).start();
            if (on) {
                // The icon springs up slightly after the pill so the two read as one gesture.
                icon.setScaleX(0.86f); icon.setScaleY(0.86f);
                M3Motion.scale(icon, 1f, M3Motion.BOUNCY).start();
            }
        }
    }

    /** Every dialog on this screen goes through here so the M3E entrance stays consistent. */
    private final class M3DialogBuilder extends AlertDialog.Builder {
        M3DialogBuilder() { super(SettingsActivity.this); }
        @Override public AlertDialog show() {
            AlertDialog dialog = super.show();
            animateDialogIn(dialog);
            return dialog;
        }
    }

    /**
     * M3 dialog entrance: the container grows from 80%, the scrim comes up with it, and the
     * whole thing lands on a spatial spring. No vertical drift - M3 dialogs scale in place.
     */
    private void animateDialogIn(AlertDialog dialog) {
        try {
            if (dialog == null) return;
            android.view.Window window = dialog.getWindow();
            if (window == null) return;
            final View decor = window.getDecorView();
            decor.setAlpha(0f);
            decor.setScaleX(0.8f);
            decor.setScaleY(0.8f);
            M3Motion.alpha(decor, 1f, M3Motion.EFFECTS).start();
            M3Motion.scale(decor, 1f, M3Motion.SPATIAL).start();
        } catch (Throwable ignored) { }
    }

    /**
     * Expressive press feedback: the surface dips to 96% immediately and springs back with a
     * bounce on release. Returning false keeps the normal click handling and ripple intact.
     */
    private void pressable(final View view) {
        view.setClickable(true);
        view.setOnTouchListener((target, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    springPress(target, 0.96f, M3Motion.PRESS_DOWN);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    springPress(target, 1f, M3Motion.BOUNCY);
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /** A quick pop used for value labels and switches. */
    private void pulse(View view) {
        try {
            view.setScaleX(0.9f);
            view.setScaleY(0.9f);
            M3Motion.scale(view, 1f, M3Motion.BOUNCY).start();
        } catch (Throwable ignored) { }
    }

    /** Brief tonal flash on the row that owns the changed control. */
    private void flashRow(View row) {
        try {
            android.graphics.drawable.Drawable background = row.getBackground();
            if (!(background instanceof GradientDrawable)) return;
            final GradientDrawable gradient = (GradientDrawable) background;
            M3Motion.mix(1f, 0f, M3Motion.EFFECTS_SLOW, SURFACE, SURFACE_HIGH,
                    gradient::setColor).start();
        } catch (Throwable ignored) { }
    }

    private void springPress(final View view, float target, M3Motion.Spec spec) {
        M3Motion.Animator running = pressAnimations.get(view);
        float from = view.getScaleX();
        float velocity = 0f;
        if (running != null) {
            if (running.isRunning()) velocity = running.velocity();
            running.cancel();
        }
        M3Motion.Animator animator = M3Motion.animate(from, target, spec, velocity, value -> {
            view.setScaleX(value);
            view.setScaleY(value);
        });
        pressAnimations.put(view, animator);
        animator.start();
    }

    private boolean isScopeActive(String prefix) {
        long nowBoot = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime();
        long seenBoot = prefs.getLong(prefix + "_boot_marker_ms", 0L);
        long seen = prefs.getLong(prefix + "_last_seen_wall", 0L);
        return seen > 0L && seenBoot > 0L && Math.abs(nowBoot - seenBoot) <= 120000L;
    }

    private void activationPage() {
        boolean systemUi = isScopeActive("systemui");
        boolean launcher = isScopeActive("launcher");
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER);
        hero.setPadding(dp(22), dp(26), dp(22), dp(26));
        hero.setBackground(round(SURFACE_LOW, 28));
        TextView state = new TextView(this);
        state.setText(systemUi ? "已激活" : "未激活");
        state.setTextSize(30);
        state.setTypeface(null, Typeface.BOLD);
        state.setTextColor(systemUi ? 0xff2e7d32 : 0xffb3261e);
        state.setGravity(Gravity.CENTER);
        hero.addView(state, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(-1, -2);
        heroLp.bottomMargin = dp(14);
        content.addView(hero, heroLp);
        activationStatusRow("SystemUI", systemUi);
        activationStatusRow("Launcher", launcher);
        title("设备信息");
        card("设备型号", Build.MANUFACTURER + " " + Build.MODEL);
        card("Android 版本", "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        card("系统版本", Build.DISPLAY == null || Build.DISPLAY.isEmpty() ? "未提供" : Build.DISPLAY);
        card("处理器架构", android.os.Build.SUPPORTED_ABIS.length == 0 ? "未知" : android.os.Build.SUPPORTED_ABIS[0]);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        card("屏幕分辨率", dm.widthPixels + " × " + dm.heightPixels + " px · " + String.format(java.util.Locale.getDefault(), "%.2f", dm.density) + " 倍密度");
    }

    private void activationStatusRow(String name, boolean active) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(18), dp(20), dp(18));
        row.setBackground(roundOutlined(SURFACE, 22));
        TextView label = new TextView(this);
        label.setText(name);
        label.setTextColor(ON_SURFACE);
        label.setTextSize(16);
        label.setTypeface(null, Typeface.BOLD);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView status = new TextView(this);
        status.setText(active ? "已激活" : "未激活");
        status.setTextColor(active ? 0xff2e7d32 : 0xffb3261e);
        status.setTextSize(14);
        status.setTypeface(null, Typeface.BOLD);
        row.addView(status);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        content.addView(row, lp);
    }

    private void restartProcess(String packageName, String label) {
        Toast.makeText(this, "正在请求 Root 重启" + label + "…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "kill $(pidof " + packageName + ")"});
                int code = p.waitFor();
                runOnUiThread(() -> Toast.makeText(this,
                        code == 0 ? "已发送重启命令；等待" + label + "自动启动" : "重启失败，请确认 Root 授权及 su 可用",
                        Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this, "无法执行 Root 命令，请检查 Magisk 授权", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void settingsPage() {
        if (settingsSection < 0) {
            title("Water · 功能中心");
            TextView hint = new TextView(this);
            hint.setText("选择功能分类 · 大图标卡片布局");
            hint.setTextSize(13);
            hint.setTextColor(MUTED);
            hint.setPadding(dp(8), 0, 0, dp(14));
            content.addView(hint);

            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(2);
            grid.setUseDefaultMargins(false);
            int tileSize = dp(158);
            categoryCard(grid, tileSize, "锁屏与指纹", "锁屏视觉、快捷磁贴与指纹反馈", "fingerprint", 0);
            categoryCard(grid, tileSize, "桌面设置", "重构桌面入场动画与曲线控制", "apps", 1);
            categoryCard(grid, tileSize, "视觉外观", "位置、尺寸与透明度", "palette", 2);
            categoryCard(grid, tileSize, "安全保护", "异常保护与状态检查", "shield", 3);
            categoryCard(grid, tileSize, "快捷磁贴与通知", "基础尺寸微调与通知卡片", "tune", 4);
            categoryCard(grid, tileSize, "手势侧边栏", "边缘返回手势呼出最近应用侧栏", "apps", 5);
            categoryCard(grid, tileSize, "状态栏时钟", "时钟背景与颜色", "status", 7);
            categoryCard(grid, tileSize, "状态栏图标染色", "信号 / WiFi / 电量 / 通知图标改色，可按电量动态渐变", "palette", 12);
            categoryCard(grid, tileSize, "假 5G / NR 标识", "把 LTE / 4G 伪装成 5G 或 NR，可单独上色", "signal", 13);
            categoryCard(grid, tileSize, "Water Super Island", "媒体动态胶囊与播放控制", "music", 9);
            categoryCard(grid, tileSize, "运行日志", "查看、复制、分享模块判定记录", "info", 10);
            content.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            title("重启操作");
            actionCard("重启桌面作用域", "重新启动 crDroid Launcher 进程，使桌面作用域重新加载（com.android.launcher3）", () -> restartProcess("com.android.launcher3", "桌面作用域"));
            actionCard("重启 SystemUI", "重新启动系统界面（com.android.systemui）", () -> restartProcess("com.android.systemui", "SystemUI"));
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
        pressable(backButton);
        back.addView(backButton);
        content.addView(back);
        switch (settingsSection) {
            case 0:
                title("锁屏与指纹");
                lockScreenSettings();
                fingerprintSettings();
                animationSettings();
                break;
            case 1:
                title("桌面设置");
                desktopSettings();
                break;
            case 2:
                title("视觉外观");
                appearanceSettings();
                break;
            case 3:
                title("安全保护");
                protectionSettings();
                break;
            case 4:
                title("控制中心与通知中心");
                systemUiCustomizationSettings();
                break;
            case 7:
                statusClockSettings();
                break;
            case 12:
                statusBarIconTintSettings();
                break;
            case 13:
                fakeNrSettings();
                break;
            case 9:
                superIslandSettings();
                break;
            case 10:
                logCenter();
                break;
            case 5:
                title("手势侧边栏");
                toggle("启用手势侧边栏", "从屏幕左右边缘向内滑并保持呼出；手指仍在侧栏范围内松手才打开应用，移出范围后松手则关闭", "sidebar_enabled", false);
                seek("触发等待时间", "sidebar_hold_ms", 250, 1000, 380, " ms");
                seek("主侧栏显示应用数", "sidebar_visible_apps", 3, 8, 5, " 个");
                seek("侧栏整体大小", "sidebar_size_percent", 70, 130, 100, "%");
                card("手势与外观", "可调整侧栏整体大小（70%–130%），宽度、图标、行高、间距与圆角会同步缩放。默认 100%。呼出后松手在空白区域不会关闭；点击应用才会打开，点击底部四宫格图标进入其他应用。");
                card("其他应用", "点击侧栏底部四宫格打开九宫格，主侧栏会保留在左侧；再次点击四宫格只关闭九宫格。九宫格每页九个应用，支持上下滑动翻页。");
                card("应用列表与排序", "显示设备上可启动的其他应用。排序为：后台应用 → 点击次数较多的应用 → 有通知的应用 → 普通应用。通知状态只在侧栏打开时读取一次，不进行高频检测。");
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
        box.setPadding(dp(10), dp(12), dp(10), dp(10));
        box.setBackground(round(SURFACE_LOW, 24));
        box.setElevation(dp(1));

        IconView icon = new IconView(this, symbol, PRIMARY);
        icon.setBackground(round(PRIMARY_CONTAINER, 24));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(76), dp(76));
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        iconLp.bottomMargin = dp(10);
        box.addView(icon, iconLp);

        TextView heading = new TextView(this);
        heading.setText(name);
        heading.setTextSize(16);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(ON_SURFACE);
        heading.setGravity(Gravity.CENTER);
        box.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        TextView summary = new TextView(this);
        summary.setText(description);
        summary.setTextSize(12);
        summary.setTextColor(MUTED);
        summary.setGravity(Gravity.CENTER);
        summary.setMaxLines(2);
        summary.setPadding(0, dp(4), 0, 0);
        box.addView(summary, new LinearLayout.LayoutParams(-1, -2));

        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = tileSize;
        lp.setMargins(dp(5), dp(5), dp(5), dp(7));
        grid.addView(box, lp);
        box.setOnClickListener(v -> { settingsSection = section; markPivot(box); showPage(1); });
        pressable(box);
    }

    private void bottomFingerprintSettings() {
        toggle("启用底部指纹提示", "锁屏时在屏幕底部居中显示呼吸指纹", "bottom_enabled", false);
        seek("指纹图标大小", "bottom_size", 32, 76, 48, " dp");
        seek("指纹图标透明度", "bottom_alpha", 20, 100, 72, "%");
        card("显示逻辑", "仅在 SystemUI 报告锁屏可见时显示；锁屏消失后自动淡出。它是视觉提示，不会替代系统真实指纹传感器图标。");
    }

    private void animationSettings() {
        title("反馈动画");
        card("动画参数", "采用柔和光晕、分层光环与流动光弧的解锁反馈动画。");
        seek("动画时长", "duration", 300, 1600, 720, " ms");
        choice("成功动画样式", "success_style", new String[]{"星环流光", "双层呼吸波", "极光扫描", "轻盈脉冲"}, 2);
        choice("失败动画样式", "failure_style", new String[]{"柔和光环", "双层涟漪", "流光弧线", "精致脉冲"}, 1);
        choice("动画节奏", "motion_curve", new String[]{"匀速流动", "柔和缓动", "快速收束"}, 1);
    }

    private void appearanceSettings() {
        card("视觉外观", "调整指纹反馈强度与显示位置。底部指纹提示开启时，位置与光波同步；关闭底部指纹提示后，此处只调整光波位置。");
        choice("成功动画配色", "color_theme",
                new String[]{"冰川蓝紫", "极光青绿", "薰衣草紫", "落日橙粉", "纯净白蓝"}, 0);
        seek("光晕强度", "glow", 0, 100, 65, "%");
        seek("提示文字大小", "text_size", 8, 16, 10, " sp");
    }

    private void protectionSettings() {
        safetyWarningCard();
        toggle("不再显示安全警告", "勾选后，打开 Water 时不再弹出启动安全警告；仍可在本页面查看警告内容", "dismiss_startup_safety_warning", false);
        toggle("SystemUI 崩溃保护", "短时间内连续检测到 SystemUI 重启时，自动禁用特效 Hook", "auto_disable", false);
        actionCard("解除自动禁用", "清除保护状态并允许重新加载特效", () -> { prefs.edit().putBoolean("auto_disabled", false).putInt("rapid_restart_count", 0).putLong("last_systemui_start_elapsed", 0L).putLong("restart_boot_marker_ms", 0L).apply(); OxygenApplication.syncPreferences(this); Toast.makeText(this, "已解除自动禁用；请重启 SystemUI 后生效", Toast.LENGTH_LONG).show(); });
        card("保护说明", "保护功能默认关闭。开启后依据短时间内 SystemUI 重启次数判断异常循环，并非读取系统崩溃原因。");
        card("安全边界", "Water 只负责视觉反馈，不修改指纹认证结果、不绕过锁屏认证，也不读取或导出指纹数据。");
    }

    private void safetyWarningCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(65, 12, 16));
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), Color.rgb(220, 55, 65));
        box.setBackground(bg);
        box.setElevation(dp(2));

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView mark = new TextView(this);
        mark.setText("❗");
        mark.setTextSize(22);
        mark.setTextColor(Color.RED);
        TextView title = new TextView(this);
        title.setText("安全警告");
        title.setTextColor(Color.rgb(255, 92, 100));
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setPadding(dp(8), 0, 0, 0);
        heading.addView(mark);
        heading.addView(title);
        TextView body = new TextView(this);
        body.setText("该模块修改了SystemUI，launcher，若您使用了其他模块修改这些应用，可能会导致系统崩溃，甚至设备变砖，就算您单独使用这个模块，也有可能导致设备损坏的风险，使用即代表您愿意承担该模块带来的一切后果，若您不同意，请立即退出并卸载模块");
        body.setTextColor(Color.rgb(255, 125, 130));
        body.setTextSize(13);
        body.setLineSpacing(dp(3), 1.0f);
        body.setPadding(0, dp(10), 0, 0);
        box.addView(heading);
        box.addView(body);
        addBox(box);
    }

    private void importClockFont(Uri uri) {
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) { }
        try {
            grantUriPermission("com.android.systemui", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            prefs.edit().putString("hyper_clock_font_uri", uri.toString()).apply();
            OxygenApplication.syncPreferences(this);
            Toast.makeText(this, "字体已导入；若 SystemUI 尚未刷新，请重启一次 SystemUI", Toast.LENGTH_LONG).show();
        } catch (Throwable error) {
            Toast.makeText(this, "字体授权失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void signatureSetting() {
        LinearLayout box = settingBox();
        TextView heading = new TextView(this);
        heading.setText("杂志签名文字");
        heading.setTextColor(ON_SURFACE);
        heading.setTextSize(15);
        TextView value = new TextView(this);
        String current = prefs.getString("hyper_clock_signature", "");
        value.setText(current.isEmpty() ? "未设置 · 点击编辑" : current);
        value.setTextColor(MUTED);
        value.setTextSize(12);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(heading);
        box.addView(value);
        pressable(box);
        box.setOnClickListener(v -> {
            EditText input = new EditText(this);
            input.setSingleLine(false);
            input.setMaxLines(2);
            input.setHint("输入短签名或一句话");
            input.setText(prefs.getString("hyper_clock_signature", ""));
            new M3DialogBuilder().setTitle("杂志签名")
                    .setView(input).setNegativeButton("取消", null)
                    .setNeutralButton("清除", (d, w) -> {
                        prefs.edit().putString("hyper_clock_signature", "").apply();
                        OxygenApplication.syncPreferences(this);
                        showPage(1);
                    }).setPositiveButton("保存", (d, w) -> {
                        String text = input.getText().toString().trim();
                        if (text.length() > 48) text = text.substring(0, 48);
                        prefs.edit().putString("hyper_clock_signature", text).apply();
                        OxygenApplication.syncPreferences(this);
                        showPage(1);
                    }).show();
        });
        addBox(box);
    }

    private void chooseClockFont() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_CLOCK_FONT);
    }

    private JSONArray readWidgetLayout() {
        try { return new JSONArray(prefs.getString("lockscreen_widget_layout", "[]")); }
        catch (Throwable ignored) { return new JSONArray(); }
    }

    private void saveWidgetLayout(JSONArray array) {
        prefs.edit().putString("lockscreen_widget_layout", array.toString()).apply();
        OxygenApplication.syncPreferences(this);
    }

    /** Layout currently bound to the on-screen preview, shared with the nudge pad. */
    private JSONArray currentWidgetLayout;

    /**
     * D-pad for fine positioning. A 0.5% step is roughly 5px on a 1080p screen, so
     * the widget coordinates must stay fractional (optDouble) all the way through
     * the renderer. Press-and-hold repeats every 90ms after a short delay.
     */
    /** Mirrors LockscreenWidgetComposer.stripDarkBackground(): a neutral dark plate
     *  is exactly the "black background" the switch removes; coloured ones stay. */
    private static boolean isDarkPanel(int bg){
        if(bg==Color.TRANSPARENT||Color.alpha(bg)==0)return true;
        int r=Color.red(bg),g=Color.green(bg),b=Color.blue(bg);
        return Math.abs(r-g)<=26&&Math.abs(g-b)<=26&&Math.abs(r-b)<=26
                &&Math.max(r,Math.max(g,b))<=110;
    }

    private void addNudgePad(JSONArray array, WidgetPreviewView preview) {
        final double[] step = {1.0};
        final int[] target = {0};
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(dp(14), dp(10), dp(14), dp(12));
        pad.setBackground(roundOutlined(SURFACE, 20));

        TextView caption = new TextView(this);
        caption.setText("方向键 · 精细位置微调");
        caption.setTextColor(ON_SURFACE); caption.setTextSize(14);
        pad.addView(caption);

        TextView readout = new TextView(this);
        readout.setTextColor(MUTED); readout.setTextSize(12);
        readout.setPadding(0, dp(4), 0, dp(8));
        pad.addView(readout);

        // Step selector: 0.5 / 1 / 2 / 5 percent, one tap to switch.
        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.HORIZONTAL);
        final double[] values = {0.5, 1.0, 2.0, 5.0};
        final TextView[] stepViews = new TextView[values.length];
        for (int i = 0; i < values.length; i++) {
            final double v = values[i];
            TextView s = new TextView(this);
            s.setText((v == 0.5 ? "0.5" : (int) v) + "%");
            s.setTextSize(13); s.setGravity(Gravity.CENTER);
            s.setPadding(dp(6), dp(8), dp(6), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            steps.addView(s, lp);
            stepViews[i] = s;
            s.setOnClickListener(x -> {
                step[0] = v;
                for (int j = 0; j < stepViews.length; j++) {
                    stepViews[j].setBackground(roundOutlined(
                            values[j] == v ? PRIMARY : SURFACE_HIGH, 14));
                    stepViews[j].setTextColor(values[j] == v ? Color.WHITE : ON_SURFACE);
                }
                refreshNudgeReadout(array, target[0], readout);
            });
            pressable(s);
        }
        steps.post(() -> {
            stepViews[1].setBackground(roundOutlined(PRIMARY, 14));
            stepViews[1].setTextColor(Color.WHITE);
            for (int j = 0; j < stepViews.length; j++) {
                if (j != 1) {
                    stepViews[j].setBackground(roundOutlined(SURFACE_HIGH, 14));
                    stepViews[j].setTextColor(ON_SURFACE);
                }
            }
            refreshNudgeReadout(array, target[0], readout);
        });
        pad.addView(steps);

        // Widget picker: which item the D-pad moves.
        TextView picker = new TextView(this);
        picker.setTextColor(PRIMARY); picker.setTextSize(13);
        picker.setPadding(0, dp(10), 0, dp(6));
        pad.addView(picker);
        picker.setOnClickListener(v -> {
            if (array.length() == 0) {
                Toast.makeText(this, "请先添加一个控件", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] names = new String[array.length()];
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                names[i] = (i + 1) + " · " + (o == null ? "?" : o.optString("type", "?"));
            }
            new M3DialogBuilder().setTitle("选择要微调的控件").setItems(names, (d, w) -> {
                target[0] = w;
                preview.selectForNudge(w);
                refreshNudgeReadout(array, target[0], readout);
                refreshNudgePicker(array, target[0], picker);
            }).show();
        });
        pressable(picker);
        picker.post(() -> refreshNudgePicker(array, target[0], picker));
        // Tapping a widget on the canvas also becomes the D-pad target.
        preview.selectionListener = () -> {
            int picked = preview.nudgeSelection();
            if (picked >= 0 && picked < array.length()) {
                target[0] = picked;
                refreshNudgeReadout(array, target[0], readout);
                refreshNudgePicker(array, target[0], picker);
            }
        };

        // Cross layout: up on top, left / readout / right in the middle, down below.
        LinearLayout upRow = new LinearLayout(this);
        upRow.setGravity(Gravity.CENTER);
        pad.addView(upRow);
        LinearLayout midRow = new LinearLayout(this);
        midRow.setGravity(Gravity.CENTER);
        pad.addView(midRow);
        LinearLayout downRow = new LinearLayout(this);
        downRow.setGravity(Gravity.CENTER);
        pad.addView(downRow);

        TextView up = nudgeKey("↑", pad);
        TextView left = nudgeKey("←", pad);
        TextView right = nudgeKey("→", pad);
        TextView down = nudgeKey("↓", pad);
        upRow.addView(up, new LinearLayout.LayoutParams(dp(76), dp(52)));
        midRow.addView(left, new LinearLayout.LayoutParams(dp(76), dp(52)));
        TextView center = new TextView(this);
        center.setText("·"); center.setGravity(Gravity.CENTER);
        center.setTextColor(MUTED); center.setTextSize(20);
        midRow.addView(center, new LinearLayout.LayoutParams(dp(76), dp(52)));
        midRow.addView(right, new LinearLayout.LayoutParams(dp(76), dp(52)));
        downRow.addView(down, new LinearLayout.LayoutParams(dp(76), dp(52)));

        // 2.4.20: moving only refreshes the canvas. Saving is deferred until the
        // finger is lifted, so a long press at 90ms does not hammer SharedPreferences.
        Runnable changed = () -> {
            preview.invalidate();
            refreshNudgeReadout(array, target[0], readout);
        };
        Runnable commit = () -> saveWidgetLayout(array);
        bindNudge(up, array, target, 0, -1, step, changed, commit);
        bindNudge(down, array, target, 0, 1, step, changed, commit);
        bindNudge(left, array, target, -1, 0, step, changed, commit);
        bindNudge(right, array, target, 1, 0, step, changed, commit);

        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(-1, -2);
        padLp.bottomMargin = dp(12);
        content.addView(pad, padLp);
    }

    private TextView nudgeKey(String label, View parent) {
        TextView key = new TextView(this);
        key.setText(label); key.setTextSize(20); key.setGravity(Gravity.CENTER);
        key.setTextColor(PRIMARY);
        key.setBackground(roundOutlined(SURFACE_HIGH, 14));
        return key;
    }

    /**
     * 2.4.20: ONE touch listener owns both the press feedback and the movement.
     * The old code called pressable(key) at the end, which set a second
     * OnTouchListener and silently discarded this one - the D-pad looked alive
     * (it even played a spring animation) but never moved a widget.
     */
    private void bindNudge(TextView key, JSONArray array, int[] target,
                           int dx, int dy, double[] step, Runnable changed,
                           Runnable commit) {
        key.setClickable(true);
        final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable[] repeat = new Runnable[1];
        final boolean[] held = {false};
        final boolean[] dirty = {false};
        final Runnable move = () -> {
            JSONObject o = array.optJSONObject(target[0]);
            if (o == null) return;
            try {
                double w = o.optDouble("w", 84), h = o.optDouble("h", 16);
                double nx = o.optDouble("x", 8) + dx * step[0];
                double ny = o.optDouble("y", 8) + dy * step[0];
                // Round to the step grid so 0.5% steps never accumulate float dust.
                nx = Math.round(nx * 2.0) / 2.0;
                ny = Math.round(ny * 2.0) / 2.0;
                o.put("x", Math.max(0.0, Math.min(100.0 - w, nx)));
                o.put("y", Math.max(0.0, Math.min(100.0 - h, ny)));
                dirty[0] = true;
                changed.run();
            } catch (Throwable ignored) { }
        };
        repeat[0] = () -> {
            if (!held[0]) return;
            move.run();
            handler.postDelayed(repeat[0], 90L);
        };
        key.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (array.length() == 0) {
                        Toast.makeText(this, "请先添加一个控件", Toast.LENGTH_SHORT).show();
                        return true;
                    }
                    held[0] = true;
                    dirty[0] = false;
                    springPress(v, 0.96f, M3Motion.PRESS_DOWN);
                    move.run();
                    handler.postDelayed(repeat[0], 320L);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    held[0] = false;
                    springPress(v, 1f, M3Motion.BOUNCY);
                    handler.removeCallbacks(repeat[0]);
                    // Long press only writes once, on release; a single tap still
                    // saves immediately so locking the screen shows the new spot.
                    if (dirty[0]) {
                        dirty[0] = false;
                        commit.run();
                    }
                    v.performClick();
                    return true;
                default: return false;
            }
        });
    }

    private void refreshNudgeReadout(JSONArray array, int index, TextView readout) {
        JSONObject o = array.optJSONObject(index);
        if (o == null) {
            readout.setText("当前：未选择控件");
            return;
        }
        readout.setText("当前：第 " + (index + 1) + " 个 · "
                + o.optString("type", "?") + " · X "
                + fmtPct(o.optDouble("x", 8)) + "%  Y "
                + fmtPct(o.optDouble("y", 8)) + "%");
    }

    private void refreshNudgePicker(JSONArray array, int index, TextView picker) {
        JSONObject o = array.optJSONObject(index);
        picker.setText("▸ 微调目标：" + (o == null ? "无控件"
                : "第 " + (index + 1) + " 个 · " + o.optString("type", "?")) + "（点击切换）");
    }

    private String fmtPct(double v) {
        if (Math.abs(v - Math.round(v)) < 0.001) return String.valueOf((long) Math.round(v));
        return String.valueOf(Math.round(v * 10.0) / 10.0);
    }

    private void customWidgetSettings() {
        title("锁屏编辑器");
        toggle("启用自定义锁屏控件", "启用后显示自定义布局", "lockscreen_widgets_enabled", false);
        toggle("隐藏系统原生锁屏时钟", "只隐藏系统时钟组件，不影响锁屏验证；关闭后恢复", "lockscreen_hide_native_clock", false);
        toggle("图案 / PIN 解锁页隐藏小部件", "开启后进入图案、PIN、密码解锁页面时自动隐藏小部件，返回锁屏时钟页恢复；关闭则在解锁页也照常显示", "lockscreen_hide_on_bouncer", true);
        toggle("锁屏小部件淡入淡出", "开启后小部件出现时柔和淡入、进入图案解锁页或关闭功能时淡出，不再瞬间闪现；解锁仍然立即隐藏，不会在桌面残留", "lockscreen_fade_enabled", true);
        seek("淡入淡出时长", "lockscreen_fade_duration", 60, 1600, 280, " ms");
        toggle("隐藏小部件黑色底板", "开启后，锁屏小部件不再绘制默认的半透明黑色底板（包括各套样式预设自带的深色底板），文字与图形直接透明叠在锁屏壁纸上；已经单独设置成蓝色、红色、白色等彩色背景的控件会保留原样。关闭即恢复原有底板，默认关闭", "lockscreen_widget_no_background", false);
        toggle("小部件白色高光描边", "开启后给小部件加一圈白色高光描边（外圈柔光 + 内圈亮线），配合「隐藏小部件黑色底板」使用，让透明控件在壁纸上更清晰；也可单独开启。描边画在控件最上层，不会被底板盖住", "lockscreen_widget_outline", false);
        seek("高光强度", "lockscreen_widget_outline_alpha", 0, 100, 70, "%");
        seek("描边粗细", "lockscreen_widget_outline_width", 1, 12, 2, " dp");
        card("可视化预览", "在上方预览中直接拖动控件调整位置；点选控件后可编辑属性。下方方向键可按 0.5% 步长精细微调位置，长按可连续移动。预览为排版示意。控件只在锁屏界面显示；通知栏、控制中心和其他界面不会显示。");
        JSONArray array=readWidgetLayout();
        WidgetPreviewView preview=new WidgetPreviewView(this,array);
        currentWidgetLayout=array;
        LinearLayout.LayoutParams previewLp=new LinearLayout.LayoutParams(-1,-2); previewLp.bottomMargin=dp(8);
        content.addView(preview,previewLp);
        addNudgePad(array, preview);
        actionCard("＋ 添加控件", "数字/模拟时钟、日期、日历、天气、电量条、圆环、胶囊、周历、问候语、今日进度、引言、音乐卡、分隔线，每类都有多套样式", () -> {
            String[] names={"数字时钟","模拟时钟","日期","日历卡片","天气卡片（手动文字）","电量条",
                    "文字 / 签名","胶囊 / 标签","装饰圆环","一周日历","时段问候语","今日进度条",
                    "引言卡片","音乐卡片","装饰分隔线","下次闹钟","纪念日倒计时","实时网速",
                    "高版本大时钟","指纹图标"};
            String[] types={"clock","analog","date","calendar","weather","battery","text","pill","ring",
                    "week","greeting","dayprogress","quote","music","divider","nextalarm","countdown","netspeed",
                    "clock_big","fingerprint"};
            new M3DialogBuilder().setTitle("选择控件类别").setItems(names,(d,which)->{
                JSONObject item=new JSONObject(); String type=types[which];
                try {
                    if("clock_big".equals(type)) type="clock";
                    item.put("type",type);
                    item.put("text","text".equals(type)?"Your signature":"pill".equals(type)?"快捷标签":
                            "weather".equals(type)?"天气":"music".equals(type)?"Not Playing":
                            "quote".equals(type)?"Stay hungry, stay foolish.":
                            "countdown".equals(type)?"2027-01-01":"");
                    item.put("x",8); item.put("y",8+readWidgetLayout().length()*9);
                    boolean round="analog".equals(type)||"ring".equals(type);
                    boolean wide="calendar".equals(type)||"weather".equals(type)||"battery".equals(type)
                            ||"week".equals(type)||"dayprogress".equals(type)||"quote".equals(type)
                            ||"music".equals(type)||"divider".equals(type)||"greeting".equals(type)
                            ||"nextalarm".equals(type)||"countdown".equals(type)||"netspeed".equals(type);
                    item.put("w",round?26:wide?52:84); item.put("h",round?26:"divider".equals(type)?6:18);
                    item.put("size","clock".equals(type)?48:18); item.put("color","#FFFFFFFF");
                    item.put("background",(round||"divider".equals(type))?"#00000000":"#66333333");
                    item.put("alpha",100); item.put("radius",18); item.put("style",0);
                    showWidgetPresets(item,()->{ JSONArray current=readWidgetLayout(); current.put(item); saveWidgetLayout(current); showPage(1); });
                } catch(Throwable error){Toast.makeText(this,"创建控件失败",Toast.LENGTH_SHORT).show();}
            }).show();
        });
        actionCard("⧉ 复制当前微调目标", "把方向键当前选中的控件复制一份并排在下方", () -> {
            int sel=preview.nudgeSelection();
            if(sel<0||sel>=array.length()){Toast.makeText(this,"请先在预览中点选一个控件",Toast.LENGTH_SHORT).show();return;}
            try{
                JSONObject copy=new JSONObject(array.optJSONObject(sel).toString());
                copy.put("y",(double)Math.min(100-copy.optDouble("h",16),copy.optDouble("y",8)+copy.optDouble("h",16)+2));
                array.put(copy);saveWidgetLayout(array);showPage(1);
            }catch(Throwable e){Toast.makeText(this,"复制失败",Toast.LENGTH_SHORT).show();}
        });
        actionCard("↔↕ 居中到画布中央", "把当前选中的控件在水平与垂直方向同时居中", () -> {
            int sel=preview.nudgeSelection();
            if(sel<0||sel>=array.length()){Toast.makeText(this,"请先在预览中点选一个控件",Toast.LENGTH_SHORT).show();return;}
            try{
                JSONObject o=array.optJSONObject(sel);
                o.put("x",(double)Math.max(0,(100-o.optDouble("w",84))/2));
                o.put("y",(double)Math.max(0,(100-o.optDouble("h",16))/2));
                saveWidgetLayout(array);showPage(1);
            }catch(Throwable e){Toast.makeText(this,"居中失败",Toast.LENGTH_SHORT).show();}
        });
        actionCard("▤ 一键等距分布", "把所有控件按数量在垂直方向等距排开", () -> {
            try{
                int n=array.length();if(n==0){Toast.makeText(this,"还没有控件",Toast.LENGTH_SHORT).show();return;}
                double step=100.0/Math.max(1,n);
                for(int k=0;k<n;k++){JSONObject o=array.optJSONObject(k);if(o!=null)
                    o.put("y",(double)Math.max(0,Math.min(100-o.optDouble("h",16),k*step)));}
                saveWidgetLayout(array);showPage(1);
            }catch(Throwable e){Toast.makeText(this,"分布失败",Toast.LENGTH_SHORT).show();}
        });
        actionCard("⌗ 对齐到网格", "把所有控件的位置吸附到 2% 网格，快速对齐", () -> {
            try{
                for(int k=0;k<array.length();k++){JSONObject o=array.optJSONObject(k);if(o==null)continue;
                    o.put("x",(double)(Math.round(o.optDouble("x",8)/2)*2));
                    o.put("y",(double)(Math.round(o.optDouble("y",8)/2)*2));}
                saveWidgetLayout(array);showPage(1);
            }catch(Throwable e){Toast.makeText(this,"对齐失败",Toast.LENGTH_SHORT).show();}
        });
        actionCard("⊞ 精确输入坐标尺寸", "直接输入 X / Y / W / H 百分比，带 0~100 校验，不用一格一格按方向键", () -> {
            int sel = preview.nudgeSelection();
            if (sel < 0 || sel >= array.length()) { Toast.makeText(this, "请先在预览中点选一个控件", Toast.LENGTH_SHORT).show(); return; }
            showWidgetGeometryDialog(array, sel, preview);
        });
        actionCard("⇅ 调整控件层级", "把选中的控件上移 / 下移一层，解决两个控件重叠时谁盖住谁", () -> {
            int sel = preview.nudgeSelection();
            if (sel < 0 || sel >= array.length()) { Toast.makeText(this, "请先在预览中点选一个控件", Toast.LENGTH_SHORT).show(); return; }
            String[] options = {"上移一层（更靠上）", "下移一层（更靠下）"};
            new M3DialogBuilder().setTitle("调整控件层级").setItems(options, (d, w) ->
                    moveWidgetLayer(array, sel, w == 0 ? 1 : -1)).show();
        });
        actionCard("⧉ 复制布局 JSON", "把当前所有控件复制成文本，方便备份或发给别人", () -> copyWidgetLayout(array));
        actionCard("⇩ 从剪贴板导入布局", "粘贴之前复制的布局 JSON，覆盖当前布局", this::pasteWidgetLayout);
        actionCard("★ 一键套用截图预设", "高版本超大双行时钟（灰白小时 / 粉紫分钟）+ 顶部日期 + 指纹图标，一键还原截图同款", this::applyScreenshotPreset);
        actionCard("✦ 恢复示例布局", "一键放回时钟 / 日期 / 电量条三个控件，快速重新开始", this::restoreSampleWidgetLayout);
        actionCard("✕ 清空所有控件", "删除当前布局里的全部控件（先复制布局 JSON 即可随时恢复）", this::clearWidgetLayout);
        for(int i=0;i<array.length();i++){
            JSONObject item=array.optJSONObject(i); if(item==null)continue; final int index=i; final JSONObject selected=item;
            String type=item.optString("type","text");
            actionCard(type+" · "+item.optString("text",""),"预设 "+item.optInt("style",0)+" · 位置 "+fmtPct(item.optDouble("x",0))+"% / "+fmtPct(item.optDouble("y",0))+"% · 点击编辑",()->editWidget(index,selected));
        }
        card("控件说明", "预设优先使用 Android 系统自带字体族与字重组合，搭配不同排版；不直接搬运其他 ROM 的专有资源。胶囊是视觉控件，不会执行锁屏快捷操作。");
        lockscreenSelfCheck();
    }

    /** 2.4.20: type exact percentages instead of tapping a D-pad dozens of times. */
    private void showWidgetGeometryDialog(JSONArray array, int sel, WidgetPreviewView preview) {
        JSONObject o = array.optJSONObject(sel);
        if (o == null) { Toast.makeText(this, "请先在预览中点选一个控件", Toast.LENGTH_SHORT).show(); return; }
        String[] labels = {"X 横向位置 %", "Y 纵向位置 %", "W 宽度 %", "H 高度 %"};
        String[] keys = {"x", "y", "w", "h"};
        double[] defaults = {8, 8, 84, 16};
        final EditText[] fields = new EditText[4];
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), dp(4));
        for (int i = 0; i < 4; i++) {
            TextView label = new TextView(this);
            label.setText(labels[i]); label.setTextColor(MUTED); label.setTextSize(12);
            form.addView(label);
            EditText field = new EditText(this);
            field.setSingleLine(true);
            field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                    | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
            field.setText(fmtPct(o.optDouble(keys[i], defaults[i])));
            field.setTextColor(ON_SURFACE);
            form.addView(field);
            fields[i] = field;
        }
        new M3DialogBuilder().setTitle("精确输入坐标与尺寸").setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", (d, w) -> {
                    try {
                        double[] v = new double[4];
                        for (int i = 0; i < 4; i++) {
                            v[i] = Double.parseDouble(fields[i].getText().toString().trim());
                            if (v[i] < 0 || v[i] > 100) throw new NumberFormatException("range");
                        }
                        if (v[2] <= 0 || v[3] <= 0) throw new NumberFormatException("size");
                        o.put("x", Math.max(0.0, Math.min(100.0 - v[2], v[0])));
                        o.put("y", Math.max(0.0, Math.min(100.0 - v[3], v[1])));
                        o.put("w", v[2]);
                        o.put("h", v[3]);
                        saveWidgetLayout(array);
                        preview.invalidate();
                        Toast.makeText(this, "已应用", Toast.LENGTH_SHORT).show();
                    } catch (Throwable error) {
                        Toast.makeText(this, "请输入 0~100 的数字，宽高要大于 0", Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    /** 2.4.20: JSONArray order is the draw order; swap neighbours in place. */
    private void moveWidgetLayer(JSONArray array, int sel, int dir) {
        int other = sel + dir;
        if (sel < 0 || other < 0 || other >= array.length()) {
            Toast.makeText(this, dir > 0 ? "已经是最顶层" : "已经是最底层", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Object a = array.get(sel), b = array.get(other);
            array.put(sel, b);
            array.put(other, a);
            saveWidgetLayout(array);
            showPage(1);
        } catch (Throwable error) {
            Toast.makeText(this, "调整层级失败", Toast.LENGTH_SHORT).show();
        }
    }

    /** 2.4.20: share / back up a layout as plain text, no file picker needed. */
    private void copyWidgetLayout(JSONArray array) {
        try {
            android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("剪贴板不可用");
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                    "Water 锁屏小部件布局", array.toString()));
            Toast.makeText(this, "布局 JSON 已复制（" + array.length() + " 个控件）", Toast.LENGTH_SHORT).show();
        } catch (Throwable error) {
            Toast.makeText(this, "复制失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void pasteWidgetLayout() {
        try {
            android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (clipboard == null || clipboard.getPrimaryClip() == null
                    || clipboard.getPrimaryClip().getItemCount() == 0)
                throw new IllegalStateException("剪贴板里没有内容");
            CharSequence text = clipboard.getPrimaryClip().getItemAt(0).getText();
            if (text == null) throw new IllegalStateException("剪贴板里没有文本");
            JSONArray parsed = new JSONArray(text.toString().trim());
            for (int i = 0; i < parsed.length(); i++) {
                if (parsed.optJSONObject(i) == null)
                    throw new IllegalArgumentException("第 " + (i + 1) + " 项不是控件对象");
            }
            saveWidgetLayout(parsed);
            showPage(1);
            Toast.makeText(this, "已导入 " + parsed.length() + " 个控件", Toast.LENGTH_SHORT).show();
        } catch (Throwable error) {
            Toast.makeText(this, "导入失败：请确认剪贴板里是布局 JSON", Toast.LENGTH_LONG).show();
        }
    }

    private void clearWidgetLayout() {
        new M3DialogBuilder().setTitle("清空所有控件？")
                .setMessage("这会删除当前锁屏布局里的全部控件。建议先用「复制布局 JSON」备份。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, w) -> {
                    saveWidgetLayout(new JSONArray());
                    showPage(1);
                    Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void applyScreenshotPreset() {
        new M3DialogBuilder().setTitle("套用截图预设？")
                .setMessage("将当前锁屏布局替换为：高版本超大双行时钟（上方日期）+ 指纹图标。会覆盖现有控件，建议先复制布局 JSON 备份。")
                .setNegativeButton("取消", null)
                .setPositiveButton("套用", (d, w) -> {
                    try {
                        JSONArray layout = new JSONArray();
                        JSONObject clock = new JSONObject();
                        clock.put("type", "clock"); clock.put("style", 16);
                        clock.put("text", ""); clock.put("x", 6); clock.put("y", 24);
                        clock.put("w", 88); clock.put("h", 40); clock.put("size", 72);
                        clock.put("color", "#FFFFFFFF"); clock.put("background", "#00000000");
                        clock.put("alpha", 100); clock.put("radius", 18);
                        clock.put("hourColor", "#FFD9DEE8"); clock.put("minuteColor", "#FFE39BC4");
                        clock.put("dateColor", "#FFD9DEE8"); clock.put("dateSize", 12);
                        clock.put("autoDate", true);
                        layout.put(clock);
                        JSONObject fp = new JSONObject();
                        fp.put("type", "fingerprint"); fp.put("fingerStyle", 1);
                        fp.put("text", ""); fp.put("x", 38); fp.put("y", 70);
                        fp.put("w", 24); fp.put("h", 24); fp.put("size", 36);
                        fp.put("color", "#FFD9DEE8"); fp.put("background", "#00000000");
                        fp.put("alpha", 90); fp.put("radius", 18);
                        layout.put(fp);
                        saveWidgetLayout(layout);
                        showPage(1);
                        Toast.makeText(this, "已套用截图预设（大时钟 + 指纹）", Toast.LENGTH_SHORT).show();
                    } catch (Throwable error) {
                        Toast.makeText(this, "套用失败", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private void restoreSampleWidgetLayout() {
        try {
            String[] types = {"clock", "date", "battery"};
            double[] ys = {10, 36, 60};
            double[] hs = {22, 14, 14};
            int[] sizes = {48, 18, 18};
            JSONArray sample = new JSONArray();
            for (int i = 0; i < types.length; i++) {
                JSONObject o = new JSONObject();
                o.put("type", types[i]); o.put("text", "");
                o.put("x", 8); o.put("y", ys[i]); o.put("w", 84); o.put("h", hs[i]);
                o.put("size", sizes[i]); o.put("color", "#FFFFFFFF");
                o.put("background", "#00000000"); o.put("alpha", 100);
                o.put("radius", 18); o.put("style", 0);
                sample.put(o);
            }
            saveWidgetLayout(sample);
            showPage(1);
            Toast.makeText(this, "已恢复示例布局（3 个控件）", Toast.LENGTH_SHORT).show();
        } catch (Throwable error) {
            Toast.makeText(this, "恢复示例失败", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * In-app diagnosis for "the lockscreen widget still does not appear". The module
     * records every gate it passes or fails; showing that list here means the user
     * never has to attach adb to report which step stopped.
     */
    private void lockscreenSelfCheck() {
        title("锁屏自检");
        toggle("诊断模式：忽略锁屏判定",
                "开启后只要 SystemUI 挂载了锁屏界面就强行绘制，用来区分「被判定挡住」和「绘制失败」。排查完请关闭",
                "lockscreen_force_draw", false);
        LinearLayout box = settingBox();
        box.setOrientation(LinearLayout.VERTICAL);
        TextView heading = new TextView(this);
        heading.setText("最近判定记录");
        heading.setTextColor(ON_SURFACE);
        heading.setTextSize(15);
        heading.setTypeface(null, Typeface.BOLD);
        box.addView(heading);
        TextView summary = new TextView(this);
        summary.setTextSize(12);
        summary.setTextColor(MUTED);
        summary.setPadding(0, dp(6), 0, 0);
        box.addView(summary);
        TextView log = new TextView(this);
        log.setTextSize(11);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextColor(ON_SURFACE);
        log.setPadding(0, dp(8), 0, 0);
        // Long catppuccin-style dumps scroll horizontally instead of wrapping.
        log.setHorizontallyScrolling(true);
        // Fallback when the clipboard service is unavailable: long-press to select
        // the text directly instead of relying on the copy button alone.
        log.setTextIsSelectable(true);
        box.addView(log, new LinearLayout.LayoutParams(-1, -2));
        addBox(box);
        Runnable refresh = () -> {
            // DiagProvider writes into the app's own preferences, so read those
            // first. The remote copy is only a fallback for builds where the
            // provider call could not be made.
            String text = prefs.getString("lockscreen_diag", "");
            if (text == null || text.trim().isEmpty()) {
                text = OxygenApplication.readRemoteText(this, "lockscreen_diag", "");
            }
            JSONArray layout = readWidgetLayout();
            int enabled = 0, supported = 0;
            for (int i = 0; i < layout.length(); i++) {
                JSONObject item = layout.optJSONObject(i);
                if (item == null || !item.optBoolean("enabled", true)) continue;
                enabled++;
                String type = item.optString("type", "").trim();
                if ("clock".equals(type) || "analog".equals(type) || "date".equals(type)
                        || "calendar".equals(type) || "weather".equals(type)
                        || "battery".equals(type) || "text".equals(type)
                        || "pill".equals(type) || "button".equals(type)
                        || "ring".equals(type)) supported++;
            }
            summary.setText("控件总数 " + layout.length() + " · 已启用 " + enabled
                    + " · 可绘制 " + supported
                    + " · 功能开关 " + (prefs.getBoolean("lockscreen_widgets_enabled", false) ? "开" : "关")
                    + "\n日志通道 " + ((text != null && !text.trim().isEmpty()) ? "已联通" : "尚未收到 SystemUI 写入"));
            if (text == null || text.trim().isEmpty()) {
                log.setText("（还没有记录）\n这跟锁没锁屏无关：请确认模块已激活并重启 SystemUI\n"
                        + "（或重启手机），然后锁屏一次再回来点「刷新」。\n"
                        + "也可以开启诊断模式后直接截图锁屏上的红框与记录。");
                return;
            }
            String[] lines = text.split("\n");
            int from = Math.max(0, lines.length - 24);
            StringBuilder builder = new StringBuilder();
            for (int i = from; i < lines.length; i++) {
                builder.append(lines[i]).append('\n');
            }
            log.setText(builder.toString());
        };
        refresh.run();
        actionCard("刷新自检", "重新读取模块在 SystemUI 里写下的判定记录", refresh);
        actionCard("复制诊断日志", "把状态摘要与整段记录放进剪贴板，空记录也能复制", () -> {
            String text = prefs.getString("lockscreen_diag", "");
            if (text == null || text.trim().isEmpty()) {
                text = OxygenApplication.readRemoteText(this, "lockscreen_diag", "");
            }
            String full = "Water 2.4.18 锁屏诊断\n功能开关="
                    + prefs.getBoolean("lockscreen_widgets_enabled", false)
                    + " · 诊断模式=" + prefs.getBoolean("lockscreen_force_draw", false)
                    + " · 控件数=" + readWidgetLayout().length() + "\n\n"
                    + (text == null || text.trim().isEmpty()
                    ? "（无判定记录：SystemUI 侧未写入，请确认模块已激活并重启）" : text);
            try {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                        getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (clipboard == null) throw new IllegalStateException("no clipboard service");
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        "Water 锁屏诊断", full));
                Toast.makeText(this, "已复制 " + full.length() + " 字（含状态摘要）",
                        Toast.LENGTH_SHORT).show();
            } catch (Throwable error) {
                // Never fail silently: the old button did exactly that when the
                // clipboard service returned null on some ROMs.
                Toast.makeText(this, "复制失败，请长按上方记录手动选择", Toast.LENGTH_LONG).show();
            }
        });
        actionCard("清空记录", "下次锁屏会重新开始记录", () -> {
            prefs.edit().putString("lockscreen_diag", "").apply();
            OxygenApplication.syncPreferences(this);
            refresh.run();
        });
    }

    /**
     * Dedicated log centre. The lockscreen self-check only shows the tail of the
     * ring buffer deep inside a settings sub page; this is the one place to read,
     * copy and share the whole decision log, so a problem can be reported in a tap.
     */
    private void logCenter() {
        title("运行日志");
        card("怎么用", "模块在 SystemUI 里的每一条判定都会写到这里。遇到锁屏不显示、解锁后仍在绘制、诊断模式效果不对，直接点「分享日志」发给我即可，不用截图也不用连 adb。页面每 1.5 秒自动刷新，看到的始终是最新记录。");
        LinearLayout box = settingBox();
        box.setOrientation(LinearLayout.VERTICAL);
        TextView summary = new TextView(this);
        summary.setTextSize(12);
        summary.setTextColor(MUTED);
        box.addView(summary);
        android.widget.ScrollView logScroll = new android.widget.ScrollView(this);
        TextView log = new TextView(this);
        log.setTextSize(11);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextColor(ON_SURFACE);
        log.setPadding(dp(6), dp(8), dp(6), dp(8));
        log.setHorizontallyScrolling(true);
        log.setTextIsSelectable(true);
        logScroll.addView(log, new android.widget.ScrollView.LayoutParams(-1, -2));
        box.addView(logScroll, new LinearLayout.LayoutParams(-1, dp(320)));
        addBox(box);

        Runnable render = () -> {
            String text = readDiagText();
            int lines = text.trim().isEmpty() ? 0 : text.split("\n").length;
            summary.setText("日志通道 " + (lines > 0 ? "已联通" : "尚未收到 SystemUI 写入")
                    + " · 共 " + lines + " 条"
                    + "\n功能开关 " + (prefs.getBoolean("lockscreen_widgets_enabled", false) ? "开" : "关")
                    + " · 诊断模式 " + (prefs.getBoolean("lockscreen_force_draw", false) ? "开" : "关"));
            log.setText(lines == 0
                    ? "（还没有记录）\n请确认模块已激活并重启 SystemUI / 手机，然后锁屏一次再回来刷新。\n也可以开启诊断模式后直接截图锁屏上的红框。"
                    : text);
        };
        render.run();
        // One repeating chain only; it stops itself as soon as the page is left.
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (!log.isAttachedToWindow()) return;
            render.run();
            log.postDelayed(tick[0], 1500L);
        };
        log.postDelayed(tick[0], 1500L);

        actionCard("刷新日志", "立即重新读取模块写下的判定记录", render);
        actionCard("复制全部日志", "连同版本、开关状态和时间一起放进剪贴板", () -> copyLog());
        actionCard("分享日志", "通过微信、QQ、备忘录等把完整日志发给我（推荐）", () -> shareLog());
        actionCard("清空记录", "重新开始记录，方便只截取本次复现过程", () -> {
            prefs.edit().putString("lockscreen_diag", "").apply();
            OxygenApplication.syncPreferences(this);
            render.run();
            Toast.makeText(this, "已清空，下次事件会重新写入", Toast.LENGTH_SHORT).show();
        });
    }

    private String readDiagText() {
        String text = prefs.getString("lockscreen_diag", "");
        if (text == null || text.trim().isEmpty()) {
            text = OxygenApplication.readRemoteText(this, "lockscreen_diag", "");
        }
        return text == null ? "" : text;
    }

    private String buildLogExport() {
        String text = readDiagText();
        JSONArray layout = readWidgetLayout();
        int enabled = 0;
        for (int i = 0; i < layout.length(); i++) {
            JSONObject item = layout.optJSONObject(i);
            if (item != null && item.optBoolean("enabled", true)) enabled++;
        }
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.CHINA).format(new java.util.Date());
        int lines = text.trim().isEmpty() ? 0 : text.split("\n").length;
        return "Water 2.4.18-Release (Build 89) 运行日志\n"
                + "导出时间：" + stamp + "\n"
                + "锁屏小部件：" + (prefs.getBoolean("lockscreen_widgets_enabled", false) ? "开" : "关")
                + " · 诊断模式：" + (prefs.getBoolean("lockscreen_force_draw", false) ? "开" : "关")
                + " · 图案页隐藏：" + (prefs.getBoolean("lockscreen_hide_on_bouncer", true) ? "开" : "关")
                + " · 无黑色底板：" + (prefs.getBoolean("lockscreen_widget_no_background", false) ? "开" : "关")
                + " · 白色高光描边：" + (prefs.getBoolean("lockscreen_widget_outline", false)
                    ? "开 " + prefs.getInt("lockscreen_widget_outline_alpha", 70) + "% / "
                      + prefs.getInt("lockscreen_widget_outline_width", 2) + "dp" : "关")
                + " · 控件数：" + layout.length() + "（启用 " + enabled + "）\n"
                + "日志通道：" + (lines > 0 ? "已联通，共 " + lines + " 条" : "尚未收到 SystemUI 写入") + "\n"
                + "────────────────────\n"
                + (lines == 0 ? "（无记录：请确认模块已激活并重启 SystemUI / 手机）" : text);
    }

    private void copyLog() {
        String full = buildLogExport();
        try {
            android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("no clipboard service");
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                    "Water 运行日志", full));
            Toast.makeText(this, "已复制 " + full.length() + " 字", Toast.LENGTH_SHORT).show();
        } catch (Throwable error) {
            Toast.makeText(this, "复制失败，请长按日志手动选择", Toast.LENGTH_LONG).show();
        }
    }

    private void shareLog() {
        String full = buildLogExport();
        try {
            android.content.Intent send = new android.content.Intent(
                    android.content.Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(android.content.Intent.EXTRA_SUBJECT, "Water 2.4.18 运行日志");
            send.putExtra(android.content.Intent.EXTRA_TEXT, full);
            startActivity(android.content.Intent.createChooser(send, "分享运行日志"));
        } catch (Throwable error) {
            Toast.makeText(this, "分享失败，请改用「复制全部日志」", Toast.LENGTH_LONG).show();
        }
    }

    private static int at(int[] arr,int n){return arr[Math.max(0,Math.min(n,arr.length-1))];}
    private static String at(String[] arr,int n){return arr[Math.max(0,Math.min(n,arr.length-1))];}
    private void showWidgetPresets(JSONObject item,Runnable done){
        String type=item.optString("type","text"); String[] names;
        if("clock".equals(type)) names=new String[]{"Hyper 大字","留白细体","纵向双行","秒钟动态","圆润 AM/PM","宽距时尚","复古衬线","海报标题","角落轻量","粗体焦点","描边海报","双色分块","纵向叠字","霓虹空心","环形刻度","极简日期","高版本超大双行"};
        else if("analog".equals(type)) names=new String[]{"极简刻度","经典罗马","双圈数字","粗刻度","无刻度极简","点阵表盘","方形表盘","夜光罗马"};
        else if("calendar".equals(type)) names=new String[]{"大日期卡","紧凑月历","月份强调","描边卡","圆形徽章","竖条日历","双行信息","极简数字"};
        else if("weather".equals(type)) names=new String[]{"天气标签","天气信息卡","极简天气","大图标","双行信息","温度大字","描边无底","横向分栏"};
        else if("battery".equals(type)) names=new String[]{"横向电量条","磨砂电量卡","极简百分比","竖向电量条","环形电量","分段刻度","胶囊电量","双线仪表","实时信息卡"};
        else if("date".equals(type)) names=new String[]{"星期 · 月份","短日期","数字日期","细字星期","大写月份","带点日期","等宽数字","星期缩写","完整日期","斜体星期"};
        else if("text".equals(type)) names=new String[]{"极简签名","轻盈细体","粗体标题","杂志衬线","等宽科技","超细描边","宽字距","衬线斜体","黑体斜体","细斜体"};
        else if("pill".equals(type)||"button".equals(type)) names=new String[]{"浮层玻璃胶囊","实色圆角标签","轻描边胶囊","柔雾磨砂块","紧凑微标签","大圆胶囊","细描边","衬线标签","等宽标签","宽字距胶囊"};
        else if("week".equals(type)) names=new String[]{"中文周历","圆角周历","带圆点周历","英文周历","竖条高亮","上下双行"};
        else if("greeting".equals(type)) names=new String[]{"标准问候","加星标","左对齐","衬线大写","双行带时间","描边空心字"};
        else if("dayprogress".equals(type)) names=new String[]{"纯进度条","带游标","细线版","大字版","分段刻度","环形进度"};
        else if("quote".equals(type)) names=new String[]{"经典引言","大字引言","等宽引言","斜体引言","居中引言","描边引言"};
        else if("music".equals(type)) names=new String[]{"播放卡片","音符卡片","带时长","极简播放","大封面","进度大字"};
        else if("divider".equals(type)) names=new String[]{"细线","圆点虚线","双线","粗线","中点菱形","分段短线"};
        else if("nextalarm".equals(type)) names=new String[]{"数值 + 标签","双行信息","极简大字","带圆点","等宽数码","描边框"};
        else if("countdown".equals(type)) names=new String[]{"数值 + 标签","双行信息","极简大字","带圆点","等宽数码","描边框"};
        else if("netspeed".equals(type)) names=new String[]{"数值 + 标签","双行信息","极简大字","带圆点","等宽数码","描边框"};
        else if("fingerprint".equals(type)) names=new String[]{"经典指纹","双层纹理","外圈加强","柔光核心"};
        else names=new String[]{"极细描边环","粗线强调环","双层光环","柔和底盘环","弧形强调环","缺口环","双环加粗","点线环","三环同心","上下半环"};
        new M3DialogBuilder().setTitle("选择样式预设").setItems(names,(d,n)->{
            try{ item.put("style",n);
                if("clock".equals(type)){int[] z={52,46,48,42,40,50,48,56,30,68,44,50,54,46,40,58,72}; item.put("size",at(z,n)); item.put("w",n==8?48:(n==16?92:88)); item.put("h",n==2||n==3||n==6||n==7||n==9||n==11||n==12||n==15?30:(n==16?40:20)); String[] clockFormats={"HH:mm","HH:mm","HH:mm","HH:mm:ss","h:mm a","HH : mm","HH.mm","HH:mm","h:mm","HH:mm","HH:mm","HH:mm","HH:mm","HH:mm","HH:mm","HH:mm","HH:mm"}; item.put("format",at(clockFormats,n)); item.put("weight",at(new int[]{600,300,500,500,500,300,400,700,300,800,700,600,500,700,400,300,300},n)); item.put("shadow",n==0||n==9||n==10||n==13);
                    if(n==16){item.put("hourColor","#FFD9DEE8");item.put("minuteColor","#FFE39BC4");item.put("dateColor","#FFD9DEE8");item.put("dateSize",12);item.put("autoDate",true);}}
                else if("date".equals(type)){String[] f={"EEEE, MMM d","MMM d","yyyy.MM.dd","EEE · MMM d","MMMM","MM.dd","dd / MM","EEE","MMM d, yyyy","EEEE"}; item.put("format",at(f,n)); item.put("size",at(new int[]{17,15,16,18,24,18,17,20,17,19},n)); item.put("h",14);}
                else if("text".equals(type)){item.put("size",at(new int[]{18,20,24,22,18,17,19,22,21,18},n));}
                else if("analog".equals(type)){item.put("w",30);item.put("h",30);}
                else if("calendar".equals(type)){item.put("w",52);item.put("h",22);item.put("background",at(new String[]{"#55333333","#66333333","#55333333","#00333333","#55444444","#55333333","#44333333","#00000000"},n));}
                else if("weather".equals(type)){item.put("w",58);item.put("h",18);item.put("background",at(new String[]{"#55333333","#66333333","#44333333","#55444444","#66333333","#55333333","#00333333","#44333333"},n));}
                else if("battery".equals(type)){item.put("w",n==4?26:(n==3?36:(n==8?68:48)));item.put("h",n==4?26:(n==3?24:(n==8?20:14)));item.put("background","#55333333");if(n==8)item.put("batteryRealtime",true);}
                else if("fingerprint".equals(type)){item.put("w",26);item.put("h",26);item.put("size",36);item.put("fingerStyle",n);item.put("background","#00000000");}
                else if("pill".equals(type)||"button".equals(type)){String[] bg={"#55333333","#FF1A73E8","#00333333","#443F4655","#66333333","#FF2196F3","#00333333","#55444444","#FF3F51B5","#66333333"}; item.put("background",at(bg,n)); item.put("radius",at(new int[]{28,16,28,22,12,30,20,18,14,26},n)); item.put("stroke",n==2||n==6); item.put("strokeColor","#99FFFFFF"); item.put("size",at(new int[]{15,16,15,16,13,17,14,15,14,16},n)); item.put("h",12);}
                else if("week".equals(type)||"greeting".equals(type)||"dayprogress".equals(type)
                        ||"quote".equals(type)||"music".equals(type)){item.put("size",18);item.put("h",18);}
                else if("divider".equals(type)){item.put("w",60);item.put("h",6);item.put("background","#00000000");}
                else if("nextalarm".equals(type)||"countdown".equals(type)||"netspeed".equals(type)){
                    item.put("w",58);item.put("h",16);item.put("size",18);
                    item.put("background",at(new String[]{"#55333333","#55333333","#00000000","#00000000","#44333333","#00333333"},n));}
                else {item.put("w",26);item.put("h",26);}
                done.run();
            }catch(Throwable error){Toast.makeText(this,"应用预设失败",Toast.LENGTH_SHORT).show();}
        }).show();
    }
    private void editWidget(int index, JSONObject original) {
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(18),dp(10),dp(18),dp(12));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(panel);
        TextView hint=new TextView(this);hint.setText("可直接在上方画布拖动位置。下面只调整外观，所有变化保存后生效。");hint.setTextColor(MUTED);hint.setTextSize(13);panel.addView(hint);
        EditText textInput=new EditText(this);textInput.setSingleLine(true);textInput.setHint("控件文字 / 签名");textInput.setText(original.optString("text",""));textInput.setTextColor(ON_SURFACE);panel.addView(textInput,new LinearLayout.LayoutParams(-1,dp(52)));
        TextView preset=new TextView(this);preset.setText("✦ 选择外观预设");preset.setTextColor(PRIMARY);preset.setTextSize(15);preset.setPadding(0,dp(14),0,dp(12));panel.addView(preset);
        preset.setOnClickListener(v->showWidgetPresets(original,()->editWidget(index,original)));
        final String[] colors={"#FFFFFFFF","#FFBBD8FF","#FF8BDCFF","#FF4FC3F7","#FF2196F3","#FF1A73E8",
                "#FFFFD180","#FFFFB74D","#FFFF8A80","#FFEF5350","#FF8CF0C2","#FF69F0AE",
                "#FFB388FF","#FFE1BEE7","#FFF5F5F5","#FF90A4AE"};
        final String[] backgrounds={"#00000000","#55333333","#88333333","#FF1A73E8","#FF343B4B","#66FFFFFF","#88000000"};
        final String[] chosenColor={original.optString("color","#FFFFFFFF")};
        final String[] chosenBg={original.optString("background","#00000000")};
        addColorPicker(panel,"文字 / 主色",chosenColor,colors);
        final boolean batteryWidget="battery".equals(original.optString("type",""));
        final android.widget.CheckBox dynEnable=new android.widget.CheckBox(this);
        dynEnable.setText("按电量动态改变进度条颜色");dynEnable.setTextColor(ON_SURFACE);dynEnable.setTextSize(14);
        dynEnable.setChecked(original.optBoolean("batteryDynamic",false));
        final android.widget.CheckBox dynSmooth=new android.widget.CheckBox(this);
        dynSmooth.setText("平滑渐变（关闭为低 / 中 / 高三段跳变）");dynSmooth.setTextColor(ON_SURFACE);dynSmooth.setTextSize(14);
        dynSmooth.setChecked(original.optBoolean("batteryDynSmooth",false));
        final android.widget.CheckBox dynTextFollow=new android.widget.CheckBox(this);
        dynTextFollow.setText("百分比文字跟随进度条颜色");dynTextFollow.setTextColor(ON_SURFACE);dynTextFollow.setTextSize(14);
        dynTextFollow.setChecked(original.optBoolean("batteryDynTextFollows",false));
        final android.widget.CheckBox dynChargeFollow=new android.widget.CheckBox(this);
        dynChargeFollow.setText("充电时也按电量变色（关闭则用充电专属色）");dynChargeFollow.setTextColor(ON_SURFACE);dynChargeFollow.setTextSize(14);
        dynChargeFollow.setChecked(original.optBoolean("batteryDynChargeFollows",false));
        final android.widget.CheckBox realtimeBox=new android.widget.CheckBox(this);
        realtimeBox.setText("显示实时充电信息（功率 / 温度 / 充满时间）");realtimeBox.setTextColor(ON_SURFACE);realtimeBox.setTextSize(14);
        realtimeBox.setChecked(original.optBoolean("batteryRealtime",false));
        final String[] dynLowColor={original.optString("batteryDynLow","#FFEF5350")};
        final String[] dynMidColor={original.optString("batteryDynMid","#FFFFD180")};
        final String[] dynHighColor={original.optString("batteryDynHigh","#FF69F0AE")};
        final int[] dynLowAt={original.optInt("batteryDynLowAt",20)};
        final int[] dynHighAt={original.optInt("batteryDynHighAt",60)};
        final String[] chosenBatteryBarColor={original.optString("batteryBarColor",original.optString("color","#FFFFFFFF"))};
        final String[] chosenBatteryBoltColor={original.optString("batteryBoltColor",original.optString("batteryBarColor",original.optString("color","#FFFFFFFF")))};
        final String[] chosenBatteryChargingBarColor={original.optString("batteryChargingBarColor",original.optString("batteryBarColor",original.optString("color","#FFFFFFFF")))};
        final String[] chosenBatteryTrackColor={original.optString("batteryTrackColor","#66FFFFFF")};
        final String[] chosenBatteryTextColor={original.optString("batteryTextColor",original.optString("color","#FFFFFFFF"))};
        if(batteryWidget){
            addColorPicker(panel,"电量进度条颜色（未充电）",chosenBatteryBarColor,colors);
            addColorPicker(panel,"充电时进度条颜色",chosenBatteryChargingBarColor,colors);
            addColorPicker(panel,"充电闪电图标颜色",chosenBatteryBoltColor,colors);
            addColorPicker(panel,"进度条轨道底色",chosenBatteryTrackColor,colors);
            addColorPicker(panel,"百分比文字颜色",chosenBatteryTextColor,colors);
            panel.addView(dynEnable);panel.addView(dynSmooth);
            addColorPicker(panel,"低电量颜色（≤ 低阈值）",dynLowColor,colors);
            addColorPicker(panel,"中电量颜色",dynMidColor,colors);
            addColorPicker(panel,"高电量颜色（≥ 高阈值）",dynHighColor,colors);
            addThresholdSlider(panel,"低电量阈值",dynLowAt,1,50," %");
            addThresholdSlider(panel,"高电量阈值",dynHighAt,30,100," %");
            panel.addView(dynTextFollow);panel.addView(dynChargeFollow);panel.addView(realtimeBox);
        }
        addColorPicker(panel,"背景 / 底板颜色",chosenBg,backgrounds);
        java.util.LinkedHashMap<String,SeekBar> sliders=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,Integer> maxes=new java.util.LinkedHashMap<>();
        String[][] defs={{"size","字号",8+"",120+""},{"w","控件宽度",4+"",100+""},{"h","控件高度",4+"",60+""},{"alpha","透明度",0+"",100+""}};
        int[] initial={original.optInt("size",28),original.optInt("w",84),original.optInt("h",16),original.optInt("alpha",100)};
        int[] limits={120,100,60,100};
        for(int i=0;i<defs.length;i++){
            final String key=defs[i][0];final int min=Integer.parseInt(defs[i][2]),max=limits[i];
            TextView label=new TextView(this);label.setText(defs[i][1]+" · "+initial[i]);label.setTextColor(ON_SURFACE);label.setTextSize(14);label.setPadding(0,dp(12),0,dp(2));panel.addView(label);
            SeekBar seek=new SeekBar(this);seek.setMax(max-min);seek.setProgress(Math.max(0,Math.min(max-min,initial[i]-min)));panel.addView(seek);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){label.setText(defsLabel(key)+" · "+(progress+min));}
                public void onStartTrackingTouch(SeekBar bar){}
                public void onStopTrackingTouch(SeekBar bar){}
            });
            sliders.put(key,seek);maxes.put(key,min);
        }
        new M3DialogBuilder().setTitle("可视化编辑控件").setView(scroll)
            .setNegativeButton("取消",null).setNeutralButton("删除",(d,w)->{
                JSONArray current=readWidgetLayout(),next=new JSONArray();for(int n=0;n<current.length();n++)if(n!=index)next.put(current.opt(n));
                saveWidgetLayout(next);showPage(1);
            }).setPositiveButton("保存",(d,w)->{
                try{
                    JSONObject updated=new JSONObject(original.toString());
                    updated.put("text",textInput.getText().toString());
                    for(String key:sliders.keySet())updated.put(key,sliders.get(key).getProgress()+maxes.get(key));
                    updated.put("color",chosenColor[0]);updated.put("background",chosenBg[0]);
                    if(batteryWidget){
                        updated.put("batteryBarColor",chosenBatteryBarColor[0]);
                        updated.put("batteryBoltColor",chosenBatteryBoltColor[0]);
                        updated.put("batteryChargingBarColor",chosenBatteryChargingBarColor[0]);
                        updated.put("batteryTrackColor",chosenBatteryTrackColor[0]);
                        updated.put("batteryTextColor",chosenBatteryTextColor[0]);
                        updated.put("batteryDynamic",dynEnable.isChecked());
                        updated.put("batteryDynSmooth",dynSmooth.isChecked());
                        updated.put("batteryDynTextFollows",dynTextFollow.isChecked());
                        updated.put("batteryDynChargeFollows",dynChargeFollow.isChecked());
                        updated.put("batteryRealtime",realtimeBox.isChecked());
                        updated.put("batteryDynLow",dynLowColor[0]);
                        updated.put("batteryDynMid",dynMidColor[0]);
                        updated.put("batteryDynHigh",dynHighColor[0]);
                        updated.put("batteryDynLowAt",dynLowAt[0]);
                        updated.put("batteryDynHighAt",dynHighAt[0]);
                    }
                    JSONArray current=readWidgetLayout(),next=new JSONArray();for(int n=0;n<current.length();n++)next.put(n==index?updated:current.opt(n));
                    saveWidgetLayout(next);showPage(1);
                }catch(Throwable error){Toast.makeText(this,"保存失败，请重试",Toast.LENGTH_LONG).show();}
            }).show();
    }
    private String defsLabel(String key){if("size".equals(key))return "字号";if("w".equals(key))return "控件宽度";if("h".equals(key))return "控件高度";return "透明度";}

    /** Small integer slider used by the per-widget battery thresholds. */
    private void addThresholdSlider(LinearLayout panel,String title,int[] holder,int min,int max,String suffix){
        TextView label=new TextView(this);label.setText(title+" · "+holder[0]+suffix);
        label.setTextColor(ON_SURFACE);label.setTextSize(14);label.setPadding(0,dp(10),0,dp(2));panel.addView(label);
        SeekBar seek=new SeekBar(this);seek.setMax(max-min);
        seek.setProgress(Math.max(0,Math.min(max-min,holder[0]-min)));panel.addView(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                holder[0]=progress+min;label.setText(title+" · "+holder[0]+suffix);
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
    }

    /** Reusable colour picker: a swatch palette plus a free-form #AARRGGBB input. */
    private void addColorPicker(LinearLayout panel,String title,String[] chosen,String[] palette){
        TextView heading=new TextView(this);heading.setText(title);heading.setTextColor(ON_SURFACE);
        heading.setTextSize(14);heading.setPadding(0,dp(10),0,0);panel.addView(heading);
        TextView value=new TextView(this);value.setText("当前 " + chosen[0]);value.setTextColor(MUTED);
        value.setTextSize(11);panel.addView(value);
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);panel.addView(row);
        for(String c:palette){
            TextView swatch=new TextView(this);swatch.setText("●");swatch.setTextSize(23);
            swatch.setGravity(Gravity.CENTER);
            try{swatch.setTextColor(Color.parseColor(c));}catch(Throwable ignored){swatch.setTextColor(Color.GRAY);}
            row.addView(swatch,new LinearLayout.LayoutParams(0,dp(40),1));
            swatch.setOnClickListener(v->{chosen[0]=c;value.setText("当前 " + c);});
        }
        TextView custom=new TextView(this);custom.setText("✎ 自定义");custom.setTextColor(PRIMARY);
        custom.setTextSize(13);custom.setGravity(Gravity.CENTER);custom.setPadding(0,dp(8),0,dp(4));
        custom.setOnClickListener(v->{
            EditText input=new EditText(this);input.setSingleLine(true);input.setHint("#AARRGGBB");
            input.setText(chosen[0]);input.setTextColor(ON_SURFACE);
            new M3DialogBuilder().setTitle(title).setView(input)
                .setNegativeButton("取消",null).setPositiveButton("保存",(d,w)->{
                    String s=input.getText().toString().trim();
                    try{Color.parseColor(s);chosen[0]=s;value.setText("当前 " + s);}
                    catch(Throwable e){Toast.makeText(this,"颜色格式无效，请用 #AARRGGBB",Toast.LENGTH_LONG).show();}
                }).show();
        });
        panel.addView(custom);pressable(custom);
    }
    private void lockScreenSettings() {
        customWidgetSettings();
        title("原有锁屏界面设置");
        toggle("启用锁屏视觉设置", "只调整锁屏时钟与底部快捷入口的显示效果，不改变系统锁屏验证", "lockscreen_enabled", false);
        seek("时钟透明度", "lockscreen_clock_alpha", 20, 100, 100, "%");
        seek("时钟缩放", "lockscreen_clock_scale", 75, 125, 100, "%");
        seek("锁屏时钟文字大小", "lockscreen_clock_size", 75, 140, 100, "%");
        toggle("自定义锁屏时钟颜色", "修改锁屏时间与日期文字颜色", "lockscreen_clock_color_enabled", false);
        colorSetting("锁屏时钟文字颜色", "lockscreen_clock_color", "#FFFFFFFF");
        toggle("锁屏时钟背景", "为时钟区域添加圆角半透明背景", "lockscreen_clock_bg_enabled", false);
        colorSetting("时钟背景颜色", "lockscreen_clock_bg_color", "#80333333");
        seek("时钟背景透明度", "lockscreen_clock_bg_alpha", 10, 100, 45, "%");
        seek("时钟背景圆角", "lockscreen_clock_bg_radius", 0, 40, 20, " dp");
        seek("底部快捷入口透明度", "lockscreen_shortcut_alpha", 20, 100, 100, "%");
        seek("底部快捷入口大小", "lockscreen_shortcut_scale", 75, 125, 100, "%");
        toggle("锁屏元素入场动画", "锁屏时钟与快捷入口出现时播放轻量淡入", "lockscreen_animation", false);
        seek("锁屏动画时长", "lockscreen_duration", 120, 900, 280, " ms");
        card("兼容性", "通过 SystemUI 的 Keyguard 时钟与底部快捷入口视图进行外观调整。不同 ROM 的视图结构可能不同，未匹配到的部分会保持系统原样。");

        title("快捷设置磁贴");
        toggle("启用锁屏快捷磁贴样式", "调整系统快速设置磁贴；设备允许在锁屏下拉控制中心时也会应用", "lockscreen_tiles_enabled", false);
        seek("磁贴透明度", "lockscreen_tile_alpha", 20, 100, 100, "%");
        seek("磁贴大小", "lockscreen_tile_scale", 75, 125, 100, "%");
        toggle("磁贴入场动画", "磁贴加入控制中心时播放轻量过渡", "lockscreen_tile_animation", false);
        choice("磁贴入场样式", "lockscreen_tile_style",
                new String[]{"淡入缩放", "轻微上浮", "弹性进入"}, 0);
        seek("磁贴动画时长", "lockscreen_tile_duration", 120, 900, 260, " ms");
        card("说明", "磁贴由 Android SystemUI 管理。Water 只修改可识别磁贴的透明度、缩放与入场效果，不新增系统原本不存在的快捷开关，也不会更改磁贴功能权限。");
    }

    private void fingerprintSettings() {
        toggle("启用指纹特效", "指纹成功与失败视觉反馈总开关", "enabled", false);
        toggle("指纹验证成功", "显示蓝色成功动画", "success", false);
        toggle("指纹验证失败", "显示红色失败动画", "failure", false);
        toggle("显示提示文字", "显示指纹验证结果文字", "text", false);
        seek("特效透明度", "alpha", 10, 100, 72, "%");
        seek("特效大小", "size", 45, 120, 72, "%");
        choice("特效位置", "position", new String[]{"偏上", "中下", "靠近屏幕下方"}, 2);
        title("底部指纹与呼吸效果");
        toggle("启用底部指纹", "独立显示锁屏底部指纹提示，不受指纹反馈总开关影响", "bottom_enabled", false);
        choice("呼吸动画样式", "breath_style",
                new String[]{"柔和声波", "同心光环", "流光扫描", "指纹脉冲", "原生 Android 指纹"}, 0);
        choice("指纹提示颜色", "bottom_color", new String[]{"纯白", "冰蓝", "薰衣草紫", "薄荷绿"}, 0);
        toggle("白色实心圆底", "在指纹图案后面绘制独立的白色实心圆底，不再加粗指纹线条", "bottom_fill_enabled", false);
        seek("白色圆底范围", "bottom_fill_circle_size", 105, 140, 115, "%");
        seek("指纹线条粗细", "bottom_stroke", 1, 5, 2, " dp");
        seek("底部图标大小", "bottom_size", 32, 76, 48, " dp");
        seek("底部图标透明度", "bottom_alpha", 20, 100, 72, "%");
        seek("呼吸节奏", "breath_speed", 700, 3000, 1350, " ms");
        card("位置联动", "底部指纹提示启用时，与解锁光波共用同一垂直位置；关闭底部指纹后，该位置仅控制解锁光波。图标尺寸固定，不再缩放。");
    }

    private void desktopSettings() {
        title("解锁后桌面飞入动画");
        toggle("启用解锁后图标飞入", "每次解锁完成后，让桌面与 Dock 图标从屏幕下方向各自位置飞入；不改变桌面网格和应用点击区域", "desktop_enabled", false);
        choice("飞入样式", "desktop_style",
                new String[]{"AOSP 自下而上", "轻微上浮", "底部中心扩散", "标准飞入", "HyperOS 弹性", "HarmonyOS 聚合"}, 0);
        seek("动画时长", "desktop_duration", 120, 1600, 480, " ms");
        seek("起始飞入距离", "desktop_distance", 0, 160, 48, " dp");
        seek("图标起始缩放", "desktop_start_scale", 30, 100, 60, "%");
        seek("图标最终透明度", "desktop_alpha", 10, 100, 100, "%");
        toggle("逐行错开飞入", "按桌面图标所在行依次进入，形成从下到上的节奏", "desktop_stagger", false);
        seek("行间延迟", "desktop_stagger_delay", 0, 100, 22, " ms");
        choice("动画曲线", "desktop_curve",
                new String[]{"线性", "减速", "加减速", "加速", "回弹", "弹跳", "自定义贝塞尔"}, 1);
        card("动画说明", "仅在解锁后对 Launcher3 已布局的桌面图标与 Dock 图标播放飞入动画。默认关闭，打开后生效；不会重新启用已砍掉的应用切换或其他桌面动画。");

        title("底部 Dock 底座");
        toggle("启用半透明 Dock 底座", "在 Dock 图标周围绘制悬浮胶囊；图标仍然独立可点击", "dock_glass_enabled", false);
        colorSetting("底座颜色", "dock_glass_color", "#E6FFFFFF");
        choice("宽度模式", "dock_glass_width_mode",
                new String[]{"贴合图标（自动收紧）", "固定宽度", "按屏幕比例"}, 0);
        seek("底栏宽度", "dock_glass_width", 1, 1200, 180, " dp");
        seek("宽度占屏比例", "dock_glass_width_percent", 20, 100, 78, "%");
        seek("底栏高度", "dock_glass_height", 1, 400, 64, " dp");
        seek("底座圆角", "dock_glass_radius", 0, 200, 32, " dp");
        seek("底座透明度", "dock_glass_alpha", 0, 100, 68, "%");
        seek("左右位置", "dock_glass_offset_x", -600, 600, 0, " dp");
        seek("上下位置", "dock_glass_offset_y", -800, 800, -10, " dp");
        seek("图标吸附间距", "dock_glass_icon_gap", -300, 120, 8, " dp");
        seek("图标上下偏移", "dock_glass_icon_offset_y", -400, 400, 0, " dp");
        seek("左右内边距", "dock_glass_padding_h", -300, 200, 8, " dp");
        seek("上下内边距", "dock_glass_padding_v", -300, 160, 8, " dp");
        seek("边缘高光", "dock_glass_stroke_alpha", 0, 100, 34, "%");
        seek("描边粗细", "dock_glass_stroke_width", 0, 8, 1, " dp");
        seek("顶部渐变量", "dock_glass_shade", 0, 60, 8, "%");
        title("桌面图标");
        toggle("启用 Dock 图标微调", "只调整底部 Dock 中识别到的应用图标，不改动桌面网格与应用点击区域", "desktop_icon_tuning_enabled", false);
        seek("Dock 图标大小", "desktop_icon_scale", 1, 180, 100, "%");
        seek("Dock 图标透明度", "desktop_icon_alpha", 0, 100, 100, "%");

        card("悬浮底栏说明", "底栏是独立添加到 Launcher3 DragLayer 的圆角胶囊视图，位于 Dock 图标下方；启用时会把图标吸附到一起并移到胶囊上。宽度、高度、圆角、内外边距、水平与垂直位置都可以单独调，垂直位置支持负值，可以一直拖到屏幕外。左右 / 上下内边距已修好：任意数值（含 -300 到 0 的整个负值区间）都会实时改变底栏尺寸，不会再出现「调低了跟没调一样」；拖动滑块即时生效，无需先切回桌面。关闭后恢复图标原始位置与大小。");
    }

    private void colorSetting(String heading, String key, String fallback) {
        LinearLayout box = settingBox();
        LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL);
        TextView h = new TextView(this); h.setText(heading); h.setTextColor(ON_SURFACE); h.setTextSize(15);
        TextView value = new TextView(this); value.setText(prefs.getString(key, fallback)); value.setTextColor(MUTED); value.setTextSize(12);
        text.addView(h); text.addView(value); box.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        View swatch = new View(this);
        try { swatch.setBackground(round(Color.parseColor(prefs.getString(key, fallback)), 12)); }
        catch (Throwable ignored) { swatch.setBackground(round(Color.GRAY, 12)); }
        box.addView(swatch, new LinearLayout.LayoutParams(dp(34), dp(34)));
        pressable(box);
        box.setOnClickListener(v -> {
            EditText input = new EditText(this); input.setSingleLine(true); input.setHint("#AARRGGBB");
            input.setText(prefs.getString(key, fallback));
            new M3DialogBuilder().setTitle(heading).setView(input)
                    .setNegativeButton("取消", null).setPositiveButton("保存", (d, w) -> {
                        String color = input.getText().toString().trim();
                        try { Color.parseColor(color); prefs.edit().putString(key, color).apply();
                            OxygenApplication.syncPreferences(this); showPage(1);
                        } catch (Throwable error) { Toast.makeText(this, "颜色格式无效", Toast.LENGTH_LONG).show(); }
                    }).show();
        });
        addBox(box);
    }

    private void systemUiCustomizationSettings() {
        title("快捷磁贴基础调整");
        toggle("启用快捷磁贴微调", "仅调整快捷磁贴大小与透明度；不修改控制中心面板主题、磁贴主题、颜色或形状", "qs_enabled", false);
        seek("磁贴大小", "qs_tile_size", 75, 125, 100, "%");
        seek("磁贴透明度", "qs_alpha", 20, 100, 100, "%");

        title("通知卡片");
        toggle("启用通知卡片外观调整", "调整通知卡片的透明度与整体大小", "notification_enabled", false);
        seek("通知卡片透明度", "notification_alpha", 20, 100, 100, "%");
        seek("通知卡片大小", "notification_scale", 80, 120, 100, "%");
        seek("通知卡片圆角", "notification_radius", 0, 48, 24, " dp");

        card("控制中心说明", "面板主题和磁贴主题功能及对应 Hook 已移除，控制中心面板与磁贴颜色、背景和形状完全交由系统管理。快捷磁贴仅保留可选的大小与透明度微调。");
    }

    /**
     * 2.4.22: per-category status-bar icon tinting. All controls are local SharedPreferences;
     * the actual recolouring is done in FingerprintFxEntry's getTint hook so it
     * survives the system's own tint redistribution. Disabled by default.
     */
    private void statusBarIconTintSettings() {
        title("状态栏图标染色");
        toggle("启用图标染色", "总开关，默认关闭；关闭后所有图标恢复系统原色。下面每类图标可单独开关与设色。", "statusbar_icon_tint_enabled", false);

        title("电量图标（按电量动态）");
        card("电量专属", "只作用于电量图标：电量数字、圆环、充电闪电。可静态一色，也可按电量从低到高渐变。");
        toggle("电量按电量动态变色", "开启后电量图标颜色随电量变化；关闭则使用下方的电量静态色", "statusbar_icon_tint_dynamic", false);
        colorSetting("电量静态色（未充电）", "statusbar_icon_tint_color", "#FFFFFFFF");
        colorSetting("低电量颜色", "statusbar_icon_tint_low_color", "#FFF44336");
        colorSetting("中电量颜色", "statusbar_icon_tint_mid_color", "#FFFFC107");
        colorSetting("高电量颜色", "statusbar_icon_tint_high_color", "#FF4CAF50");
        seek("低电量阈值", "statusbar_icon_tint_low_at", 1, 50, 20, "%");
        seek("高电量阈值", "statusbar_icon_tint_high_at", 50, 99, 80, "%");
        toggle("平滑渐变", "按电量连续插值（HSV，不发灰）；关闭则三档跳变", "statusbar_icon_tint_smooth", true);
        title("电量图标·充电时");
        colorSetting("充电颜色（圆圈）", "statusbar_icon_tint_charging_color", "#FFFFC107");
        toggle("充电跟随电量", "充电时也按电量渐变；关闭则固定使用充电颜色", "statusbar_icon_tint_charge_follows", false);

        title("移动数据 / 信号图标");
        toggle("单独染色·移动信号", "LTE / 4G / 5G 与信号三角图标，独立固定色，与电量无关", "statusbar_icon_tint_mobile_enabled", false);
        colorSetting("移动信号颜色", "statusbar_icon_tint_mobile_color", "#FFFFFFFF");

        title("WiFi 图标");
        toggle("单独染色·WiFi", "WiFi 图标独立固定色", "statusbar_icon_tint_wifi_enabled", false);
        colorSetting("WiFi 颜色", "statusbar_icon_tint_wifi_color", "#FFFFFFFF");

        title("通知图标");
        toggle("单独染色·通知图标", "状态栏通知小图标独立固定色", "statusbar_icon_tint_notification_enabled", false);
        colorSetting("通知图标颜色", "statusbar_icon_tint_notification_color", "#FFFFFFFF");

        title("状态栏时钟");
        toggle("单独染色·时钟", "状态栏时钟文字独立固定色", "statusbar_icon_tint_clock_enabled", false);
        colorSetting("时钟颜色", "statusbar_icon_tint_clock_color", "#FFFFFFFF");

        title("圆形电量图标（只染圆圈）");
        card("只染圆圈，不染百分比", "电量图标由圆形表盘 drawable 与独立的百分比数字组成。染色时只给圆圈（含中间的充电闪电）上色，百分比数字始终保持系统原色，不会被一起染色。充电时圆圈使用上方的「充电颜色」，默认黄色；插拔充电器会立即刷新。");
        card("兼容说明", "综合两条染色链路：逐类 hook 图标自身的 onDarkChanged 回调（放宽了不同 ROM 的参数个数差异），并在状态栏视图树里直接给电量圆圈 drawable 上色，绕过部分机型不走回调的情况。切应用、下拉、亮暗切换、电量变化后立即生效。仅面向类原生 SystemUI；不同机型类名有差异时可到运行日志查看 hook 命中数。");
    }

    /**
     * 2.4.24: fake 5G/NR network-type label. Purely visual: only rewrites the
     * carrier text inside the mobile signal view, never touches the real network.
     */
    private void fakeNrSettings() {
        title("假 5G / NR 标识");
        card("推荐：系统原生方案", "Android 11 本就支持 5G 图标，只是设备 / 调制解调器没有上报 NR 状态才不显示。开启「系统原生 5G」后，模块直接告诉 SystemUI 当前网络是 NR，状态栏会用系统自带的 5G 图标（含原生样式与动画），与真 5G 显示完全一致，且不影响真实网络连接。优先使用该方案。");
        final String[] systemModeLabels = {"关闭（默认）", "5G（NR_NSA）", "5G+（NR_NSA_MMWAVE / 5G+）"};
        actionCard("系统原生 5G 模式", "当前：" + systemModeLabels[Math.max(0, Math.min(2, prefs.getInt("fake_nr_system_mode", 0)))] + "　（点击切换）", () -> {
            final String[] modes = systemModeLabels;
            final int cur = prefs.getInt("fake_nr_system_mode", 0);
            new M3DialogBuilder().setTitle("系统原生 5G 图标")
                    .setSingleChoiceItems(modes, cur, (d, which) -> {
                        save("fake_nr_system_mode", which);
                        d.dismiss();
                        showPage(1);
                    }).setNegativeButton("取消", null).show();
        });
        card("说明", "5G 模式让 SystemUI 显示原生「5G」图标；5G+ 模式显示「5G+」图标（部分 ROM 显示为 5G 加号）。无需重启，切换后立即生效；设为「关闭」即恢复系统原本的网络图标。");

        title("兼容方案：文字替换（旧 ROM 备用）");
        toggle("启用假网络标识（文字替换）", "备用方案：直接把状态栏移动信号处的 LTE / 4G 文字替换成 5G / NR。仅在系统原生方案不适用（个别定制 ROM 改了图标逻辑）时才需要开启；可能与原生方案叠加，默认关闭。", "fake_nr_enabled", false);

        title("伪装源与目标（仅文字替换方案）");
        toggle("伪装 LTE / LTE+ / 4G+", "把 LTE、LTE+、LTE-A、4G+ 显示为下方目标文字", "fake_nr_match_lte", true);
        toggle("伪装 4G", "把单独的 4G 显示为下方目标文字", "fake_nr_match_4g", true);
        actionCard("目标文字", "当前：" + prefs.getString("fake_nr_label", "5G") + "　（点击选择，可自定义任意文字）", () -> {
            final String[] labels = {"5G", "NR", "5G+", "NR+", "5G-A", "自定义…"};
            new M3DialogBuilder().setTitle("伪装成什么文字").setItems(labels, (d, which) -> {
                if (which == labels.length - 1) {
                    EditText input = new EditText(this);
                    input.setSingleLine(true);
                    input.setHint("例如 5G UW");
                    input.setText(prefs.getString("fake_nr_label", "5G"));
                    new M3DialogBuilder().setTitle("自定义目标文字").setView(input)
                            .setNegativeButton("取消", null).setPositiveButton("保存", (dd, ww) -> {
                                String v = input.getText().toString().trim();
                                if (v.length() == 0) v = "5G";
                                save("fake_nr_label", v); showPage(1);
                            }).show();
                } else {
                    save("fake_nr_label", labels[which]); showPage(1);
                }
            }).show();
        });

        title("单独上色（可选）");
        toggle("给假标识上色", "给伪装后的网络标识文字单独指定颜色；关闭则沿用系统原色 / 图标染色色。与图标染色总开关互不依赖。", "fake_nr_color_enabled", false);
        colorSetting("假标识颜色", "fake_nr_color", "#FFFFFFFF");

        card("兼容说明", "首选「系统原生 5G」：hook TelephonyDisplayInfo.getOverrideNetworkType()，让 SystemUI 自行绘制原生 5G / 5G+ 图标（Android 11 AOSP / crdroid 系有效），命中数见运行日志「fake 5G/NR system hooks」。若你的 ROM 重写了信号图标逻辑导致原生方案不生效，再开「文字替换」作为兜底（日志关键字「fake 5G/NR label hooks」）。两种方案都只改变显示，不会提升网速或改变实际注册网络。");
    }

    private void statusClockSettings() {
        title("状态栏时钟背景");
        toggle("启用时钟背景", "为状态栏时钟添加背景；默认关闭", "status_clock_bg_enabled", false);
        colorSetting("背景颜色", "status_clock_bg_color", "#80333333");
        seek("背景透明度", "status_clock_bg_alpha", 10, 100, 55, "%");
        seek("圆角半径", "status_clock_bg_radius", 0, 30, 12, " dp");
        seek("左右内边距", "status_clock_bg_padding", 0, 20, 6, " dp");
        title("时钟文字样式");
        seek("时钟字号", "status_clock_text_size", 75, 125, 100, "%");
        toggle("时钟文字加粗", "加粗状态栏时间文字；关闭后恢复系统默认字重", "status_clock_text_bold", false);
        toggle("自定义时钟文字颜色", "单独设置状态栏时间文字颜色", "status_clock_text_color_enabled", false);
        colorSetting("时钟文字颜色", "status_clock_text_color", "#FFFFFFFF");
        card("兼容说明", "仅在识别到状态栏时钟资源 ID 时应用；无法准确识别则跳过。字号、字重和文字颜色独立于背景开关。");
    }

    private void superIslandSettings() {
        title("Water Super Island");
        toggle("启用超级岛", "在状态栏顶部显示动态胶囊；关闭后立即移除悬浮窗口", "super_island_enabled", false);
        toggle("媒体播放活动", "显示当前歌曲、艺人、专辑封面和播放状态", "super_island_media_enabled", true);
        toggle("显示专辑封面", "优先显示媒体会话提供的专辑封面；无封面时显示应用图标", "super_island_artwork_enabled", true);
        toggle("普通通知活动", "显示最近收到的普通通知应用名称、标题与内容；通知被清除后同步收起", "super_island_notifications_enabled", true);
        seek("胶囊宽度", "super_island_width", 160, 360, 240, " dp");
        seek("顶部偏移", "super_island_top_offset", 0, 80, 18, " dp");
        card("Android 11 适配", "超级岛优先展示正在播放的媒体活动；没有媒体活动时展示最近的普通通知。点击胶囊可展开信息。通知内容来自 SystemUI 当前通知列表，不额外申请通知读取权限。");
        card("资源来源", "播放/暂停图标来自本次提供的 res 资源包；胶囊背景、圆角、描边和展开动画由 Water 绘制，以适配 Android 11。");
    }

    private void aboutPage() {
        title("关于 Water");
        card("Water", "Android Visual Experience · 实验性系统视觉增强模块");
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            card("当前版本", (info.versionName == null ? "未知" : info.versionName) + " · Build " + code);
        } catch (Throwable ignored) { card("当前版本", "无法读取"); }
        card("运行环境", "Android 11+ · LSPosed Modern API 102 · SystemUI / Launcher3");
        card("开发者", "梦");
        safetyWarningCard();
        actionCard("查看更新日志", "查看当前版本的功能变化与兼容性说明", () -> new M3DialogBuilder()
                .setTitle("Water 更新日志")
                .setMessage(CHANGELOG_TEXT)
                .setPositiveButton("关闭", null).show());
        card("说明", "本模块只添加视觉动画，不修改指纹认证结果，不绕过锁屏认证，也不更改指纹数据。不同 ROM 的 SystemUI 实现可能不同。");
        title("配置备份与恢复");
        actionCard("保存配置到文件", "导出当前全部设置，建议复制到安全位置保存，重装或更新后可恢复", this::chooseExportConfig);
        actionCard("从备份文件恢复", "读取之前导出的 Water 配置文件并恢复设置", this::chooseImportConfig);
        card("备份说明", "配置文件仅包含应用设置项，不包含账号、密码或指纹数据。恢复会覆盖当前设置；恢复完成后会同步到 LSPosed 作用域。");
    }

    private void chooseExportConfig() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "Water-config-backup.json");
        startActivityForResult(intent, REQUEST_EXPORT_CONFIG);
    }

    private void chooseImportConfig() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        startActivityForResult(intent, REQUEST_IMPORT_CONFIG);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQUEST_EXPORT_CONFIG) exportConfig(uri);
        else if (requestCode == REQUEST_IMPORT_CONFIG) importConfig(uri);
        else if (requestCode == REQUEST_CLOCK_FONT) importClockFont(uri);
    }

    private void exportConfig(Uri uri) {
        try {
            JSONObject root = new JSONObject();
            root.put("format", "water-config");
            root.put("schema", 1);
            root.put("exported_at", System.currentTimeMillis());
            JSONObject values = new JSONObject();
            for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Boolean || value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof String)
                    values.put(entry.getKey(), value);
            }
            root.put("preferences", values);
            try (OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                if (out == null) throw new IllegalStateException("无法打开目标文件");
                out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            Toast.makeText(this, "配置已保存", Toast.LENGTH_LONG).show();
        } catch (Throwable error) {
            Toast.makeText(this, "保存失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void importConfig(Uri uri) {
        try {
            StringBuilder json = new StringBuilder();
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IllegalStateException("无法读取文件");
                byte[] buffer = new byte[4096]; int count;
                while ((count = in.read(buffer)) != -1) json.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
            }
            JSONObject root = new JSONObject(json.toString());
            if (!"water-config".equals(root.optString("format"))) throw new IllegalArgumentException("这不是 Water 配置备份文件");
            JSONObject values = root.getJSONObject("preferences");
            SharedPreferences.Editor editor = prefs.edit().clear();
            Iterator<String> keys = values.keys();
            while (keys.hasNext()) {
                String key = keys.next(); Object value = values.get(key);
                if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) editor.putInt(key, (Integer) value);
                else if (value instanceof Long) editor.putLong(key, (Long) value);
                else if (value instanceof Double) editor.putFloat(key, ((Double) value).floatValue());
                else if (value instanceof String) editor.putString(key, (String) value);
            }
            if (!editor.commit()) throw new IllegalStateException("写入配置失败");
            WaterPreferences.ensureSafeDefaults(prefs);
            OxygenApplication.syncPreferences(this);
            Toast.makeText(this, "配置恢复成功，请按需重启 SystemUI / 桌面作用域", Toast.LENGTH_LONG).show();
            showPage(2);
        } catch (Throwable error) {
            Toast.makeText(this, "恢复失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
        }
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
        box.setBackground(roundOutlined(SURFACE,24));
        box.setElevation(dp(2));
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
        sw.setOnCheckedChangeListener((button, checked) -> {
            save(key, checked);
            // The switch itself pops and the whole row flashes, so a toggle reads as an
            // event rather than a silent preference write.
            button.setScaleX(0.82f);
            button.setScaleY(0.82f);
            M3Motion.scale(button, 1f, M3Motion.BOUNCY).start();
            flashRow(box);
        });
        box.addView(text,new LinearLayout.LayoutParams(0,-2,1)); box.addView(sw);
        addBox(box);
        box.setOnClickListener(v -> sw.toggle());
        pressable(box);
    }

    private void actionCard(String heading, String summary, Runnable action) {
        LinearLayout box = settingBox();
        LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL);
        TextView h = new TextView(this); h.setText(heading); h.setTextColor(PRIMARY); h.setTextSize(15); h.setTypeface(null, Typeface.BOLD);
        TextView s = new TextView(this); s.setText(summary); s.setTextColor(MUTED); s.setTextSize(12);
        text.addView(h); text.addView(s); box.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        box.setOnClickListener(v -> action.run()); addBox(box); pressable(box);
    }

    private void seek(String heading, String key, int min, int max, int def, String suffix) {
        LinearLayout box=settingBox();
        box.setOrientation(LinearLayout.VERTICAL);
        TextView h=new TextView(this); h.setText(heading); h.setTextColor(ON_SURFACE); h.setTextSize(15);
        TextView value=new TextView(this); value.setTextColor(PRIMARY); value.setTextSize(13);
        int current=prefs.getInt(key,def);
        current=Math.max(min,Math.min(max,current));
        value.setText(current+suffix);
        SeekBar bar=new SeekBar(this); bar.setMax(max-min); bar.setProgress(current-min);
        bar.setProgressTintList(ColorStateList.valueOf(PRIMARY));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE_HIGH));
        bar.setMinHeight(dp(64));
        bar.setPadding(dp(2),dp(8),dp(2),dp(8));
        bar.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(68)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean user){
                int v=p+min;
                value.setText(v+suffix);
                if(user){ save(key,v); pulse(value); }
            }
            public void onStartTrackingTouch(SeekBar b){ flashRow(box); }
            public void onStopTrackingTouch(SeekBar b){ pulse(value); }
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
        LinearLayout box=new LinearLayout(this);box.setGravity(Gravity.CENTER_VERTICAL);box.setPadding(dp(20),dp(18),dp(20),dp(18));box.setBackground(roundOutlined(SURFACE,24));box.setElevation(dp(1));return box;
    }
    private void addBox(LinearLayout box){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(box,lp);}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    /** Same rounded fill plus a hairline outline: white cards need an edge on a pale blue canvas. */
    private GradientDrawable roundOutlined(int color,int radius){GradientDrawable d=round(color,radius);d.setStroke(Math.max(1,dp(1)),(OUTLINE&0x00FFFFFF)|0x2E000000);return d;}
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}

    private final class IconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); private final String kind; private int tint;
        IconView(android.content.Context context,String kind,int tint){super(context);this.kind=kind;this.tint=tint;setContentDescription(kind.equals("shield")?"安全保护":kind);}
        int tint(){return tint;}
        void setTint(int color){ if(tint!=color){tint=color;invalidate();} }
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);float s=Math.min(getWidth(),getHeight())*0.84f;canvas.save();canvas.translate((getWidth()-s)/2f,(getHeight()-s)/2f);canvas.scale(s/48f,s/48f);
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
    private final class WidgetPreviewView extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final JSONArray items;
        private int selected=-1;
        private float lastX,lastY;
        private boolean dragged=false;
        Runnable selectionListener;
        WidgetPreviewView(android.content.Context c,JSONArray data){super(c);items=data;setClickable(true);}
        /** Highlight the widget the D-pad is currently moving (no callback, avoids a loop). */
        void selectForNudge(int index){ if(index>=0&&index<items.length()){selected=index;invalidate();} }
        int nudgeSelection(){ return selected; }
        @Override protected void onMeasure(int widthMeasureSpec,int heightMeasureSpec){
            int width=MeasureSpec.getSize(widthMeasureSpec);
            if(MeasureSpec.getMode(widthMeasureSpec)!=MeasureSpec.EXACTLY)width=dp(408);
            int height=Math.round(width*502f/408f);
            if(MeasureSpec.getMode(heightMeasureSpec)==MeasureSpec.AT_MOST)height=Math.min(height,MeasureSpec.getSize(heightMeasureSpec));
            setMeasuredDimension(width,height);
        }
        private boolean hit(float x,float y,int i){
            JSONObject o=items.optJSONObject(i);if(o==null||!o.optBoolean("enabled",true))return false;
            float ox=(float)(getWidth()*o.optDouble("x",8)/100.0),oy=(float)(getHeight()*o.optDouble("y",8)/100.0);
            float ow=getWidth()*o.optInt("w",84)/100f,oh=getHeight()*o.optInt("h",18)/100f;
            return x>=ox&&x<=ox+ow&&y>=oy&&y<=oy+oh;
        }
        private void text(Canvas c,String value,float x,float y,float size,int color,boolean bold){
            paint.setStyle(Paint.Style.FILL);paint.setColor(color);paint.setTextSize(size);paint.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));paint.setTextAlign(Paint.Align.CENTER);c.drawText(value,x,y,paint);
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);float w=getWidth(),h=getHeight();
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xff16243d);canvas.drawRoundRect(0,0,w,h,dp(22),dp(22),paint);
            paint.setColor(0xff2a3d5c);canvas.drawCircle(w*.82f,h*.12f,dp(23),paint);
            text(canvas,"408 × 502  ·  LOCKSCREEN",w/2,h*.045f,dp(9),0xff8fa6c4,true);
            text(canvas,"星期五 · 11月27日",w/2,h*.11f,dp(13),0xffeaf2ff,false);
            text(canvas,"点控件选择 · 拖动调整位置",w/2,h*.18f,dp(11),0xffa8bad2,false);
            for(int i=0;i<items.length();i++){
                JSONObject o=items.optJSONObject(i);if(o==null||!o.optBoolean("enabled",true))continue;
                float x=(float)(w*o.optDouble("x",8)/100.0),y=(float)(h*o.optDouble("y",8)/100.0),ww=w*o.optInt("w",84)/100f,hh=h*o.optInt("h",18)/100f;
                String type=o.optString("type","text");int color;try{color=Color.parseColor(o.optString("color","#FFFFFFFF"));}catch(Throwable e){color=Color.WHITE;}
                int bg;try{bg=Color.parseColor(o.optString("background","#00000000"));}catch(Throwable e){bg=Color.TRANSPARENT;}
                if(SettingsActivity.this.prefs.getBoolean("lockscreen_widget_no_background",false)&&isDarkPanel(bg))bg=Color.TRANSPARENT;
                if(bg!=Color.TRANSPARENT){paint.setStyle(Paint.Style.FILL);paint.setColor(bg);canvas.drawRoundRect(x,y,x+ww,y+hh,dp(9),dp(9),paint);}
                paint.setColor(color);paint.setStyle(Paint.Style.FILL);
                int st=o.optInt("style",0);
                if("ring".equals(type)){
                    float cx=x+ww/2,cy=y+hh/2,rr=Math.min(ww,hh)*.42f;
                    paint.setStyle(Paint.Style.STROKE);
                    if(st==1){paint.setStrokeWidth(dp(4));canvas.drawCircle(cx,cy,rr,paint);}
                    else if(st==2){paint.setStrokeWidth(dp(1.5f));canvas.drawCircle(cx,cy,rr,paint);canvas.drawCircle(cx,cy,rr*.68f,paint);}
                    else if(st==4||st==5||st==9){paint.setStrokeWidth(dp(2));canvas.drawArc(x,y,x+ww,y+hh,210,250,false,paint);}
                    else if(st==7){paint.setStyle(Paint.Style.FILL);for(int k=0;k<24;k++){double q=Math.PI*2*k/24;canvas.drawCircle(cx+(float)Math.cos(q)*rr,cy+(float)Math.sin(q)*rr,dp(1.5f),paint);}}
                    else if(st==8){paint.setStrokeWidth(dp(1.5f));canvas.drawCircle(cx,cy,rr,paint);canvas.drawCircle(cx,cy,rr*.76f,paint);canvas.drawCircle(cx,cy,rr*.52f,paint);}
                    else if(st==6){paint.setStrokeWidth(dp(3));canvas.drawCircle(cx,cy,rr,paint);paint.setStrokeWidth(dp(1.5f));canvas.drawCircle(cx,cy,rr*.70f,paint);}
                    else {paint.setStrokeWidth(dp(1.5f));canvas.drawCircle(cx,cy,rr,paint);}
                    paint.setStyle(Paint.Style.FILL);
                }else if("analog".equals(type)){
                    float cx=x+ww/2,cy=y+hh/2,rr=Math.min(ww,hh)*.42f;
                    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));paint.setColor(color);
                    if(st!=4)canvas.drawCircle(cx,cy,rr,paint);
                    if(st==0||st==6){for(int k=0;k<12;k++){double q=Math.PI*k/6-Math.PI/2;canvas.drawLine(cx+(float)Math.cos(q)*rr*.8f,cy+(float)Math.sin(q)*rr*.8f,cx+(float)Math.cos(q)*rr*.94f,cy+(float)Math.sin(q)*rr*.94f,paint);}}
                    else if(st==1||st==7){text(canvas,"XII",cx,cy-rr*.66f,hh*.14f,color,true);text(canvas,"VI",cx,cy+rr*.80f,hh*.14f,color,true);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(color);}
                    else if(st==2){text(canvas,"12",cx,cy-rr*.64f,hh*.14f,color,true);text(canvas,"6",cx,cy+rr*.80f,hh*.14f,color,true);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(color);}
                    else if(st==3){paint.setStrokeWidth(dp(3));for(int k=0;k<12;k++){double q=Math.PI*k/6-Math.PI/2;canvas.drawLine(cx+(float)Math.cos(q)*rr*.82f,cy+(float)Math.sin(q)*rr*.82f,cx+(float)Math.cos(q)*rr*.94f,cy+(float)Math.sin(q)*rr*.94f,paint);}}
                    else if(st==5){paint.setStyle(Paint.Style.FILL);for(int k=0;k<24;k++){double q=Math.PI*2*k/24;canvas.drawCircle(cx+(float)Math.cos(q)*rr*.9f,cy+(float)Math.sin(q)*rr*.9f,dp(1f),paint);}paint.setStyle(Paint.Style.STROKE);}
                    paint.setStrokeWidth(dp(2));canvas.drawLine(cx,cy,cx,cy-rr*.48f,paint);canvas.drawLine(cx,cy,cx+rr*.35f,cy,paint);
                    paint.setStyle(Paint.Style.FILL);
                }else if("battery".equals(type)){
                    int barColor;try{barColor=Color.parseColor(o.optString("batteryBarColor",o.optString("color","#FFFFFFFF")));}catch(Throwable ignored){barColor=color;}
                    int inkColor=color;
                    if(o.optBoolean("batteryDynamic",false)){
                        try{barColor=Color.parseColor(o.optString("batteryDynHigh","#FF69F0AE"));}catch(Throwable ignored){}
                        if(o.optBoolean("batteryDynTextFollows",false))inkColor=barColor;
                    }
                    if(st==8){
                        text(canvas,"82%",x+ww*.24f,y+hh*.46f,Math.max(dp(10),hh*.34f),inkColor,true);
                        text(canvas,"18.5W · 27℃",x+ww*.70f,y+hh*.44f,Math.max(dp(7),hh*.16f),inkColor,false);
                        paint.setColor(barColor&0x55ffffff);canvas.drawRoundRect(x+dp(6),y+hh*.68f,x+ww-dp(6),y+hh*.82f,dp(3),dp(3),paint);
                        paint.setColor(barColor);canvas.drawRoundRect(x+dp(6),y+hh*.68f,x+dp(6)+(ww-dp(12))*.82f,y+hh*.82f,dp(3),dp(3),paint);
                    }else if(st==4){
                        float cx=x+ww/2,cy=y+hh/2,rr=Math.min(ww,hh)*.36f;
                        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(barColor);canvas.drawArc(cx-rr,cy-rr,cx+rr,cy+rr,-90,295,false,paint);paint.setStyle(Paint.Style.FILL);
                        text(canvas,"82%",cx,cy+hh*.07f,Math.max(dp(9),hh*.26f),color,true);
                    }else if(st==3){
                        text(canvas,"82%",x+ww*.40f,y+hh*.62f,Math.max(dp(10),hh*.30f),color,true);
                        paint.setColor(barColor&0x55ffffff);canvas.drawRoundRect(x+ww*.82f,y+hh*.15f,x+ww*.94f,y+hh*.85f,dp(3),dp(3),paint);
                        paint.setColor(barColor);canvas.drawRoundRect(x+ww*.82f,y+hh*.45f,x+ww*.94f,y+hh*.85f,dp(3),dp(3),paint);
                    }else if(st==2||st==7){
                        text(canvas,"82%",x+ww/2,y+hh*.66f,Math.max(dp(11),hh*.42f),color,true);
                    }else if(st==5){
                        float seg=ww/10f;for(int k=0;k<10;k++){paint.setColor(k<8?barColor:(barColor&0x33ffffff));canvas.drawRoundRect(x+seg*k+dp(1),y+hh*.38f,x+seg*(k+1)-dp(1),y+hh*.66f,dp(2),dp(2),paint);}
                        text(canvas,"82%",x+ww/2,y+hh*.88f,Math.max(dp(8),hh*.18f),color,true);
                    }else{
                        text(canvas,"82%",x+ww/2,y+hh*.42f,Math.max(dp(10),hh*.35f),color,true);
                        paint.setColor(barColor&0x55ffffff);canvas.drawRoundRect(x+ww*.12f,y+hh*.65f,x+ww*.88f,y+hh*.82f,dp(4),dp(4),paint);paint.setColor(barColor);canvas.drawRoundRect(x+ww*.12f,y+hh*.65f,x+ww*.12f+ww*.76f*.82f,y+hh*.82f,dp(4),dp(4),paint);
                    }
                }else if("nextalarm".equals(type)||"countdown".equals(type)||"netspeed".equals(type)){
                    String sample="nextalarm".equals(type)?"07:30":"countdown".equals(type)?"还有 42 天":"↓ 12.3 KB/s";
                    String cap="nextalarm".equals(type)?"下次闹钟":"countdown".equals(type)?"倒计时":"实时网速";
                    if(st==2){text(canvas,sample,x+ww/2,y+hh*.62f,Math.max(dp(10),hh*.44f),color,true);}
                    else if(st==3){text(canvas,"⦿ "+sample,x+dp(6),y+hh*.62f,Math.max(dp(8),hh*.28f),color,false);}
                    else{text(canvas,sample,x+ww/2,y+hh*.54f,Math.max(dp(9),hh*.32f),color,true);
                        text(canvas,cap,x+ww/2,y+hh*.84f,Math.max(dp(6),hh*.14f),color,false);}
                }else if("calendar".equals(type)){
                    if(st==1){String[] dd={"S","M","T","W","T","F","S"};float cell=ww/7f;for(int k=0;k<7;k++)text(canvas,dd[k],x+cell*(k+.5f),y+hh*.34f,Math.max(dp(6),hh*.14f),color,false);text(canvas,"27",x+ww/2,y+hh*.74f,hh*.32f,color,true);}
                    else if(st==2){text(canvas,"NOV",x+ww/2,y+hh*.44f,hh*.32f,color,false);text(canvas,"27",x+ww/2,y+hh*.82f,hh*.26f,color,true);}
                    else if(st==3){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.5f));paint.setColor(color);canvas.drawRoundRect(x+dp(2),y+dp(2),x+ww-dp(2),y+hh-dp(2),dp(9),dp(9),paint);paint.setStyle(Paint.Style.FILL);text(canvas,"27",x+ww/2,y+hh*.64f,hh*.46f,color,true);}
                    else if(st==4){text(canvas,"27",x+ww*.28f,y+hh*.64f,hh*.44f,color,true);text(canvas,"FRI",x+ww*.72f,y+hh*.58f,hh*.20f,color,true);}
                    else if(st==5){paint.setColor(color);canvas.drawRoundRect(x+dp(3),y+hh*.16f,x+dp(7),y+hh*.84f,dp(2),dp(2),paint);text(canvas,"27",x+ww*.55f,y+hh*.66f,hh*.48f,color,true);}
                    else if(st==6){text(canvas,"27  NOV",x+ww/2,y+hh*.48f,hh*.28f,color,true);text(canvas,"W48 · FRI",x+ww/2,y+hh*.76f,hh*.15f,color,false);}
                    else if(st==7){text(canvas,"27",x+ww/2,y+hh*.78f,hh*.76f,color,true);}
                    else{text(canvas,"27",x+ww/2,y+hh*.60f,hh*.48f,color,true);text(canvas,"NOV · FRI",x+ww/2,y+hh*.84f,hh*.16f,color,false);}
                }else if("weather".equals(type)){
                    if(st==3){text(canvas,"☼",x+ww/2,y+hh*.72f,hh*.80f,color,true);}
                    else if(st==2){text(canvas,o.optString("text","天气"),x+ww/2,y+hh*.56f,hh*.26f,color,false);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(color);canvas.drawLine(x+ww*.12f,y+hh*.70f,x+ww*.88f,y+hh*.70f,paint);paint.setStyle(Paint.Style.FILL);}
                    else if(st==5){text(canvas,"26°",x+ww/2,y+hh*.66f,hh*.58f,color,false);}
                    else if(st==6){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(color);canvas.drawRoundRect(x+dp(2),y+dp(2),x+ww-dp(2),y+hh-dp(2),dp(9),dp(9),paint);paint.setStyle(Paint.Style.FILL);text(canvas,"☼ 26°",x+ww/2,y+hh*.62f,hh*.28f,color,true);}
                    else if(st==7){text(canvas,"☼",x+ww*.20f,y+hh*.60f,hh*.44f,color,true);text(canvas,"26°",x+ww*.62f,y+hh*.58f,hh*.28f,color,true);}
                    else if(st==1){text(canvas,"☼",x+ww*.20f,y+hh*.56f,hh*.44f,color,true);text(canvas,"26°",x+ww*.64f,y+hh*.52f,hh*.34f,color,true);text(canvas,"晴 · H:29 L:18",x+ww/2,y+hh*.84f,hh*.14f,color,false);}
                    else if(st==4){text(canvas,"☼",x+ww*.20f,y+hh*.60f,hh*.48f,color,true);text(canvas,"26°",x+ww*.62f,y+hh*.46f,hh*.22f,color,true);text(canvas,"晴转多云",x+ww*.62f,y+hh*.72f,hh*.14f,color,false);}
                    else{text(canvas,"☼",x+ww*.22f,y+hh*.58f,hh*.55f,color,true);text(canvas,o.optString("text","天气"),x+ww*.63f,y+hh*.60f,hh*.24f,color,true);}
                }else if("fingerprint".equals(type)){
                    float cx=x+ww/2f,cy=y+hh/2f,rr=Math.min(ww,hh)*.46f;
                    paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setStrokeWidth(Math.max(dp(1.2f),rr*.055f));
                    canvas.drawCircle(cx,cy+rr*.30f,rr*.10f,paint);
                    for(int k=0;k<4;k++){
                        float r=rr*(.30f+k*.18f);float start=255-k*14f,sweep=30+k*28f;
                        android.graphics.RectF box=new android.graphics.RectF(cx-r,cy-r,cx+r,cy+r);
                        canvas.drawArc(box,start,sweep,false,paint);
                    }
                    paint.setStyle(Paint.Style.FILL);
                }else if("clock".equals(type)){
                    int[] defaultSizes={52,46,48,42,40,50,48,56,30,68,44,50,54,46,40,58,72};
                    int cs=Math.max(0,Math.min(defaultSizes.length-1,o.optInt("style",0)));
                    float previewScale=Math.max(.5f,Math.min(2.5f,o.optInt("size",defaultSizes[cs])/(float)defaultSizes[cs]));
                    canvas.save();
                    canvas.scale(previewScale,previewScale,x+ww/2f,y+hh/2f);
                    if(cs==16){
                        int hc=color;int mc=color;int dc=color;
                        try{hc=Color.parseColor(o.optString("hourColor","#FFD9DEE8"));}catch(Throwable ignored){}
                        try{mc=Color.parseColor(o.optString("minuteColor","#FFE39BC4"));}catch(Throwable ignored){}
                        try{dc=Color.parseColor(o.optString("dateColor","#FFD9DEE8"));}catch(Throwable ignored){}
                        text(canvas,"周三  12月2日",x+ww/2f,y+hh*.17f,Math.max(dp(7),hh*.12f),dc,false);
                        text(canvas,"10",x+ww/2f,y+hh*.52f,hh*.40f,hc,false);
                        text(canvas,"58",x+ww/2f,y+hh*.90f,hh*.40f,mc,false);
                    }
                    else if(cs==0){text(canvas,"10",x+ww*.34f,y+hh*.72f,hh*.72f,color,true);text(canvas,"08",x+ww*.78f,y+hh*.67f,hh*.38f,color,true);}
                    else if(cs==2||cs==7){text(canvas,"10",x+ww/2,y+hh*.40f,hh*.38f,color,true);text(canvas,"08",x+ww/2,y+hh*.82f,hh*.38f,color,cs==7);}
                    else if(cs==3){text(canvas,"10:08",x+ww/2,y+hh*.55f,Math.max(dp(9),hh*.34f),color,true);text(canvas,"32",x+ww/2,y+hh*.86f,Math.max(dp(8),hh*.16f),color,false);}
                    else if(cs==5){text(canvas,"10 : 08",x+ww/2,y+hh*.55f,Math.max(dp(9),hh*.32f),color,false);text(canvas,"LOCAL TIME",x+ww/2,y+hh*.84f,dp(7),color,false);}
                    else if(cs==6){text(canvas,"10.08",x+ww/2,y+hh*.55f,Math.max(dp(9),hh*.42f),color,false);text(canvas,"FRIDAY",x+ww/2,y+hh*.84f,dp(7),color,true);}
                    else if(cs==8){text(canvas,"10:08 AM",x+ww/2,y+hh*.62f,Math.max(dp(8),hh*.24f),color,false);}
                    else if(cs==4){text(canvas,"10:08",x+ww/2,y+hh*.54f,Math.max(dp(9),hh*.42f),color,true);text(canvas,"AM",x+ww/2,y+hh*.84f,dp(8),color,true);}
                    else if(cs==1){text(canvas,"10 08",x+ww/2,y+hh*.64f,Math.max(dp(9),hh*.44f),color,false);}
                    else{text(canvas,"10:08",x+ww/2,y+hh*.64f,Math.max(dp(9),hh*.52f),color,true);text(canvas,"TIME",x+ww/2,y+hh*.86f,dp(7),color,true);}
                    canvas.restore();
                }else if("date".equals(type)){
                    String[] dateLabels={"FRI, NOV 27","NOV 27","2026.11.27","FRI · NOV 27","NOVEMBER","11.27","27 / 11","FRI","NOV 27, 2026","FRIDAY"};
                    int di=Math.max(0,Math.min(dateLabels.length-1,st));
                    text(canvas,dateLabels[di],x+ww/2,y+hh*.68f,Math.max(dp(9),hh*.32f),color,st==2||st==4||st==8);
                }else if("week".equals(type)){
                    String[] dd=st==3?new String[]{"S","M","T","W","T","F","S"}:new String[]{"日","一","二","三","四","五","六"};
                    float cell=ww/7f;
                    for(int k=0;k<7;k++){
                        if(k==3){paint.setColor(color);paint.setAlpha(90);paint.setStyle(Paint.Style.FILL);
                            if(st==1||st==4)canvas.drawRoundRect(x+cell*3+dp(1),y+hh*.18f,x+cell*4-dp(1),y+hh*.82f,dp(6),dp(6),paint);
                            else canvas.drawCircle(x+cell*(k+.5f),y+hh*.44f,Math.min(cell*.44f,hh*.20f),paint);
                            paint.setAlpha(255);}
                        text(canvas,dd[k],x+cell*(k+.5f),y+hh*.52f,Math.max(dp(7),hh*.24f),k==3?0xff1a73e8:color,true);
                        if(st==2){paint.setColor(color);paint.setAlpha(90);paint.setStyle(Paint.Style.FILL);canvas.drawCircle(x+cell*(k+.5f),y+hh*.72f,dp(2),paint);paint.setAlpha(255);}
                    }
                    if(st==5)text(canvas,"1  2  3  4  5  6  7",x+ww/2,y+hh*.82f,Math.max(dp(6),hh*.14f),color,false);
                    paint.setStyle(Paint.Style.FILL);
                }else if("greeting".equals(type)){
                    if(st==3)text(canvas,"GOOD EVENING",x+ww/2,y+hh*.58f,Math.max(dp(9),hh*.36f),color,true);
                    else if(st==5){text(canvas,"晚上好",x+ww/2,y+hh*.58f,Math.max(dp(9),hh*.42f),color,true);}
                    else text(canvas,st==1?"晚上好 ✦":st==2?"✦ 晚上好":"晚上好",st==2||st==4?x+ww*.08f:x+ww/2,y+hh*.58f,Math.max(dp(9),hh*.42f),color,true);
                    text(canvas,st==4?"19:16 · 星期二":"12月01日 星期二",x+ww/2,y+hh*.84f,Math.max(dp(7),hh*.15f),color,false);
                }else if("dayprogress".equals(type)){
                    if(st==3){text(canvas,"62%",x+ww/2,y+hh*.64f,hh*.56f,color,false);text(canvas,"今日已过",x+ww/2,y+hh*.86f,Math.max(dp(7),hh*.12f),color,false);}
                    else if(st==5){float cx=x+ww/2,cy=y+hh*.50f,rr=Math.min(ww,hh)*.30f;paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(color);paint.setAlpha(70);canvas.drawCircle(cx,cy,rr,paint);paint.setAlpha(255);canvas.drawArc(cx-rr,cy-rr,cx+rr,cy+rr,-90,223,false,paint);paint.setStyle(Paint.Style.FILL);text(canvas,"62%",cx,cy+hh*.07f,Math.max(dp(8),hh*.20f),color,true);}
                    else{
                        text(canvas,"62% 今日",x+ww*.12f,y+hh*.42f,Math.max(dp(8),hh*.30f),color,true);
                        float t=st==2?y+hh*.70f:y+hh*.62f,bb=st==2?y+hh*.73f:y+hh*.76f;
                        if(st==4){float seg=(ww*.76f)/10f;for(int k=0;k<10;k++){paint.setColor(color);paint.setAlpha(k<6?255:60);canvas.drawRoundRect(x+ww*.12f+seg*k+dp(1),t,x+ww*.12f+seg*(k+1)-dp(1),bb,dp(2),dp(2),paint);}paint.setAlpha(255);}
                        else{paint.setColor(color);paint.setAlpha(70);paint.setStyle(Paint.Style.FILL);canvas.drawRoundRect(x+ww*.12f,t,x+ww*.88f,bb,dp(4),dp(4),paint);paint.setAlpha(255);canvas.drawRoundRect(x+ww*.12f,t,x+ww*.12f+ww*.76f*.62f,bb,dp(4),dp(4),paint);
                            if(st==1){paint.setStyle(Paint.Style.FILL);canvas.drawCircle(x+ww*.12f+ww*.76f*.62f,(t+bb)/2,dp(3),paint);}}
                    }
                }else if("quote".equals(type)){
                    String q=o.optString("text","Stay hungry");if(q.length()>16)q=q.substring(0,15)+"…";
                    if(st==4){text(canvas,q,x+ww/2,y+hh*.54f,Math.max(dp(8),hh*.26f),color,false);}
                    else{text(canvas,"“",x+ww*.10f,y+hh*.44f,hh*.50f,color,true);text(canvas,q,x+ww/2,y+hh*.62f,Math.max(dp(8),hh*(st==1?.30f:.24f)),color,st==1);}
                    if(st==2||st==3||st==5)text(canvas,"— WATER",x+ww*.78f,y+hh*.86f,Math.max(dp(7),hh*.13f),color,false);
                }else if("music".equals(type)){
                    if(st==4){paint.setColor(color);paint.setAlpha(70);paint.setStyle(Paint.Style.FILL);float side=Math.min(ww*.34f,hh*.76f);canvas.drawRoundRect(x+ww*.08f,y+hh*.14f,x+ww*.08f+side,y+hh*.14f+side,dp(8),dp(8),paint);paint.setAlpha(255);text(canvas,"♫",x+ww*.08f+side/2f,y+hh*.14f+side*.66f,side*.46f,color,true);text(canvas,"Not Playing",x+ww*.52f,y+hh*.54f,Math.max(dp(8),hh*.20f),color,true);}
                    else if(st==3){text(canvas,"▶",x+ww*.24f,y+hh*.64f,hh*.44f,color,true);text(canvas,"Not Playing",x+ww*.62f,y+hh*.60f,Math.max(dp(8),hh*.24f),color,true);}
                    else{text(canvas,st==1?"♫":"▶",x+ww*.12f,y+hh*.56f,hh*.42f,color,true);text(canvas,"Not Playing",x+ww*.55f,y+hh*.54f,Math.max(dp(8),hh*.26f),color,true);
                        paint.setColor(color);paint.setAlpha(120);paint.setStyle(Paint.Style.FILL);canvas.drawRoundRect(x+ww*.34f,y+hh*.70f,x+ww*.88f,y+hh*.76f,dp(3),dp(3),paint);paint.setAlpha(255);canvas.drawRoundRect(x+ww*.34f,y+hh*.70f,x+ww*.55f,y+hh*.76f,dp(3),dp(3),paint);
                        if(st==2||st==5)text(canvas,"1:23 / 3:45",x+ww*.80f,y+hh*.90f,Math.max(dp(7),hh*.13f),color,false);}
                }else if("divider".equals(type)){
                    paint.setColor(color);paint.setAlpha(160);paint.setStyle(Paint.Style.FILL);
                    if(st==1){for(float xx=x+ww*.06f;xx<x+ww*.94f;xx+=dp(8))canvas.drawCircle(xx,y+hh*.50f,dp(1.2f),paint);}
                    else if(st==2){canvas.drawRoundRect(x+ww*.06f,y+hh*.44f,x+ww*.94f,y+hh*.47f,dp(1),dp(1),paint);canvas.drawRoundRect(x+ww*.06f,y+hh*.54f,x+ww*.94f,y+hh*.57f,dp(1),dp(1),paint);}
                    else if(st==3){canvas.drawRoundRect(x+ww*.06f,y+hh*.42f,x+ww*.94f,y+hh*.58f,dp(2),dp(2),paint);}
                    else if(st==4){canvas.drawRoundRect(x+ww*.06f,y+hh*.48f,x+ww*.42f,y+hh*.52f,dp(1),dp(1),paint);canvas.drawRoundRect(x+ww*.58f,y+hh*.48f,x+ww*.94f,y+hh*.52f,dp(1),dp(1),paint);canvas.drawCircle(x+ww/2,y+hh*.50f,dp(2.5f),paint);}
                    else if(st==5){for(float xx=x+ww*.06f;xx<x+ww*.94f;xx+=dp(16))canvas.drawRoundRect(xx,y+hh*.47f,Math.min(xx+dp(9),x+ww*.94f),y+hh*.53f,dp(1),dp(1),paint);}
                    else{canvas.drawRoundRect(x+ww*.06f,y+hh*.46f,x+ww*.94f,y+hh*.54f,dp(2),dp(2),paint);}
                    paint.setAlpha(255);
                }else if("pill".equals(type)){
                    if(st==1||st==7){paint.setColor(color);paint.setStyle(Paint.Style.FILL);canvas.drawRoundRect(x+dp(2),y+dp(2),x+ww-dp(2),y+hh-dp(2),hh/2,hh/2,paint);text(canvas,o.optString("text","快捷标签"),x+ww/2,y+hh*.65f,Math.max(dp(9),hh*.36f),0xffffffff,true);}
                    else{paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));canvas.drawRoundRect(x+dp(2),y+dp(2),x+ww-dp(2),y+hh-dp(2),hh/2,hh/2,paint);paint.setStyle(Paint.Style.FILL);text(canvas,o.optString("text","快捷标签"),x+ww/2,y+hh*.65f,Math.max(dp(9),hh*.36f),color,true);}
                }else{text(canvas,o.optString("text","Your signature"),x+ww/2,y+hh*.68f,Math.max(dp(9),hh*.45f),color,false);}
                if(SettingsActivity.this.prefs.getBoolean("lockscreen_widget_outline",false)){
                    int oa=Math.max(0,Math.min(100,SettingsActivity.this.prefs.getInt("lockscreen_widget_outline_alpha",70)));
                    float ow=Math.max(1f,dp(SettingsActivity.this.prefs.getInt("lockscreen_widget_outline_width",2)));
                    int ga=Math.round(oa*255f/100f);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(ow*2.4f);paint.setColor(Color.argb(Math.round(ga*.30f),255,255,255));
                    canvas.drawRoundRect(x,y,x+ww,y+hh,dp(9),dp(9),paint);
                    paint.setStrokeWidth(ow);paint.setColor(Color.argb(ga,255,255,255));
                    canvas.drawRoundRect(x,y,x+ww,y+hh,dp(9),dp(9),paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                if(i==selected){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(0xff1a73e8);canvas.drawRoundRect(x,y,x+ww,y+hh,dp(7),dp(7),paint);paint.setStyle(Paint.Style.FILL);}
            }
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event){
            float x=event.getX(),y=event.getY();
            switch(event.getActionMasked()){
                case android.view.MotionEvent.ACTION_DOWN:
                    selected=-1;for(int i=items.length()-1;i>=0;i--)if(hit(x,y,i)){selected=i;break;}
                    if(selected<0){invalidate();return false;}lastX=x;lastY=y;dragged=false;getParent().requestDisallowInterceptTouchEvent(true);invalidate();if(selectionListener!=null)selectionListener.run();return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if(selected<0)return false;getParent().requestDisallowInterceptTouchEvent(true);
                    if(Math.abs(x-lastX)+Math.abs(y-lastY)>dp(2))dragged=true;
                    if(dragged){JSONObject o=items.optJSONObject(selected);if(o!=null)try{int dx=Math.round((x-lastX)*100f/Math.max(1,getWidth()));int dy=Math.round((y-lastY)*100f/Math.max(1,getHeight()));o.put("x",Math.max(0.0,Math.min(100.0-o.optDouble("w",84),o.optDouble("x",8)+dx)));o.put("y",Math.max(0.0,Math.min(100.0-o.optDouble("h",18),o.optDouble("y",8)+dy)));}catch(Throwable ignored){}lastX=x;lastY=y;invalidate();}return true;
                case android.view.MotionEvent.ACTION_UP:
                    if(selected>=0){getParent().requestDisallowInterceptTouchEvent(false);saveWidgetLayout(items);if(!dragged){JSONObject o=items.optJSONObject(selected);if(o!=null)editWidget(selected,o);}else Toast.makeText(SettingsActivity.this,"位置已保存",Toast.LENGTH_SHORT).show();performClick();return true;}return false;
                case android.view.MotionEvent.ACTION_CANCEL:getParent().requestDisallowInterceptTouchEvent(false);selected=-1;invalidate();return true;
            }return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
