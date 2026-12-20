/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public final class FixPagePaddingPatch {

    /**
     * The panel container shown above the page instead of on the watch page.
     */
    private static final int APP_ENGAGEMENT_PANEL_ID = ResourceUtils.getIdIdentifier("app_engagement_panel");

    /**
     * The query text field of the search results toolbar. Used to keep treating the closing search
     * page as search while it is still shown during its exit animation.
     */
    private static final int SEARCH_QUERY_ID = ResourceUtils.getIdIdentifier("search_query");

    /**
     * The text field of the search input page, where the query is typed before it is submitted.
     */
    private static final int SEARCH_EDIT_TEXT_ID = ResourceUtils.getIdIdentifier("search_edit_text");

    /**
     * Padding compensations deferred until the list of a starting activity is shown.
     * Accessed on the main thread only.
     */
    private static final Map<View, PendingFeedScroll> pendingFeedScrolls = new WeakHashMap<>();

    private static volatile boolean keyboardMarginRemoved;

    public static boolean isKeyboardMarginRemoved() {
        return keyboardMarginRemoved;
    }

    /**
     * Injection point.
     * <p>
     * Sets the bottom margin of the layout that holds the page, the player and the navigation bar
     * while the keyboard is open and a text field is focused.
     * With edge-to-edge / translucent navigation bar flags enabled, the app calculates the keyboard
     * height and sets it as the bottom margin of the watch while coordinator layout. This shrinks
     * the layout and moves the bottom navigation bar up on top of the soft keyboard.
     * Replacing the keyboard height with no margin (0) keeps the navigation bar at the bottom
     * behind the keyboard, except while the legacy miniplayer is shown.
     * <p>
     * The original margin is kept while the watch page is open. The watch page covers the navigation bar,
     * and the panels of the watch page with a text field, such as the Ask panel, rely on the margin
     * to stay above the keyboard. A panel shown above the page instead keeps its text field above
     * the keyboard with its own padding, and the margin would raise it twice and hide the keyboard.
     * <p>
     * The original margin is also kept while the page hides the navigation bar, such as a conversation
     * of the direct messages, as there is no navigation bar to keep behind the keyboard, and the text
     * fields at the bottom of such a page rely on the margin to stay above the keyboard.
     * Except for the search page (input or results), which also hides the navigation bar but has
     * no bottom text field, and must keep the full height so its closing animation is not clipped
     * at the keyboard height.
     * And except for the text fields of a panel shown above the page, as above.
     *
     * @param original The keyboard height the app computed for the margin.
     * @return 0 to keep the layout at the bottom, or the keyboard height if the watch page,
     *         a page without the navigation bar (other than search) or the legacy miniplayer is shown.
     */
    public static int getKeyboardMargin(int original) {
        try {
            final PlayerType playerType = PlayerType.getCurrent();
            if (playerType.isMaximizedOrFullscreen() && !isFocusInAppEngagementPanel()) {
                return original;
            }

            // The page hides the navigation bar itself, while the Hide navigation bar setting
            // hides the layout that holds it.
            Activity activity = Utils.getActivity();
            View navigationBar = activity == null || NavigationBarPatch.PIVOT_BAR == 0
                    ? null
                    : activity.findViewById(NavigationBarPatch.PIVOT_BAR);
            if (navigationBar != null && navigationBar.getVisibility() == View.GONE
                    && !isFocusInAppEngagementPanel()
                    && !isSearchShown(activity)) {
                return original;
            }

            if (playerType == PlayerType.WATCH_WHILE_MINIMIZED
                    && !MiniplayerPatch.getCurrentMiniplayerType().isModern()
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsets insets = activity == null
                        ? null
                        : activity.getWindow().getDecorView().getRootWindowInsets();
                if (insets != null) {
                    return Math.max(original, insets.getInsets(WindowInsets.Type.ime()).bottom);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getKeyboardMargin failure", ex);
        }

        keyboardMarginRemoved = true;
        return 0;
    }

    /**
     * @return If the search page (input or results) is shown, including while it is closing.
     */
    private static boolean isSearchShown(Activity activity) {
        if (NavigationBar.isSearchBarActive()) {
            return true;
        }
        // During the in-app back button close animation the search bar is already marked as
        // closing, but the search page and its text field are still shown until it detaches.
        if (activity == null) {
            return false;
        }
        if (SEARCH_QUERY_ID != 0) {
            View searchQuery = activity.findViewById(SEARCH_QUERY_ID);
            if (searchQuery != null && searchQuery.isShown()) {
                return true;
            }
        }
        if (SEARCH_EDIT_TEXT_ID != 0) {
            View searchEditText = activity.findViewById(SEARCH_EDIT_TEXT_ID);
            if (searchEditText != null && searchEditText.isShown()) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If the focused view is in the panel container shown above the page.
     */
    private static boolean isFocusInAppEngagementPanel() {
        Activity activity = Utils.getActivity();
        View focus = activity == null ? null : activity.getCurrentFocus();
        if (focus == null || APP_ENGAGEMENT_PANEL_ID == 0) {
            return false;
        }

        for (ViewParent parent = focus.getParent(); parent instanceof View view; parent = view.getParent()) {
            if (view.getId() == APP_ENGAGEMENT_PANEL_ID) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * When a feed or browse list is laid out behind the navigation bar or window insets are applied,
     * the bottom padding of the list holds the bottom window inset. With the soft keyboard open,
     * that inset holds the keyboard too, so the list padding grows by the keyboard height.
     * At the same time, the page layout margin may also account for the keyboard, or the list
     * cannot scroll, causing the top items (such as the watch history search bar and shelf)
     * to be squished and hidden. The keyboard height is removed from the bottom padding.
     * <p>
     * A list with a bottom padding does not clip its items to the padding, so they are drawn behind
     * the navigation bar, as the app does when it sets the padding of the list from its edges.
     * The app clips the items when that padding is none, and then sets the bottom padding of a list laid out
     * behind the navigation bar without changing the clipping, such as after closing the comments
     * and the player, so the items stopped above the navigation bar, and the page showed behind it.
     *
     * @param view The RecyclerView of the feed/browse list.
     * @param bottomPadding The computed bottom padding before adjustment.
     * @return The adjusted bottom padding with keyboard height subtracted if applicable.
     */
    public static int getAdjustedFeedListBottomPadding(View view, int bottomPadding) {
        final int adjustedPadding = getFeedListBottomPaddingWithoutKeyboard(view, bottomPadding);
        if (adjustedPadding > 0 && view instanceof ViewGroup list && list.getClipToPadding()) {
            list.setClipToPadding(false);
        }
        return adjustedPadding;
    }

    /**
     * Injection point.
     * <p>
     * Sets the padding of a feed or browse list. The top padding can grow after the list was laid out,
     * such as when the filter bar of the subscriptions feed is shown above the list. The app then scrolls
     * the list back by the filter bar height, but it does so before the padding is set, while the list
     * is still at the top, so the scroll does nothing and the first row stays under the filter bar.
     * The list is scrolled back by the growth of the top padding when it is at the top, as the app does
     * when it sets that padding itself.
     *
     * @param view The RecyclerView of the feed/browse list.
     */
    public static void setFeedListPadding(View view, int left, int top, int right, int bottom) {
        final int previousTop = view.getPaddingTop();
        final int topPaddingGrowth = top - previousTop;
        final boolean onScreen = view.isShown() && view.getWindowVisibility() == View.VISIBLE;

        PendingFeedScroll pending = pendingFeedScrolls.get(view);
        if (pending != null && (pending.expectedTopPadding != previousTop || topPaddingGrowth <= 0)) {
            // The padding changed on another path, or shrank, so forget the earlier compensation.
            pending.cancel();
            pending = null;
        }

        final boolean scrollToTop = topPaddingGrowth > 0 && !view.canScrollVertically(-1);

        view.setPadding(left, top, right, bottom);

        if (!scrollToTop) {
            if (pending != null) {
                pending.cancel();
            }
            return;
        }

        if (onScreen) {
            // A list of a tab that is not on screen keeps its padding, and scrolling it moves the
            // first row of that other feed, so only the feed on screen is scrolled.
            final int scrollPixels = pending == null
                    ? topPaddingGrowth
                    : pending.scrollPixels + topPaddingGrowth;
            if (pending != null) {
                pending.cancel();
            }
            view.scrollBy(0, -scrollPixels);
            return;
        }

        if (pending != null) {
            pending.expectedTopPadding = top;
            pending.scrollPixels += topPaddingGrowth;
            return;
        }

        if (view.isAttachedToWindow() && view.getWindowVisibility() == View.VISIBLE) {
            // The window is already visible but this list is hidden, such as a list of another
            // tab, so do not scroll it now or when that tab is opened.
            return;
        }

        // On cold start the list gets its padding before it is shown or the window is visible.
        // Defer the same scroll until the list is shown, then verify it is still at the top.
        pending = new PendingFeedScroll(view, top, topPaddingGrowth);
        pendingFeedScrolls.put(view, pending);
        view.addOnAttachStateChangeListener(pending);
        if (view.isAttachedToWindow()) {
            pending.attachPreDraw();
        }
    }

    /**
     * Applies a feed list scroll compensation deferred from before the list was shown.
     */
    private static final class PendingFeedScroll implements ViewTreeObserver.OnPreDrawListener,
            View.OnAttachStateChangeListener {

        private final WeakReference<View> viewRef;
        private ViewTreeObserver observer;
        private int expectedTopPadding;
        private int scrollPixels;
        private boolean cancelled;

        PendingFeedScroll(View view, int expectedTopPadding, int scrollPixels) {
            this.viewRef = new WeakReference<>(view);
            this.expectedTopPadding = expectedTopPadding;
            this.scrollPixels = scrollPixels;
        }

        void attachPreDraw() {
            View view = viewRef.get();
            if (view == null || cancelled) {
                cancel();
                return;
            }
            observer = view.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            final View view = viewRef.get();
            if (view == null) {
                cancel();
                return true;
            }
            if (view.getPaddingTop() != expectedTopPadding) {
                cancel();
                return true;
            }
            if (view.getWindowVisibility() != View.VISIBLE) {
                // The window is not visible yet. Try again before the next draw.
                return true;
            }
            if (!view.isShown() || !view.isAttachedToWindow()) {
                // The window is visible but this list is not, such as a list of another tab.
                cancel();
                return true;
            }
            if (view.canScrollVertically(-1)) {
                // The list is no longer at the top.
                cancel();
                return true;
            }

            final int pixels = scrollPixels;
            cancel();
            view.scrollBy(0, -pixels);
            return true;
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            attachPreDraw();
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            cancel();
        }

        void cancel() {
            if (cancelled) {
                return;
            }
            cancelled = true;

            final View view = viewRef.get();
            if (view != null) {
                view.removeOnAttachStateChangeListener(this);
                if (pendingFeedScrolls.get(view) == this) {
                    pendingFeedScrolls.remove(view);
                }
            }
            if (observer != null && observer.isAlive()) {
                observer.removeOnPreDrawListener(this);
            }
        }
    }

    private static int getFeedListBottomPaddingWithoutKeyboard(View view, int bottomPadding) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return bottomPadding;
        }

        try {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets != null) {
                int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                if (bottomPadding >= imeBottom && imeBottom > 0) {
                    int systemBarsBottom = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
                    int keyboardHeight = imeBottom - systemBarsBottom;
                    if (keyboardHeight > 0) {
                        return bottomPadding - keyboardHeight;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getAdjustedFeedListBottomPadding failure", ex);
        }

        return bottomPadding;
    }
}
