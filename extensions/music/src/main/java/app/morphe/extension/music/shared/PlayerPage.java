/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Finds the player page ({@code @id/player_page}), which holds the full player and the miniplayer.
 */
public final class PlayerPage {

    private static final int PLAYER_PAGE_ID = ResourceUtils.getIdentifier(ResourceType.ID, "player_page");
    private static final int MINI_PLAYER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "mini_player");

    /**
     * A miniplayer at least this opaque is shown instead of the full player.
     */
    private static final float MINI_PLAYER_SHOWN_ALPHA = 0.85f;
    /**
     * A player page shorter than this part of the window is not the full player.
     */
    private static final float MIN_PLAYER_PAGE_HEIGHT_FRACTION = 0.5f;

    private PlayerPage() {
    }

    /**
     * @return The player page that contains the view, or null if it is not in the player.
     */
    @Nullable
    public static ViewGroup find(View view) {
        for (ViewParent parent = view.getParent(); parent instanceof ViewGroup group;
             parent = group.getParent()) {
            if (group.getId() == PLAYER_PAGE_ID) return group;
        }
        return null;
    }

    @Nullable
    public static View findMiniplayer(ViewGroup playerPage) {
        return playerPage.findViewById(MINI_PLAYER_ID);
    }

    /**
     * @param miniplayer The miniplayer of the page, from {@link #findMiniplayer(ViewGroup)}.
     * @return If the page shows the full player, and not the miniplayer.
     */
    public static boolean isFullPlayerShown(ViewGroup playerPage, @Nullable View miniplayer) {
        if (miniplayer != null && miniplayer.isShown() && miniplayer.getHeight() > 0
                && miniplayer.getAlpha() >= MINI_PLAYER_SHOWN_ALPHA) {
            return false;
        }

        final int height = playerPage.getHeight();
        return playerPage.getWidth() > 0 && height > 0
                && height >= playerPage.getRootView().getHeight() * MIN_PLAYER_PAGE_HEIGHT_FRACTION;
    }
}
