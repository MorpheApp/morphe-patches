/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ListFilters;
import app.morphe.extension.shared.Logger;

/**
 * Hides pinned posts in subreddit feeds.
 * <p>
 * Depending on the app version and feed layout, Reddit shows pinned posts in a separate
 * pinned posts section, or as regular feed posts with a pinned indicator in the post header.
 * The section is hidden by treating Reddit's list of pinned posts as empty. Feed posts are
 * removed when their header element (card view) or classic post element (classic view)
 * has the pinned mod action indicator.
 */
@SuppressWarnings("unused")
public final class HidePinnedPostsPatch {
    /**
     * Added to Reddit's post and post preview feed elements during patching.
     */
    public interface PostElement {
        @Nullable
        List<?> patch_getPinnedPostChildren();
    }

    /**
     * Added to Reddit's post header element of the card view and the post element
     * of the classic view during patching.
     */
    public interface PostHeaderElement {
        /**
         * @return List of Reddit's PostMetadataModActionIndicator enum.
         */
        @Nullable
        List<?> patch_getModActionIndicators();
    }

    /**
     * Name of Reddit's FeedType enum value of a subreddit feed.
     */
    private static final String SUBREDDIT_FEED_TYPE = "SUBREDDIT";

    /**
     * Name of Reddit's PostMetadataModActionIndicator enum value of a pinned post.
     */
    private static final String PINNED_INDICATOR = "PINNED";

    private HidePinnedPostsPatch() {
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
     * @param isEmpty If Reddit's list of pinned posts for the pinned posts section is empty.
     */
    public static boolean isPinnedPostsListEmpty(boolean isEmpty) {
        return isEmpty || Settings.HIDE_PINNED_POSTS.get();
    }

    /**
     * Injection point. Filters each page of the modern feeds.
     *
     * @param feedType Reddit's FeedType enum.
     * @param elements Feed elements of the page.
     */
    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements) {
        try {
            if (!Settings.HIDE_PINNED_POSTS.get() || !isSubredditFeed(feedType)) {
                return elements;
            }

            List<?> filtered = ListFilters.removeIf(elements, HidePinnedPostsPatch::isPinnedPost);
            if (filtered != elements) {
                Logger.printDebug(() -> "Hiding " + (elements.size() - filtered.size()) + " pinned posts");
            }
            return filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isSubredditFeed(@Nullable Object feedType) {
        return feedType instanceof Enum<?> type && SUBREDDIT_FEED_TYPE.equals(type.name());
    }

    private static boolean isPinnedPost(Object element) {
        if (element instanceof PostElement post) {
            List<?> children = post.patch_getPinnedPostChildren();
            if (children != null) {
                for (Object child : children) {
                    if (hasPinnedIndicator(child)) {
                        return true;
                    }
                }
            }
            return false;
        }

        // Post header elements that are not children of a post element.
        return hasPinnedIndicator(element);
    }

    private static boolean hasPinnedIndicator(@Nullable Object element) {
        if (!(element instanceof PostHeaderElement header)) {
            return false;
        }

        List<?> indicators = header.patch_getModActionIndicators();
        if (indicators != null) {
            for (Object indicator : indicators) {
                if (indicator instanceof Enum<?> action && PINNED_INDICATOR.equals(action.name())) {
                    return true;
                }
            }
        }
        return false;
    }
}
