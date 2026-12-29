/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5992
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar.NavigationButton;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.SectionList;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.shared.ToolbarViewButton;

/**
 * Keeps the last two feeds of Home, and adds a toolbar button that switches between them.
 * A feed is restored by giving its unchanged messages to the app again, in the order they were loaded.
 * Everything here runs on the main thread.
 */
@SuppressWarnings("unused")
public final class RestoreHomeFeedPatch {

    /**
     * Added during patching to the controller of the section lists.
     */
    public interface FeedList extends SectionList.Access {
        /**
         * Replaces the content of the list, the same as when the list is refreshed.
         */
        void patch_showFeed(Object message);

        /**
         * Adds a page after the content of the list, the same as when it is scrolled in.
         */
        void patch_addPage(Object message, int continuationMode, @Nullable Object reason);
    }

    /**
     * Added during patching to the class that wraps the message of a feed or of a scrolled in page.
     */
    public interface Feed {
        Object patch_getMessage();

        /**
         * @return Name of the page, such as "browse-feedFEwhat_to_watch", an id that is different
         * for each refresh, or empty.
         */
        String patch_getPageName();
    }

    private record Page(Object message, int continuationMode, @Nullable Object reason) {
    }

    private static final class KeptFeed {
        final Object message;
        final List<Page> pages = new ArrayList<>();

        KeptFeed(Object message) {
            this.message = message;
        }
    }

    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";
    private static final String PAGE_NAME_PREFIX = "browse-feed";

    /**
     * Limits the memory used. Pages after the last kept page are loaded by the app again when scrolled to.
     */
    private static final int MAX_KEPT_PAGES = 10;

    private static final ToolbarViewButton BUTTON = new ToolbarViewButton("morphe_restore_home_feed_button",
            RestoreHomeFeedPatch::switchFeed, RestoreHomeFeedPatch::updateButton);

    @Nullable
    private static KeptFeed newerFeed;
    @Nullable
    private static KeptFeed olderFeed;
    private static boolean showingNewer = true;

    /**
     * Account and activity the kept feeds are of.
     */
    @Nullable
    private static Object feedsAccount;
    private static WeakReference<Activity> feedsActivityRef = new WeakReference<>(null);

    /**
     * List of the Home feed. The other sections of the Home page, such as Music, have their own lists.
     */
    private static WeakReference<FeedList> homeListRef = new WeakReference<>(null);

    /**
     * Lists that were already filled with a feed.
     */
    private static final Set<FeedList> filledLists = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * If the Home feed was on screen when the button was last updated.
     */
    private static boolean homeListVisible;

    /**
     * Opening another section of the Home page scrolls the list off screen.
     */
    private static final ViewTreeObserver.OnScrollChangedListener SCROLL_LISTENER =
            RestoreHomeFeedPatch::onHomeListMoved;

    /**
     * After returning to Home the list is not on screen until its layout is done.
     */
    private static final ViewTreeObserver.OnGlobalLayoutListener LAYOUT_LISTENER = () -> {
        addButtonWithoutIcons();
        onHomeListMoved();
    };

    private static final View.OnAttachStateChangeListener ATTACH_LISTENER = new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            observer.addOnScrollChangedListener(SCROLL_LISTENER);
            observer.addOnGlobalLayoutListener(LAYOUT_LISTENER);
            refreshButton();
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            observer.removeOnScrollChangedListener(SCROLL_LISTENER);
            observer.removeOnGlobalLayoutListener(LAYOUT_LISTENER);
        }
    };

    /**
     * Browse id of the shown page, empty for the search results, or null if no page was shown yet.
     */
    @Nullable
    private static String shownBrowseId;

    /**
     * Feed that may be of Home, and was loaded before the app told which page is shown.
     */
    @Nullable
    private static Object startupMessage;
    private static WeakReference<FeedList> startupListRef = new WeakReference<>(null);

    private RestoreHomeFeedPatch() {
    }

    /**
     * Injection point.
     */
    public static void onToolbarIcon(String enumName, View parentView, ImageView imageView) {
        if (!Settings.RESTORE_HOME_FEED.get()) {
            return;
        }

        try {
            BUTTON.registerPageListener(RestoreHomeFeedPatch::refreshButton);
            BUTTON.addBeforeMenuItem(parentView);
        } catch (Exception ex) {
            Logger.printException(() -> "onToolbarIcon failure", ex);
        }
    }

    /**
     * Injection point.
     * Called with the browse id of each shown browse page, including a page that is returned to.
     */
    public static void setBrowseId(@Nullable String browseId) {
        if (!Settings.RESTORE_HOME_FEED.get()) {
            return;
        }

        try {
            shownBrowseId = browseId;

            Object message = startupMessage;
            FeedList list = startupListRef.get();
            startupMessage = null;
            startupListRef = new WeakReference<>(null);
            if (message != null && list != null && HOME_BROWSE_ID.equals(browseId)) {
                onHomeFeed(list, message);
            }

            refreshButton();
        } catch (Exception ex) {
            Logger.printException(() -> "setBrowseId failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSearchResultsShown() {
        // The search results have no browse id.
        setBrowseId("");
    }

    /**
     * Injection point.
     * Called before a list shows a feed, which can be of any page and can be a feed that was shown before.
     */
    public static void onFeedShown(FeedList list, @Nullable Feed feed) {
        if (!Settings.RESTORE_HOME_FEED.get() || feed == null) {
            return;
        }

        try {
            Object message = feed.patch_getMessage();
            String pageName = feed.patch_getPageName();

            FeedList homeList = homeListRef.get();
            final boolean isNewList = filledLists.add(list);

            if (pageName.startsWith(PAGE_NAME_PREFIX)) {
                if (pageName.equals(PAGE_NAME_PREFIX + HOME_BROWSE_ID)) {
                    onHomeFeed(list, message);
                }
            } else if (list == homeList) {
                onHomeFeed(list, message);
            } else if (isNewList && (homeList == null || !pageName.isEmpty()) && isInRefreshLayout(list)) {
                // The name does not tell the page, so use the shown page. The lists of the other sections
                // of the Home page are not used, as they are first filled with an unnamed feed without videos.
                // The lists of panels are not used, as they cannot be refreshed.
                if (isHomeShown()) {
                    onHomeFeed(list, message);
                } else if (shownBrowseId == null) {
                    startupMessage = message;
                    startupListRef = new WeakReference<>(list);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFeedShown failure", ex);
        }
    }

    /**
     * Injection point.
     * Called before a scrolled in page is added to a list.
     */
    public static void onPageLoaded(FeedList list, @Nullable Feed page, int continuationMode, @Nullable Object reason) {
        if (!Settings.RESTORE_HOME_FEED.get() || page == null || list != homeListRef.get()) {
            return;
        }

        try {
            KeptFeed shown = getShownFeed();
            if (shown == null || shown.pages.size() >= MAX_KEPT_PAGES) {
                return;
            }

            Object message = page.patch_getMessage();
            for (Page kept : shown.pages) {
                if (kept.message.equals(message)) {
                    return; // Page of a restored feed.
                }
            }
            shown.pages.add(new Page(message, continuationMode, reason));
        } catch (Exception ex) {
            Logger.printException(() -> "onPageLoaded failure", ex);
        }
    }

    private static void onHomeFeed(FeedList list, Object message) {
        clearFeedsOfOtherAccount();

        if (homeListRef.get() != list) {
            homeListRef = new WeakReference<>(list);
            View listView = list.patch_getListView();
            if (listView != null) {
                listView.removeOnAttachStateChangeListener(ATTACH_LISTENER);
                listView.addOnAttachStateChangeListener(ATTACH_LISTENER);
                if (listView.isAttachedToWindow()) {
                    ATTACH_LISTENER.onViewAttachedToWindow(listView);
                }
            }
        }

        // The same feed is shown again if it is restored, or if the app creates the page again.
        if (newerFeed != null && newerFeed.message.equals(message)) {
            showingNewer = true;
        } else if (olderFeed != null && olderFeed.message.equals(message)) {
            showingNewer = false;
        } else {
            olderFeed = getShownFeed();
            newerFeed = new KeptFeed(message);
            showingNewer = true;
        }

        refreshButton();
    }

    @Nullable
    private static KeptFeed getShownFeed() {
        return showingNewer ? newerFeed : olderFeed;
    }

    private static void clearFeedsOfOtherAccount() {
        Object account = AuthUtils.getAccountEpoch();
        Activity activity = Utils.getActivity();
        if (account == feedsAccount && activity == feedsActivityRef.get()) {
            return;
        }

        feedsAccount = account;
        feedsActivityRef = new WeakReference<>(activity);
        newerFeed = null;
        olderFeed = null;
        showingNewer = true;
    }

    private static boolean isPlayerOpen() {
        return PlayerType.getCurrent().isMaximizedOrFullscreen() || ShortsPlayerState.isOpen();
    }

    private static boolean isHomeShown() {
        if (isPlayerOpen()) {
            return false;
        }

        NavigationButton tab = NavigationButton.getSelectedNavigationButton();
        return shownBrowseId == null
                ? tab == NavigationButton.HOME
                // The browse id can still be of Home after the Subscriptions tab is opened.
                : HOME_BROWSE_ID.equals(shownBrowseId) && tab != NavigationButton.SUBSCRIPTIONS;
    }

    private static boolean isHomeListVisible() {
        FeedList list = homeListRef.get();
        View listView = list == null ? null : list.patch_getListView();
        return listView != null && listView.isShown() && listView.getGlobalVisibleRect(new Rect());
    }

    private static void onHomeListMoved() {
        if (homeListVisible != isHomeListVisible()) {
            BUTTON.update();
        }
    }

    private static boolean isInRefreshLayout(FeedList list) {
        View listView = list.patch_getListView();
        if (listView == null) {
            return false;
        }
        for (ViewParent parent = listView.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof SwipeRefreshLayout) {
                return true;
            }
        }
        return false;
    }

    private static void switchFeed(View button) {
        try {
            clearFeedsOfOtherAccount();
            KeptFeed feed = showingNewer ? olderFeed : newerFeed;
            if (feed == null) {
                refreshButton();
                return;
            }

            FeedList list = homeListRef.get();
            if (list == null || !isHomeListVisible()) {
                refreshButton();
                return;
            }

            Logger.printDebug(() -> "Restoring feed with pages: " + feed.pages.size());
            // Calls the injection points, which update which feed is shown.
            list.patch_showFeed(feed.message);
            for (Page page : new ArrayList<>(feed.pages)) {
                list.patch_addPage(page.message, page.continuationMode, page.reason);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "switchFeed failure", ex);
        }
    }

    private static void refreshButton() {
        Utils.runOnMainThread(() -> {
            addButtonWithoutIcons();
            BUTTON.update();
        });
    }

    /**
     * The button is usually added when the app sets an icon of the toolbar, and with all icons hidden
     * the app sets none. The app also removes the button if it creates the menu of the toolbar again.
     */
    private static void addButtonWithoutIcons() {
        try {
            FeedList list = homeListRef.get();
            if (olderFeed != null && list != null && !BUTTON.isInToolbar() && isHomeListVisible()) {
                BUTTON.registerPageListener(RestoreHomeFeedPatch::refreshButton);
                BUTTON.addToPageWithoutIcons(list.patch_getListView());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addButtonWithoutIcons failure", ex);
        }
    }

    private static void updateButton(View button) {
        clearFeedsOfOtherAccount();
        homeListVisible = isHomeListVisible();
        // The selected tab is not checked, as it can be wrong after going back to Home.
        final boolean show = newerFeed != null && olderFeed != null && homeListVisible && !isPlayerOpen()
                && (showingNewer || Settings.RESTORE_HOME_FEED_REDO.get());

        button.setVisibility(show ? View.VISIBLE : View.GONE);
        // The icon is an undo arrow, and mirrored it is a redo arrow.
        button.setScaleX(showingNewer ? 1 : -1);
        button.setContentDescription(str(showingNewer
                ? "morphe_restore_home_feed_undo_description"
                : "morphe_restore_home_feed_redo_description"));
    }
}
