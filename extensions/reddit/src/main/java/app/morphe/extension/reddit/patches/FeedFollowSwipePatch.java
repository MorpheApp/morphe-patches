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

    private static final WeakHashMap<Object, PagerState> pagers = new WeakHashMap<>();

    @Nullable
    private static OpenedPost lastOpened;

    private static final class OpenedPost {
        final WeakReference<OpenedPostProvider> provider;
        final String postId;

        OpenedPost(WeakReference<OpenedPostProvider> provider, String postId) {
            this.provider = provider;
            this.postId = postId;
        }
    }

    private static final class PagerState {
        final WeakReference<OpenedPostProvider> provider;
        final String openedPostId;
        boolean swiped;

        PagerState(WeakReference<OpenedPostProvider> provider, String openedPostId) {
            this.provider = provider;
            this.openedPostId = openedPostId;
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
        if (!Settings.FEED_FOLLOWS_SWIPE.get()) return;
        try {
            if (provider == null || id == null) return;
            lastOpened = new OpenedPost(new WeakReference<>(provider), PostIds.withoutPrefix(id));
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
        if (!Settings.FEED_FOLLOWS_SWIPE.get()) return;
        try {
            OpenedPost opened = lastOpened;
            lastOpened = null;
            if (opened == null || screen == null || args == null) return;

            OpenedPostProvider provider = opened.provider.get();
            String selectedId = args.getString(ARG_SELECTED_LINK_ID);
            if (provider == null || selectedId == null) return;
            if (!opened.postId.equals(PostIds.withoutPrefix(selectedId))) return;

            pagers.put(screen, new PagerState(opened.provider, opened.postId));
        } catch (Exception ex) {
            Logger.printException(() -> "onPagerCreated failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Updates the feed provider's last visited post id when the user swipes to another post.
     */
    public static synchronized void onPageSelected(Object screen, @Nullable PostPage page, @Nullable String id) {
        if (!Settings.FEED_FOLLOWS_SWIPE.get()) return;
        try {
            if (screen == null || page == null || id == null) return;

            PagerState state = pagers.get(screen);
            // Only ads have another id than their base post,
            // and an id that is not in the feed moves it back to the first post.
            if (state == null || !id.equals(page.patch_getBasePostId())) return;

            OpenedPostProvider provider = state.provider.get();
            if (provider == null) return;

            if (!state.swiped && state.openedPostId.equals(PostIds.withoutPrefix(id))) {
                return;
            }

            state.swiped = true;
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
