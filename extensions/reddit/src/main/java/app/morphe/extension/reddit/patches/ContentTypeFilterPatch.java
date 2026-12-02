/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5615
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Shows only the posts of one content type (videos, images, text or links)
 * in the Home and Popular feeds.
 * <p>
 * The type of a post is the type of the first media element the post shows.
 * A post without media is a text post. Posts in the Classic view are always shown.
 */
@SuppressWarnings("unused")
public final class ContentTypeFilterPatch {
    public enum ContentType {
        ALL,
        VIDEOS,
        IMAGES,
        TEXT,
        LINKS
    }

    /**
     * Added to Reddit's post feed element during patching.
     */
    public interface PostElement {
        @Nullable
        List<?> patch_getChildren();
    }

    /**
     * Added to Reddit's crosspost feed element during patching.
     */
    public interface CrosspostElement {
        @Nullable
        Object patch_getPost();
    }

    /**
     * Added to Reddit's video and YouTube feed elements during patching.
     */
    public interface VideoElement {
    }

    /**
     * Added to Reddit's image and gallery feed elements during patching.
     */
    public interface ImageElement {
    }

    /**
     * Added to Reddit's link preview feed elements during patching.
     */
    public interface LinkElement {
    }

    /**
     * Added to Reddit's Classic view post feed element during patching.
     */
    public interface ClassicPostElement {
    }

    private ContentTypeFilterPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point. Filters each page of the modern feeds.
     *
     * @param feedType Reddit's FeedType enum.
     * @param elements Feed elements of the page.
     */
    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements) {
        try {
            ContentType shownType = Settings.CONTENT_TYPE_FILTER.get();
            if (shownType == ContentType.ALL || !isFilteredFeed(feedType)) {
                return elements;
            }

            final int size = elements.size();
            List<Object> filtered = new ArrayList<>(size);
            int lastPostIndex = -1;
            int lastPostFilteredIndex = -1;
            boolean keptPost = false;

            for (int i = 0; i < size; i++) {
                Object element = elements.get(i);
                if (element instanceof PostElement || element instanceof CrosspostElement) {
                    lastPostIndex = i;
                    if (isShown(element, shownType)) {
                        keptPost = true;
                        filtered.add(element);
                    } else {
                        lastPostFilteredIndex = filtered.size();
                    }
                } else {
                    filtered.add(element);
                }
            }

            if (lastPostIndex >= 0 && !keptPost) {
                // Keep one post, so the feed is not empty and loads the next page on scroll.
                filtered.add(lastPostFilteredIndex, elements.get(lastPostIndex));
            }

            final int hiddenCount = size - filtered.size();
            if (hiddenCount == 0) {
                return elements;
            }

            Logger.printDebug(() -> "Hiding " + hiddenCount + " posts that are not " + shownType);
            return filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isFilteredFeed(@Nullable Object feedType) {
        if (!(feedType instanceof Enum<?> type)) return false;

        String name = type.name();
        return "HOME".equals(name) || "POPULAR".equals(name);
    }

    private static boolean isShown(Object post, ContentType shownType) {
        List<Object> elements = new ArrayList<>();
        addElements(post, elements);

        ContentType postType = ContentType.TEXT;
        for (Object element : elements) {
            if (element instanceof ClassicPostElement) {
                return true;
            }
            if (postType == ContentType.TEXT) {
                if (element instanceof VideoElement) {
                    postType = ContentType.VIDEOS;
                } else if (element instanceof ImageElement) {
                    postType = ContentType.IMAGES;
                } else if (element instanceof LinkElement) {
                    postType = ContentType.LINKS;
                }
            }
        }

        return postType == shownType;
    }

    /**
     * Adds the element and all elements it holds, in the order they are shown.
     */
    private static void addElements(@Nullable Object element, List<Object> elements) {
        if (element == null) return;

        elements.add(element);

        if (element instanceof CrosspostElement crosspost) {
            addElements(crosspost.patch_getPost(), elements);
        } else if (element instanceof PostElement post) {
            List<?> children = post.patch_getChildren();
            if (children != null) {
                for (Object child : children) {
                    addElements(child, elements);
                }
            }
        }
    }
}
