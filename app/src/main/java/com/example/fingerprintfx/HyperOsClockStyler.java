package com.example.fingerprintfx;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.Editable;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;

/** HyperOS-inspired clock styling applied conservatively to the ROM's existing keyguard clock tree. */
final class HyperOsClockStyler {
    private static final String TAG = "WaterClock";
    private static final Map<TextView, Snapshot> ORIGINAL = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<TextView, Boolean> RAINBOW_GUARD = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<TextView, TextWatcher> WATCHERS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final class Snapshot {
        final float size;
        final float spacing;
        final Typeface typeface;
        final int gravity;
        Snapshot(TextView v) {
            size = v.getTextSize();
            spacing = v.getLetterSpacing();
            typeface = v.getTypeface();
            gravity = v.getGravity();
        }
    }

    private HyperOsClockStyler() { }

    static void apply(View root, SharedPreferences prefs, boolean enabled) {
        if (root == null || prefs == null) return;
        try {
            ArrayList<TextView> clocks = new ArrayList<>();
            ArrayList<View> queue = new ArrayList<>();
            queue.add(root);
            for (int i = 0; i < queue.size() && i < 128; i++) {
                View v = queue.get(i);
                if (v instanceof TextView) clocks.add((TextView) v);
                if (v instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) v;
                    for (int n = 0; n < group.getChildCount() && queue.size() < 128; n++) {
                        queue.add(group.getChildAt(n));
                    }
                }
            }
            if (clocks.isEmpty()) return;
            clocks.sort(Comparator.comparingDouble(TextView::getTextSize).reversed());
            Typeface custom = enabled ? loadFont(root, prefs.getString("hyper_clock_font_uri", "")) : null;
            int styleIndex = enabled ? prefs.getInt("hyper_clock_style", 0) : 0;
            String style = styleIndex == 1 ? "rhombus" : styleIndex == 2 ? "magazine" : "classic";
            int manual = Color.WHITE;
            try { manual = Color.parseColor(prefs.getString("hyper_clock_color", "#FFFFFFFF")); }
            catch (Throwable ignored) { }
            boolean rainbow = enabled && prefs.getBoolean("hyper_clock_multicolor", false);
            int scale = enabled ? Math.max(70, Math.min(160, prefs.getInt("hyper_clock_size", 100))) : 100;
            int weight = enabled ? Math.max(100, Math.min(900, prefs.getInt("hyper_clock_weight", 650))) : 400;
            float spacing = enabled ? Math.max(-0.08f, Math.min(0.20f,
                    prefs.getInt("hyper_clock_spacing", 0) / 1000f)) : 0f;

            for (int i = 0; i < clocks.size(); i++) {
                TextView text = clocks.get(i);
                Snapshot old = ORIGINAL.get(text);
                if (old == null) {
                    old = new Snapshot(text);
                    ORIGINAL.put(text, old);
                }
                if (!enabled) {
                    text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, old.size);
                    text.setLetterSpacing(old.spacing);
                    text.setTypeface(old.typeface);
                    text.setGravity(old.gravity);
                    removeRainbow(text);
                    continue;
                }
                boolean primary = i == 0;
                float factor = scale / 100f;
                if ("rhombus".equals(style) && primary) factor *= 1.12f;
                if ("magazine".equals(style) && primary) factor *= 1.04f;
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, old.size * factor);
                text.setLetterSpacing(spacing + ("rhombus".equals(style) && primary ? -0.035f : 0f));
                Typeface base = custom != null ? custom : old.typeface;
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    text.setTypeface(Typeface.create(base, weight, false));
                } else {
                    text.setTypeface(Typeface.create(base, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL));
                }
                if ("magazine".equals(style)) {
                    text.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    text.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                } else {
                    text.setGravity(Gravity.CENTER);
                    text.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                }
                if (rainbow && primary) attachRainbow(text);
                else {
                    removeRainbow(text);
                    text.setTextColor(manual);
                }
            }
        } catch (Throwable error) {
            Log.w(TAG, "Clock style update skipped safely", error);
        }
    }

    private static Typeface loadFont(View root, String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) return null;
        try {
            File file = new File(root.getContext().getCacheDir(), "oxygen-lockscreen-custom-font-" + rawUri.hashCode() + ".ttf");
            if (!file.isFile() || file.length() == 0) {
                try (InputStream in = root.getContext().getContentResolver().openInputStream(Uri.parse(rawUri));
                     FileOutputStream out = new FileOutputStream(file)) {
                    if (in == null) return null;
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) > 0) out.write(buffer, 0, count);
                }
            }
            return Typeface.createFromFile(file);
        } catch (Throwable error) {
            Log.w(TAG, "Custom clock font unavailable; using system font", error);
            return null;
        }
    }

    private static void attachRainbow(TextView text) {
        if (WATCHERS.containsKey(text)) return;
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable editable) {
                if (Boolean.TRUE.equals(RAINBOW_GUARD.get(text))) return;
                try {
                    String value = editable.toString();
                    if (value.isEmpty()) return;
                    SpannableString styled = new SpannableString(value);
                    int[] colors = new int[]{0xff78d8ff, 0xffa99bff, 0xffffa6cf, 0xffffd18a, 0xff8de5c1};
                    int digit = 0;
                    for (int i = 0; i < value.length(); i++) {
                        if (Character.isDigit(value.charAt(i))) {
                            styled.setSpan(new ForegroundColorSpan(colors[digit++ % colors.length]),
                                    i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                    }
                    RAINBOW_GUARD.put(text, true);
                    text.setText(styled);
                } catch (Throwable ignored) {
                } finally {
                    RAINBOW_GUARD.put(text, false);
                }
            }
        };
        WATCHERS.put(text, watcher);
        text.addTextChangedListener(watcher);
        watcher.afterTextChanged(new android.text.Editable.Factory().newEditable(text.getText()));
    }

    private static void removeRainbow(TextView text) {
        TextWatcher watcher = WATCHERS.remove(text);
        if (watcher != null) text.removeTextChangedListener(watcher);
    }
}
