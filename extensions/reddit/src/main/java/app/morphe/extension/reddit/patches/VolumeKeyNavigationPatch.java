/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.content.Context;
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
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class VolumeKeyNavigationPatch {

    public interface ScrollRequester {
        void patch_requestNextRoot();

        @Nullable
        Object patch_getScrollState();
    }

    public interface PagerScreen {
        @Nullable
        String patch_getCurrentPostId();

        @Nullable
        View patch_getPagerView();
    }

    public interface CommentList {
        @Nullable
        String patch_getPostId();

        @Nullable
        Object patch_getScrollState();
    }

    public interface FeedListStateHolder {
        boolean patch_isScreenVisible();

        float patch_getContentOffsetTop();

        @Nullable
        Object patch_getListState();
    }

    public interface LazyListState {
        void patch_scrollToItem(int index, int scrollOffset);

        @Nullable
        List<?> patch_getVisibleItems();

        int patch_getViewportStart();
    }

    public interface FeedItem {
        int patch_getIndex();

        int patch_getOffset();

        int patch_getSize();
    }

    private static final String MAIN_ACTIVITY_CLASS_NAME = "com.reddit.launch.main.MainActivity";
    private static final long BACKWARD_WINDOW_MS = 1000L;
    private static final int EMPTY_TAIL_POSITION = Integer.MAX_VALUE / 2;
    private static final String POST_ID_PREFIX = "t3_";
    private static final int FEED_ALIGNMENT_TOLERANCE_PX = 1;
    private static final int NO_TARGET = -1;

    private static final Map<Object, WeakReference<ScrollRequester>> REQUESTERS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final List<PagerEntry> PAGER_SCREENS = new ArrayList<>();
    private static final List<StateEntry> STATE_POST_IDS = new ArrayList<>();
    private static final List<FeedEntry> FEED_STATES = new ArrayList<>();
    private static final Object FEED_LOCK = new Object();

    private static volatile long backwardUntil;
    private static boolean handlingVolumeUp;
    private static boolean handlingVolumeDown;

    private VolumeKeyNavigationPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static boolean dispatchKeyEvent(@Nullable Activity activity, @Nullable KeyEvent event) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get()
                    || activity == null
                    || !MAIN_ACTIVITY_CLASS_NAME.equals(activity.getClass().getName())
                    || event == null) {
                return false;
            }
            final int keyCode = event.getKeyCode();
            if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
                return false;
            }

            final int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                final boolean handle = handleKeyPress(keyCode);
                setHandling(keyCode, handle);
                return handle;
            }

            final boolean wasHandling = isHandling(keyCode);
            if (action == KeyEvent.ACTION_UP) {
                setHandling(keyCode, false);
            }
            return wasHandling;
        } catch (Exception ex) {
            Logger.printException(() -> "dispatchKeyEvent failure", ex);
            return false;
        }
    }

    public static void onPagerScreenCreated(@Nullable PagerScreen screen) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get() || screen == null) {
                return;
            }
            synchronized (PAGER_SCREENS) {
                PagerEntry existingEntry = null;
                for (int i = PAGER_SCREENS.size() - 1; i >= 0; i--) {
                    PagerEntry entry = PAGER_SCREENS.get(i);
                    PagerScreen existing = entry.screenRef.get();
                    if (existing == null) {
                        PAGER_SCREENS.remove(i);
                    } else if (existing == screen) {
                        existingEntry = PAGER_SCREENS.remove(i);
                    }
                }
                PAGER_SCREENS.add(existingEntry != null ? existingEntry : new PagerEntry(screen));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPagerScreenCreated failure", ex);
        }
    }

    public static void registerRequester(@Nullable ScrollRequester requester) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get() || requester == null) {
                return;
            }
            Object state = requester.patch_getScrollState();
            if (state != null) {
                REQUESTERS.put(state, new WeakReference<>(requester));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "registerRequester failure", ex);
        }
    }

    public static void onCommentList(@Nullable CommentList commentList) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get() || commentList == null) {
                return;
            }
            String normalized = normalizePostId(commentList.patch_getPostId());
            Object state = commentList.patch_getScrollState();
            if (normalized == null || state == null) {
                return;
            }
            synchronized (STATE_POST_IDS) {
                for (int i = STATE_POST_IDS.size() - 1; i >= 0; i--) {
                    Object existing = STATE_POST_IDS.get(i).stateRef.get();
                    if (existing == null || existing == state) {
                        STATE_POST_IDS.remove(i);
                    }
                }
                STATE_POST_IDS.add(new StateEntry(state, normalized));
            }
            synchronized (PAGER_SCREENS) {
                for (int i = PAGER_SCREENS.size() - 1; i >= 0; i--) {
                    PagerEntry entry = PAGER_SCREENS.get(i);
                    if (entry.screenRef.get() == null) {
                        PAGER_SCREENS.remove(i);
                    } else if (entry.fallbackPostId == null) {
                        entry.fallbackPostId = normalized;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCommentList failure", ex);
        }
    }

    public static void onFeedListState(@Nullable FeedListStateHolder holder) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get() || holder == null) {
                return;
            }
            if (!(holder.patch_getListState() instanceof LazyListState listState)) {
                return;
            }
            final boolean visible = holder.patch_isScreenVisible();
            final float contentOffsetTopDp = holder.patch_getContentOffsetTop();
            PagerScreen ownerScreen = null;
            if (visible) {
                PagerEntry visiblePager = findVisiblePager();
                if (visiblePager != null) {
                    ownerScreen = visiblePager.screenRef.get();
                }
            }
            synchronized (FEED_LOCK) {
                for (int i = FEED_STATES.size() - 1; i >= 0; i--) {
                    LazyListState existing = FEED_STATES.get(i).stateRef.get();
                    if (existing == null || existing == listState) {
                        FEED_STATES.remove(i);
                    }
                }
                if (visible) {
                    FEED_STATES.add(new FeedEntry(listState, contentOffsetTopDp, ownerScreen));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFeedListState failure", ex);
        }
    }

    public static int adjustPosition(int pos) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get()) {
                return pos;
            }
            // Bypass Reddit's empty-list jump-to-top branch when navigating backward.
            if (pos < 0 && isBackwardPending()) {
                backwardUntil = 0L;
                return EMPTY_TAIL_POSITION;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "adjustPosition failure", ex);
        }
        return pos;
    }

    @Nullable
    public static List<?> rootCandidates(@Nullable List<?> full, @Nullable List<?> tail) {
        try {
            if (!Settings.VOLUME_KEY_NAVIGATION.get() || !isBackwardPending()) {
                return tail;
            }
            backwardUntil = 0L;
            if (full == null || tail == null) {
                return tail;
            }
            final int current = full.size() - tail.size() - 1;
            final int end = Math.min(Math.max(current, 0), full.size());
            if (end == 0) {
                return Collections.emptyList();
            }
            List<Object> reversed = new ArrayList<>(full.subList(0, end));
            Collections.reverse(reversed);
            return reversed;
        } catch (Exception ex) {
            Logger.printException(() -> "rootCandidates failure", ex);
            return tail;
        }
    }

    private static boolean handleKeyPress(int keyCode) {
        PagerEntry visibleEntry = findVisiblePager();
        if (visibleEntry != null) {
            PagerScreen screen = visibleEntry.screenRef.get();
            View pagerView = screen != null ? screen.patch_getPagerView() : null;
            if (pagerView == null || isMediaPlaying(pagerView.getContext())) {
                return false;
            }
            ScrollRequester requester = resolveTargetRequester(visibleEntry, screen);
            if (requester == null) {
                return false;
            }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                backwardUntil = 0L;
            } else {
                backwardUntil = SystemClock.uptimeMillis() + BACKWARD_WINDOW_MS;
            }
            requester.patch_requestNextRoot();
            return true;
        }

        return handleFeedKey(keyCode);
    }

    private static boolean handleFeedKey(int keyCode) {
        LazyListState feedState = null;
        float offsetTopDp = 0f;
        synchronized (FEED_LOCK) {
            for (int i = FEED_STATES.size() - 1; i >= 0; i--) {
                FeedEntry entry = FEED_STATES.get(i);
                LazyListState state = entry.stateRef.get();
                if (state == null) {
                    FEED_STATES.remove(i);
                    continue;
                }
                // Feeds owned by a post pager (such as Related Posts) must not handle main feed keys.
                if (entry.ownerScreenRef != null) {
                    PagerScreen owner = entry.ownerScreenRef.get();
                    View ownerView = owner != null ? owner.patch_getPagerView() : null;
                    if (ownerView == null || !ownerView.isAttachedToWindow()) {
                        FEED_STATES.remove(i);
                    }
                    continue;
                }
                feedState = state;
                offsetTopDp = entry.offsetTopDp;
                break;
            }
        }
        if (feedState == null) {
            return false;
        }
        List<?> items = feedState.patch_getVisibleItems();
        if (items == null || items.isEmpty()) {
            return false;
        }
        Context context = Utils.isContextSet() ? Utils.getContext() : null;
        final int barPx = context != null
                ? Math.round(offsetTopDp * context.getResources().getDisplayMetrics().density)
                : 0;
        final int viewportStart = feedState.patch_getViewportStart();
        final int bar = viewportStart + barPx;
        final int scrollOffset = -(viewportStart + barPx);
        final int target = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                ? findNextFeedTarget(items, bar)
                : findPrevFeedTarget(items, bar);
        if (target >= 0) {
            feedState.patch_scrollToItem(target, scrollOffset);
        }
        return true;
    }

    private static int findNextFeedTarget(List<?> items, int bar) {
        int smallestAboveBar = Integer.MAX_VALUE;
        int maxVisibleIndex = Integer.MIN_VALUE;
        for (Object item : items) {
            if (!(item instanceof FeedItem feedItem)) {
                continue;
            }
            final int index = feedItem.patch_getIndex();
            final int offset = feedItem.patch_getOffset();
            if (index > maxVisibleIndex) {
                maxVisibleIndex = index;
            }
            if (offset > bar + FEED_ALIGNMENT_TOLERANCE_PX && index < smallestAboveBar) {
                smallestAboveBar = index;
            }
        }
        if (smallestAboveBar != Integer.MAX_VALUE) {
            return smallestAboveBar;
        }
        return maxVisibleIndex != Integer.MIN_VALUE ? maxVisibleIndex + 1 : NO_TARGET;
    }

    private static int findPrevFeedTarget(List<?> items, int bar) {
        int largestBelowBar = NO_TARGET;
        for (Object item : items) {
            if (!(item instanceof FeedItem feedItem)) {
                continue;
            }
            final int index = feedItem.patch_getIndex();
            final int offset = feedItem.patch_getOffset();
            if (offset < bar - FEED_ALIGNMENT_TOLERANCE_PX && index > largestBelowBar) {
                largestBelowBar = index;
            }
        }
        return largestBelowBar;
    }

    @Nullable
    private static PagerEntry findVisiblePager() {
        synchronized (PAGER_SCREENS) {
            for (int i = PAGER_SCREENS.size() - 1; i >= 0; i--) {
                PagerEntry entry = PAGER_SCREENS.get(i);
                PagerScreen screen = entry.screenRef.get();
                if (screen == null) {
                    PAGER_SCREENS.remove(i);
                    continue;
                }
                View pagerView = screen.patch_getPagerView();
                if (pagerView != null && pagerView.isAttachedToWindow() && pagerView.isShown()) {
                    return entry;
                }
            }
        }
        return null;
    }

    @Nullable
    private static ScrollRequester resolveTargetRequester(PagerEntry visibleEntry, PagerScreen visibleScreen) {
        String id = normalizePostId(visibleScreen.patch_getCurrentPostId());
        if (id == null) {
            id = visibleEntry.fallbackPostId;
        }

        Object state = findNewestStateForPostId(id);
        if (state == null) {
            return null;
        }
        WeakReference<ScrollRequester> requesterRef = REQUESTERS.get(state);
        return requesterRef != null ? requesterRef.get() : null;
    }

    @Nullable
    private static Object findNewestStateForPostId(@Nullable String id) {
        if (id == null) {
            return null;
        }
        synchronized (STATE_POST_IDS) {
            for (int i = STATE_POST_IDS.size() - 1; i >= 0; i--) {
                StateEntry entry = STATE_POST_IDS.get(i);
                Object state = entry.stateRef.get();
                if (state == null) {
                    STATE_POST_IDS.remove(i);
                    continue;
                }
                if (id.equals(entry.postId)) {
                    return state;
                }
            }
        }
        return null;
    }

    @Nullable
    private static String normalizePostId(@Nullable String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        String normalized = id.startsWith(POST_ID_PREFIX)
                ? id.substring(POST_ID_PREFIX.length())
                : id;
        return normalized.isEmpty() ? null : normalized;
    }

    private static boolean isMediaPlaying(@Nullable Context context) {
        if (context == null) {
            return false;
        }
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        return audioManager != null && audioManager.isMusicActive();
    }

    private static boolean isBackwardPending() {
        final long until = backwardUntil;
        return until > 0L && SystemClock.uptimeMillis() <= until;
    }

    private static boolean isHandling(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_VOLUME_UP ? handlingVolumeUp : handlingVolumeDown;
    }

    private static void setHandling(int keyCode, boolean handling) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            handlingVolumeUp = handling;
        } else {
            handlingVolumeDown = handling;
        }
    }

    private static final class PagerEntry {
        final WeakReference<PagerScreen> screenRef;
        @Nullable
        String fallbackPostId;

        PagerEntry(PagerScreen screen) {
            this.screenRef = new WeakReference<>(screen);
        }
    }

    private static final class StateEntry {
        final WeakReference<Object> stateRef;
        final String postId;

        StateEntry(Object state, String postId) {
            this.stateRef = new WeakReference<>(state);
            this.postId = postId;
        }
    }

    private static final class FeedEntry {
        final WeakReference<LazyListState> stateRef;
        final float offsetTopDp;
        @Nullable
        final WeakReference<PagerScreen> ownerScreenRef;

        FeedEntry(LazyListState state, float offsetTopDp, @Nullable PagerScreen ownerScreen) {
            this.stateRef = new WeakReference<>(state);
            this.offsetTopDp = offsetTopDp;
            this.ownerScreenRef = ownerScreen != null ? new WeakReference<>(ownerScreen) : null;
        }
    }
}
