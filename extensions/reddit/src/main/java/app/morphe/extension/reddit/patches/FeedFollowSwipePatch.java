/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7234
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.Bundle;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class FeedFollowSwipePatch {

    public interface OpenedPostProvider {
        void patch_setOpenedPost(String postId);

        void patch_applyOpenedPost();
    }

    public interface PostPage {
        String patch_getBasePostId();
    }

    private static final String ARG_SELECTED_LINK_ID = "selectedLinkId";

    /**
     * Post pagers opened from a feed, and the post each was opened with.
     */
    private static final Map<Object, OpenedPost> pagers = new WeakHashMap<>();

    /**
     * Last post opened from a feed, until the next post pager is created.
     */
    @Nullable
    private static OpenedPost lastOpened;

    private static final class OpenedPost {
        final WeakReference<OpenedPostProvider> provider;
        final String postId;
        /**
         * If another post was selected in the pager.
         */
        boolean swiped;

        OpenedPost(OpenedPostProvider provider, String postId) {
            this.provider = new WeakReference<>(provider);
            this.postId = postId;
        }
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
     * <p>
     * Called when a post is opened from a feed, before "Keep feed position" can return early.
     */
    public static synchronized void onPostOpened(OpenedPostProvider provider, @Nullable String id) {
        try {
            if (!Settings.FEED_FOLLOWS_SWIPE.get() || id == null) return;

            lastOpened = new OpenedPost(provider, PostIds.withoutPrefix(id));
        } catch (Exception ex) {
            Logger.printException(() -> "onPostOpened failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Pairs a newly created post pager with the feed provider that opened it.
     */
    public static synchronized void onPagerCreated(Object screen, @Nullable Bundle args) {
        try {
            if (!Settings.FEED_FOLLOWS_SWIPE.get()) return;

            OpenedPost opened = lastOpened;
            lastOpened = null;
            if (opened == null || args == null) return;

            // The pager can also be opened from elsewhere, such as a link or a notification.
            String selectedId = args.getString(ARG_SELECTED_LINK_ID);
            if (selectedId == null || !opened.postId.equals(PostIds.withoutPrefix(selectedId))) return;

            pagers.put(screen, opened);
        } catch (Exception ex) {
            Logger.printException(() -> "onPagerCreated failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Updates the feed provider's last visited post id when the user swipes to another post.
     */
    public static synchronized void onPageSelected(Object screen, PostPage page, String id) {
        try {
            if (!Settings.FEED_FOLLOWS_SWIPE.get()) return;

            OpenedPost opened = pagers.get(screen);
            // Only ads have another id than their base post,
            // and an id that is not in the feed moves it back to the first post.
            if (opened == null || !id.equals(page.patch_getBasePostId())) return;

            // Can also be called for the post the pager was opened with. Without a swipe
            // the feed is left as is, so "Keep feed position" still works.
            if (!opened.swiped && opened.postId.equals(PostIds.withoutPrefix(id))) return;
            opened.swiped = true;

            OpenedPostProvider provider = opened.provider.get();
            if (provider == null) return;

            provider.patch_setOpenedPost(id);
            // Next to a side panel or behind a bottom sheet the feed stays visible,
            // so Reddit does not apply the updated id by itself.
            if (PostSidePanelPatch.isPatchIncluded() && PostSidePanelPatch.usePanel(screen)) {
                provider.patch_applyOpenedPost();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPageSelected failure", ex);
        }
    }
}
