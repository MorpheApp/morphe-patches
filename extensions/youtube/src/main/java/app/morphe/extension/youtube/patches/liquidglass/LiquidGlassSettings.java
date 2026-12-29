/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.view.MotionEvent;
import android.view.View;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlass;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPlace;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPlace.Kind;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPlace.TabActions;
import app.morphe.extension.youtube.patches.NavigationBarPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Where YouTube draws liquid glass.
 */
public final class LiquidGlassSettings {

    /**
     * The views of the app that hold the player, and that darken the page while the player slides over it.
     */
    private static final int WATCH_PLAYER = ResourceUtils.getIdIdentifier("watch_player");
    private static final int SCRIM = ResourceUtils.getIdIdentifier("scrim_view");

    // The navigation bar is drawn over the player and the page that the app darkens under it.
    public static final LiquidGlassPlace NAVIGATION_BAR = new LiquidGlassPlace(Kind.NAVIGATION_BAR,
            WATCH_PLAYER, SCRIM, false, new TabActions() {
        @Override
        public boolean isSearchShown() {
            return Settings.LIQUID_GLASS_DETACHED_SEARCH.get();
        }

        @Override
        public void openSearch(View bar) {
            NavigationBarPatch.openSearch(bar);
        }

        @Override
        public boolean isTabDragEnabled() {
            return Settings.LIQUID_GLASS_HOLD_DRAG_TABS.get();
        }

        @Override
        public boolean hasTabLongPress(View bar, MotionEvent event) {
            return NavigationBarPatch.hasTabLongPress(bar, event);
        }
    });

    public static final LiquidGlassPlace MINIPLAYER = new LiquidGlassPlace(Kind.MINIPLAYER,
            WATCH_PLAYER, 0, false, null);

    // A snackbar is also shown over the page of the video, which is drawn after the player.
    public static final LiquidGlassPlace SNACKBAR = new LiquidGlassPlace(Kind.SNACKBAR);

    public static final LiquidGlassPlace REFRESH_INDICATOR = new LiquidGlassPlace(Kind.REFRESH_INDICATOR,
            WATCH_PLAYER, 0, true, null);

    public static final LiquidGlassPlace MINIPLAYER_TAB = new LiquidGlassPlace(Kind.MINIPLAYER_TAB,
            WATCH_PLAYER, 0, false, null);

    private LiquidGlassSettings() {
    }

    /**
     * @return If the detached search button is shown.
     */
    public static boolean isDetachedSearchActive() {
        return LiquidGlass.isActive() && Settings.LIQUID_GLASS_DETACHED_SEARCH.get();
    }
}
