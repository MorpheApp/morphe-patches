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

    /**
     * Item sizes and spacing of a feed, to find the top of a previous post that is no longer visible.
     */
    private static final class FeedLayout {
        final SparseIntArray itemSizes = new SparseIntArray();
        int itemSpacing;
    }

    private static final float FLICK_MIN_VELOCITY_DP = 400f;
    private static final float SNAP_DAMPING_RATIO = 1f;
    private static final float SNAP_STIFFNESS = 400f;
    private static final int FEED_ALIGNMENT_TOLERANCE_PX = 1;

    private static final Map<Object, Object> snapBehaviors = new WeakHashMap<>();
    private static final Map<LazyListState, FeedLayout> feedLayouts = new WeakHashMap<>();
    /**
     * List states of custom feeds and community feeds, which are not tracked by 'Volume key navigation'.
     */
    private static final Map<Object, Boolean> untrackedFeedStates = new WeakHashMap<>();
    /**
     * List states of post screens, which show the comments in a feed list.
     */
    private static final Map<Object, Boolean> postListStates = new WeakHashMap<>();
    private static final SnapLayoutProvider provider = new SnapLayoutProvider();

    /**
     * Distance to the target post of the fling that is starting.
     */
    private static float pendingSnapOffset;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point. Called when a custom feed or community feed is shown.
     */
    public static void onUntrackedFeedListState(Object state) {
        try {
            if (Settings.SNAP_FEED_SCROLL.get()) {
                untrackedFeedStates.put(state, Boolean.TRUE);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onUntrackedFeedListState failure", ex);
        }
    }

    /**
     * Injection point. Called when the list of a post screen is composed.
     */
    public static void onPostListState(Object state) {
        try {
            if (Settings.SNAP_FEED_SCROLL.get()) {
                postListStates.put(state, Boolean.TRUE);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPostListState failure", ex);
        }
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
        // No decay coasting, snap directly to the target post.
        return 0f;
    }

    /**
     * Injection point.
     *
     * @return The fling behavior to use, a snap fling behavior if the fling is on a feed.
     */
    public static Object getFlingBehavior(FlingAnimation fling, Object behavior, float velocity) {
        try {
            if (!Settings.SNAP_FEED_SCROLL.get() || !(behavior instanceof DefaultFlingBehavior defaultBehavior)) {
                return behavior;
            }

            final float density = Resources.getSystem().getDisplayMetrics().density;
            if (Math.abs(velocity) < FLICK_MIN_VELOCITY_DP * density) {
                return behavior;
            }

            Object scrollableState = fling.patch_getScrollableState();
            if (postListStates.containsKey(scrollableState)) {
                return behavior;
            }

            FeedEntry feed = VolumeKeyNavigationPatch.getFeed(scrollableState);
            LazyListState state;
            final float contentOffsetTop;
            final boolean topBarHides;
            if (feed != null) {
                state = feed.get();
                contentOffsetTop = feed.contentOffsetTop;
                topBarHides = true;
            } else if (untrackedFeedStates.containsKey(scrollableState)) {
                state = (LazyListState) scrollableState;
                contentOffsetTop = 0;
                topBarHides = false;
            } else {
                return behavior;
            }
            if (state == null) {
                return behavior;
            }

            List<?> items = state.patch_getVisibleItems();
            if (items.isEmpty()) {
                return behavior;
            }

            final int viewportStart = state.patch_getViewportStart();
            // Top of a post when the top bar is shown, and when it is hidden.
            final int shownTop = viewportStart + Math.round(contentOffsetTop * density);
            // Top bar of a custom feed or community feed is above the feed and does not hide.
            final int hiddenTop = topBarHides
                    ? viewportStart + SeeThroughStatusBarPatch.getFeedTopInset()
                    : shownTop;

            FeedLayout layout = feedLayouts.get(state);
            if (layout == null) {
                layout = new FeedLayout();
                feedLayouts.put(state, layout);
            }

            // Current post: the last item that starts at or above the top.
            LazyListItem current = null;
            LazyListItem previous = null;
            for (Object object : items) {
                LazyListItem item = (LazyListItem) object;
                final int index = item.patch_getIndex();
                final int offset = item.patch_getOffset();
                layout.itemSizes.put(index, item.patch_getSize());

                if (previous != null && index == previous.patch_getIndex() + 1) {
                    layout.itemSpacing = offset - (previous.patch_getOffset() + previous.patch_getSize());
                }
                previous = item;

                if (offset <= shownTop + FEED_ALIGNMENT_TOLERANCE_PX
                        && (current == null || offset > current.patch_getOffset()
                        || (offset == current.patch_getOffset() && index > current.patch_getIndex()))) {
                    current = item;
                }
            }

            if (current == null) {
                return behavior;
            }

            final int currentIndex = current.patch_getIndex();
            final int currentOffset = current.patch_getOffset();
            final int snapDistance;
            if (velocity > 0f) {
                LazyListItem nextItem = findItem(items, currentIndex + 1);
                final int nextTop = nextItem != null
                        ? nextItem.patch_getOffset()
                        : currentOffset + current.patch_getSize() + layout.itemSpacing;
                // A forward flick hides the top bar of the main feeds, so stop at the top of the feed.
                snapDistance = nextTop - hiddenTop;
            } else if (currentOffset < hiddenTop - FEED_ALIGNMENT_TOLERANCE_PX) {
                // The current post is partly scrolled out of view: snap to its top below the shown top bar.
                snapDistance = currentOffset - shownTop;
            } else if (currentIndex == 0) {
                return behavior;
            } else {
                final int previousIndex = currentIndex - 1;
                LazyListItem previousItem = findItem(items, previousIndex);
                final int sizeIndex = layout.itemSizes.indexOfKey(previousIndex);
                if (previousItem != null) {
                    snapDistance = previousItem.patch_getOffset() - shownTop;
                } else if (sizeIndex >= 0) {
                    final int previousTop = currentOffset - layout.itemSpacing - layout.itemSizes.valueAt(sizeIndex);
                    snapDistance = previousTop - shownTop;
                } else {
                    // Size of the previous post is unknown: jump to it.
                    state.patch_requestScrollToItem(previousIndex, -shownTop);
                    snapDistance = 0;
                }
            }

            // Never snap against the direction of the flick.
            pendingSnapOffset = (velocity > 0f) == (snapDistance > 0) ? snapDistance : 0;

            Object snapBehavior = snapBehaviors.get(behavior);
            if (snapBehavior == null) {
                snapBehavior = defaultBehavior.patch_newSnapFlingBehavior(
                        provider, SNAP_DAMPING_RATIO, SNAP_STIFFNESS);
                snapBehaviors.put(behavior, snapBehavior);
            }
            return snapBehavior;
        } catch (Exception ex) {
            Logger.printException(() -> "getFlingBehavior failure", ex);
            return behavior;
        }
    }

    @Nullable
    private static LazyListItem findItem(List<?> items, int index) {
        for (Object object : items) {
            LazyListItem item = (LazyListItem) object;
            if (item.patch_getIndex() == index) {
                return item;
            }
        }
        return null;
    }
}
