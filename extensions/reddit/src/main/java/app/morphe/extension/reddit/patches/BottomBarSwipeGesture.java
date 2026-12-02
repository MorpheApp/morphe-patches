/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5702
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.WindowTouchInterceptor;

/**
 * Swipe down on the bottom navigation bar to let it hide while scrolling,
 * and swipe up to keep it visible, for {@link DisableBottomBarAutoHidePatch}.
 * <p>
 * The bar is part of a Compose view that covers the whole screen, so the touches are taken
 * from the window and compared with the area of the buttons.
 */
final class BottomBarSwipeGesture implements WindowTouchInterceptor.TouchHandler {

    private static final int SWIPE_DISTANCE = Dim.dp24;

    private static final float NAV_BAR_HIDDEN = 0f;

    /**
     * A window keeps its gesture, because other code can wrap the window callback again,
     * and then the gesture cannot be found from the callback.
     */
    private static final Map<Window, BottomBarSwipeGesture> gestures = new WeakHashMap<>();

    private WeakReference<DisableBottomBarAutoHidePatch.BottomNavScreenAccess> screenRef =
            new WeakReference<>(null);
    private WeakReference<View> viewRef = new WeakReference<>(null);

    private final int[] location = new int[2];

    private boolean isTracking;
    private boolean isSwiped;
    private boolean wasPinned;
    private float downX;
    private float downY;

    private BottomBarSwipeGesture() {
    }

    /**
     * @param view View of the screen with the bottom navigation bar.
     */
    static void onBottomNavAttached(DisableBottomBarAutoHidePatch.BottomNavScreenAccess screen, View view) {
        Activity activity = findActivity(view.getContext());
        if (activity == null) {
            Logger.printDebug(() -> "No activity for the bottom navigation screen");
            return;
        }

        Window window = activity.getWindow();
        BottomBarSwipeGesture gesture = gestures.get(window);
        if (gesture == null) {
            gesture = new BottomBarSwipeGesture();
            gestures.put(window, gesture);
            WindowTouchInterceptor.install(window, gesture, null);
        }
        gesture.screenRef = new WeakReference<>(screen);
        gesture.viewRef = new WeakReference<>(view);
    }

    @Nullable
    private static Activity findActivity(Context context) {
        while (context instanceof ContextWrapper wrapper) {
            if (wrapper instanceof Activity activity) {
                return activity;
            }
            context = wrapper.getBaseContext();
        }
        return null;
    }

    @Override
    public boolean onWindowTouchEvent(WindowTouchInterceptor source, MotionEvent event) {
        try {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                isSwiped = false;
                isTracking = canSwipe(event);
                wasPinned = Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE.get();
                downX = event.getRawX();
                downY = event.getRawY();
                return false;
            }

            if (isSwiped) {
                // The views already got a cancel event, so keep the rest of the touch from them.
                return true;
            }

            if (action != MotionEvent.ACTION_MOVE) {
                // Another finger, or the end of the touch.
                isTracking = false;
                return false;
            }

            if (!isTracking) {
                return false;
            }

            final float sideways = Math.abs(event.getRawX() - downX);
            final float down = event.getRawY() - downY;
            // A pinned bar is swiped down to unpin it, and an unpinned bar is swiped up to pin it.
            final float distance = wasPinned ? down : -down;

            if (distance >= SWIPE_DISTANCE && sideways < distance / 2) {
                isTracking = false;
                isSwiped = true;
                cancelViewTouch(source, event);
                setPinned(!wasPinned);
                return true;
            }

            if (sideways > SWIPE_DISTANCE || -distance >= SWIPE_DISTANCE) {
                isTracking = false;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onWindowTouchEvent failure", ex);
            isTracking = false;
        }

        return false;
    }

    /**
     * @return If the touch starts on the buttons of a bar that is fully shown.
     * The system navigation bar below the buttons is excluded, so swiping up to go home does not pin the bar.
     */
    private boolean canSwipe(MotionEvent event) {
        View view = viewRef.get();
        if (view == null || !view.isShown()
                // Wide windows have a side rail instead of a bottom bar.
                || GlassNavigationBarPatch.getScreenWidthDp() >= GlassNavigationBarPatch.SIDE_RAIL_MIN_WIDTH_DP
                || !DisableBottomBarAutoHidePatch.isBottomNavShownOnScreen()
                || DisableBottomBarAutoHidePatch.getLastShownFraction()
                < DisableBottomBarAutoHidePatch.NAV_BAR_FULLY_SHOWN) {
            return false;
        }

        WindowInsets insets = view.getRootWindowInsets();
        if (insets == null) {
            return false;
        }
        @SuppressWarnings("deprecation") // The replacement requires Android 11.
        final int systemBarHeight = insets.getStableInsetBottom();

        view.getLocationOnScreen(location);
        // Customize navigation bar can make the row taller and move the bar up.
        final float rowBottom = location[1] + view.getHeight() - systemBarHeight
                - GlassNavigationBarPatch.getLift();
        final float rowTop = rowBottom - GlassNavigationBarPatch.getBarRowHeightPx(ComposeUtils.getDensity());

        final float x = event.getRawX();
        final float y = event.getRawY();
        return x >= location[0] && x < location[0] + view.getWidth()
                && y >= rowTop && y < rowBottom;
    }

    private static void cancelViewTouch(WindowTouchInterceptor source, MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        source.dispatchToViews(cancel);
        cancel.recycle();
    }

    private void setPinned(boolean pinned) {
        // Saved before the bar is moved, because the setting overrides the shown fraction.
        Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE.save(pinned);

        DisableBottomBarAutoHidePatch.BottomNavScreenAccess screen = screenRef.get();
        if (screen != null) {
            screen.patch_setNavBarShownFraction(pinned
                    ? DisableBottomBarAutoHidePatch.NAV_BAR_FULLY_SHOWN
                    : NAV_BAR_HIDDEN);
        }

        Utils.showToastShort(str(pinned
                ? "morphe_swipe_bottom_bar_pinned_toast"
                : "morphe_swipe_bottom_bar_unpinned_toast"));
    }
}
