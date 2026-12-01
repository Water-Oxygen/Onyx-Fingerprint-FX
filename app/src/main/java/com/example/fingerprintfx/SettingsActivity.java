package com.example.fingerprintfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.slider.Slider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Water control panel. Material 3 only: the page structure, preference keys and
 * every side effect are unchanged, so behaviour stays identical to the previous UI.
 */
public class SettingsActivity extends AppCompatActivity {
    private static final int BASE_CHOICE_ID = 100000;
    private static final int REQUEST_EXPORT_CONFIG = 7101;
    private static final int REQUEST_IMPORT_CONFIG = 7102;
    private static final int REQUEST_CLOCK_FONT = 7103;
    private static final String PREF_LAST_CHANGELOG_VERSION = "last_changelog_version_code";

    private SharedPreferences prefs;
    private LinearLayout content;
    private ScrollView scrollView;
    private BottomNavigationView navigationBar;
    private int page = 0;
    private int settingsSection = -1;
    private boolean bindingNav;
    private boolean initializingChoice;

    // Material 3 colour roles, resolved from the (possibly dynamic) theme.
    private int C_SURFACE, C_SURFACE_VARIANT, C_SURFACE_CONTAINER, C_SURFACE_CONTAINER_LOW,
            C_ON_SURFACE, C_ON_SURFACE_VARIANT, C_PRIMARY, C_SECONDARY_CONTAINER,
            C_ON_SECONDARY_CONTAINER, C_ON_PRIMARY, C_OUTLINE, C_ERROR, C_ERROR_CONTAINER,
            C_ON_ERROR_CONTAINER;

    private final NavigationBarView.OnItemSelectedListener navListener = item -> {
        if (bindingNav) return true;
        int id = item.getItemId();
        showPage(id == R.id.nav_status ? 0 : id == R.id.nav_features ? 1 : 2);
        return true;
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("fingerprint_fx", MODE_PRIVATE);
        applySafeDefaults();
        setContentView(buildShell());
        showPage(0);
        showStartupSafetyWarning();
    }

    @Override protected void onResume() {
        super.onResume();
        if (page == 0 && content != null) showPage(0);
    }

    private void applySafeDefaults() {
        WaterPreferences.ensureSafeDefaults(prefs);
        OxygenApplication.syncPreferences(this);
    }

    // ------------------------------------------------------------------ theme helpers

    private int color(int attr) {
        return MaterialColors.getColor(this, attr, 0xff000000);
    }

    private void resolvePalette() {
        C_SURFACE = color(com.google.android.material.R.attr.colorSurface);
        C_SURFACE_VARIANT = color(com.google.android.material.R.attr.colorSurfaceVariant);
        C_SURFACE_CONTAINER = color(com.google.android.material.R.attr.colorSurfaceContainer);
        C_SURFACE_CONTAINER_LOW = color(com.google.android.material.R.attr.colorSurfaceContainerLow);
        C_ON_SURFACE = color(com.google.android.material.R.attr.colorOnSurface);
        C_ON_SURFACE_VARIANT = color(com.google.android.material.R.attr.colorOnSurfaceVariant);
        C_PRIMARY = color(com.google.android.material.R.attr.colorPrimary);
        C_ON_PRIMARY = color(com.google.android.material.R.attr.colorOnPrimary);
        C_SECONDARY_CONTAINER = color(com.google.android.material.R.attr.colorSecondaryContainer);
        C_ON_SECONDARY_CONTAINER = color(com.google.android.material.R.attr.colorOnSecondaryContainer);
        C_OUTLINE = color(com.google.android.material.R.attr.colorOutline);
        C_ERROR = color(com.google.android.material.R.attr.colorError);
        C_ERROR_CONTAINER = color(com.google.android.material.R.attr.colorErrorContainer);
        C_ON_ERROR_CONTAINER = color(com.google.android.material.R.attr.colorOnErrorContainer);
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private int sp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics()));
    }

    private TextView text(String value, float sizeSp, int textColor, boolean medium) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(textColor);
        view.setLineSpacing(dp(2), 1.0f);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private GradientDrawable round(int fill, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    // ------------------------------------------------------------------ shell

    private View buildShell() {
        resolvePalette();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_SURFACE);

        MaterialToolbar toolbar = new MaterialToolbar(this);
        toolbar.setTitle("Water");
        toolbar.setSubtitle("Android Visual Experience");
        toolbar.setSubtitleTextColor(C_ON_SURFACE_VARIANT);
        root.addView(toolbar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(32));
        scrollView.addView(content);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        navigationBar = new BottomNavigationView(this);
        navigationBar.inflateMenu(R.menu.water_nav);
        navigationBar.setLabelVisibilityMode(NavigationBarView.LABEL_VISIBILITY_LABELED);
        navigationBar.setOnItemSelectedListener(navListener);
        root.addView(navigationBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void showPage(int selected) {
        page = selected;
        if (navigationBar != null) {
            bindingNav = true;
            navigationBar.setOnItemSelectedListener(null);
            navigationBar.setSelectedItemId(selected == 0 ? R.id.nav_status
                    : selected == 1 ? R.id.nav_features : R.id.nav_about);
            navigationBar.setOnItemSelectedListener(navListener);
            bindingNav = false;
        }
        content.removeAllViews();
        if (scrollView != null) scrollView.scrollTo(0, 0);
        if (page == 0) activationPage();
        else if (page == 1) settingsPage();
        else aboutPage();
    }

    // ------------------------------------------------------------------ shared components

    private MaterialCardView settingCard() {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(C_SURFACE_CONTAINER_LOW);
        card.setRadius(dp(20));
        card.setCardElevation(0f);
        card.setStrokeWidth(0);
        return card;
    }

    private LinearLayout cardBody(MaterialCardView card) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private LinearLayout cardContent(MaterialCardView card) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(14));
        card.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private void addCard(View card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        content.addView(card, lp);
    }

    private void title(String value) {
        TextView view = text(value, 20, C_ON_SURFACE, true);
        view.setPadding(dp(4), dp(18), dp(4), dp(10));
        content.addView(view);
    }

    private void sectionHint(String value) {
        TextView view = text(value, 12.5f, C_ON_SURFACE_VARIANT, false);
        view.setPadding(dp(4), 0, dp(4), dp(12));
        content.addView(view);
    }

    private void card(String heading, String body) {
        MaterialCardView card = settingCard();
        LinearLayout box = cardBody(card);
        TextView title = text(heading, 14.5f, C_ON_SURFACE, true);
        TextView detail = text(body, 13.5f, C_ON_SURFACE_VARIANT, false);
        detail.setPadding(0, dp(6), 0, 0);
        box.addView(title);
        box.addView(detail);
        addCard(card);
    }

    private void toggle(String heading, String summary, String key, boolean def) {
        MaterialCardView card = settingCard();
        LinearLayout row = cardContent(card);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(heading, 14.5f, C_ON_SURFACE, false);
        TextView detail = text(summary, 12, C_ON_SURFACE_VARIANT, false);
        detail.setPadding(0, dp(3), dp(8), 0);
        labels.addView(title);
        labels.addView(detail);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialSwitch switchView = new MaterialSwitch(this);
        switchView.setChecked(prefs.getBoolean(key, def));
        switchView.setOnCheckedChangeListener((button, checked) -> save(key, checked));
        row.addView(switchView);
        addCard(card);
    }

    private void actionCard(String heading, String summary, Runnable action) {
        MaterialCardView card = settingCard();
        LinearLayout row = cardContent(card);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(heading, 14.5f, C_PRIMARY, true);
        TextView detail = text(summary, 12, C_ON_SURFACE_VARIANT, false);
        detail.setPadding(0, dp(3), dp(8), 0);
        labels.addView(title);
        labels.addView(detail);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chevron = text("›", 22, C_ON_SURFACE_VARIANT, false);
        row.addView(chevron);

        card.setClickable(true);
        card.setFocusable(true);
        card.setRippleColor(ColorStateList.valueOf(alpha(C_PRIMARY, 0.10f)));
        card.setOnClickListener(v -> action.run());
        addCard(card);
    }

    private void seek(String heading, String key, int min, int max, int def, String suffix) {
        MaterialCardView card = settingCard();
        LinearLayout box = cardBody(card);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(heading, 14.5f, C_ON_SURFACE, false);
        int current = Math.max(min, Math.min(max, prefs.getInt(key, def)));
        TextView value = text(current + suffix, 13, C_PRIMARY, true);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(value);
        box.addView(header);

        Slider slider = new Slider(this);
        slider.setValueFrom(min);
        slider.setValueTo(max);
        slider.setStepSize(1f);
        slider.setValue(current);
        slider.setPadding(0, dp(4), 0, 0);
        slider.addOnChangeListener((bar, progress, fromUser) -> {
            int rounded = Math.round(progress);
            value.setText(rounded + suffix);
            if (fromUser) save(key, rounded);
        });
        box.addView(slider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addCard(card);
    }

    private void choice(String heading, String key, final String[] labels, int def) {
        MaterialCardView card = settingCard();
        LinearLayout box = cardBody(card);
        box.addView(text(heading, 14.5f, C_ON_SURFACE, false));

        final MaterialButtonToggleGroup group = new MaterialButtonToggleGroup(this);
        group.setSingleSelection(true);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setSelectionRequired(true);
        LinearLayout.LayoutParams groupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        groupLp.topMargin = dp(10);

        for (int i = 0; i < labels.length; i++) {
            MaterialButton button = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            button.setId(BASE_CHOICE_ID + i);
            button.setText(labels[i]);
            button.setAllCaps(false);
            button.setCheckable(true);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            button.setInsetTop(0);
            button.setInsetBottom(0);
            button.setTextSize(13.5f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            group.addView(button, lp);
        }

        final int checked = Math.max(0, Math.min(labels.length - 1, prefs.getInt(key, def)));
        initializingChoice = true;
        group.check(BASE_CHOICE_ID + checked);
        initializingChoice = false;
        paintChoiceState(group, BASE_CHOICE_ID + checked);

        group.addOnButtonCheckedListener((grid, checkedId, isChecked) -> {
            if (!isChecked) return;
            paintChoiceState(grid, checkedId);
            if (initializingChoice) return;
            save(key, checkedId - BASE_CHOICE_ID);
        });
        box.addView(group, groupLp);
        addCard(card);
    }

    private void paintChoiceState(MaterialButtonToggleGroup group, int checkedId) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (!(child instanceof MaterialButton)) continue;
            MaterialButton button = (MaterialButton) child;
            boolean selected = button.getId() == checkedId;
            button.setBackgroundTintList(ColorStateList.valueOf(
                    selected ? C_SECONDARY_CONTAINER : C_SURFACE_CONTAINER));
            button.setTextColor(selected ? C_ON_SECONDARY_CONTAINER : C_ON_SURFACE_VARIANT);
            button.setStrokeWidth(0);
        }
    }

    private void colorSetting(String heading, String key, final String fallback) {
        MaterialCardView card = settingCard();
        LinearLayout row = cardContent(card);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(heading, 14.5f, C_ON_SURFACE, false));
        TextView value = text(prefs.getString(key, fallback), 11.5f, C_ON_SURFACE_VARIANT, false);
        value.setPadding(0, dp(3), 0, 0);
        labels.addView(value);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View swatch = new View(this);
        try {
            swatch.setBackground(round(Color.parseColor(prefs.getString(key, fallback)), 12));
        } catch (Throwable ignored) {
            swatch.setBackground(round(C_OUTLINE, 12));
        }
        LinearLayout.LayoutParams swatchLp =
                new LinearLayout.LayoutParams(dp(34), dp(34));
        row.addView(swatch, swatchLp);

        card.setClickable(true);
        card.setRippleColor(ColorStateList.valueOf(alpha(C_PRIMARY, 0.10f)));
        card.setOnClickListener(v -> {
            EditText input = dialogInput("#AARRGGBB", prefs.getString(key, fallback));
            new MaterialAlertDialogBuilder(this)
                    .setTitle(heading)
                    .setView(padded(input))
                    .setNegativeButton("取消", null)
                    .setPositiveButton("保存", (dialog, which) -> {
                        String value1 = input.getText().toString().trim();
                        try {
                            Color.parseColor(value1);
                            prefs.edit().putString(key, value1).apply();
                            OxygenApplication.syncPreferences(this);
                            showPage(1);
                        } catch (Throwable error) {
                            Toast.makeText(this, "颜色格式无效", Toast.LENGTH_LONG).show();
                        }
                    }).show();
        });
        addCard(card);
    }

    private EditText dialogInput(String hint, String initial) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setText(initial);
        input.setTextColor(C_ON_SURFACE);
        return input;
    }

    private View padded(View view) {
        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(dp(24), dp(8), dp(24), 0);
        frame.addView(view);
        return frame;
    }

    private static int alpha(int color, float ratio) {
        int a = Math.max(0, Math.min(255, Math.round(255 * ratio)));
        return (color & 0x00ffffff) | (a << 24);
    }

    // ------------------------------------------------------------------ pages

    private boolean isScopeActive(String prefix) {
        long nowBoot = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        long seenBoot = prefs.getLong(prefix + "_boot_marker_ms", 0L);
        long seen = prefs.getLong(prefix + "_last_seen_wall", 0L);
        return seen > 0L && seenBoot > 0L && Math.abs(nowBoot - seenBoot) <= 120000L;
    }

    private void activationPage() {
        boolean systemUi = isScopeActive("systemui");
        boolean launcher = isScopeActive("launcher");

        MaterialCardView hero = settingCard();
        hero.setCardBackgroundColor(C_SECONDARY_CONTAINER);
        LinearLayout heroBox = cardBody(hero);
        heroBox.setGravity(Gravity.CENTER);
        heroBox.setPadding(dp(20), dp(26), dp(20), dp(26));
        TextView state = text(systemUi ? "已激活" : "未激活", 28,
                systemUi ? C_ON_SECONDARY_CONTAINER : C_ERROR, true);
        state.setGravity(Gravity.CENTER);
        TextView caption = text(systemUi ? "SystemUI 已加载 Water 模块" : "尚未收到 SystemUI 加载信号",
                12.5f, C_ON_SECONDARY_CONTAINER, false);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0, dp(6), 0, 0);
        heroBox.addView(state);
        heroBox.addView(caption);
        addCard(hero);

        activationStatusRow("SystemUI", systemUi);
        activationStatusRow("Launcher", launcher);

        title("设备信息");
        card("设备型号", Build.MANUFACTURER + " " + Build.MODEL);
        card("Android 版本", "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        card("系统版本", Build.DISPLAY == null || Build.DISPLAY.isEmpty() ? "未提供" : Build.DISPLAY);
        card("处理器架构", Build.SUPPORTED_ABIS.length == 0 ? "未知" : Build.SUPPORTED_ABIS[0]);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        card("屏幕分辨率", dm.widthPixels + " × " + dm.heightPixels + " px · "
                + String.format(Locale.getDefault(), "%.2f", dm.density) + " 倍密度");
    }

    private void activationStatusRow(String name, boolean active) {
        MaterialCardView card = settingCard();
        LinearLayout row = cardContent(card);
        row.addView(text(name, 15.5f, C_ON_SURFACE, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView status = text(active ? "已激活" : "未激活", 13, active ? C_PRIMARY : C_ERROR, true);
        row.addView(status);
        addCard(card);
    }

    private void restartProcess(final String packageName, final String label) {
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
            title("功能中心");
            sectionHint("选择功能分类 · 大图标卡片布局");

            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(2);
            grid.setUseDefaultMargins(false);
            categoryCard(grid, dp(158), "锁屏与指纹", "锁屏视觉、快捷磁贴与指纹反馈", "fingerprint", 0);
            categoryCard(grid, dp(158), "桌面设置", "重构桌面入场动画与曲线控制", "apps", 1);
            categoryCard(grid, dp(158), "视觉外观", "位置、尺寸与透明度", "palette", 2);
            categoryCard(grid, dp(158), "安全保护", "异常保护与状态检查", "shield", 3);
            categoryCard(grid, dp(158), "快捷磁贴与通知", "基础尺寸微调与通知卡片", "tune", 4);
            categoryCard(grid, dp(158), "手势侧边栏", "边缘返回手势呼出最近应用侧栏", "apps", 5);
            categoryCard(grid, dp(158), "状态栏时钟", "时钟背景与颜色", "status", 7);
            categoryCard(grid, dp(158), "Water Super Island", "媒体动态胶囊与播放控制", "music", 9);
            content.addView(grid, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            title("重启操作");
            actionCard("重启桌面作用域", "重新启动 crDroid Launcher 进程，使桌面作用域重新加载（com.android.launcher3）",
                    () -> restartProcess("com.android.launcher3", "桌面作用域"));
            actionCard("重启 SystemUI", "重新启动系统界面（com.android.systemui）",
                    () -> restartProcess("com.android.systemui", "SystemUI"));
            return;
        }

        MaterialButton back = new MaterialButton(this);
        back.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        back.setStrokeWidth(0);
        back.setTextColor(C_PRIMARY);
        back.setText("‹   所有功能");
        back.setAllCaps(false);
        back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        back.setInsetTop(0);
        back.setInsetBottom(0);
        back.setOnClickListener(v -> { settingsSection = -1; showPage(1); });
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        backLp.bottomMargin = dp(4);
        content.addView(back, backLp);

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
            case 9:
                superIslandSettings();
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
                              String description, String symbol, final int section) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(C_SURFACE_CONTAINER);
        card.setRadius(dp(24));
        card.setCardElevation(0f);
        card.setStrokeWidth(0);
        card.setClickable(true);
        card.setRippleColor(ColorStateList.valueOf(alpha(C_PRIMARY, 0.10f)));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(10), dp(12), dp(10), dp(10));
        card.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        IconView icon = new IconView(this, symbol, C_ON_SECONDARY_CONTAINER);
        icon.setBackground(round(C_SECONDARY_CONTAINER, 24));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(68), dp(68));
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        iconLp.bottomMargin = dp(10);
        box.addView(icon, iconLp);

        TextView heading = text(name, 14.5f, C_ON_SURFACE, true);
        heading.setGravity(Gravity.CENTER);
        heading.setMaxLines(2);
        box.addView(heading);

        TextView summary = text(description, 11.5f, C_ON_SURFACE_VARIANT, false);
        summary.setGravity(Gravity.CENTER);
        summary.setMaxLines(2);
        summary.setPadding(0, dp(4), 0, 0);
        box.addView(summary);

        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = tileSize;
        lp.setMargins(dp(5), dp(5), dp(5), dp(7));
        grid.addView(card, lp);
        card.setOnClickListener(v -> { settingsSection = section; showPage(1); });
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
        actionCard("解除自动禁用", "清除保护状态并允许重新加载特效", () -> {
            prefs.edit().putBoolean("auto_disabled", false).putInt("rapid_restart_count", 0)
                    .putLong("last_systemui_start_elapsed", 0L).putLong("restart_boot_marker_ms", 0L).apply();
            OxygenApplication.syncPreferences(this);
            Toast.makeText(this, "已解除自动禁用；请重启 SystemUI 后生效", Toast.LENGTH_LONG).show();
        });
        card("保护说明", "保护功能默认关闭。开启后依据短时间内 SystemUI 重启次数判断异常循环，并非读取系统崩溃原因。");
        card("安全边界", "Water 只负责视觉反馈，不修改指纹认证结果、不绕过锁屏认证，也不读取或导出指纹数据。");
    }

    private void safetyWarningCard() {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(C_ERROR_CONTAINER);
        card.setRadius(dp(20));
        card.setCardElevation(0f);
        card.setStrokeColor(C_ERROR);
        card.setStrokeWidth(dp(1));

        LinearLayout box = cardBody(card);
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView mark = text("❗", 18, C_ERROR, false);
        TextView title = text("安全警告", 15.5f, C_ERROR, true);
        title.setPadding(dp(6), 0, 0, 0);
        heading.addView(mark);
        heading.addView(title);
        TextView body = text("该模块修改了SystemUI，launcher，若您使用了其他模块修改这些应用，可能会导致系统崩溃，甚至设备变砖，就算您单独使用这个模块，也有可能导致设备损坏的风险，使用即代表您愿意承担该模块带来的一切后果，若您不同意，请立即退出并卸载模块",
                12.5f, C_ON_ERROR_CONTAINER, false);
        body.setPadding(0, dp(10), 0, 0);
        box.addView(heading);
        box.addView(body);
        addCard(card);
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
        MaterialCardView card = settingCard();
        LinearLayout box = cardBody(card);
        box.addView(text("杂志签名文字", 14.5f, C_ON_SURFACE, false));
        String current = prefs.getString("hyper_clock_signature", "");
        TextView value = text(current.isEmpty() ? "未设置 · 点击编辑" : current, 12, C_ON_SURFACE_VARIANT, false);
        value.setPadding(0, dp(3), 0, 0);
        box.addView(value);
        card.setClickable(true);
        card.setRippleColor(ColorStateList.valueOf(alpha(C_PRIMARY, 0.10f)));
        card.setOnClickListener(v -> {
            EditText input = dialogInput("输入短签名或一句话", prefs.getString("hyper_clock_signature", ""));
            input.setSingleLine(false);
            input.setMaxLines(2);
            new MaterialAlertDialogBuilder(this)
                    .setTitle("杂志签名")
                    .setView(padded(input))
                    .setNegativeButton("取消", null)
                    .setNeutralButton("清除", (dialog, which) -> {
                        prefs.edit().putString("hyper_clock_signature", "").apply();
                        OxygenApplication.syncPreferences(this);
                        showPage(1);
                    })
                    .setPositiveButton("保存", (dialog, which) -> {
                        String value1 = input.getText().toString().trim();
                        if (value1.length() > 48) value1 = value1.substring(0, 48);
                        prefs.edit().putString("hyper_clock_signature", value1).apply();
                        OxygenApplication.syncPreferences(this);
                        showPage(1);
                    }).show();
        });
        addCard(card);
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

    private void customWidgetSettings() {
        title("锁屏编辑器");
        toggle("启用自定义锁屏控件", "启用后显示自定义布局", "lockscreen_widgets_enabled", false);
        toggle("隐藏系统原生锁屏时钟", "只隐藏系统时钟组件，不影响锁屏验证；关闭后恢复", "lockscreen_hide_native_clock", false);
        card("可视化预览", "在上方预览中直接拖动控件调整位置；点选控件后可编辑属性。预览为排版示意。控件只在锁屏界面显示；通知栏、控制中心和其他界面不会显示。");
        JSONArray array = readWidgetLayout();
        WidgetPreviewView preview = new WidgetPreviewView(this, array);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewLp.bottomMargin = dp(12);
        content.addView(preview, previewLp);
        actionCard("＋ 添加控件", "每种控件有独立外观：数字时钟、模拟表盘、日历、天气卡、电量条、胶囊、圆环等", () -> {
            String[] names = {"数字时钟", "模拟时钟", "日期", "日历卡片", "天气卡片（手动文字）", "电量条", "文字 / 签名", "胶囊 / 标签", "装饰圆环"};
            new MaterialAlertDialogBuilder(this).setTitle("选择控件类别").setItems(names, (d, which) -> {
                String[] types = {"clock", "analog", "date", "calendar", "weather", "battery", "text", "pill", "ring"};
                JSONObject item = new JSONObject();
                try {
                    item.put("type", types[which]);
                    item.put("text", which == 6 ? "Your signature" : which == 7 ? "快捷标签" : which == 4 ? "天气" : "");
                    item.put("x", 8);
                    item.put("y", 8 + readWidgetLayout().length() * 9);
                    item.put("w", (which == 1 || which == 8) ? 26 : (which == 3 || which == 4 || which == 5) ? 52 : 84);
                    item.put("h", (which == 1 || which == 8) ? 26 : 18);
                    item.put("size", which == 0 ? 48 : 18);
                    item.put("color", "#FFFFFFFF");
                    item.put("background", (which == 7 || which == 3 || which == 4 || which == 5) ? "#66333333" : "#00000000");
                    item.put("alpha", 100);
                    item.put("radius", 18);
                    item.put("style", 0);
                    showWidgetPresets(item, () -> {
                        JSONArray current = readWidgetLayout();
                        current.put(item);
                        saveWidgetLayout(current);
                        showPage(1);
                    });
                } catch (Throwable error) {
                    Toast.makeText(this, "创建控件失败", Toast.LENGTH_SHORT).show();
                }
            }).show();
        });
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            final int index = i;
            final JSONObject selected = item;
            String type = item.optString("type", "text");
            actionCard(type + " · " + item.optString("text", ""),
                    "预设 " + item.optInt("style", 0) + " · 位置 " + item.optInt("x", 0) + "% / "
                            + item.optInt("y", 0) + "% · 点击编辑",
                    () -> editWidget(index, selected));
        }
        card("控件说明", "预设优先使用 Android 系统自带字体族与字重组合，搭配不同排版；不直接搬运其他 ROM 的专有资源。胶囊是视觉控件，不会执行锁屏快捷操作。");
    }

    private void showWidgetPresets(final JSONObject item, final Runnable done) {
        String type = item.optString("type", "text");
        String[] names;
        if ("clock".equals(type)) names = new String[]{"Hyper 大字", "留白细体", "纵向双行", "秒钟动态", "圆润 AM/PM", "宽距时尚", "复古衬线", "海报标题", "角落轻量", "粗体焦点"};
        else if ("analog".equals(type)) names = new String[]{"极简刻度", "经典表盘", "双圈表盘"};
        else if ("calendar".equals(type)) names = new String[]{"大日期卡", "紧凑日历", "月份强调"};
        else if ("weather".equals(type)) names = new String[]{"天气标签", "天气信息卡", "极简天气"};
        else if ("battery".equals(type)) names = new String[]{"横向电量条", "磨砂电量卡", "极简百分比"};
        else if ("date".equals(type)) names = new String[]{"星期 · 月份", "短日期", "数字日期", "细字星期", "大写月份"};
        else if ("text".equals(type)) names = new String[]{"极简签名", "轻盈细体", "粗体标题", "杂志衬线", "等宽科技"};
        else if ("pill".equals(type) || "button".equals(type)) names = new String[]{"浮层玻璃胶囊", "实色圆角标签", "轻描边胶囊", "柔雾磨砂块", "紧凑微标签"};
        else names = new String[]{"极细描边环", "粗线强调环", "双层光环", "柔和底盘环", "弧形强调环"};
        new MaterialAlertDialogBuilder(this).setTitle("选择样式预设").setItems(names, (d, n) -> {
            try {
                item.put("style", n);
                if ("clock".equals(type)) {
                    int[] z = {52, 46, 48, 42, 40, 50, 48, 56, 30, 68};
                    item.put("size", z[n]);
                    item.put("w", n == 8 ? 48 : 88);
                    item.put("h", n == 2 || n == 3 || n == 6 || n == 7 || n == 9 ? 30 : 20);
                    String[] clockFormats = {"HH:mm", "HH:mm", "HH:mm", "HH:mm:ss", "h:mm a", "HH : mm", "HH.mm", "HH:mm", "h:mm", "HH:mm"};
                    item.put("format", clockFormats[n]);
                    item.put("weight", new int[]{600, 300, 500, 500, 500, 300, 400, 700, 300, 800}[n]);
                    item.put("shadow", n == 0 || n == 9);
                } else if ("date".equals(type)) {
                    String[] f = {"EEEE, MMM d", "MMM d", "yyyy.MM.dd", "EEE · MMM d", "MMMM"};
                    item.put("format", f[n]);
                    item.put("size", new int[]{17, 15, 16, 18, 24}[n]);
                    item.put("h", 14);
                } else if ("text".equals(type)) {
                    item.put("size", new int[]{18, 20, 24, 22, 18}[n]);
                } else if ("analog".equals(type)) {
                    item.put("w", 30);
                    item.put("h", 30);
                } else if ("calendar".equals(type)) {
                    item.put("w", 52);
                    item.put("h", 22);
                    item.put("background", new String[]{"#55333333", "#66333333", "#55333333"}[n]);
                } else if ("weather".equals(type)) {
                    item.put("w", 58);
                    item.put("h", 18);
                    item.put("background", new String[]{"#55333333", "#66333333", "#44333333"}[n]);
                } else if ("battery".equals(type)) {
                    item.put("w", 48);
                    item.put("h", 14);
                    item.put("background", "#55333333");
                } else if ("pill".equals(type) || "button".equals(type)) {
                    String[] bg = {"#55333333", "#FF6750A4", "#00333333", "#443F4655", "#66333333"};
                    item.put("background", bg[n]);
                    item.put("radius", new int[]{28, 16, 28, 22, 12}[n]);
                    item.put("stroke", n == 2);
                    item.put("strokeColor", "#99FFFFFF");
                    item.put("size", new int[]{15, 16, 15, 16, 13}[n]);
                    item.put("h", 12);
                } else {
                    item.put("w", 26);
                    item.put("h", 26);
                }
                done.run();
            } catch (Throwable error) {
                Toast.makeText(this, "应用预设失败", Toast.LENGTH_SHORT).show();
            }
        }).show();
    }

    private void editWidget(final int index, final JSONObject original) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(10), dp(24), dp(12));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(panel);

        TextView hint = text("可直接在上方画布拖动位置。下面只调整外观，所有变化保存后生效。", 12.5f, C_ON_SURFACE_VARIANT, false);
        panel.addView(hint);

        final EditText textInput = dialogInput("控件文字 / 签名", original.optString("text", ""));
        panel.addView(textInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        MaterialButton preset = new MaterialButton(this);
        preset.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        preset.setStrokeWidth(0);
        preset.setTextColor(C_PRIMARY);
        preset.setText("✦ 选择外观预设");
        preset.setAllCaps(false);
        preset.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        preset.setInsetTop(0);
        preset.setInsetBottom(0);
        panel.addView(preset);
        preset.setOnClickListener(v -> showWidgetPresets(original, () -> editWidget(index, original)));

        final String[] colors = {"#FFFFFFFF", "#FFD0BCFF", "#FF8BDCFF", "#FFFFD180", "#FF8CF0C2", "#FFFF8A80"};
        final String[] backgrounds = {"#00000000", "#55333333", "#88333333", "#FF6750A4", "#FF343B4B"};
        final String[] chosenColor = {original.optString("color", "#FFFFFFFF")};
        final String[] chosenBg = {original.optString("background", "#00000000")};

        panel.addView(text("文字颜色", 13, C_ON_SURFACE, false));
        LinearLayout colorRow = new LinearLayout(this);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(colorRow);
        for (String color : colors) {
            TextView swatch = text("●", 24, Color.parseColor(color), false);
            swatch.setGravity(Gravity.CENTER);
            swatch.setOnClickListener(v -> chosenColor[0] = color);
            colorRow.addView(swatch, new LinearLayout.LayoutParams(0, dp(48), 1f));
        }

        final boolean batteryWidget = "battery".equals(original.optString("type", ""));
        final String[] chosenBatteryBarColor = {original.optString("batteryBarColor", original.optString("color", "#FFFFFFFF"))};
        final String[] chosenBatteryBoltColor = {original.optString("batteryBoltColor", original.optString("batteryBarColor", original.optString("color", "#FFFFFFFF")))};
        if (batteryWidget) {
            TextView barTitle = text("电量进度条颜色", 13, C_ON_SURFACE, false);
            barTitle.setPadding(0, dp(10), 0, 0);
            panel.addView(barTitle);
            LinearLayout barRow = new LinearLayout(this);
            barRow.setGravity(Gravity.CENTER_VERTICAL);
            panel.addView(barRow);
            for (String c : colors) {
                TextView swatch = text("●", 24, Color.parseColor(c), false);
                swatch.setGravity(Gravity.CENTER);
                swatch.setOnClickListener(v -> chosenBatteryBarColor[0] = c);
                barRow.addView(swatch, new LinearLayout.LayoutParams(0, dp(44), 1f));
            }
            TextView boltTitle = text("充电闪电图标颜色", 13, C_ON_SURFACE, false);
            boltTitle.setPadding(0, dp(8), 0, 0);
            panel.addView(boltTitle);
            LinearLayout boltRow = new LinearLayout(this);
            boltRow.setGravity(Gravity.CENTER_VERTICAL);
            panel.addView(boltRow);
            for (String c : colors) {
                TextView swatch = text("ϟ", 24, Color.parseColor(c), false);
                swatch.setGravity(Gravity.CENTER);
                swatch.setOnClickListener(v -> chosenBatteryBoltColor[0] = c);
                boltRow.addView(swatch, new LinearLayout.LayoutParams(0, dp(44), 1f));
            }
        }

        TextView bgTitle = text("背景样式", 13, C_ON_SURFACE, false);
        bgTitle.setPadding(0, dp(10), 0, 0);
        panel.addView(bgTitle);
        LinearLayout bgRow = new LinearLayout(this);
        bgRow.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(bgRow);
        for (String bg : backgrounds) {
            TextView chip = text("●", 22, Color.parseColor(bg), false);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(round(C_SURFACE_VARIANT, 12));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            cp.setMargins(dp(2), dp(4), dp(2), dp(4));
            bgRow.addView(chip, cp);
            chip.setOnClickListener(v -> chosenBg[0] = bg);
        }

        final java.util.LinkedHashMap<String, SeekBar> sliders = new java.util.LinkedHashMap<>();
        final java.util.LinkedHashMap<String, Integer> offsets = new java.util.LinkedHashMap<>();
        String[][] defs = {{"size", "字号", "8"}, {"w", "控件宽度", "4"}, {"h", "控件高度", "4"}, {"alpha", "透明度", "0"}};
        int[] initial = {original.optInt("size", 28), original.optInt("w", 84), original.optInt("h", 16), original.optInt("alpha", 100)};
        int[] limits = {120, 100, 60, 100};
        for (int i = 0; i < defs.length; i++) {
            final String key = defs[i][0];
            final int min = Integer.parseInt(defs[i][2]);
            final int max = limits[i];
            final TextView label = text(defs[i][1] + " · " + initial[i], 13, C_ON_SURFACE, false);
            label.setPadding(0, dp(12), 0, dp(2));
            panel.addView(label);
            SeekBar seek = new SeekBar(this);
            seek.setMax(max - min);
            seek.setProgress(Math.max(0, Math.min(max - min, initial[i] - min)));
            panel.addView(seek);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    label.setText(defsLabel(key) + " · " + (progress + min));
                }
                public void onStartTrackingTouch(SeekBar bar) { }
                public void onStopTrackingTouch(SeekBar bar) { }
            });
            sliders.put(key, seek);
            offsets.put(key, min);
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("可视化编辑控件")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setNeutralButton("删除", (d, w) -> {
                    JSONArray current = readWidgetLayout(), next = new JSONArray();
                    for (int n = 0; n < current.length(); n++) if (n != index) next.put(current.opt(n));
                    saveWidgetLayout(next);
                    showPage(1);
                })
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        JSONObject updated = new JSONObject(original.toString());
                        updated.put("text", textInput.getText().toString());
                        for (String key : sliders.keySet()) updated.put(key, sliders.get(key).getProgress() + offsets.get(key));
                        updated.put("color", chosenColor[0]);
                        updated.put("background", chosenBg[0]);
                        if (batteryWidget) {
                            updated.put("batteryBarColor", chosenBatteryBarColor[0]);
                            updated.put("batteryBoltColor", chosenBatteryBoltColor[0]);
                        }
                        JSONArray current = readWidgetLayout(), next = new JSONArray();
                        for (int n = 0; n < current.length(); n++) next.put(n == index ? updated : current.opt(n));
                        saveWidgetLayout(next);
                        showPage(1);
                    } catch (Throwable error) {
                        Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private String defsLabel(String key) {
        if ("size".equals(key)) return "字号";
        if ("w".equals(key)) return "控件宽度";
        if ("h".equals(key)) return "控件高度";
        return "透明度";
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
        toggle("启用半透明 Dock 底座", "仅在四个可见图标周围绘制紧凑悬浮胶囊，不铺满整个底部区域；图标仍然独立可点击", "dock_glass_enabled", false);
        colorSetting("底座颜色", "dock_glass_color", "#B820242C");
        seek("底座透明度", "dock_glass_alpha", 10, 100, 68, "%");
        seek("底栏宽度", "dock_glass_width", 1, 800, 180, " dp");
        seek("底栏高度", "dock_glass_height", 1, 240, 64, " dp");
        seek("图标吸附间距", "dock_glass_icon_gap", 0, 80, 8, " dp");
        seek("底栏上下位置", "dock_glass_offset_y", -200, 200, -10, " dp");
        seek("底座圆角", "dock_glass_radius", 0, 100, 32, " dp");
        seek("左右内边距", "dock_glass_padding_h", 0, 96, 8, " dp");
        seek("上下内边距", "dock_glass_padding_v", 0, 80, 8, " dp");
        seek("边缘高光", "dock_glass_stroke_alpha", 0, 100, 34, "%");
        title("桌面图标");
        toggle("启用 Dock 图标微调", "只调整底部 Dock 中识别到的应用图标，不改动桌面网格与应用点击区域", "desktop_icon_tuning_enabled", false);
        seek("Dock 图标大小", "desktop_icon_scale", 1, 180, 100, "%");
        seek("Dock 图标透明度", "desktop_icon_alpha", 0, 100, 100, "%");
        card("图片背景", "自定义图片底座将在下一阶段接入文件选择与跨进程安全读取；当前先完成稳定的纯色半透明底座。");
        card("悬浮底栏说明", "底栏是独立添加到 Launcher3 DragLayer 的圆角胶囊视图，位于四个 Dock 图标下方；启用时会把四个图标吸附到一起并上移到胶囊上。可单独调节底栏宽度、高度、图标间距和垂直位置。关闭后恢复图标原始位置与大小。");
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
        } catch (Throwable ignored) {
            card("当前版本", "无法读取");
        }
        card("运行环境", "Android 11+ · LSPosed Modern API 102 · SystemUI / Launcher3");
        card("开发者", "梦");
        safetyWarningCard();
        actionCard("查看更新日志", "查看当前版本的功能变化与兼容性说明", () -> new MaterialAlertDialogBuilder(this)
                .setTitle("Water 更新日志")
                .setMessage("2.2.17 · Build 68\n\n• 修复锁屏时钟可能完全不显示的问题。\n• 设置界面重构为 Material 3，支持 Android 12+ 动态取色。\n\n注意：云端编译和 APK 结构检查不等于真实设备实测；仍需在目标设备上验证锁屏显示。")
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
                if (value instanceof Boolean || value instanceof Integer || value instanceof Long
                        || value instanceof Float || value instanceof String) {
                    values.put(entry.getKey(), value);
                }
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
                byte[] buffer = new byte[4096];
                int count;
                while ((count = in.read(buffer)) != -1) json.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
            }
            JSONObject root = new JSONObject(json.toString());
            if (!"water-config".equals(root.optString("format"))) throw new IllegalArgumentException("这不是 Water 配置备份文件");
            JSONObject values = root.getJSONObject("preferences");
            SharedPreferences.Editor editor = prefs.edit().clear();
            Iterator<String> keys = values.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = values.get(key);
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

    // ------------------------------------------------------------------ startup dialogs

    private void showStartupSafetyWarning() {
        if (prefs.getBoolean("dismiss_startup_safety_warning", false)) {
            showChangelogIfUpdated();
            return;
        }
        TextView warning = text("该模块修改了SystemUI，launcher，若您使用了其他模块修改这些应用，可能会导致系统崩溃，甚至设备变砖，就算您单独使用这个模块，也有可能导致设备损坏的风险，使用即代表您愿意承担该模块带来的一切后果，若您不同意，请立即退出并卸载模块",
                14, C_ON_ERROR_CONTAINER, false);
        warning.setPadding(dp(20), dp(18), dp(20), dp(18));
        warning.setBackground(round(C_ERROR_CONTAINER, 20));
        new MaterialAlertDialogBuilder(this)
                .setTitle("❗ 安全警告")
                .setView(padded(warning))
                .setCancelable(false)
                .setPositiveButton("我已了解", (dialog, which) -> showChangelogIfUpdated())
                .show();
    }

    private void showChangelogIfUpdated() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            int versionCode = (int) (Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode);
            if (prefs.getInt(PREF_LAST_CHANGELOG_VERSION, -1) == versionCode) return;
            new MaterialAlertDialogBuilder(this)
                    .setTitle("更新日志")
                    .setMessage("Water 2.2.17 更新内容：\n\n• 修复锁屏时钟可能完全不显示的问题：原生时钟只在自定义时钟真正渲染后隐藏，解锁或渲染失败时自动恢复。\n• 修复入场动画被中断后时钟停留在透明状态的问题。\n• 设置界面全面重构为 Material 3，支持 Android 12+ 动态取色。\n\n注意：不同 ROM 的 SystemUI 视图结构可能不同，未识别到的视图会保持系统原样；实际锁屏显示仍需设备测试。")
                    .setPositiveButton("我知道了", (dialog, which) -> prefs.edit().putInt(PREF_LAST_CHANGELOG_VERSION, versionCode).apply())
                    .setOnCancelListener(dialog -> prefs.edit().putInt(PREF_LAST_CHANGELOG_VERSION, versionCode).apply())
                    .show();
        } catch (Throwable ignored) { }
    }

    private void save(String key, Object value) {
        SharedPreferences.Editor editor = prefs.edit().putString("last_change", key);
        if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer) editor.putInt(key, (Integer) value);
        editor.commit();
        OxygenApplication.syncPreferences(this);
    }

    // ------------------------------------------------------------------ custom views

    private final class IconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String kind;
        private final int tint;
        IconView(Context context, String kind, int tint) {
            super(context);
            this.kind = kind;
            this.tint = tint;
            setContentDescription(kind.equals("shield") ? "安全保护" : kind);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float s = Math.min(getWidth(), getHeight()) * 0.84f;
            canvas.save();
            canvas.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
            canvas.scale(s / 48f, s / 48f);
            paint.setColor(tint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            Path p = new Path();
            if (kind.equals("shield")) {
                p.moveTo(24, 3); p.lineTo(41, 9); p.lineTo(39, 27);
                p.cubicTo(38, 36, 31, 42, 24, 45);
                p.cubicTo(17, 42, 10, 36, 9, 27);
                p.lineTo(7, 9); p.close();
                canvas.drawPath(p, paint);
                p.reset();
                p.moveTo(16, 24); p.lineTo(22, 30); p.lineTo(33, 18);
                canvas.drawPath(p, paint);
            } else if (kind.equals("fingerprint")) {
                for (int i = 0; i < 4; i++) {
                    RectF r = new RectF(8 + i * 3, 7 + i * 3, 40 - i * 3, 41 - i * 3);
                    canvas.drawArc(r, 205, 130, false, paint);
                }
                p.moveTo(24, 13);
                p.cubicTo(13, 13, 12, 25, 15, 32);
                canvas.drawPath(p, paint);
                p.reset();
                p.moveTo(33, 18);
                p.cubicTo(36, 26, 34, 34, 30, 40);
                canvas.drawPath(p, paint);
            } else if (kind.equals("spark")) {
                p.moveTo(24, 3); p.lineTo(28, 19); p.lineTo(45, 24); p.lineTo(28, 29);
                p.lineTo(24, 45); p.lineTo(20, 29); p.lineTo(3, 24); p.lineTo(20, 19);
                p.close();
                canvas.drawPath(p, paint);
            } else if (kind.equals("apps")) {
                for (int y = 0; y < 2; y++) {
                    for (int x = 0; x < 2; x++) {
                        canvas.drawRoundRect(new RectF(7 + x * 18, 7 + y * 18,
                                21 + x * 18, 21 + y * 18), 4, 4, paint);
                    }
                }
            } else if (kind.equals("palette")) {
                canvas.drawCircle(24, 24, 19, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(17, 17, 3, paint);
                canvas.drawCircle(29, 14, 3, paint);
                canvas.drawCircle(34, 25, 3, paint);
            } else if (kind.equals("status")) {
                canvas.drawCircle(24, 24, 18, paint);
                p.moveTo(14, 24); p.lineTo(21, 31); p.lineTo(34, 16);
                canvas.drawPath(p, paint);
            } else if (kind.equals("music")) {
                canvas.drawCircle(17, 32, 6, paint);
                canvas.drawCircle(33, 28, 6, paint);
                p.moveTo(23, 32); p.lineTo(23, 14); p.lineTo(39, 10); p.lineTo(39, 28);
                canvas.drawPath(p, paint);
            } else if (kind.equals("tune")) {
                p.moveTo(8, 14); p.lineTo(40, 14);
                p.moveTo(8, 24); p.lineTo(40, 24);
                p.moveTo(8, 34); p.lineTo(40, 34);
                canvas.drawPath(p, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(18, 14, 4, paint);
                canvas.drawCircle(31, 24, 4, paint);
                canvas.drawCircle(22, 34, 4, paint);
            } else {
                canvas.drawCircle(24, 24, 18, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(24, 14, 2, paint);
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawArc(new RectF(13, 20, 35, 38), 200, 140, false, paint);
            }
            canvas.restore();
        }
    }

    private final class WidgetPreviewView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final JSONArray items;
        private int selected = -1;
        private float lastX, lastY;
        private boolean dragged = false;
        WidgetPreviewView(Context c, JSONArray data) {
            super(c);
            items = data;
            setClickable(true);
        }
        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) width = dp(408);
            int height = Math.round(width * 502f / 408f);
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
                height = Math.min(height, MeasureSpec.getSize(heightMeasureSpec));
            }
            setMeasuredDimension(width, height);
        }
        private boolean hit(float x, float y, int i) {
            JSONObject o = items.optJSONObject(i);
            if (o == null || !o.optBoolean("enabled", true)) return false;
            float ox = getWidth() * o.optInt("x", 8) / 100f, oy = getHeight() * o.optInt("y", 8) / 100f;
            float ow = getWidth() * o.optInt("w", 84) / 100f, oh = getHeight() * o.optInt("h", 18) / 100f;
            return x >= ox && x <= ox + ow && y >= oy && y <= oy + oh;
        }
        private void text(Canvas c, String value, float x, float y, float size, int color, boolean bold) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextSize(size);
            paint.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(value, x, y, paint);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff171b27);
            canvas.drawRoundRect(0, 0, w, h, dp(22), dp(22), paint);
            paint.setColor(0xff343b4b);
            canvas.drawCircle(w * .82f, h * .12f, dp(23), paint);
            text(canvas, "408 × 502  ·  LOCKSCREEN", w / 2, h * .045f, dp(9), 0xffaeb6c8, true);
            text(canvas, "星期五 · 11月27日", w / 2, h * .11f, dp(13), 0xffe8eaf2, false);
            text(canvas, "点控件选择 · 拖动调整位置", w / 2, h * .18f, dp(11), 0xffbfc5d4, false);
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null || !o.optBoolean("enabled", true)) continue;
                float x = w * o.optInt("x", 8) / 100f, y = h * o.optInt("y", 8) / 100f;
                float ww = w * o.optInt("w", 84) / 100f, hh = h * o.optInt("h", 18) / 100f;
                String type = o.optString("type", "text");
                int color;
                try { color = Color.parseColor(o.optString("color", "#FFFFFFFF")); }
                catch (Throwable e) { color = Color.WHITE; }
                int bg;
                try { bg = Color.parseColor(o.optString("background", "#00000000")); }
                catch (Throwable e) { bg = Color.TRANSPARENT; }
                if (bg != Color.TRANSPARENT) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(bg);
                    canvas.drawRoundRect(x, y, x + ww, y + hh, dp(9), dp(9), paint);
                }
                paint.setColor(color);
                paint.setStyle(Paint.Style.FILL);
                if ("ring".equals(type) || "analog".equals(type)) {
                    float cx = x + ww / 2, cy = y + hh / 2, r = Math.min(ww, hh) * .42f;
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1.5f));
                    canvas.drawCircle(cx, cy, r, paint);
                    if ("analog".equals(type)) {
                        for (int k = 0; k < 12; k++) {
                            double q = Math.PI * k / 6 - Math.PI / 2;
                            canvas.drawLine(cx + (float) Math.cos(q) * r * .78f, cy + (float) Math.sin(q) * r * .78f,
                                    cx + (float) Math.cos(q) * r * .94f, cy + (float) Math.sin(q) * r * .94f, paint);
                        }
                        paint.setStrokeWidth(dp(2));
                        canvas.drawLine(cx, cy, cx, cy - r * .48f, paint);
                        canvas.drawLine(cx, cy, cx + r * .35f, cy, paint);
                    } else {
                        canvas.drawArc(x, y, x + ww, y + hh, 210, 250, false, paint);
                    }
                    paint.setStyle(Paint.Style.FILL);
                } else if ("battery".equals(type)) {
                    int barColor;
                    try { barColor = Color.parseColor(o.optString("batteryBarColor", o.optString("color", "#FFFFFFFF"))); }
                    catch (Throwable ignored) { barColor = color; }
                    int boltColor;
                    try { boltColor = Color.parseColor(o.optString("batteryBoltColor", o.optString("batteryBarColor", o.optString("color", "#FFFFFFFF")))); }
                    catch (Throwable ignored) { boltColor = barColor; }
                    text(canvas, "82%", x + ww / 2, y + hh * .42f, Math.max(dp(10), hh * .35f), color, true);
                    paint.setColor(barColor & 0x55ffffff);
                    canvas.drawRoundRect(x + ww * .12f, y + hh * .65f, x + ww * .88f, y + hh * .82f, dp(4), dp(4), paint);
                    paint.setColor(barColor);
                    canvas.drawRoundRect(x + ww * .12f, y + hh * .65f, x + ww * .12f + ww * .76f * .82f, y + hh * .82f, dp(4), dp(4), paint);
                    paint.setColor(boltColor);
                    paint.setStyle(Paint.Style.FILL);
                    Path bolt = new Path();
                    float bx = x + ww * .80f, by = y + hh * .08f, bw = ww * .12f, bh = hh * .42f;
                    bolt.moveTo(bx + bw * .58f, by); bolt.lineTo(bx + bw * .08f, by + bh * .55f);
                    bolt.lineTo(bx + bw * .43f, by + bh * .55f); bolt.lineTo(bx + bw * .25f, by + bh);
                    bolt.lineTo(bx + bw * .92f, by + bh * .38f); bolt.lineTo(bx + bw * .56f, by + bh * .38f);
                    bolt.close();
                    canvas.drawPath(bolt, paint);
                } else if ("calendar".equals(type)) {
                    text(canvas, "27", x + ww / 2, y + hh * .60f, hh * .48f, color, true);
                    text(canvas, "NOV · FRI", x + ww / 2, y + hh * .84f, hh * .16f, color, false);
                } else if ("weather".equals(type)) {
                    text(canvas, "☼", x + ww * .22f, y + hh * .58f, hh * .55f, color, true);
                    text(canvas, o.optString("text", "天气"), x + ww * .63f, y + hh * .60f, hh * .24f, color, true);
                } else if ("clock".equals(type)) {
                    int st = Math.max(0, Math.min(9, o.optInt("style", 0)));
                    int[] defaultSizes = {52, 46, 48, 42, 40, 50, 48, 56, 30, 68};
                    float previewScale = Math.max(.5f, Math.min(2.5f, o.optInt("size", defaultSizes[st]) / (float) defaultSizes[st]));
                    canvas.save();
                    canvas.scale(previewScale, previewScale, x + ww / 2f, y + hh / 2f);
                    if (st == 0) {
                        text(canvas, "10", x + ww * .34f, y + hh * .72f, hh * .72f, color, true);
                        text(canvas, "08", x + ww * .78f, y + hh * .67f, hh * .38f, color, true);
                    } else if (st == 2 || st == 7) {
                        text(canvas, "10", x + ww / 2, y + hh * .40f, hh * .38f, color, true);
                        text(canvas, "08", x + ww / 2, y + hh * .82f, hh * .38f, color, st == 7);
                    } else if (st == 3) {
                        text(canvas, "10:08", x + ww / 2, y + hh * .55f, Math.max(dp(9), hh * .34f), color, true);
                        text(canvas, "32", x + ww / 2, y + hh * .86f, Math.max(dp(8), hh * .16f), color, false);
                    } else if (st == 5) {
                        text(canvas, "10 : 08", x + ww / 2, y + hh * .55f, Math.max(dp(9), hh * .32f), color, false);
                        text(canvas, "LOCAL TIME", x + ww / 2, y + hh * .84f, dp(7), color, false);
                    } else if (st == 6) {
                        text(canvas, "10.08", x + ww / 2, y + hh * .55f, Math.max(dp(9), hh * .42f), color, false);
                        text(canvas, "FRIDAY", x + ww / 2, y + hh * .84f, dp(7), color, true);
                    } else if (st == 8) {
                        text(canvas, "10:08 AM", x + ww / 2, y + hh * .62f, Math.max(dp(8), hh * .24f), color, false);
                    } else if (st == 4) {
                        text(canvas, "10:08", x + ww / 2, y + hh * .54f, Math.max(dp(9), hh * .42f), color, true);
                        text(canvas, "AM", x + ww / 2, y + hh * .84f, dp(8), color, true);
                    } else if (st == 1) {
                        text(canvas, "10 08", x + ww / 2, y + hh * .64f, Math.max(dp(9), hh * .44f), color, false);
                    } else {
                        text(canvas, "10:08", x + ww / 2, y + hh * .64f, Math.max(dp(9), hh * .52f), color, true);
                        text(canvas, "TIME", x + ww / 2, y + hh * .86f, dp(7), color, true);
                    }
                    canvas.restore();
                } else if ("date".equals(type)) {
                    text(canvas, "FRI, NOV 27", x + ww / 2, y + hh * .68f, Math.max(dp(9), hh * .32f), color, false);
                } else if ("pill".equals(type)) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1));
                    canvas.drawRoundRect(x + dp(2), y + dp(2), x + ww - dp(2), y + hh - dp(2), hh / 2, hh / 2, paint);
                    paint.setStyle(Paint.Style.FILL);
                    text(canvas, o.optString("text", "快捷标签"), x + ww / 2, y + hh * .65f, Math.max(dp(9), hh * .36f), color, true);
                } else {
                    text(canvas, o.optString("text", "Your signature"), x + ww / 2, y + hh * .68f, Math.max(dp(9), hh * .45f), color, false);
                }
                if (i == selected) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(2));
                    paint.setColor(0xffb69cff);
                    canvas.drawRoundRect(x, y, x + ww, y + hh, dp(7), dp(7), paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            float x = event.getX(), y = event.getY();
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    selected = -1;
                    for (int i = items.length() - 1; i >= 0; i--) {
                        if (hit(x, y, i)) { selected = i; break; }
                    }
                    if (selected < 0) { invalidate(); return false; }
                    lastX = x;
                    lastY = y;
                    dragged = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (selected < 0) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    if (Math.abs(x - lastX) + Math.abs(y - lastY) > dp(2)) dragged = true;
                    if (dragged) {
                        JSONObject o = items.optJSONObject(selected);
                        if (o != null) {
                            try {
                                int dx = Math.round((x - lastX) * 100f / Math.max(1, getWidth()));
                                int dy = Math.round((y - lastY) * 100f / Math.max(1, getHeight()));
                                o.put("x", Math.max(0, Math.min(100 - o.optInt("w", 84), o.optInt("x", 8) + dx)));
                                o.put("y", Math.max(0, Math.min(100 - o.optInt("h", 18), o.optInt("y", 8) + dy)));
                            } catch (Throwable ignored) { }
                        }
                        lastX = x;
                        lastY = y;
                        invalidate();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (selected >= 0) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                        saveWidgetLayout(items);
                        if (!dragged) {
                            JSONObject o = items.optJSONObject(selected);
                            if (o != null) editWidget(selected, o);
                        } else {
                            Toast.makeText(SettingsActivity.this, "位置已保存", Toast.LENGTH_SHORT).show();
                        }
                        performClick();
                        return true;
                    }
                    return false;
                case android.view.MotionEvent.ACTION_CANCEL:
                    getParent().requestDisallowInterceptTouchEvent(false);
                    selected = -1;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
        @Override public boolean performClick() {
            super.performClick();
            return true;
        }
    }
}
