package com.example.fingerprintfx;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders stock Launcher3 folders as "large folders".
 *
 * <p>The stock folder is a single cell whose preview paints up to four icons in a tight fan.
 * A large folder needs three things Launcher3 does not offer at runtime: a bigger cell
 * footprint, a clean icon grid, and icons that launch their app on a single tap. All three are
 * done here without touching the database:
 *
 * <ul>
 *   <li>the cell span of the {@code FolderIcon} layout params is widened to N x N, then the
 *       parent {@code ShortcutAndWidgetContainer} is asked to lay out again;</li>
 *   <li>a {@link BigFolderOverlay} is attached to the Launcher DragLayer on top of the folder.
 *       It paints the rounded background and the icon grid itself, so the result does not
 *       depend on the ROM's preview drawing code;</li>
 *   <li>the overlay hit-tests taps: the first cells launch the matching app directly, the last
 *       cell is the "folder" cell that opens the real folder.</li>
 * </ul>
 *
 * <p>Everything is view-level and reversible: clearing the feature restores the original span
 * and removes the overlay. Failures are contained, the launcher keeps working if a hook fails.
 */
final class LauncherFolderStyler {
    private static final String TAG = "WaterFolder";

    /** Original spans, so disabling the feature restores the stock 1 x 1 folder. */
    private static final Map<View, int[]> ORIGINAL_SPANS = new IdentityHashMap<>();
    private static final Map<View, BigFolderOverlay> OVERLAYS = new IdentityHashMap<>();

    private static ViewGroup overlayHost;
    private static SharedPreferences prefsRef;
    private static String lastSignature = "";
    private static ViewTreeObserver.OnScrollChangedListener scrollListener;
    private static ViewTreeObserver.OnGlobalLayoutListener layoutListener;

    private LauncherFolderStyler() { }

    static boolean isEnabled(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean("big_folder_enabled", false);
    }

    /** The settings radio group stores 0/1/2 for 2x2, 3x3 and 4x4. */
    private static int gridOf(SharedPreferences prefs) {
        int index = prefs.getInt("big_folder_grid", 0);
        if (index >= 2) return 4;
        if (index == 1) return 3;
        return 2;
    }

    /**
     * Re-syncs every folder on the current workspace page. Safe to call repeatedly; a cheap
     * signature check keeps a steady desktop from doing any work.
     */
    static void apply(Activity activity, SharedPreferences prefs) {
        if (activity == null || prefs == null) return;
        try {
            if (!isEnabled(prefs)) {
                clearAll();
                return;
            }
            prefsRef = prefs;
            int grid = gridOf(prefs);

            ArrayList<View> folders = new ArrayList<>();
            collectFolders(activity.getWindow() == null ? null
                    : activity.getWindow().getDecorView(), folders);
            if (folders.isEmpty()) {
                Log.d(TAG, "No FolderIcon on the current desktop; nothing to restyle");
                return;
            }

            ViewGroup host = findDragLayer(activity, folders.get(0));
            if (host == null) {
                Log.w(TAG, "Launcher DragLayer unavailable; large folder skipped");
                return;
            }
            if (overlayHost != host) {
                detachListeners();
                overlayHost = host;
                attachListeners(host);
            }

            StringBuilder signature = new StringBuilder();
            signature.append(grid).append('|')
                    .append(prefs.getInt("big_folder_radius", 28)).append('|')
                    .append(prefs.getInt("big_folder_alpha", 100)).append('|')
                    .append(prefs.getInt("big_folder_padding", 8)).append('|')
                    .append(prefs.getInt("big_folder_icon_scale", 78)).append('|')
                    .append(prefs.getBoolean("big_folder_direct_open", true)).append('|')
                    .append(prefs.getString("big_folder_color", "#FFFFFFFF"));
            for (View folder : folders) {
                signature.append('|').append(System.identityHashCode(folder))
                        .append(':').append(folder.getWidth()).append('x').append(folder.getHeight());
            }
            String current = signature.toString();
            boolean changed = !current.equals(lastSignature);
            lastSignature = current;
            if (!changed) {
                // Position may still drift after a page scroll; cheap and idempotent.
                repositionAll();
                return;
            }

            for (View folder : folders) {
                widenCell(folder, grid);
                attachOverlay(folder, grid, prefs);
            }
            Log.i(TAG, "Large folder applied: count=" + folders.size() + ", grid=" + grid + "x" + grid);
        } catch (Throwable error) {
            Log.w(TAG, "Large folder styling skipped safely", error);
        }
    }

    /** Restores the stock folder look and removes every overlay. */
    static void clearAll() {
        try {
            for (Map.Entry<View, BigFolderOverlay> entry : new ArrayList<>(OVERLAYS.entrySet())) {
                View folder = entry.getKey();
                BigFolderOverlay overlay = entry.getValue();
                if (overlay != null && overlay.getParent() instanceof ViewGroup) {
                    ((ViewGroup) overlay.getParent()).removeView(overlay);
                }
                int[] span = ORIGINAL_SPANS.remove(folder);
                if (span != null) {
                    setSpan(folder, span[0], span[1]);
                }
            }
            OVERLAYS.clear();
            ORIGINAL_SPANS.clear();
            detachListeners();
            overlayHost = null;
            lastSignature = "";
        } catch (Throwable error) {
            Log.w(TAG, "Large folder cleanup failed safely", error);
        }
    }

    // ---------------------------------------------------------------- view discovery

    private static void collectFolders(View root, ArrayList<View> output) {
        if (root == null || output.size() >= 24) return;
        if (isFolder(root)) {
            if (root.isAttachedToWindow() && root.getWidth() > 0 && root.getHeight() > 0) {
                output.add(root);
            }
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount() && output.size() < 24; i++) {
                collectFolders(group.getChildAt(i), output);
            }
        }
    }

    private static boolean isFolder(View view) {
        String name = view.getClass().getSimpleName();
        if (name.equals("FolderIcon")) return true;
        if (name.contains("FolderIcon")) return true;
        Object tag = view.getTag();
        return tag != null && tag.getClass().getSimpleName().contains("FolderInfo");
    }

    private static ViewGroup findDragLayer(Activity activity, View anchor) {
        ViewGroup fromAnchor = null;
        View current = anchor;
        while (current != null) {
            if (current.getClass().getName().contains("DragLayer") && current instanceof ViewGroup) {
                fromAnchor = (ViewGroup) current;
                break;
            }
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if (fromAnchor != null) return fromAnchor;
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        return decor instanceof ViewGroup ? findDragLayerIn((ViewGroup) decor) : null;
    }

    private static ViewGroup findDragLayerIn(ViewGroup root) {
        String name = root.getClass().getName();
        if (name.contains("DragLayer")) return root;
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof ViewGroup) {
                ViewGroup found = findDragLayerIn((ViewGroup) child);
                if (found != null) return found;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- cell span

    /**
     * Widens the folder cell to N x N. Launcher3 stores the footprint in
     * {@code CellLayout.LayoutParams.spanX/spanY}; the field name is stable across AOSP 9-13.
     */
    private static void widenCell(View folder, int grid) {
        ViewGroup.LayoutParams params = folder.getLayoutParams();
        if (params == null) return;
        int[] original = ORIGINAL_SPANS.get(folder);
        if (original == null) {
            int spanX = readInt(params, "spanX", 1);
            int spanY = readInt(params, "spanY", 1);
            original = new int[]{spanX, spanY};
            ORIGINAL_SPANS.put(folder, original);
        }
        if (original[0] == grid && original[1] == grid) return;
        if (!setSpan(folder, grid, grid)) {
            Log.d(TAG, "spanX/spanY not writable on " + params.getClass().getName());
        }
    }

    private static boolean setSpan(View folder, int spanX, int spanY) {
        ViewGroup.LayoutParams params = folder.getLayoutParams();
        if (params == null) return false;
        boolean x = writeInt(params, "spanX", spanX);
        boolean y = writeInt(params, "spanY", spanY);
        folder.setLayoutParams(params);
        if (folder.getParent() instanceof View) {
            ((View) folder.getParent()).requestLayout();
        }
        return x && y;
    }

    private static int readInt(Object target, String name, int fallback) {
        try {
            Field field = findField(target.getClass(), name);
            return field == null ? fallback : field.getInt(target);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static boolean writeInt(Object target, String name, int value) {
        try {
            Field field = findField(target.getClass(), name);
            if (field == null) return false;
            field.setInt(target, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (Throwable ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- overlay

    private static void attachOverlay(View folder, int grid, SharedPreferences prefs) {
        try {
            BigFolderOverlay overlay = OVERLAYS.get(folder);
            if (overlay == null) {
                overlay = new BigFolderOverlay(folder.getContext());
                OVERLAYS.put(folder, overlay);
                overlayHost.addView(overlay, new FrameLayout.LayoutParams(0, 0));
            }
            overlay.attachTo(folder);
            overlay.configure(grid, prefs, readContents(folder));
            positionOverlay(overlay, folder);
        } catch (Throwable error) {
            Log.w(TAG, "Large folder overlay skipped safely", error);
        }
    }

    private static void positionOverlay(View overlay, View folder) {
        if (overlayHost == null || overlay == null || folder == null) return;
        if (!folder.isAttachedToWindow() || folder.getWidth() <= 0 || folder.getHeight() <= 0) {
            overlay.setVisibility(View.INVISIBLE);
            return;
        }
        int[] folderPos = new int[2];
        int[] hostPos = new int[2];
        folder.getLocationOnScreen(folderPos);
        overlayHost.getLocationOnScreen(hostPos);
        int left = folderPos[0] - hostPos[0] + Math.round(folder.getTranslationX());
        int top = folderPos[1] - hostPos[1] + Math.round(folder.getTranslationY());
        overlay.setVisibility(View.VISIBLE);
        // DragLayer is a FrameLayout, so the overlay is positioned through margins; a bare
        // layout() call would be undone by the next layout pass and snap back to (0, 0).
        ViewGroup.LayoutParams raw = overlay.getLayoutParams();
        FrameLayout.LayoutParams params = raw instanceof FrameLayout.LayoutParams
                ? (FrameLayout.LayoutParams) raw
                : new FrameLayout.LayoutParams(0, 0);
        params.width = folder.getWidth();
        params.height = folder.getHeight();
        params.leftMargin = left;
        params.topMargin = top;
        overlay.setLayoutParams(params);
        overlay.layout(left, top, left + folder.getWidth(), top + folder.getHeight());
    }

    private static void repositionAll() {
        for (Map.Entry<View, BigFolderOverlay> entry : OVERLAYS.entrySet()) {
            positionOverlay(entry.getValue(), entry.getKey());
        }
    }

    private static void attachListeners(final ViewGroup host) {
        try {
            final ViewTreeObserver observer = host.getViewTreeObserver();
            scrollListener = () -> repositionAll();
            layoutListener = () -> repositionAll();
            observer.addOnScrollChangedListener(scrollListener);
            observer.addOnGlobalLayoutListener(layoutListener);
        } catch (Throwable error) {
            Log.w(TAG, "Overlay follow listeners unavailable", error);
        }
    }

    private static void detachListeners() {
        try {
            if (overlayHost == null) return;
            ViewTreeObserver observer = overlayHost.getViewTreeObserver();
            if (observer.isAlive()) {
                if (scrollListener != null) observer.removeOnScrollChangedListener(scrollListener);
                if (layoutListener != null) observer.removeOnGlobalLayoutListener(layoutListener);
            }
        } catch (Throwable ignored) { }
        scrollListener = null;
        layoutListener = null;
    }

    // ---------------------------------------------------------------- folder contents

    /** Icons and launch intents of one folder, in folder order. */
    static final class FolderContent {
        final ArrayList<Drawable> icons = new ArrayList<>();
        final ArrayList<Intent> intents = new ArrayList<>();
    }

    /**
     * Reads the folder's app icons and intents through reflection. Launcher3 keeps the list in
     * {@code FolderInfo.contents}; the drawable is either behind {@code getIcon(Context)}
     * (AOSP 11+) or in a plain {@code icon} field (older forks), and the launch intent is
     * either {@code getIntent()} or the {@code intent} field.
     */
    private static FolderContent readContents(View folderIcon) {
        FolderContent content = new FolderContent();
        try {
            Object info = null;
            for (String name : new String[]{"mInfo", "mFolderInfo"}) {
                Field field = findField(folderIcon.getClass(), name);
                if (field != null) {
                    info = field.get(folderIcon);
                    if (info != null) break;
                }
            }
            if (info == null) {
                try {
                    Method method = folderIcon.getClass().getMethod("getInfo");
                    info = method.invoke(folderIcon);
                } catch (NoSuchMethodException ignored) { }
            }
            if (info == null) return content;

            Field contentsField = findField(info.getClass(), "contents");
            if (contentsField == null) return content;
            Object raw = contentsField.get(info);
            if (!(raw instanceof List)) return content;

            Context context = folderIcon.getContext();
            for (Object item : (List<?>) raw) {
                if (content.icons.size() >= 16) break;
                Drawable drawable = iconOf(item, context);
                if (drawable == null) continue;
                content.icons.add(drawable);
                content.intents.add(intentOf(item));
            }
        } catch (Throwable error) {
            Log.d(TAG, "Folder contents unavailable: " + error);
        }
        return content;
    }

    private static Drawable iconOf(Object item, Context context) {
        try {
            for (String name : new String[]{"getIcon", "getDrawable"}) {
                try {
                    Method method = item.getClass().getMethod(name, Context.class);
                    Object value = method.invoke(item, context);
                    if (value instanceof Drawable) return (Drawable) value;
                } catch (NoSuchMethodException ignored) { }
            }
            for (String name : new String[]{"icon", "newIcon", "mIcon"}) {
                Field field = findField(item.getClass(), name);
                if (field == null) continue;
                Object value = field.get(item);
                if (value instanceof Drawable) return (Drawable) value;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static Intent intentOf(Object item) {
        try {
            try {
                Method method = item.getClass().getMethod("getIntent");
                Object value = method.invoke(item);
                if (value instanceof Intent) return new Intent((Intent) value);
            } catch (NoSuchMethodException ignored) { }
            for (String name : new String[]{"intent", "mIntent"}) {
                Field field = findField(item.getClass(), name);
                if (field == null) continue;
                Object value = field.get(item);
                if (value instanceof Intent) return new Intent((Intent) value);
            }
        } catch (Throwable ignored) { }
        return null;
    }

    // ---------------------------------------------------------------- overlay view

    /**
     * Paints the rounded background plus an N x N icon grid above the stock folder preview.
     * The last cell is the folder cell: the rest launch their app on a single tap.
     */
    static final class BigFolderOverlay extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint folderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final RectF cellRect = new RectF();
        private final Path folderPath = new Path();

        private final FolderContent content = new FolderContent();
        private View folder;
        private int columns = 2;
        private int rows = 2;
        private int radius = 28;
        private int padding = 8;
        private int iconScale = 78;
        private int background = Color.WHITE;
        private boolean directOpen = true;

        private float downX;
        private float downY;
        private int touchSlop;
        private boolean moved;

        BigFolderOverlay(Context context) {
            super(context);
            setWillNotDraw(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        void attachTo(View folderView) {
            folder = folderView;
        }

        void configure(int grid, SharedPreferences prefs, FolderContent contents) {
            columns = grid;
            rows = grid;
            radius = Math.max(0, Math.min(64, prefs.getInt("big_folder_radius", 28)));
            padding = Math.max(0, Math.min(40, prefs.getInt("big_folder_padding", 8)));
            iconScale = Math.max(40, Math.min(100, prefs.getInt("big_folder_icon_scale", 78)));
            directOpen = prefs.getBoolean("big_folder_direct_open", true);
            int alpha = Math.max(10, Math.min(100, prefs.getInt("big_folder_alpha", 100)));
            try {
                background = Color.parseColor(prefs.getString("big_folder_color", "#FFFFFFFF"));
            } catch (Throwable ignored) {
                background = Color.WHITE;
            }
            paint.setColor(background);
            paint.setAlpha(Math.round(255 * alpha / 100f));
            content.icons.clear();
            content.icons.addAll(contents.icons);
            content.intents.clear();
            content.intents.addAll(contents.intents);
            // Only intercept touches when a tap is supposed to do something other than the
            // stock folder click; otherwise let the event fall through and keep dragging.
            setClickable(directOpen);
            invalidate();
        }

        /** The folder cell sits right after the last app icon, so a half-full grid stays tight. */
        private int folderCellIndex() {
            return Math.min(content.icons.size(), columns * rows - 1);
        }

        private int visibleIconCount() {
            return Math.min(content.icons.size(), folderCellIndex());
        }

        @Override protected void onDraw(Canvas canvas) {
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) return;

            float density = getResources().getDisplayMetrics().density;
            rect.set(0, 0, width, height);
            canvas.drawRoundRect(rect, radius * density, radius * density, paint);

            float pad = padding * density;
            float cellWidth = (width - 2 * pad) / columns;
            float cellHeight = (height - 2 * pad) / rows;
            float size = Math.min(cellWidth, cellHeight) * iconScale / 100f;

            int icons = visibleIconCount();
            for (int index = 0; index < icons; index++) {
                Drawable icon = content.icons.get(index);
                if (icon == null) continue;
                cellCenter(index, pad, cellWidth, cellHeight);
                float centerX = cellRect.centerX();
                float centerY = cellRect.centerY();
                int left = Math.round(centerX - size / 2f);
                int top = Math.round(centerY - size / 2f);
                icon.setBounds(left, top, left + Math.round(size), top + Math.round(size));
                icon.draw(canvas);
            }
            drawFolderCell(canvas, pad, cellWidth, cellHeight, size, density);
        }

        /** Draws the trailing "open folder" cell: a small stack of tiles plus a count badge. */
        private void drawFolderCell(Canvas canvas, float pad, float cellWidth, float cellHeight,
                                    float size, float density) {
            // The folder cell always occupies the last slot, even when the folder holds
            // fewer apps than the grid has cells.
            cellCenter(folderCellIndex(), pad, cellWidth, cellHeight);
            float centerX = cellRect.centerX();
            float centerY = cellRect.centerY();
            float box = size * 0.74f;

            folderPaint.setStyle(Paint.Style.FILL);
            folderPaint.setColor(Color.argb(38, 26, 115, 232));
            RectF tile = new RectF(centerX - box / 2f, centerY - box / 2f,
                    centerX + box / 2f, centerY + box / 2f);
            canvas.drawRoundRect(tile, box * 0.28f, box * 0.28f, folderPaint);

            folderPaint.setColor(Color.parseColor("#1A73E8"));
            float tabWidth = box * 0.44f;
            float tabHeight = box * 0.14f;
            RectF tab = new RectF(tile.left + box * 0.12f, tile.top - tabHeight * 0.4f,
                    tile.left + box * 0.12f + tabWidth, tile.top + tabHeight);
            canvas.drawRoundRect(tab, tabHeight * 0.6f, tabHeight * 0.6f, folderPaint);

            // Three stacked bars stand in for "the rest of the folder".
            folderPaint.setStyle(Paint.Style.STROKE);
            folderPaint.setStrokeWidth(Math.max(2f, box * 0.075f));
            folderPaint.setStrokeCap(Paint.Cap.ROUND);
            folderPath.reset();
            float barLeft = tile.left + box * 0.2f;
            float barRight = tile.right - box * 0.2f;
            for (int line = 0; line < 3; line++) {
                float y = tile.top + box * (0.46f + line * 0.17f);
                folderPath.moveTo(barLeft, y);
                folderPath.lineTo(barRight, y);
            }
            canvas.drawPath(folderPath, folderPaint);

            int hidden = Math.max(0, content.icons.size() - visibleIconCount());
            if (hidden > 0) {
                labelPaint.setColor(Color.WHITE);
                labelPaint.setTextSize(Math.max(9f, box * 0.26f));
                labelPaint.setTextAlign(Paint.Align.CENTER);
                labelPaint.setFakeBoldText(true);
                String label = String.valueOf(hidden);
                canvas.drawText(label, tile.right - box * 0.14f,
                        tile.bottom - box * 0.1f, labelPaint);
            }
        }

        private void cellCenter(int index, float pad, float cellWidth, float cellHeight) {
            int column = index % columns;
            int row = index / columns;
            float left = pad + cellWidth * column;
            float top = pad + cellHeight * row;
            cellRect.set(left, top, left + cellWidth, top + cellHeight);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!directOpen) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(event.getX() - downX) > touchSlop
                            || Math.abs(event.getY() - downY) > touchSlop) {
                        moved = true;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) handleTap(event.getX(), event.getY());
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }

        private void handleTap(float x, float y) {
            float density = getResources().getDisplayMetrics().density;
            float pad = padding * density;
            float cellWidth = (getWidth() - 2 * pad) / columns;
            float cellHeight = (getHeight() - 2 * pad) / rows;
            if (cellWidth <= 0 || cellHeight <= 0) return;

            int column = (int) Math.floor((x - pad) / cellWidth);
            int row = (int) Math.floor((y - pad) / cellHeight);
            if (column < 0 || column >= columns || row < 0 || row >= rows) {
                openFolder();
                return;
            }
            int index = row * columns + column;
            if (index >= visibleIconCount()) {
                openFolder();
                return;
            }
            launch(index, x, y);
        }

        private void launch(int index, float x, float y) {
            Intent intent = index < content.intents.size() ? content.intents.get(index) : null;
            if (intent == null) {
                openFolder();
                return;
            }
            try {
                Intent launch = new Intent(intent);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                int[] location = new int[2];
                getLocationOnScreen(location);
                int left = location[0] + Math.round(x);
                int top = location[1] + Math.round(y);
                launch.setSourceBounds(new Rect(left, top,
                        left + Math.round(getWidth() * 0.2f), top + Math.round(getHeight() * 0.2f)));
                getContext().startActivity(launch);
                Log.d(TAG, "Large folder launched app at cell " + index);
            } catch (Throwable error) {
                Log.w(TAG, "Direct launch failed, opening the folder instead", error);
                openFolder();
            }
        }

        private void openFolder() {
            if (folder == null) return;
            try {
                folder.performClick();
            } catch (Throwable error) {
                Log.w(TAG, "Folder click could not be forwarded", error);
            }
        }
    }
}
