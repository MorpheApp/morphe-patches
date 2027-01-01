/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5331
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.support.v7.widget.RecyclerView;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;

@SuppressWarnings("unused")
public final class FixLithoLayoutLoopPatch {

    /**
     * List of Litho components. Its monitor is the lock of the list.
     */
    public interface LithoList {
        // Methods are added during patching.
        boolean patch_isMeasuring();
        @Nullable
        RecyclerView patch_getView();
        void patch_releaseItems();
    }

    /**
     * Light that is shown over a pressed button.
     */
    public interface PressLight {
        // Method is added during patching.
        void patch_turnOff(View view);
    }

    /**
     * How long to wait before checking again if a list is measured.
     */
    private static final long MEASURE_CHECK_DELAY_MILLISECONDS = 100;

    /**
     * The main thread waiting for a layout for at least this long is logged.
     */
    private static final long SLOW_LAYOUT_WAIT_MILLISECONDS = 500;

    /**
     * The height of a horizontal collection is the height of its tallest item.
     */
    private static final int COLLECTION_SIZING_TALLEST_ITEM = 3;

    /**
     * The height of a horizontal collection is the height of its first item.
     */
    private static final int COLLECTION_SIZING_FIRST_ITEM = 4;

    private static final String SHORTS_SHELF_IDENTIFIER = "shorts_shelf.e";

    /**
     * When the main thread started to wait for a layout. Accessed only on the main thread.
     */
    private static long layoutWaitStartTime;

    /**
     * Screen size the Litho elements are laid out with. Accessed only on the main thread.
     */
    private static int elementsScreenWidthDp;
    private static int elementsScreenHeightDp;

    /**
     * Injection point.
     * Called when the app updates the screen size of the Litho elements.
     */
    public static void onElementsScreenSizeUpdated(Configuration configuration) {
        final int width = configuration.screenWidthDp;
        final int height = configuration.screenHeightDp;
        if (elementsScreenWidthDp == width && elementsScreenHeightDp == height) return;

        final int previousWidth = elementsScreenWidthDp;
        final int previousHeight = elementsScreenHeightDp;
        Logger.printDebug(() -> "Screen size of the elements updated from: " + previousWidth + "x" + previousHeight
                + "dp to: " + width + "x" + height + "dp");

        elementsScreenWidthDp = width;
        elementsScreenHeightDp = height;
    }

    /**
     * Injection point.
     * The app updates the screen size of the Litho elements only if the orientation is not the last orientation,
     * and the app is not in picture-in-picture.
     *
     * @return The last orientation, or an undefined orientation if the elements have another screen size.
     */
    public static int getLastOrientation(Configuration configuration, int lastOrientation) {
        final int width = configuration.screenWidthDp;
        final int height = configuration.screenHeightDp;
        if (elementsScreenWidthDp == width && elementsScreenHeightDp == height) return lastOrientation;

        Logger.printDebug(() -> "Screen size changed to: " + width + "x" + height + "dp orientation: "
                + configuration.orientation + " last orientation: " + lastOrientation
                + " size of the elements: " + elementsScreenWidthDp + "x" + elementsScreenHeightDp + "dp");

        return Configuration.ORIENTATION_UNDEFINED;
    }

    /**
     * Injection point.
     * Called when Litho detects a state update loop, once for each loop.
     *
     * @param attribution Attribution of the last state update.
     */
    public static void onStateUpdateLoop(@Nullable String attribution) {
        Logger.printInfo(() -> "Litho state update loop during layout: " + attribution);
    }

    /**
     * Injection point.
     * Called on the main thread when the view of a list is removed, instead of releasing the items of the list.
     * The items are released later if a layout thread is measuring the list, as the main thread
     * would have to wait until all the items are measured.
     *
     * @return The items the app still has to release, which are none.
     */
    public static List<?> releaseItems(LithoList list) {
        // If this thread holds the lock, it's the one that measures the list.
        if (list.patch_isMeasuring() && !Thread.holdsLock(list)) {
            Logger.printDebug(() -> "Releasing the items of a removed list after it is measured");
            releaseItemsAfterMeasure(list);
        } else {
            synchronized (list) {
                list.patch_releaseItems();
            }
        }
        return Collections.emptyList();
    }

    private static void releaseItemsAfterMeasure(LithoList list) {
        Utils.runOnMainThreadDelayed(() -> {
            // The items are in use again if the list is shown again meanwhile.
            if (list.patch_getView() != null) return;

            if (list.patch_isMeasuring()) {
                releaseItemsAfterMeasure(list);
                return;
            }

            synchronized (list) {
                list.patch_releaseItems();
            }
        }, MEASURE_CHECK_DELAY_MILLISECONDS);
    }

    /**
     * Injection point.
     * Called on a layout thread or the main thread when a collection, such as a shelf, is created.
     *
     * @param sizing How the server wants the height of the collection to be found.
     */
    public static int getCollectionSizing(ContextInterface context, int sizing) {
        if (sizing != COLLECTION_SIZING_TALLEST_ITEM) return sizing;

        String identifier = context.patch_getIdentifier();
        final boolean isShortsShelf = identifier != null && identifier.startsWith(SHORTS_SHELF_IDENTIFIER);
        Logger.printDebug(() -> (isShortsShelf ? "Measuring only the first item of: " : "Measuring all the items of: ")
                + identifier);
        return isShortsShelf ? COLLECTION_SIZING_FIRST_ITEM : sizing;
    }

    /**
     * Injection point.
     * Called on any thread before it gets a layout, which another thread may still calculate.
     */
    public static void onLayoutWaitStarted() {
        if (Logger.isDebugEnabled() && Utils.isCurrentlyOnMainThread()) {
            layoutWaitStartTime = SystemClock.elapsedRealtime();
        }
    }

    /**
     * Injection point.
     * Called on any thread after it got the layout.
     */
    public static void onLayoutWaitFinished() {
        if (!Logger.isDebugEnabled() || !Utils.isCurrentlyOnMainThread() || layoutWaitStartTime == 0) return;

        final long duration = SystemClock.elapsedRealtime() - layoutWaitStartTime;
        layoutWaitStartTime = 0;
        if (duration >= SLOW_LAYOUT_WAIT_MILLISECONDS) {
            Logger.printDebug(() -> "Main thread was frozen by a layout of another thread for: " + duration + "ms");
        }
    }

    /**
     * Injection point.
     * The app turns off the light when the window of the activity gets the touch of the lifted finger.
     * The window of a dialog gets its own touches, so there the light is turned off right after it's turned on.
     * The app still shows it for a minimum time and fades it out, the same as after a tap.
     *
     * @param listener Listener of the app that turns on the light.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static View.OnTouchListener getPressLightListener(View.OnTouchListener listener, PressLight light) {
        return (view, event) -> {
            final boolean handled = listener.onTouch(view, event);

            final int action = event.getActionMasked();
            if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
                    && view.getRootView().getLayoutParams() instanceof WindowManager.LayoutParams window
                    && window.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION) {
                Logger.printDebug(() -> "Turning off the press light of a dialog");
                light.patch_turnOff(view);
            }

            return handled;
        };
    }
}
