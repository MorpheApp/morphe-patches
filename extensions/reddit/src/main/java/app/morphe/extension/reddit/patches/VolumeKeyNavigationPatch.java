/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class VolumeKeyNavigationPatch {

    /**
     * ScrollToTargetRequester of a comment list.
     */
    public interface ScrollRequester {
        Object patch_getScrollState();

        void patch_requestScrollToNextRoot();
    }

    public interface PagerScreen {
        /**
         * @return Id of the post selected by swiping, or null if no other post was selected yet.
         */
        @Nullable
        String patch_getSelectedPostId();

        @Nullable
        View patch_getPagerView();
    }

    public interface CommentList {
        String patch_getPostId();

        Object patch_getScrollState();
    }

    public interface FeedListStateHolder {
        boolean patch_isScreenVisible();

        float patch_getContentOffsetTop();

        Object patch_getListState();
    }

    public interface LazyListState {
        void patch_requestScrollToItem(int index, int scrollOffset);

        List<?> patch_getVisibleItems();

        int patch_getViewportStart();
    }

    public interface LazyListItem {
        int patch_getIndex();

        int patch_getOffset();

        int patch_getSize();
    }

    private static final String MAIN_ACTIVITY_CLASS_NAME = "com.reddit.launch.main.MainActivity";
    private static final String POST_ID_PREFIX = "t3_";
    /**
     * Time for the "next comment" coroutine to pick up a previous comment request.
     */
    private static final long PREVIOUS_COMMENT_REQUEST_TIMEOUT_MS = 1000;
    /**
     * Position after the last comment, so the request does nothing.
     */
    private static final int POSITION_AFTER_COMMENTS = Integer.MAX_VALUE / 2;
    private static final int FEED_ALIGNMENT_TOLERANCE_PX = 1;

    private static final List<PagerEntry> pagers = new ArrayList<>();
    private static final List<CommentListEntry> commentLists = new ArrayList<>();
    private static final Map<Object, WeakReference<ScrollRequester>> scrollRequesters = new WeakHashMap<>();
    private static final List<FeedEntry> feeds = new ArrayList<>();

    private static volatile long previousCommentRequestTime;
    private static int handledKeyCode;

    private static final class PagerEntry extends WeakReference<PagerScreen> {
        /**
         * Post the pager opened with, used until another post is selected.
         */
        @Nullable
        String initialPostId;

        PagerEntry(PagerScreen screen) {
            super(screen);
        }
    }

    private static final class CommentListEntry extends WeakReference<Object> {
        final String postId;

        CommentListEntry(Object scrollState, String postId) {
            super(scrollState);
            this.postId = postId;
        }
    }

    static final class FeedEntry extends WeakReference<LazyListState> {
        final float contentOffsetTop;
        /**
         * Post pager the feed is shown in (such as related posts), or null for a main feed.
         */
        @Nullable
        final WeakReference<PagerScreen> pager;

        FeedEntry(LazyListState state, float contentOffsetTop, @Nullable PagerScreen pager) {
            super(state);
            this.contentOffsetTop = contentOffsetTop;
            this.pager = pager == null ? null : new WeakReference<>(pager);
        }
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @return If the key event is consumed.
     */
    public static boolean dispatchKeyEvent(Activity activity, KeyEvent event) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get()) {
                return false;
            }

            final int keyCode = event.getKeyCode();
            if ((keyCode != KeyEvent.KEYCODE_VOLUME_DOWN && keyCode != KeyEvent.KEYCODE_VOLUME_UP)
                    || !MAIN_ACTIVITY_CLASS_NAME.equals(activity.getClass().getName())) {
                return false;
            }

            final int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                handledKeyCode = navigate(activity, keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                        ? keyCode
                        : 0;
            }

            // Also consume the repeats and the release of a handled key.
            final boolean handled = handledKeyCode == keyCode;
            if (handled && action == KeyEvent.ACTION_UP) {
                handledKeyCode = 0;
            }
            return handled;
        } catch (Exception ex) {
            Logger.printException(() -> "dispatchKeyEvent failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static void onPagerScreenCreated(PagerScreen screen) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get()) {
                return;
            }

            synchronized (pagers) {
                removeEntries(pagers, null);
                pagers.add(new PagerEntry(screen));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPagerScreenCreated failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onScrollRequesterCreated(ScrollRequester requester) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get()) {
                return;
            }

            synchronized (scrollRequesters) {
                scrollRequesters.put(requester.patch_getScrollState(), new WeakReference<>(requester));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScrollRequesterCreated failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onCommentListCreated(CommentList commentList) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get()) {
                return;
            }

            final String postId = normalizePostId(commentList.patch_getPostId());
            final Object scrollState = commentList.patch_getScrollState();
            synchronized (commentLists) {
                removeEntries(commentLists, scrollState);
                commentLists.add(new CommentListEntry(scrollState, postId));
            }

            // The first comment list after a pager opens is the one of its initial post.
            synchronized (pagers) {
                for (PagerEntry entry : pagers) {
                    if (entry.initialPostId == null) {
                        entry.initialPostId = postId;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCommentListCreated failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onFeedListState(FeedListStateHolder holder) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get() && !Settings.SNAP_FEED_SCROLL.get()) {
                return;
            }

            LazyListState state = (LazyListState) holder.patch_getListState();
            final boolean visible = holder.patch_isScreenVisible();
            // A feed that becomes visible while a post pager is shown belongs to that pager.
            PagerScreen pager = visible ? getVisiblePager() : null;

            synchronized (feeds) {
                removeEntries(feeds, state);
                if (visible) {
                    feeds.add(new FeedEntry(state, holder.patch_getContentOffsetTop(), pager));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFeedListState failure", ex);
        }
    }

    /**
     * Injection point.
     * Called by the "next comment" coroutine with the current list position.
     */
    public static int getPosition(int position) {
        // Going back from above the comments: do nothing instead of scrolling to the first comment.
        if (position < 0 && isPreviousCommentRequest()) {
            previousCommentRequestTime = 0;
            return POSITION_AFTER_COMMENTS;
        }
        return position;
    }

    /**
     * Injection point.
     * Called by the "next comment" coroutine with the comment ids to search for a top-level comment.
     *
     * @param allIds   All comment ids.
     * @param idsAfter Comment ids after the current position.
     */
    public static List<?> getRootCandidates(List<?> allIds, List<?> idsAfter) {
        try {
            if (!isPreviousCommentRequest()) {
                return idsAfter;
            }
            previousCommentRequestTime = 0;

            // Comment ids before the current position, nearest first.
            final int currentPosition = allIds.size() - idsAfter.size() - 1;
            List<Object> idsBefore = new ArrayList<>(allIds.subList(0, Math.max(currentPosition, 0)));
            Collections.reverse(idsBefore);
            return idsBefore;
        } catch (Exception ex) {
            Logger.printException(() -> "getRootCandidates failure", ex);
            return idsAfter;
        }
    }

    /**
     * @return If the key press is handled.
     */
    private static boolean navigate(Activity activity, boolean forward) {
        PagerEntry pager = getVisiblePagerEntry();
        if (pager != null) {
            return scrollToComment(activity, pager, forward);
        }
        return scrollFeed(activity, forward);
    }

    private static boolean scrollToComment(Activity activity, PagerEntry pager, boolean forward) {
        // Let the keys change the volume while audio or video plays.
        if (activity.getSystemService(AudioManager.class).isMusicActive()) {
            return false;
        }

        ScrollRequester requester = getScrollRequester(pager);
        if (requester == null) {
            return false;
        }

        previousCommentRequestTime = forward ? 0 : SystemClock.uptimeMillis();
        requester.patch_requestScrollToNextRoot();
        return true;
    }

    private static boolean scrollFeed(Activity activity, boolean forward) {
        FeedEntry feed = getMainFeed();
        LazyListState state = feed == null ? null : feed.get();
        if (state == null) {
            return false;
        }

        List<?> items = state.patch_getVisibleItems();
        if (items.isEmpty()) {
            return false;
        }

        // Posts are aligned to the bottom of the top bar, which the feed is drawn under.
        final float density = activity.getResources().getDisplayMetrics().density;
        final int top = state.patch_getViewportStart() + Math.round(feed.contentOffsetTop * density);

        // Next post: the first item below the top. Previous post: the last item above the top.
        int target = forward ? Integer.MAX_VALUE : -1;
        int lastIndex = -1;
        for (Object object : items) {
            LazyListItem item = (LazyListItem) object;
            final int index = item.patch_getIndex();
            final int offset = item.patch_getOffset();
            lastIndex = Math.max(lastIndex, index);

            if (forward
                    ? offset > top + FEED_ALIGNMENT_TOLERANCE_PX && index < target
                    : offset < top - FEED_ALIGNMENT_TOLERANCE_PX && index > target) {
                target = index;
            }
        }
        if (target == Integer.MAX_VALUE) {
            target = lastIndex + 1;
        }

        if (target >= 0) {
            state.patch_requestScrollToItem(target, -top);
        }
        return true;
    }

    @Nullable
    private static ScrollRequester getScrollRequester(PagerEntry pager) {
        PagerScreen screen = pager.get();
        if (screen == null) {
            return null;
        }

        String postId = screen.patch_getSelectedPostId();
        postId = postId == null ? pager.initialPostId : normalizePostId(postId);
        if (postId == null) {
            return null;
        }

        synchronized (commentLists) {
            removeEntries(commentLists, null);
            // The same post can be open more than once. The newest one is shown.
            for (int i = commentLists.size() - 1; i >= 0; i--) {
                CommentListEntry entry = commentLists.get(i);
                if (!postId.equals(entry.postId)) {
                    continue;
                }

                WeakReference<ScrollRequester> requesterRef;
                synchronized (scrollRequesters) {
                    requesterRef = scrollRequesters.get(entry.get());
                }
                ScrollRequester requester = requesterRef == null ? null : requesterRef.get();
                if (requester != null) {
                    return requester;
                }
            }
        }
        return null;
    }

    @Nullable
    private static PagerEntry getVisiblePagerEntry() {
        synchronized (pagers) {
            removeEntries(pagers, null);
            for (int i = pagers.size() - 1; i >= 0; i--) {
                PagerEntry entry = pagers.get(i);
                PagerScreen screen = entry.get();
                View pagerView = screen == null ? null : screen.patch_getPagerView();
                if (pagerView != null && pagerView.isShown()) {
                    return entry;
                }
            }
        }
        return null;
    }

    @Nullable
    private static PagerScreen getVisiblePager() {
        PagerEntry entry = getVisiblePagerEntry();
        return entry == null ? null : entry.get();
    }

    /**
     * @return Feed entry of the given list state, or null if it is not a tracked feed.
     */
    @Nullable
    static FeedEntry getFeed(Object state) {
        synchronized (feeds) {
            removeEntries(feeds, null);
            for (int i = feeds.size() - 1; i >= 0; i--) {
                FeedEntry entry = feeds.get(i);
                if (entry.get() == state) {
                    return entry;
                }
            }
        }
        return null;
    }

    /**
     * @return Newest feed that is not shown in a post pager.
     */
    @Nullable
    private static FeedEntry getMainFeed() {
        synchronized (feeds) {
            removeEntries(feeds, null);
            for (int i = feeds.size() - 1; i >= 0; i--) {
                FeedEntry entry = feeds.get(i);
                if (entry.pager == null) {
                    return entry;
                }

                // Forget feeds of closed post pagers.
                PagerScreen pager = entry.pager.get();
                View pagerView = pager == null ? null : pager.patch_getPagerView();
                if (pagerView == null || !pagerView.isAttachedToWindow()) {
                    feeds.remove(i);
                }
            }
        }
        return null;
    }

    /**
     * Removes the entries of the given object and of garbage collected objects.
     */
    private static <T> void removeEntries(List<? extends WeakReference<T>> entries, @Nullable T referent) {
        entries.removeIf(entry -> {
            T object = entry.get();
            return object == null || object == referent;
        });
    }

    private static boolean isPreviousCommentRequest() {
        final long requestTime = previousCommentRequestTime;
        return requestTime != 0
                && SystemClock.uptimeMillis() - requestTime <= PREVIOUS_COMMENT_REQUEST_TIMEOUT_MS;
    }

    private static String normalizePostId(String postId) {
        return postId.startsWith(POST_ID_PREFIX)
                ? postId.substring(POST_ID_PREFIX.length())
                : postId;
    }
}
