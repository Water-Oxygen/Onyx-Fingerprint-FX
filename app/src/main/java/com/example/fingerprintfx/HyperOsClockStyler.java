package com.example.fingerprintfx;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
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

/** Conservative, reversible styling of the existing Android 11 keyguard clock hierarchy. */
final class HyperOsClockStyler {
    private static final String TAG = "WaterClock";
    private static final Map<TextView, Snapshot> ORIGINAL = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<String, Typeface> FONT_CACHE = Collections.synchronizedMap(new java.util.HashMap<>());
    private static final Map<TextView, TextWatcher> WATCHERS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<TextView, Boolean> GUARD = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ViewGroup, TextView> SIGNATURES = Collections.synchronizedMap(new WeakHashMap<>());

    private static final class Snapshot {
        final float size, spacing;
        final Typeface typeface;
        final int gravity, color, textAlignment, visibility;
        final ColorStateList colors;
        final Shader shader;
        Snapshot(TextView v) {
            size = v.getTextSize();
            spacing = v.getLetterSpacing();
            typeface = v.getTypeface();
            gravity = v.getGravity();
            textAlignment = v.getTextAlignment();
            visibility = v.getVisibility();
            color = v.getCurrentTextColor();
            colors = v.getTextColors();
            shader = v.getPaint().getShader();
        }
    }

    private HyperOsClockStyler() { }

    static void apply(View root, SharedPreferences prefs, boolean enabled) {
        if (root == null || prefs == null) return;
        try {
            ArrayList<TextView> texts = collectTextViews(root);
            if (texts.isEmpty()) return;
            texts.sort(Comparator.comparingDouble(TextView::getTextSize).reversed());
            ArrayList<TextView> clockTexts = new ArrayList<>();
            for (TextView candidate : texts) {
                try {
                    int id = candidate.getId();
                    if (id != View.NO_ID) {
                        String idName = candidate.getResources().getResourceEntryName(id).toLowerCase(java.util.Locale.ROOT);
                        if (idName.contains("clock") || idName.contains("time") || idName.contains("date")) clockTexts.add(candidate);
                    }
                } catch (Throwable ignored) { }
            }
            if (!clockTexts.isEmpty()) texts = clockTexts;
            else if (texts.size() > 2) texts = new ArrayList<>(texts.subList(0, 2));
            Typeface custom = enabled ? loadFont(root, prefs.getString("hyper_clock_font_uri", "")) : null;
            int style = enabled ? clamp(prefs.getInt("hyper_clock_style", 0), 0, 2) : 0;
            int rhombusLayout = enabled ? clamp(prefs.getInt("hyper_clock_rhombus_layout", 0), 0, 9) : 0;
            int primaryColor = parseColor(prefs.getString("hyper_clock_color", "#FFFFFFFF"), Color.WHITE);
            int dateColor = parseColor(prefs.getString("hyper_clock_date_color", "#CCFFFFFF"), primaryColor);
            boolean multicolor = enabled && prefs.getBoolean("hyper_clock_multicolor", false);
            boolean gradient = enabled && prefs.getBoolean("hyper_clock_gradient_enabled", false);
            int gradientStart = parseColor(prefs.getString("hyper_clock_gradient_start", "#FF78D8FF"), 0xff78d8ff);
            int gradientEnd = parseColor(prefs.getString("hyper_clock_gradient_end", "#FFA99BFF"), 0xffa99bff);
            int scale = enabled ? clamp(prefs.getInt("hyper_clock_size", 100), 70, 160) : 100;
            int weight = enabled ? clamp(prefs.getInt("hyper_clock_weight", 650), 100, 900) : 400;
            float spacing = enabled ? Math.max(-0.08f, Math.min(0.20f,
                    prefs.getInt("hyper_clock_spacing", 0) / 1000f)) : 0f;

            for (int i = 0; i < texts.size(); i++) {
                TextView text = texts.get(i);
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
                    text.setTextAlignment(old.textAlignment);
                    text.setVisibility(old.visibility);
                    text.setTextColor(old.colors);
                    text.getPaint().setShader(old.shader);
                    text.invalidate();
                    removeRainbow(text);
                    continue;
                }

                boolean primary = i == 0;
                // Only a genuine date row may be hidden by "show date". Treating every
                // secondary TextView as a date hid minute/label views on ROMs whose clock
                // is split across several TextViews, which made the clock look broken.
                boolean dateText = i > 0 && looksLikeDate(text);
                if (dateText && !prefs.getBoolean("hyper_clock_show_date", true)) {
                    text.setVisibility(View.GONE);
                    continue;
                } else if (i > 0) {
                    text.setVisibility(old.visibility);
                }
                float factor = scale / 100f;
                float letter = spacing;
                if (style == 1 && primary) {
                    // Ten distinct typographic presets; no replacement of SystemUI layout resources.
                    float[] factors = {1.18f,1.10f,1.24f,1.05f,1.15f,1.20f,1.08f,1.26f,1.12f,1.16f};
                    float[] gaps = {-0.055f,-0.025f,-0.070f,0.010f,-0.040f,-0.015f,-0.060f,0.020f,-0.030f,-0.050f};
                    factor *= factors[rhombusLayout];
                    letter += gaps[rhombusLayout];
                } else if (style == 2 && primary) {
                    factor *= 1.04f;
                }
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, old.size * factor);
                text.setLetterSpacing(Math.max(-0.10f, Math.min(0.24f, letter)));
                Typeface base = custom != null ? custom : old.typeface;
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    text.setTypeface(Typeface.create(base, weight, false));
                } else {
                    text.setTypeface(Typeface.create(base, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL));
                }

                if (style == 2) {
                    text.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    text.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                } else {
                    text.setGravity(Gravity.CENTER);
                    text.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                }
                if (primary && multicolor) {
                    text.getPaint().setShader(null);
                    attachRainbow(text);
                } else {
                    removeRainbow(text);
                    if (primary && gradient) {
                        float estimate = Math.max(text.getTextSize() * 3f,
                                text.getText().length() * text.getTextSize() * 0.65f);
                        float width = Math.max(text.getWidth(), estimate);
                        text.getPaint().setShader(new LinearGradient(0, 0, width, 0,
                                gradientStart, gradientEnd, Shader.TileMode.CLAMP));
                    } else {
                        text.getPaint().setShader(null);
                        text.setTextColor(primary ? primaryColor : dateColor);
                    }
                    text.invalidate();
                }
            }

            if (root instanceof ViewGroup && root.getClass().getName().contains("KeyguardStatusView")) {
                if (enabled && style == 2) applySignature((ViewGroup) root, prefs, custom, weight);
                else removeSignature((ViewGroup) root);
            }
        } catch (Throwable error) {
            Log.w(TAG, "Clock style update skipped safely", error);
        }
    }

    private static ArrayList<TextView> collectTextViews(View root) {
        ArrayList<TextView> result = new ArrayList<>();
        ArrayList<View> queue = new ArrayList<>();
        queue.add(root);
        for (int i = 0; i < queue.size() && i < 128; i++) {
            View v = queue.get(i);
            if (v instanceof TextView) result.add((TextView) v);
            if (v instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) v;
                for (int n = 0; n < group.getChildCount() && queue.size() < 128; n++) {
                    queue.add(group.getChildAt(n));
                }
            }
        }
        return result;
    }

    private static void applySignature(ViewGroup root, SharedPreferences prefs, Typeface font, int weight) {
        String value = prefs.getString("hyper_clock_signature", "").trim();
        if (value.isEmpty()) {
            removeSignature(root);
            return;
        }
        TextView signature = SIGNATURES.get(root);
        if (signature == null) {
            signature = new TextView(root.getContext());
            signature.setIncludeFontPadding(false);
            signature.setTextSize(13);
            signature.setMaxLines(2);
            signature.setBackground(new ColorDrawable(Color.TRANSPARENT));
            SIGNATURES.put(root, signature);
            root.getOverlay().add(signature);
        }
        signature.setText(value);
        signature.setTextColor(parseColor(prefs.getString("hyper_clock_signature_color", "#CCFFFFFF"), 0xccffffff));
        if (font != null) signature.setTypeface(Typeface.create(font, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL));
        int position = clamp(prefs.getInt("hyper_clock_signature_position", 4), 0, 5);
        signature.setGravity((position % 3 == 0 ? Gravity.START : position % 3 == 1 ? Gravity.CENTER : Gravity.END)
                | (position < 3 ? Gravity.TOP : Gravity.BOTTOM));
        signature.setTextAlignment(position % 3 == 0 ? View.TEXT_ALIGNMENT_VIEW_START :
                position % 3 == 1 ? View.TEXT_ALIGNMENT_CENTER : View.TEXT_ALIGNMENT_VIEW_END);
        TextView target = signature;
        root.post(() -> {
            int width = Math.max(1, root.getWidth());
            int height = Math.max(1, root.getHeight());
            int horizontal = Math.max(1, width - root.getPaddingLeft() - root.getPaddingRight());
            target.measure(View.MeasureSpec.makeMeasureSpec(horizontal, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(Math.max(1, height / 3), View.MeasureSpec.AT_MOST));
            int w = target.getMeasuredWidth();
            int h = target.getMeasuredHeight();
            int x = position % 3 == 0 ? root.getPaddingLeft() + dp(root, 8)
                    : position % 3 == 1 ? (width - w) / 2 : width - root.getPaddingRight() - w - dp(root, 8);
            int y = position < 3 ? root.getPaddingTop() + dp(root, 8)
                    : height - root.getPaddingBottom() - h - dp(root, 8);
            target.layout(x, y, x + w, y + h);
        });
    }

    private static void removeSignature(ViewGroup root) {
        TextView view = SIGNATURES.remove(root);
        if (view != null) root.getOverlay().remove(view);
    }

    private static int dp(View v, int value) {
        return Math.round(value * v.getResources().getDisplayMetrics().density);
    }

    private static Typeface loadFont(View root, String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(rawUri);
            try {
                root.getContext().getContentResolver().takePersistableUriPermission(
                        uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) { }
            Typeface cached = FONT_CACHE.get(rawUri);
            if (cached != null) return cached;
            File file = new File(root.getContext().getCacheDir(),
                    "oxygen-lockscreen-custom-font-" + rawUri.hashCode() + ".font");
            if (!file.isFile() || file.length() == 0) {
                try (InputStream in = root.getContext().getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(file)) {
                    if (in == null) return null;
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) > 0) out.write(buffer, 0, count);
                }
            }
            Typeface loaded = Typeface.createFromFile(file);
            FONT_CACHE.put(rawUri, loaded);
            return loaded;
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
                if (Boolean.TRUE.equals(GUARD.get(text))) return;
                try {
                    String value = editable.toString();
                    if (value.isEmpty()) return;
                    SpannableString styled = new SpannableString(value);
                    int[] colors = {0xff78d8ff,0xffa99bff,0xffffa6cf,0xffffd18a,0xff8de5c1};
                    int digit = 0;
                    for (int i = 0; i < value.length(); i++) {
                        if (Character.isDigit(value.charAt(i))) {
                            styled.setSpan(new ForegroundColorSpan(colors[digit++ % colors.length]),
                                    i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                    }
                    GUARD.put(text, true);
                    text.setText(styled);
                } catch (Throwable ignored) {
                } finally {
                    GUARD.put(text, false);
                }
            }
        };
        WATCHERS.put(text, watcher);
        text.addTextChangedListener(watcher);
        watcher.afterTextChanged(new Editable.Factory().newEditable(text.getText()));
    }

    private static void removeRainbow(TextView text) {
        TextWatcher watcher = WATCHERS.remove(text);
        if (watcher != null) {
            text.removeTextChangedListener(watcher);
            text.setText(text.getText().toString());
        }
    }

    private static boolean looksLikeDate(TextView text) {
        try {
            int id = text.getId();
            if (id == View.NO_ID) return false;
            String name = text.getResources().getResourceEntryName(id)
                    .toLowerCase(java.util.Locale.ROOT);
            return name.contains("date") || name.contains("day");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int parseColor(String value, int fallback) {
        try { return Color.parseColor(value); } catch (Throwable ignored) { return fallback; }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
