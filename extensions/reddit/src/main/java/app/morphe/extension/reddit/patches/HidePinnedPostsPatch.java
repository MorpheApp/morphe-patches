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
 * Reddit can group pinned posts in a separate section or show them as individual posts
 * and previews. The section hook treats the group as empty. The feed filter checks the
 * header of each post and preview so it can remove the entire card.
 */
@SuppressWarnings("unused")
public final class HidePinnedPostsPatch {
    public interface PostElement {
        @Nullable
        List<?> patch_getPinnedPostChildren();
    }

    public interface PostHeader {
        @Nullable
        List<?> patch_getModActionIndicators();
    }

    private static boolean isPinned(Object element) {
        if (!(element instanceof PostHeader header)) return false;
        List<?> indicators = header.patch_getModActionIndicators();
        if (indicators == null) return false;
        for (Object indicator : indicators) {
            if (indicator instanceof Enum<?> action && "PINNED".equals(action.name())) return true;
        }
        return false;
    }

    private static boolean isPinnedPost(Object element) {
        if (!(element instanceof PostElement post)) return isPinned(element);
        List<?> children = post.patch_getPinnedPostChildren();
        if (children == null) return false;
        for (Object child : children) {
            if (isPinned(child)) return true;
        }
        return false;
    }

    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements) {
        try {
            if (!Settings.HIDE_PINNED_POSTS.get()
                    || !(feedType instanceof Enum<?> type) || !"SUBREDDIT".equals(type.name())) {
                return elements;
            }
            return ListFilters.removeIf(elements, HidePinnedPostsPatch::isPinnedPost);
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param empty Whether Reddit's pinned posts list is empty.
     */
    public static boolean hidePinnedPosts(boolean empty) {
        return Settings.HIDE_PINNED_POSTS.get() || empty;
    }
}
