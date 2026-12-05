/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.res.Resources;
import android.util.SparseIntArray;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.FeedEntry;
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.LazyListItem;
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.LazyListState;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class SnapFeedScrollPatch {

    public interface FlingAnimation {
        Object patch_getScrollableState();
    }

    public interface DefaultFlingBehavior {
        Object patch_newSnapFlingBehavior(Object provider, float dampingRatio, float stiffness);
    }

    /**
     * Snap layout provider of the snap fling. The patch adds Compose's provider interface to it.
     */
    public static final class SnapLayoutProvider {
    }

    private static final float FLICK_MIN_VELOCITY_DP = 400f;
    private static final float SNAP_DAMPING_RATIO = 1f;
    private static final float SNAP_STIFFNESS = 400f;
    private static final int FEED_ALIGNMENT_TOLERANCE_PX = 1;

    private static final Map<Object, Object> snapBehaviors = new WeakHashMap<>();
    private static final Map<Object, SparseIntArray> itemSizes = new WeakHashMap<>();
    private static final Map<Object, Integer> itemSpacings = new WeakHashMap<>();
    private static final SnapLayoutProvider provider = new SnapLayoutProvider();

    private static float pendingSnapOffset;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static float getSnapOffset(float velocity) {
        return pendingSnapOffset;
    }

    /**
     * Injection point.
     */
    public static float getApproachOffset(float velocity, float decayOffset) {
        // No decay coasting; snap directly to the target post.
        return 0f;
    }

    /**
     * Injection point.
     */
    public static Object getFlingBehavior(FlingAnimation fling, Object behavior, float velocity) {
        try {
            if (!Settings.SNAP_FEED_SCROLL.get() || !(behavior instanceof DefaultFlingBehavior)) {
                return behavior;
            }

            final float density = Resources.getSystem().getDisplayMetrics().density;
            if (density <= 0f || !(Math.abs(velocity) >= FLICK_MIN_VELOCITY_DP * density)) {
                return behavior;
            }

            Object stateObject = fling.patch_getScrollableState();
            FeedEntry feed = stateObject == null ? null : VolumeKeyNavigationPatch.getFeed(stateObject);
            LazyListState state = feed == null ? null : feed.get();
            if (state == null) {
                return behavior;
            }

            List<?> items = state.patch_getVisibleItems();
            if (items == null || items.isEmpty()) {
                return behavior;
            }

            final int viewportStart = state.patch_getViewportStart();
            final int shownTop = viewportStart + Math.round(feed.contentOffsetTop * density);
            final int hiddenTop = viewportStart + SeeThroughStatusBarPatch.getFeedTopInset();

            SparseIntArray sizes = itemSizes.get(state);
            if (sizes == null) {
                sizes = new SparseIntArray();
                itemSizes.put(state, sizes);
            }

            boolean hasCurrent = false;
            int currentIndex = 0;
            int currentOffset = Integer.MIN_VALUE;
            int currentSize = 0;

            boolean hasPrev = false;
            int prevItemIndex = 0;
            int prevItemOffset = 0;
            int prevItemSize = 0;

            for (Object object : items) {
                LazyListItem item = (LazyListItem) object;
                final int index = item.patch_getIndex();
                final int offset = item.patch_getOffset();
                final int size = item.patch_getSize();
                sizes.put(index, size);

                if (hasPrev && index == prevItemIndex + 1) {
                    itemSpacings.put(state, offset - (prevItemOffset + prevItemSize));
                }
                hasPrev = true;
                prevItemIndex = index;
                prevItemOffset = offset;
                prevItemSize = size;

                if (offset <= shownTop + FEED_ALIGNMENT_TOLERANCE_PX
                        && (!hasCurrent || offset > currentOffset
                                || (offset == currentOffset && index > currentIndex))) {
                    hasCurrent = true;
                    currentIndex = index;
                    currentOffset = offset;
                    currentSize = size;
                }
            }

            if (!hasCurrent) {
                return behavior;
            }

            Integer storedSpacing = itemSpacings.get(state);
            final int spacing = storedSpacing != null ? storedSpacing : 0;

            final int snapDistance;
            if (velocity > 0f) {
                LazyListItem nextItem = findItem(items, currentIndex + 1);
                final int nextTop = nextItem != null
                        ? nextItem.patch_getOffset()
                        : currentOffset + currentSize + spacing;
                // Forward flick hides Reddit's top bar, so stop below the status bar (when see-through
                // status bar is on, the feed is drawn under the status bar).
                snapDistance = nextTop - hiddenTop;
            } else if (currentOffset < hiddenTop - FEED_ALIGNMENT_TOLERANCE_PX) {
                // Current post is partly scrolled above the viewport; snap to its top under the shown bar.
                snapDistance = currentOffset - shownTop;
            } else if (currentIndex == 0) {
                return behavior;
            } else {
                final int prevIndex = currentIndex - 1;
                LazyListItem prevItem = findItem(items, prevIndex);
                if (prevItem != null) {
                    snapDistance = prevItem.patch_getOffset() - shownTop;
                } else {
                    final int cachedSizeIndex = sizes.indexOfKey(prevIndex);
                    if (cachedSizeIndex >= 0) {
                        final int prevTop = currentOffset - spacing - sizes.valueAt(cachedSizeIndex);
                        snapDistance = prevTop - shownTop;
                    } else {
                        state.patch_requestScrollToItem(prevIndex, -shownTop);
                        snapDistance = 0;
                    }
                }
            }

            pendingSnapOffset = (velocity > 0f && snapDistance <= 0) || (velocity < 0f && snapDistance >= 0)
                    ? 0
                    : snapDistance;

            Object snapBehavior = snapBehaviors.get(behavior);
            if (snapBehavior == null) {
                snapBehavior = ((DefaultFlingBehavior) behavior).patch_newSnapFlingBehavior(
                        provider, SNAP_DAMPING_RATIO, SNAP_STIFFNESS);
                if (snapBehavior == null) {
                    return behavior;
                }
                snapBehaviors.put(behavior, snapBehavior);
            }
            return snapBehavior;
        } catch (Exception ex) {
            Logger.printException(() -> "getFlingBehavior failure", ex);
            return behavior;
        }
    }

    @Nullable
    private static LazyListItem findItem(List<?> items, int targetIndex) {
        for (Object object : items) {
            LazyListItem item = (LazyListItem) object;
            if (item.patch_getIndex() == targetIndex) {
                return item;
            }
        }
        return null;
    }
}
