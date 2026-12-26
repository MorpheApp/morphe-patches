/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5331
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.support.v7.widget.RecyclerView;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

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
     * How long to wait before checking again if a list is measured.
     */
    private static final long MEASURE_CHECK_DELAY_MILLISECONDS = 100;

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
}
