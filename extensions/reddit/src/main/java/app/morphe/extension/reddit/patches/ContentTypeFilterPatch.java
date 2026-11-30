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
 * Filters feed posts in the Home and Popular feeds by content type (videos, images, text, or links).
 * Posts in the Classic view are always shown.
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
     * Added to Reddit's PostElement class during patching.
     */
    public interface PostElement {
        @Nullable
        List<?> patch_getChildren();
    }

    /**
     * Added to Reddit's CrosspostElement class during patching.
     */
    public interface CrosspostElement {
        @Nullable
        Object patch_getPost();
    }

    /**
     * Added to Reddit's video and YouTube feed element classes during patching.
     */
    public interface VideoElement {
    }

    /**
     * Added to Reddit's image and gallery feed element classes during patching.
     */
    public interface ImageElement {
    }

    /**
     * Added to Reddit's link preview feed element classes during patching.
     */
    public interface LinkElement {
    }

    /**
     * Added to Reddit's ClassicPostElement class during patching.
     */
    public interface ClassicPostElement {
    }

    private static final int MAX_DEPTH = 4;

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
     * Injection point. Filters each page of the Home and Popular feeds.
     *
     * @param feedType Reddit's FeedType enum.
     * @param elements Feed elements of the new page.
     * @param feed     Feed elements already in the feed, empty for the first page.
     */
    public static List<?> filterFeedElements(@Nullable Object feedType, List<?> elements, List<?> feed) {
        try {
            ContentType target = Settings.CONTENT_TYPE_FILTER.get();
            if (target == ContentType.ALL || !isTargetFeed(feedType) || elements.isEmpty()) {
                return elements;
            }

            final int size = elements.size();
            List<Object> filtered = new ArrayList<>(size);
            int lastPostIndex = -1;
            int lastPostFilteredIndex = -1;
            boolean keptPost = false;

            for (int i = 0; i < size; i++) {
                Object element = elements.get(i);
                if (isPost(element)) {
                    lastPostIndex = i;
                    if (shouldKeepPost(element, target)) {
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
                // Keep one post per page so the feed never becomes empty and keeps loading on scroll.
                filtered.add(lastPostFilteredIndex, elements.get(lastPostIndex));
            }

            final int hiddenCount = size - filtered.size();
            if (hiddenCount == 0) {
                return elements;
            }

            Logger.printDebug(() -> "Hid " + hiddenCount + " posts not matching " + target);
            return filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterFeedElements failure", ex);
            return elements;
        }
    }

    private static boolean isTargetFeed(@Nullable Object feedType) {
        if (!(feedType instanceof Enum<?> type)) return false;

        String name = type.name();
        return "HOME".equals(name) || "POPULAR".equals(name);
    }

    private static boolean isPost(@Nullable Object element) {
        return element instanceof PostElement || element instanceof CrosspostElement;
    }

    private static boolean shouldKeepPost(Object post, ContentType target) {
        ContentType[] firstMedia = new ContentType[1];
        if (scanElement(post, 0, firstMedia)) {
            return true;
        }
        ContentType type = firstMedia[0] != null ? firstMedia[0] : ContentType.TEXT;
        return type == target;
    }

    private static boolean scanElement(@Nullable Object element, int depth, ContentType[] firstMedia) {
        if (element == null || depth > MAX_DEPTH) return false;
        if (element instanceof ClassicPostElement) return true;

        if (firstMedia[0] == null) {
            if (element instanceof VideoElement) {
                firstMedia[0] = ContentType.VIDEOS;
            } else if (element instanceof ImageElement) {
                firstMedia[0] = ContentType.IMAGES;
            } else if (element instanceof LinkElement) {
                firstMedia[0] = ContentType.LINKS;
            }
        }

        if (element instanceof CrosspostElement crosspost) {
            return scanElement(crosspost.patch_getPost(), depth + 1, firstMedia);
        }

        if (element instanceof PostElement post) {
            List<?> children = post.patch_getChildren();
            if (children != null) {
                for (Object child : children) {
                    if (scanElement(child, depth + 1, firstMedia)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }
}
