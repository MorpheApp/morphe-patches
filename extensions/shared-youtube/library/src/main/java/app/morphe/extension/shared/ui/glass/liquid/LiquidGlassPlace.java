/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * A place where an app draws liquid glass.
 *
 * @param playerId   The view of the player, if it is left out of the page behind the glass with what is drawn over it,
 *                   as the glass is over them. Otherwise, 0.
 * @param scrimId    The view that darkens the page while the player slides over it, if it is left out. A glass that
 *                   the player does not slide over would otherwise turn black. Otherwise, 0.
 * @param insidePage If the page holds the glass, so also the backgrounds of the views that hold it are behind it.
 * @param tabActions What the touches of the navigation bar do, or null if the liquid glass does not handle them.
 */
public record LiquidGlassPlace(Kind kind, int playerId, int scrimId, boolean insidePage,
                               @Nullable TabActions tabActions) {

    public LiquidGlassPlace(Kind kind) {
        this(kind, 0, 0, false, null);
    }

    /**
     * What is drawn as the glass.
     */
    public enum Kind {
        NAVIGATION_BAR(true, false, false),
        MINIPLAYER(false, true, false),
        SNACKBAR(false, true, false),
        REFRESH_INDICATOR(false, false, true),
        MINIPLAYER_TAB(false, false, true),
        ACTION_BUTTON(false, false, true),
        /**
         * One card that holds a miniplayer and the navigation bar below it.
         */
        MINIPLAYER_WITH_NAVIGATION_BAR(true, true, false);

        /**
         * If the glass holds the buttons of the navigation bar, and shows a bubble behind the selected one.
         */
        final boolean tabs;
        /**
         * If the glass holds small text, which the page behind it is blurred for.
         */
        final boolean smallText;
        /**
         * If the view is as large as the glass and is clipped, so only the corners of a shadow would show.
         */
        final boolean clipped;

        Kind(boolean tabs, boolean smallText, boolean clipped) {
            this.tabs = tabs;
            this.smallText = smallText;
            this.clipped = clipped;
        }
    }

    /**
     * The search button next to the navigation bar, and the lens that is dragged along its buttons.
     */
    public interface TabActions {
        boolean isSearchShown();

        void openSearch(View bar);

        boolean isTabDragEnabled();

        /**
         * @return If the touched button has a long press of its own.
         */
        boolean hasTabLongPress(View bar, MotionEvent event);
    }
}
