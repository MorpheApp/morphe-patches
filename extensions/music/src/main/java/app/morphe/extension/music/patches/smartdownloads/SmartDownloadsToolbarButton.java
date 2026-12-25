/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Top app bar launcher button for Smart Downloads V4, positioned to the left of notifications.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsToolbarButton {

    private static final String MENU_ITEM_NAME = "morphe_music_smart_downloads_toolbar_button";

    private SmartDownloadsToolbarButton() {}

    public static void onMenuCreated(@Nullable Menu menu) {
        if (menu == null) return;
        try {
            int itemId = ResourceUtils.getIdIdentifier(MENU_ITEM_NAME);
            if (itemId == 0) return;

            if (!Settings.SMART_DOWNLOADS_TOOLBAR_LAUNCHER.get()) {
                MenuItem existing = menu.findItem(itemId);
                if (existing != null) existing.setVisible(false);
                return;
            }

            Context context = Utils.getActivity();
            if (context == null) context = Utils.getContext();
            if (context == null) return;

            int targetOrder = resolveOrderLeftOfNotifications(context, menu, itemId);
            if (menu.findItem(itemId) != null) menu.removeItem(itemId);

            String title = str("morphe_music_smart_downloads_toolbar_title");
            MenuItem button = menu.add(Menu.NONE, itemId, targetOrder, title);
            button.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            button.setVisible(true);
            button.setContentDescription(title);
            button.setIcon(new ToolbarSmartDownloadDrawable(resolveToolbarIconColor(context)));
            button.setOnMenuItemClickListener(item -> { openDashboard(); return true; });
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadsToolbarButton: onMenuCreated failure", ex);
        }
    }

    private static int resolveOrderLeftOfNotifications(Context context, Menu menu, int selfId) {
        Resources res = context.getResources();
        int notifOrder = -1, minOrder = Integer.MAX_VALUE;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getItemId() == selfId || !item.isVisible()) continue;
            int order = item.getOrder();
            if (order < minOrder) minOrder = order;

            String entry = "";
            try { entry = res.getResourceEntryName(item.getItemId()).toLowerCase(Locale.ROOT); }
            catch (Resources.NotFoundException ignored) {}
            String title = item.getTitle() != null ? item.getTitle().toString().toLowerCase(Locale.ROOT) : "";

            if (entry.contains("notification") || entry.contains("activity")
                    || title.contains("notification") || title.contains("activity")) {
                notifOrder = order;
                break;
            }
        }
        if (notifOrder >= 0) return Math.max(0, notifOrder - 1);
        return minOrder != Integer.MAX_VALUE && minOrder > 0 ? minOrder - 1 : 0;
    }

    private static int resolveToolbarIconColor(Context context) {
        try {
            TypedValue out = new TypedValue();
            if (context.getTheme().resolveAttribute(android.R.attr.colorControlNormal, out, true)) return out.data;
        } catch (Exception ignored) {}
        return 0xFFFFFFFF;
    }

    public static void openDashboard() {
        Utils.runOnMainThreadNowOrLater(() -> {
            Activity activity = Utils.getActivity();
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                SmartDownloadsDashboard.show(activity);
            }
        });
    }

    private static final class ToolbarSmartDownloadDrawable extends Drawable {
        private final int sizePx = Dim.dp(24);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        ToolbarSmartDownloadDrawable(int color) {
            stroke.setColor(color);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(sizePx * (1.85f / 24f));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width() > 0 ? getBounds().width() : sizePx;
            float h = getBounds().height() > 0 ? getBounds().height() : sizePx;
            float sx = w / 24f, sy = h / 24f;
            canvas.save();
            canvas.translate(getBounds().left, getBounds().top);

            path.reset();
            path.moveTo(12f * sx, 4.5f * sy); path.lineTo(12f * sx, 14.5f * sy);
            path.moveTo(7.8f * sx, 10.6f * sy); path.lineTo(12f * sx, 14.8f * sy); path.lineTo(16.2f * sx, 10.6f * sy);
            path.moveTo(5.0f * sx, 16.5f * sy); path.lineTo(5.0f * sx, 18.2f * sy);
            path.quadTo(5.0f * sx, 19.5f * sy, 6.3f * sx, 19.5f * sy);
            path.lineTo(17.7f * sx, 19.5f * sy);
            path.quadTo(19.0f * sx, 19.5f * sy, 19.0f * sx, 18.2f * sy);
            path.lineTo(19.0f * sx, 16.5f * sy);
            canvas.drawPath(path, stroke);

            boolean active = Settings.SMART_DOWNLOADS.get()
                    && (SmartDownloadsManager.getInstance().getDownloadingCount() > 0
                    || SmartDownloadsManager.getInstance().getPendingCount() > 0);
            boolean hasRecs = !active && Settings.SMART_DOWNLOADS_TASTE_AI.get()
                    && !SmartRecommendationEngine.getInstance().getCachedRecommendations().isEmpty();
            if (active || hasRecs) {
                dot.setColor(active ? 0xFF38BDF8 : 0xFFA855F7);
                canvas.drawCircle(19.2f * sx, 5.2f * sy, 2.3f * sx, dot);
            }
            canvas.restore();
        }

        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }
        @Override public void setAlpha(int a) { stroke.setAlpha(a); dot.setAlpha(a); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { stroke.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
