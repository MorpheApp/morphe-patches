/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7020
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Tints every icon button of the player with the theme color.
 * The tint is set on the view, because a view tint overrides the tint of its drawable.
 */
@SuppressWarnings("unused")
public final class PlayerIconTint {

    private static final int PLAY_BUTTON_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "player_control_play_pause_replay_button");

    private PlayerIconTint() {
    }

    /**
     * @return Theme foreground color, or white if it is too dark to be seen over a video.
     */
    public static int color() {
        if (!Settings.TINT_PLAYER_ICONS.get()) return Color.WHITE;
        final int color = ThemeUtils.getAppForegroundColor();
        return Color.luminance(color) < 0.2f ? Color.WHITE : color;
    }

    /**
     * Injection point.
     *
     * @param fullscreenButton Fullscreen button of a player layout.
     */
    public static void initialize(View fullscreenButton) {
        if (!Settings.TINT_PLAYER_ICONS.get()) return;
        try {
            final ColorStateList tint = ColorStateList.valueOf(color());
            fullscreenButton.getViewTreeObserver().addOnPreDrawListener(() -> {
                try {
                    View root = findPlayerRoot(fullscreenButton);
                    if (root != null) apply(root, tint);
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Could not tint player icons", ex);
                }
                return true;
            });
        } catch (Exception ex) {
            Logger.printException(() -> "PlayerIconTint initialize failure", ex);
        }
    }

    // Closest parent that also has the play button, so nothing outside the player is tinted.
    private static View findPlayerRoot(View view) {
        for (ViewParent parent = view.getParent(); parent instanceof View group; parent = group.getParent()) {
            if (group.findViewById(PLAY_BUTTON_ID) != null) return group;
        }
        return null;
    }

    private static void apply(View view, ColorStateList tint) {
        if (view.getVisibility() != View.VISIBLE) return;

        if (view instanceof ImageView image) {
            // Only buttons, not thumbnails or the channel watermark.
            if (image.hasOnClickListeners() && image.getWidth() <= Dim.dp(96)
                    && image.getImageTintList() != tint && !isWatermark(image)) {
                image.setImageTintList(tint);
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                apply(group.getChildAt(i), tint);
            }
        }
    }

    private static boolean isWatermark(View view) {
        final int id = view.getId();
        // Generated ids have no resource name.
        if (id == View.NO_ID || (id >>> 24) == 0) return false;
        return view.getResources().getResourceEntryName(id).contains("watermark");
    }
}
