/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7020
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.util.HashSet;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Draws the icons and the text of the player buttons in the text color of the theme instead of white.
 */
@SuppressWarnings("unused")
public final class PlayerIconTint {

    private static final boolean ENABLED = Settings.TINT_PLAYER_ICONS.get();

    /** A darker color cannot be seen over a video, such as the black text of the light theme. */
    private static final float MIN_LUMINANCE = 0.2f;

    /** Buttons of the app. The buttons of Morphe are tinted when they are created. */
    private static final Set<Integer> APP_BUTTON_IDS = getIds(
            "player_collapse_button",
            "player_overflow_button",
            "new_player_overflow_button",
            "hide_controls_button_top",
            "live_chat_overlay_button",
            "music_app_deeplink_button_view",
            "player_subtitle_button",
            "player_mdx_entry_point_button",
            "player_control_play_pause_replay_button",
            "player_control_rewind_button",
            "player_control_fast_forward_button",
            "mute_toggle_button",
            "fullscreen_button",
            "cf_fullscreen_button"
    );

    private static final Set<Integer> APP_SKIP_BUTTON_IDS = getIds(
            "player_control_previous_button",
            "player_control_next_button"
    );

    /** If the app loads the skip icons itself, which then already have the color. */
    private static boolean skipIconsHaveColor;

    private PlayerIconTint() {
    }

    // Some buttons only exist in older or newer app targets.
    private static Set<Integer> getIds(String... names) {
        Set<Integer> ids = new HashSet<>();
        for (String name : names) {
            final int id = ResourceUtils.getIdentifier(ResourceType.ID, name);
            if (id != 0) ids.add(id);
        }
        return ids;
    }

    /**
     * @return Color of the player icons and texts, which is white if the tint is turned off.
     */
    public static int color() {
        if (!ENABLED) return Color.WHITE;

        final int color = ThemeUtils.getAppForegroundColor();
        return Color.luminance(color) < MIN_LUMINANCE ? Color.WHITE : color;
    }

    /**
     * Tints the button and every icon it shows later.
     */
    static void tint(ImageView button) {
        final int color = color();
        if (color == Color.WHITE) return;

        ColorStateList current = button.getImageTintList();
        if (current == null) {
            // Only the white of the icon takes the color. A shadow that is part of the icon stays black.
            button.setImageTintMode(PorterDuff.Mode.MULTIPLY);
        } else if (current.getDefaultColor() == color) {
            return;
        }
        button.setImageTintList(ColorStateList.valueOf(color));
    }

    /**
     * Injection point.
     *
     * @param controlsView Root view of the player controls.
     */
    public static void initialize(View controlsView) {
        try {
            if (color() == Color.WHITE) return;

            // The app inflates most of its buttons later, and each new button causes a layout.
            controlsView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                    oldLeft, oldTop, oldRight, oldBottom) -> {
                try {
                    tintAppButtons((ViewGroup) view);
                } catch (Exception ex) {
                    Logger.printException(() -> "tintAppButtons failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    private static void tintAppButtons(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child instanceof ViewGroup childGroup) {
                tintAppButtons(childGroup);
            } else if (child instanceof ImageView button) {
                final int id = button.getId();
                if (APP_BUTTON_IDS.contains(id)
                        || (!skipIconsHaveColor && APP_SKIP_BUTTON_IDS.contains(id))) {
                    tint(button);
                }
            }
        }
    }

    /**
     * Injection point.
     * Called when the app loads an icon of the previous or next button.
     *
     * @param color White, or grey for the icon of a button that is turned off.
     */
    public static int getSkipIconColor(int color) {
        skipIconsHaveColor = true;
        return replaceWhite(color);
    }

    /**
     * Injection point.
     * Replaces {@link ImageView#setColorFilter(int)}. The color filter of a view overrides its tint.
     *
     * @param color White, or grey if captions are not available.
     */
    public static void setColorFilter(ImageView view, int color) {
        view.setColorFilter(replaceWhite(color));
    }

    private static int replaceWhite(int color) {
        return color == Color.WHITE ? color() : color;
    }
}
