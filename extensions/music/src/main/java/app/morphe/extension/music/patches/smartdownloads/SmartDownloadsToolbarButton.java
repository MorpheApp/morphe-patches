/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.ToolbarButton;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.Dim;

/**
 * Opens {@link SmartDownloadsDashboard} from the toolbar, with a dot while songs are queued or recommended.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsToolbarButton {

    private static final int MENU_ITEM_ID = ResourceUtils.getIdIdentifier("morphe_smart_downloads_menu_item");

    private static final int DOT_COLOR_QUEUED = 0xFF38BDF8;
    private static final int DOT_COLOR_RECOMMENDED = 0xFFA855F7;
    /** Moves the dot from the center to the top corner of the icon. */
    private static final int DOT_INSET = Dim.dp20;

    private static volatile WeakReference<ImageView> buttonRef = new WeakReference<>(null);

    private SmartDownloadsToolbarButton() {
    }

    /**
     * Injection point.
     */
    public static void showToolbarButton(Menu menu) {
        if (!Settings.SMART_DOWNLOADS.get() || !Settings.SMART_DOWNLOADS_TOOLBAR_BUTTON.get()) return;

        try {
            ToolbarButton.show(menu, MENU_ITEM_ID, ToolbarButton.ORDER_FIRST,
                    str("morphe_music_smart_downloads_dashboard_title"), SmartDownloadsToolbarButton::createButton);
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarButton failure", ex);
        }
    }

    private static View createButton(Activity activity) {
        ImageView button = ToolbarButton.create(
                activity, MENU_ITEM_ID, str("morphe_music_smart_downloads_dashboard_title"));
        button.setImageResource(ResourceUtils.getDrawableIdentifier("yt_outline_download_white_24"));
        button.setOnClickListener(v -> SmartDownloadsDashboard.show(v.getContext(), () -> {}));
        buttonRef = new WeakReference<>(button);
        update();
        return button;
    }

    /**
     * Updates the dot after the queue or the recommendations changed.
     */
    static void update() {
        if (buttonRef.get() == null) return;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        manager.execute(() -> {
            final int color;
            if (!Settings.SMART_DOWNLOADS.get()) {
                color = 0;
            } else if (manager.getQueuedCount() > 0) {
                color = DOT_COLOR_QUEUED;
            } else {
                color = SmartRecommendationEngine.getInstance().getRecommendations().isEmpty()
                        ? 0 : DOT_COLOR_RECOMMENDED;
            }
            Utils.runOnMainThread(() -> {
                ImageView button = buttonRef.get();
                if (button != null) button.setForeground(color == 0 ? null : createDot(color));
            });
        });
    }

    private static Drawable createDot(int color) {
        LayerDrawable dot = new LayerDrawable(new Drawable[]{ColorDot.createColorDotDrawable(color)});
        dot.setLayerSize(0, Dim.dp6, Dim.dp6);
        dot.setLayerGravity(0, Gravity.CENTER);
        dot.setLayerInset(0, DOT_INSET, 0, 0, DOT_INSET);
        return dot;
    }
}
