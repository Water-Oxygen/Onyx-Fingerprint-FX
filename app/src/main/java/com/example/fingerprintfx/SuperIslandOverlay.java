package com.example.fingerprintfx;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.text.TextUtils;
import android.os.Handler;
import android.os.Looper;

/**
 * Compact SystemUI media island. It uses the active SystemUI media session and
 * a status-bar sub-panel window, so it does not request overlay permission.
 */
final class SuperIslandOverlay {
    private final Context context;
    private final WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private LinearLayout panel;
    private LinearLayout contentColumn;
    private LinearLayout topRow;
    private ImageView artwork;
    private ImageView playPause;
    private TextView titleView;
    private TextView artistView;
    private TextView elapsedView;
    private TextView durationView;
    private ProgressBar progressBar;
    private MediaController controller;
    private MediaMetadata metadata;
    private int playbackState = PlaybackState.STATE_NONE;
    private SharedPreferences preferences;
    private boolean expanded;
    private boolean attached;
    private boolean notificationMode;
    private String notificationApp = "";
    private String notificationTitle = "";
    private String notificationText = "";
    private Drawable notificationIcon;
    private TextView notificationBody;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable notificationAutoHide = () -> {
        if (notificationMode) {
            notificationMode = false;
            hide();
        }
    };

    SuperIslandOverlay(Context context) {
        this.context = context;
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    void update(MediaMetadata data, MediaController mediaController, int state,
            SharedPreferences prefs) {
        preferences = prefs;
        metadata = data;
        controller = mediaController;
        playbackState = state;
        if (prefs == null || !prefs.getBoolean("super_island_enabled", false)
                || !prefs.getBoolean("super_island_media_enabled", true)
                || data == null || !isActiveState(state)) {
            if (notificationMode && prefs != null
                    && prefs.getBoolean("super_island_notifications_enabled", true)) return;
            hide();
            return;
        }
        // A real media-session update supersedes a transient notification card.
        mainHandler.removeCallbacks(notificationAutoHide);
        notificationMode = false;
        if (panel == null) buildPanel();
        bindMetadata();
        show();
    }

    void updateNotification(String appName, String title, String text,
            Drawable icon, SharedPreferences prefs) {
        if (prefs == null || !prefs.getBoolean("super_island_enabled", false)
                || !prefs.getBoolean("super_island_notifications_enabled", true)
                || TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) return;
        mainHandler.removeCallbacks(notificationAutoHide);
        preferences = prefs;
        notificationMode = true;
        notificationApp = TextUtils.isEmpty(appName) ? "通知" : appName;
        notificationTitle = TextUtils.isEmpty(title) ? notificationApp : title;
        notificationText = text == null ? "" : text;
        notificationIcon = icon;
        if (panel == null) buildPanel();
        titleView.setText(notificationTitle);
        artistView.setText(notificationApp);
        notificationBody.setText(notificationText);
        notificationBody.setVisibility(expanded && !TextUtils.isEmpty(notificationText)
                ? View.VISIBLE : View.GONE);
        if (notificationIcon != null) artwork.setImageDrawable(notificationIcon);
        else artwork.setImageDrawable(loadAppIcon());
        playPause.setVisibility(View.GONE);
        panel.getChildAt(1).setVisibility(View.GONE);
        show();
        // Hide only the visual capsule after 3 seconds. The source notification
        // remains untouched in Android's notification shade.
        mainHandler.postDelayed(notificationAutoHide, 3000L);
    }

    void clearNotification() {
        mainHandler.removeCallbacks(notificationAutoHide);
        if (notificationMode) {
            notificationMode = false;
            hide();
        }
    }

    private boolean isActiveState(int state) {
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_PAUSED
                || state == PlaybackState.STATE_BUFFERING
                || state == PlaybackState.STATE_CONNECTING
                || state == PlaybackState.STATE_FAST_FORWARDING
                || state == PlaybackState.STATE_REWINDING
                || state == PlaybackState.STATE_SKIPPING_TO_NEXT
                || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS;
    }

    private void buildPanel() {
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setPadding(dp(9), dp(7), dp(10), dp(7));
        panel.setBackground(createPanelBackground());
        panel.setElevation(dp(12));
        panel.setClipToOutline(true);

        topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        artwork = new ImageView(context);
        artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artwork.setBackground(roundBackground(0xff34343a, dp(9)));
        artwork.setClipToOutline(true);
        topRow.addView(artwork, new LinearLayout.LayoutParams(dp(36), dp(36)));

        contentColumn = new LinearLayout(context);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        contentColumn.setGravity(Gravity.CENTER_VERTICAL);
        contentColumn.setPadding(dp(9), 0, dp(5), 0);

        titleView = new TextView(context);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(12);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);

        artistView = new TextView(context);
        artistView.setTextColor(0xffc7c7cd);
        artistView.setTextSize(10);
        artistView.setSingleLine(true);
        artistView.setEllipsize(TextUtils.TruncateAt.END);

        contentColumn.addView(titleView, new LinearLayout.LayoutParams(-1, -2));
        contentColumn.addView(artistView, new LinearLayout.LayoutParams(-1, -2));
        notificationBody = new TextView(context);
        notificationBody.setTextColor(0xffc7c7cd);
        notificationBody.setTextSize(10);
        notificationBody.setMaxLines(2);
        notificationBody.setEllipsize(TextUtils.TruncateAt.END);
        notificationBody.setVisibility(View.GONE);
        contentColumn.addView(notificationBody, new LinearLayout.LayoutParams(-1, -2));
        topRow.addView(contentColumn, new LinearLayout.LayoutParams(0, -2, 1f));

        playPause = new ImageView(context);
        playPause.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        playPause.setPadding(dp(5), dp(5), dp(5), dp(5));
        playPause.setBackground(roundBackground(0x22ffffff, dp(20)));
        playPause.setOnClickListener(v -> togglePlayback());
        topRow.addView(playPause, new LinearLayout.LayoutParams(dp(34), dp(34)));

        panel.addView(topRow, new LinearLayout.LayoutParams(-1, dp(38)));

        LinearLayout progressRow = new LinearLayout(context);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        progressRow.setPadding(dp(45), dp(5), dp(2), 0);

        elapsedView = new TextView(context);
        elapsedView.setTextColor(0xffaeb0b8);
        elapsedView.setTextSize(9);
        durationView = new TextView(context);
        durationView.setTextColor(0xffaeb0b8);
        durationView.setTextSize(9);

        progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffd8d8e0));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x55ffffff));

        progressRow.addView(elapsedView, new LinearLayout.LayoutParams(dp(30), -2));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(0, dp(3), 1f);
        progressLp.setMargins(dp(5), 0, dp(5), 0);
        progressRow.addView(progressBar, progressLp);
        progressRow.addView(durationView, new LinearLayout.LayoutParams(dp(30), -2));
        panel.addView(progressRow, new LinearLayout.LayoutParams(-1, dp(12)));
        panel.setOnClickListener(v -> {
            expanded = !expanded;
            applyExpandedLayout();
        });
    }

    private Drawable createPanelBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(0xee111216);
        bg.setCornerRadius(dp(28));
        bg.setStroke(dp(1), 0x55ffffff);
        return bg;
    }

    private Drawable roundBackground(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radius);
        return bg;
    }

    private void bindMetadata() {
        if (metadata == null) return;
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (TextUtils.isEmpty(title)) title = metadata.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        if (TextUtils.isEmpty(artist)) artist = metadata.getText(MediaMetadata.METADATA_KEY_ALBUM);
        titleView.setText(TextUtils.isEmpty(title) ? "正在播放" : title);
        artistView.setText(TextUtils.isEmpty(artist) ? "媒体播放" : artist);

        Bitmap cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (cover == null) cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (cover == null) cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (cover != null && preferences != null
                && preferences.getBoolean("super_island_artwork_enabled", true)) {
            artwork.setImageBitmap(cover);
        } else {
            artwork.setImageDrawable(loadAppIcon());
        }

        boolean playing = playbackState == PlaybackState.STATE_PLAYING
                || playbackState == PlaybackState.STATE_FAST_FORWARDING
                || playbackState == PlaybackState.STATE_REWINDING;
        playPause.setImageResource(playing
                ? R.drawable.water_media_pause_dark : R.drawable.water_media_play_dark);

        long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        long position = 0;
        if (controller != null) {
            PlaybackState state = controller.getPlaybackState();
            if (state != null) position = Math.max(0, state.getPosition());
        }
        progressBar.setProgress(duration > 0
                ? (int) Math.max(0, Math.min(1000, position * 1000L / duration)) : 0);
        elapsedView.setText(formatTime(position));
        durationView.setText(formatTime(duration));
    }

    private Drawable loadAppIcon() {
        try {
            if (controller != null) {
                return context.getPackageManager().getApplicationIcon(controller.getPackageName());
            }
        } catch (Throwable ignored) { }
        return roundBackground(0xff34343a, dp(9));
    }

    private void togglePlayback() {
        try {
            if (controller == null) return;
            MediaController.TransportControls controls = controller.getTransportControls();
            if (playbackState == PlaybackState.STATE_PLAYING) controls.pause();
            else controls.play();
        } catch (Throwable ignored) { }
    }

    private void applyExpandedLayout() {
        if (panel == null) return;
        int width = dp(preferences == null ? 204 : preferences.getInt(
                "super_island_width", 204));
        int expandedWidth = Math.min(dp(360), Math.max(width, dp(300)));
        int height = expanded ? dp(70) : dp(52);
        LinearLayout.LayoutParams rowLp = (LinearLayout.LayoutParams) topRow.getLayoutParams();
        rowLp.height = dp(38);
        topRow.setLayoutParams(rowLp);
        View progress = panel.getChildAt(1);
        progress.setVisibility(expanded && !notificationMode ? View.VISIBLE : View.GONE);
        if (notificationBody != null) {
            notificationBody.setVisibility(expanded && notificationMode
                    && !TextUtils.isEmpty(notificationText) ? View.VISIBLE : View.GONE);
        }
        if (playPause != null) playPause.setVisibility(notificationMode ? View.GONE : View.VISIBLE);
        if (windowParams != null) {
            windowParams.width = expanded ? expandedWidth : width;
            windowParams.height = height;
            windowParams.y = dp(preferences == null ? 18
                    : preferences.getInt("super_island_top_offset", 18));
            if (attached) {
                try { windowManager.updateViewLayout(panel, windowParams); }
                catch (Throwable ignored) { }
            }
        }
    }

    private void show() {
        if (windowManager == null || panel == null) return;
        int width = dp(preferences == null ? 204
                : preferences.getInt("super_island_width", 204));
        int y = dp(preferences == null ? 18
                : preferences.getInt("super_island_top_offset", 18));
        if (windowParams == null) {
            windowParams = new WindowManager.LayoutParams(
                    width, dp(52), 2017,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            windowParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            windowParams.y = y;
            windowParams.setTitle("Water Super Island");
        }
        applyExpandedLayout();
        if (!attached) {
            try {
                windowManager.addView(panel, windowParams);
                attached = true;
                panel.setAlpha(0f);
                panel.setScaleX(0.88f);
                panel.setScaleY(0.88f);
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(0.8f))
                        .start();
            } catch (Throwable error) {
                attached = false;
                android.util.Log.w("Water", "Super Island window attach failed", error);
            }
        }
    }

    void hide() {
        mainHandler.removeCallbacks(notificationAutoHide);
        if (panel != null && attached && windowManager != null) {
            try { windowManager.removeView(panel); }
            catch (Throwable ignored) { }
        }
        attached = false;
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private String formatTime(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(java.util.Locale.getDefault(), "%d:%02d",
                seconds / 60, seconds % 60);
    }
}
