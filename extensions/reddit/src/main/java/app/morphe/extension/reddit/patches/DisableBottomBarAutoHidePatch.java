/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5242
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.view.View;

import androidx.annotation.Nullable;

import com.reddit.launch.bottomnav.BottomNavScreen;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class DisableBottomBarAutoHidePatch {

    /**
     * Implemented by {@link BottomNavScreen}.
     */
    public interface BottomNavScreenAccess {
        // Method is added during patching.
        void patch_setNavBarShownFraction(float fraction);
    }

    static final float NAV_BAR_FULLY_SHOWN = 1f;

    private static float navBarShownFraction = NAV_BAR_FULLY_SHOWN;

    /**
     * If the current screen shows the navigation bar.
     * Only updated with 2026.47.0 and newer, which hide the bar per screen.
     */
    private static boolean showBottomNav = true;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point. Also called by Feed auto-scroll, which can be included without this patch.
     *
     * @param fraction How much of the navigation bar is shown, from 0 to 1.
     * @return The fraction of the navigation bar to show.
     */
    public static float getNavBarShownFraction(float fraction) {
        final float shownFraction = isPatchIncluded() && Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE.get()
                ? NAV_BAR_FULLY_SHOWN
                : fraction;
        navBarShownFraction = shownFraction;
        return shownFraction;
    }

    /**
     * Injection point.
     *
     * @param show If the current screen shows the bottom navigation bar.
     */
    public static void setShowBottomNav(boolean show) {
        showBottomNav = show;
    }

    /**
     * Injection point.
     */
    public static void onScreenAttached(Object screen, @Nullable View view) {
        if (!Settings.SWIPE_BOTTOM_BAR.get()) {
            return;
        }

        try {
            if (screen instanceof BottomNavScreen && view != null) {
                BottomBarSwipeGesture.onBottomNavAttached((BottomNavScreenAccess) screen, view);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenAttached failure", ex);
        }
    }

    static float getLastShownFraction() {
        return navBarShownFraction;
    }

    static boolean isBottomNavShownOnScreen() {
        return showBottomNav;
    }
}
