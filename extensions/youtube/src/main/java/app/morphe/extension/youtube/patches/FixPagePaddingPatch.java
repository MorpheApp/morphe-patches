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
import java.util.Collections;
import java.util.Map;
import java.util.Set;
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
     * The query text field of the search results toolbar.
     */
    private static final int SEARCH_QUERY_ID = ResourceUtils.getIdIdentifier("search_query");

    /**
     * Feed list scrolls deferred until the window of the list is visible. Accessed on the main thread only.
     */
    private static final Map<View, DeferredFeedScroll> deferredFeedScrolls = new WeakHashMap<>();

    /**
     * Lists of the pages laid out behind the navigation bar. Accessed on the main thread only.
     */
    private static final Set<View> pageLists = Collections.newSetFromMap(new WeakHashMap<>());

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
            PlayerType playerType = PlayerType.getCurrent();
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
        // The search bar is set as closing before the exit animation, while its page is still shown.
        return NavigationBar.isSearchBarActive()
                || isViewShown(activity, SEARCH_QUERY_ID)
                || isViewShown(activity, NavigationBarPatch.SEARCH_EDIT_TEXT);
    }

    private static boolean isViewShown(Activity activity, int id) {
        if (id == 0) {
            return false;
        }
        View view = activity.findViewById(id);
        return view != null && view.isShown();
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
     *
     * @param list         The RecyclerView of a page.
     * @param withoutRoom  If the app never makes room for the navigation bar in this page.
     */
    public static void onPageListCreated(View list, boolean withoutRoom) {
        if (!withoutRoom) {
            pageLists.add(list);
        }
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
     * The list does not clip its items to the padding, so they are drawn behind the navigation bar,
     * as the app does when it sets the padding of the list from its edges.
     * The app clips the items when that padding is none, and then sets the bottom padding of a list laid out
     * behind the navigation bar without changing the clipping, such as after closing the comments
     * and the player, so the items stopped above the navigation bar, and the page showed behind it.
     * That padding can also be set from the window insets, without this hook, so the clipping is already turned off
     * while the padding is none, when it changes nothing.
     * <p>
     * The pages are always laid out behind the glass navigation bar, but if it does not cover the system
     * navigation buttons, the app can leave no room for it in the padding, and the last item of the list
     * stays under the bar (<a href="https://github.com/MorpheApp/morphe-patches/issues/6766">...</a>).
     *
     * @param view The RecyclerView of the feed/browse list.
     * @param bottomPadding The computed bottom padding before adjustment.
     * @return The adjusted bottom padding with keyboard height subtracted if applicable.
     */
    public static int getAdjustedFeedListBottomPadding(View view, int bottomPadding) {
        final int adjustedPadding = bottomPadding == 0 && pageLists.contains(view)
                ? YouTubeGlassNavigationBar.getPageRoom()
                : getBottomRoomWithoutKeyboard(view, bottomPadding);
        if (view instanceof ViewGroup list && list.getClipToPadding()) {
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
     * when it sets that padding itself. If the window is not visible yet, such as on cold start,
     * the scroll is done before the window is first drawn.
     *
     * @param view The RecyclerView of the feed/browse list.
     */
    public static void setFeedListPadding(View view, int left, int top, int right, int bottom) {
        final int previousTop = view.getPaddingTop();
        final int topPaddingGrowth = top - previousTop;

        DeferredFeedScroll deferred = deferredFeedScrolls.get(view);
        if (deferred != null && (topPaddingGrowth <= 0 || deferred.topPadding != previousTop)) {
            // The padding shrank or was set elsewhere, so the deferred scroll no longer applies.
            deferred.cancel();
            deferred = null;
        }

        // A list with a deferred scroll is no longer at the top because of the padding that grew,
        // but it was at the top before, and it cannot be scrolled before it is shown.
        final boolean scrollToTop = topPaddingGrowth > 0
                && (deferred != null || !view.canScrollVertically(-1));

        view.setPadding(left, top, right, bottom);
        RenderNextLoggingPatch.checkEmptySpaces();

        if (!scrollToTop) {
            return;
        }

        final int scrollPixels = deferred == null
                ? topPaddingGrowth
                : deferred.scrollPixels + topPaddingGrowth;

        if (view.getWindowVisibility() == View.VISIBLE) {
            if (deferred != null) {
                deferred.cancel();
            }
            // A list of a tab that is not on screen keeps its padding, and scrolling it moves the
            // first row of that other feed, so only the feed on screen is scrolled.
            if (view.isShown()) {
                view.scrollBy(0, -scrollPixels);
            }
        } else if (deferred != null) {
            deferred.topPadding = top;
            deferred.scrollPixels = scrollPixels;
        } else if (view.isAttachedToWindow()) {
            // On cold start the padding can grow before the window is visible,
            // so the scroll is done before the list is first drawn on screen.
            deferredFeedScrolls.put(view, new DeferredFeedScroll(view, top, scrollPixels));
        }
    }

    /**
     * Scroll of a feed list deferred until the window of the list is visible.
     */
    private static final class DeferredFeedScroll implements ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<View> viewRef;
        private final ViewTreeObserver observer;
        private int topPadding;
        private int scrollPixels;

        DeferredFeedScroll(View view, int topPadding, int scrollPixels) {
            this.viewRef = new WeakReference<>(view);
            this.topPadding = topPadding;
            this.scrollPixels = scrollPixels;
            observer = view.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            try {
                View view = viewRef.get();
                final boolean attached = view != null && view.isAttachedToWindow();
                if (attached && view.getWindowVisibility() != View.VISIBLE) {
                    return true;
                }

                cancel();
                if (attached && view.isShown() && view.getPaddingTop() == topPadding) {
                    view.scrollBy(0, -scrollPixels);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        void cancel() {
            View view = viewRef.get();
            if (view != null) {
                deferredFeedScrolls.remove(view);
            }
            if (observer.isAlive()) {
                observer.removeOnPreDrawListener(this);
            }
        }
    }

    static int getBottomRoomWithoutKeyboard(View view, int bottomPadding) {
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
