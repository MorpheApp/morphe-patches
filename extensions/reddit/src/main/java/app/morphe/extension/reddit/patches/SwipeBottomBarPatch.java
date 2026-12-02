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
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.reddit.launch.bottomnav.BottomNavScreen;

import java.lang.ref.WeakReference;
import java.util.List;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class SwipeBottomBarPatch {

    public interface BottomNavScreenAccess {
        // Method is added during patching.
        void patch_setNavBarShownFraction(float fraction);
    }

    private static final float TRIGGER_DP = 24f;
    private static final float SHOWN_THRESHOLD = 0.99f;

    private static float barHeightDp;
    private static boolean showBottomNav = true;
    private static float navBarShownFraction = 1f;

    private SwipeBottomBarPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param fraction How much of the navigation bar is shown, from 0 to 1.
     */
    public static void onNavBarStateChange(float fraction) {
        navBarShownFraction = fraction;
    }

    /**
     * Injection point.
     *
     * @param heightDp Total height of the bottom navigation bar in dp.
     */
    public static void setBarHeight(float heightDp) {
        barHeightDp = heightDp;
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
        try {
            if (!(screen instanceof BottomNavScreen) || view == null) {
                return;
            }
            Activity activity = findActivity(view.getContext());
            if (activity == null) {
                return;
            }
            Window window = activity.getWindow();
            if (window == null) {
                return;
            }
            Window.Callback current = window.getCallback();
            if (current instanceof BarSwipeCallback callback) {
                callback.setTargets(screen, view);
                return;
            }
            window.setCallback(new BarSwipeCallback(current, screen, view));
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenAttached failure", ex);
        }
    }

    @Nullable
    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper wrapper) {
            if (current instanceof Activity activity) {
                return activity;
            }
            Context base = wrapper.getBaseContext();
            if (base == null || base == current) {
                break;
            }
            current = base;
        }
        return null;
    }

    private static final class BarSwipeCallback implements Window.Callback {

        @Nullable
        private final Window.Callback original;
        private final int[] loc = new int[2];
        private WeakReference<Object> screenRef;
        private WeakReference<View> viewRef;
        private boolean tracking;
        private boolean triggered;
        private float downX;
        private float downY;

        BarSwipeCallback(@Nullable Window.Callback original, Object screen, View view) {
            this.original = original;
            setTargets(screen, view);
        }

        void setTargets(Object screen, View view) {
            this.screenRef = new WeakReference<>(screen);
            this.viewRef = new WeakReference<>(view);
        }

        private boolean active(boolean pinned) {
            if (!Settings.SWIPE_BOTTOM_BAR.get() || !showBottomNav || barHeightDp <= 0f) {
                return false;
            }
            View view = viewRef != null ? viewRef.get() : null;
            return view != null && view.isShown() && (pinned || navBarShownFraction >= SHOWN_THRESHOLD);
        }

        private boolean inBar(MotionEvent ev) {
            View view = viewRef != null ? viewRef.get() : null;
            if (view == null || !view.isShown()) {
                return false;
            }
            int width = view.getWidth();
            int height = view.getHeight();
            if (width <= 0 || height <= 0) {
                return false;
            }
            view.getLocationOnScreen(loc);
            float density = view.getResources().getDisplayMetrics().density;
            float bottom = loc[1] + height;
            float top = bottom - barHeightDp * density;
            float rawX = ev.getRawX();
            float rawY = ev.getRawY();
            return rawX >= loc[0] && rawX <= loc[0] + width && rawY >= top && rawY <= bottom;
        }

        private void setPinned(boolean pin) {
            // Save first so DisableBottomBarAutoHidePatch stops forcing 1 before animating.
            Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE.save(pin);
            Object screen = screenRef != null ? screenRef.get() : null;
            if (screen instanceof BottomNavScreenAccess access) {
                access.patch_setNavBarShownFraction(pin ? 1f : 0f);
            }
            Utils.showToastShort(str(pin
                    ? "morphe_swipe_bottom_bar_stays"
                    : "morphe_swipe_bottom_bar_hides"));
        }

        private void triggerSwipe(MotionEvent ev, boolean pin) {
            triggered = true;
            tracking = false;
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            try {
                delegateTouch(cancel);
            } finally {
                cancel.recycle();
            }
            try {
                setPinned(pin);
            } catch (Exception ex) {
                Logger.printException(() -> "setPinned failure", ex);
            }
        }

        private boolean delegateTouch(@Nullable MotionEvent ev) {
            return original != null && original.dispatchTouchEvent(ev);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (ev == null) {
                return delegateTouch(null);
            }
            try {
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    triggered = false;
                    boolean pinned = Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE.get();
                    tracking = active(pinned) && inBar(ev);
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    return delegateTouch(ev);
                }
                if (triggered) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        tracking = false;
                        triggered = false;
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    tracking = false;
                    return delegateTouch(ev);
                }
                if (action == MotionEvent.ACTION_MOVE && tracking) {
                    View view = viewRef != null ? viewRef.get() : null;
                    if (view == null) {
                        tracking = false;
                        return delegateTouch(ev);
                    }
                    float t = TRIGGER_DP * view.getResources().getDisplayMetrics().density;
                    float dy = ev.getRawY() - downY;
                    float dx = Math.abs(ev.getRawX() - downX);
                    boolean pinned = Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE.get();
                    if (pinned && dy >= t && dx < dy / 2f) {
                        triggerSwipe(ev, false);
                        return true;
                    }
                    if (!pinned && -dy >= t && dx < -dy / 2f) {
                        triggerSwipe(ev, true);
                        return true;
                    }
                    if (dx > t || (pinned && -dy >= t) || (!pinned && dy >= t)) {
                        tracking = false;
                    }
                    return delegateTouch(ev);
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    tracking = false;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "dispatchTouchEvent failure", ex);
                tracking = false;
                triggered = false;
            }
            return delegateTouch(ev);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return original != null && original.dispatchKeyEvent(event);
        }

        @Override
        public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            return original != null && original.dispatchKeyShortcutEvent(event);
        }

        @Override
        public boolean dispatchTrackballEvent(MotionEvent event) {
            return original != null && original.dispatchTrackballEvent(event);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return original != null && original.dispatchGenericMotionEvent(event);
        }

        @Override
        public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return original != null && original.dispatchPopulateAccessibilityEvent(event);
        }

        @Nullable
        @Override
        public View onCreatePanelView(int featureId) {
            return original != null ? original.onCreatePanelView(featureId) : null;
        }

        @Override
        public boolean onCreatePanelMenu(int featureId, @NonNull Menu menu) {
            return original != null && original.onCreatePanelMenu(featureId, menu);
        }

        @Override
        public boolean onPreparePanel(int featureId, @Nullable View view, @NonNull Menu menu) {
            return original != null && original.onPreparePanel(featureId, view, menu);
        }

        @Override
        public boolean onMenuOpened(int featureId, @NonNull Menu menu) {
            return original != null && original.onMenuOpened(featureId, menu);
        }

        @Override
        public boolean onMenuItemSelected(int featureId, @NonNull MenuItem item) {
            return original != null && original.onMenuItemSelected(featureId, item);
        }

        @Override
        public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            if (original != null) {
                original.onWindowAttributesChanged(attrs);
            }
        }

        @Override
        public void onContentChanged() {
            if (original != null) {
                original.onContentChanged();
            }
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            if (original != null) {
                original.onWindowFocusChanged(hasFocus);
            }
        }

        @Override
        public void onAttachedToWindow() {
            if (original != null) {
                original.onAttachedToWindow();
            }
        }

        @Override
        public void onDetachedFromWindow() {
            if (original != null) {
                original.onDetachedFromWindow();
            }
        }

        @Override
        public void onPanelClosed(int featureId, @NonNull Menu menu) {
            if (original != null) {
                original.onPanelClosed(featureId, menu);
            }
        }

        @Override
        public boolean onSearchRequested() {
            return original != null && original.onSearchRequested();
        }

        @Override
        public boolean onSearchRequested(SearchEvent searchEvent) {
            return original != null && original.onSearchRequested(searchEvent);
        }

        @Nullable
        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return original != null ? original.onWindowStartingActionMode(callback) : null;
        }

        @Nullable
        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return original != null ? original.onWindowStartingActionMode(callback, type) : null;
        }

        @Override
        public void onActionModeStarted(ActionMode mode) {
            if (original != null) {
                original.onActionModeStarted(mode);
            }
        }

        @Override
        public void onActionModeFinished(ActionMode mode) {
            if (original != null) {
                original.onActionModeFinished(mode);
            }
        }

        @Override
        public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data, @Nullable Menu menu, int deviceId) {
            if (original != null) {
                original.onProvideKeyboardShortcuts(data, menu, deviceId);
            }
        }

        @Override
        public void onPointerCaptureChanged(boolean hasCapture) {
            if (original != null) {
                original.onPointerCaptureChanged(hasCapture);
            }
        }
    }
}
