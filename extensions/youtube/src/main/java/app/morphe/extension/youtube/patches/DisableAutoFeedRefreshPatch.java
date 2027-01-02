/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.os.Build;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;

@SuppressWarnings("unused")
public class DisableAutoFeedRefreshPatch {

    /**
     * Transaction that shows a page of the navigation.
     */
    public interface FragmentTransaction {
        void patch_add(int containerId, Object fragment, @Nullable String tag);

        void patch_replace(int containerId, Object fragment, @Nullable String tag);

        void patch_hide(Object fragment);

        void patch_remove(Object fragment);

        void patch_show(Object fragment);

        /**
         * @return If the fragment is added to the fragment manager of this transaction.
         */
        boolean patch_isAddedToManager(Object fragment);

        /**
         * Runs after the transaction is executed.
         */
        void patch_runOnCommit(Runnable runnable);
    }

    /**
     * Navigation between the pages.
     */
    public interface FragmentNavigator {
        /**
         * @return The back stack entries of the pages of the selected tab. The last entry is the page being shown.
         */
        List<?> patch_getBackStack();

        /**
         * @return The back stacks of the other tabs, by the id of the tab.
         */
        Map<String, List<?>> patch_getSavedBackStacks();
    }

    /**
     * Navigation between the pages with a back stack for each tab, in place of {@link FragmentNavigator}
     * on some app versions.
     */
    public interface PaneNavigator {
        /**
         * @return The {@link PaneNavigatorTab} of the tabs.
         */
        SparseArray<?> patch_getTabs();
    }

    /**
     * Pages of a tab. One of the page entries is of the page that the tab shows, and the other one
     * of the first page of the tab.
     */
    public interface PaneNavigatorTab {
        @Nullable
        Object patch_getPageEntry();

        @Nullable
        Object patch_getOtherPageEntry();

        /**
         * @return The {@link PaneBackStackEntry} of the pages under the page that the tab shows.
         */
        List<?> patch_getBackStack();
    }

    /**
     * Entry of the back stack of a tab, which holds the entry of the page and its saved state.
     */
    public interface PaneBackStackEntry {
        Object patch_getPageEntry();
    }

    /**
     * Fragment of a page.
     */
    public interface PaneFragment {
        /**
         * Tells the app that the page is shown again, as the page does when it starts and resumes.
         */
        void patch_onShown();

        /**
         * @return The bar of the tabs under the toolbar, which the pages share,
         * or null if the page does not show the toolbar.
         */
        @Nullable
        View patch_getTabsBar();

        /**
         * @return The view that holds the bar of the tabs, or null if the page does not show the toolbar.
         */
        @Nullable
        View patch_getTabsBarContainer();

        /**
         * @return The view of the page, or null if the page has no view.
         */
        @Nullable
        View patch_getView();
    }

    /**
     * Bar of the tabs under the toolbar.
     */
    public interface TabsBar {
        /**
         * Removes the tabs and unselects the selected tab.
         */
        void patch_clearTabs();

        List<View> patch_getTabs();

        void patch_addTab(View tab);

        int patch_getSelectedTab();

        void patch_selectTab(int index);

        /**
         * @return The tab of the line under the selected tab.
         */
        int patch_getIndicatorTab();

        /**
         * @return The offset of the line under the selected tab from its tab, while the pages of the tabs scroll.
         */
        float patch_getIndicatorOffset();

        void patch_moveIndicator(int tab, float offset);

        /**
         * @return The listeners of the tabs, that the page of the tabs sets.
         */
        Object[] patch_getListeners();

        void patch_setListeners(Object[] listeners);
    }

    /**
     * Toolbar that the pages share. A page moves its rows into it, such as the row of the subscribed channels.
     */
    public interface ToolbarRows {
        void patch_addRow(ViewGroup row);

        void patch_removeRow(ViewGroup row);
    }

    /**
     * Page of the Shorts player.
     */
    public interface ShortsPaneFragment {
    }

    /**
     * Page that gives the container of the pages the background color the server sends for it.
     */
    public interface ServerBackgroundColorPage {
        /**
         * Gives the container of the pages the background color the server sends for the page,
         * as the page does when it resumes.
         */
        void patch_setServerBackgroundColor();
    }

    /**
     * Page with panels, such as the comments of its posts, that the commands of the page open.
     */
    public interface PanelsPage {
        /**
         * Gives the panels of the page to the panels that the pages share, which the page created above it removed.
         */
        void patch_registerPanels();
    }

    /**
     * Search results, which give their search query to the search button of the toolbar.
     */
    public interface SearchQueryPage {
        /**
         * Gives the search query of the search results to the search button of the toolbar,
         * as the search results do when they start.
         */
        void patch_setSearchQuery();
    }

    /**
     * Inline playback of the feeds, which plays above the pages.
     */
    public interface InlinePlaybackController {
        /**
         * Stops the inline playback, as when the page of the inline playback is removed.
         */
        void patch_stopInlinePlayback();
    }

    /**
     * Inline playback controllers of the activities.
     */
    private static final Set<InlinePlaybackController> inlinePlaybackControllers =
            Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Injection point.
     */
    public static void setInlinePlaybackController(InlinePlaybackController controller) {
        synchronized (inlinePlaybackControllers) {
            inlinePlaybackControllers.add(controller);
        }
    }

    /**
     * The inline playback plays above the pages and stops when its page is removed.
     * A page hidden under the page opened from it is not removed, so it stops the inline playback,
     * or the video of the feed and its buttons stay above the page opened.
     */
    private static void stopInlinePlayback() {
        List<InlinePlaybackController> controllers;
        synchronized (inlinePlaybackControllers) {
            controllers = new ArrayList<>(inlinePlaybackControllers);
        }
        for (InlinePlaybackController controller : controllers) {
            try {
                controller.patch_stopInlinePlayback();
            } catch (Exception ex) {
                Logger.printException(() -> "stopInlinePlayback failure", ex);
            }
        }
    }

    /**
     * Injection point.
     * <p>
     * A feed hidden under the Shorts player can still start its inline playback after it was stopped,
     * such as when a video finishes loading, or when the app comes back from the background.
     * The components drawn with Litho and RenderNext, and the lists, start the inline playback with the same method.
     */
    public static boolean allowInlinePlayback() {
        try {
            // The view tells if the page is still shown, such as after the activity was recreated.
            if (shownPageRef.get() instanceof ShortsPaneFragment shortsPage
                    && shortsPage instanceof PaneFragment paneFragment) {
                View view = paneFragment.patch_getView();
                if (view != null && view.isShown()) {
                    Logger.printDebug(() -> "Not starting the inline playback of a feed under the Shorts player");
                    return false;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "allowInlinePlayback failure", ex);
        }
        return true;
    }

    private static final long DELAY_MILLIS = TimeUnit.DAYS.toMillis(365);

    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";

    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions";

    private static final String HISTORY_BROWSE_ID = "FEhistory";

    /**
     * Browse id of the 'You' tab.
     */
    private static final String LIBRARY_BROWSE_ID = "FElibrary";

    /**
     * Prefix of the browse ids of the playlists, also of Watch later and Liked videos.
     */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";

    private static final String INNERTUBE_PATH = "/youtubei/v1/";

    /**
     * Start of the paths of the requests that edit the content of the user: the playlists, the likes
     * and the watch history.
     */
    private static final String[] USER_CONTENT_EDIT_PATHS = {
            "browse/edit_playlist",
            "feedback",
            "like/",
            "playlist/create",
            "playlist/delete",
    };

    /**
     * When the app last edited the content of the user.
     */
    private static volatile long userContentEditTime;

    /**
     * Injection point.
     */
    public static void onRequest(@Nullable String url, @Nullable Map<String, String> headers) {
        final int pathIndex = url == null ? -1 : url.indexOf(INNERTUBE_PATH);
        if (pathIndex < 0) {
            return;
        }
        for (String path : USER_CONTENT_EDIT_PATHS) {
            if (url.startsWith(path, pathIndex + INNERTUBE_PATH.length())) {
                Logger.printDebug(() -> "Content of the user edited: " + path);
                userContentEditTime = SystemClock.uptimeMillis();
                return;
            }
        }
    }

    /**
     * Last page shown by the navigation, and its back stack entry.
     */
    private static WeakReference<Object> shownPageRef = new WeakReference<>(null);
    private static WeakReference<Object> shownPageEntryRef = new WeakReference<>(null);

    /**
     * Row that a page moved into the toolbar.
     */
    private static final class ToolbarRow {
        final WeakReference<Object> pageRef;
        /**
         * Toolbar of the row, or null if the page took the row out of the toolbar.
         * The row of a hidden page keeps its toolbar, but it is not in the toolbar.
         */
        @Nullable
        WeakReference<ToolbarRows> toolbarRef;

        ToolbarRow(WeakReference<Object> pageRef) {
            this.pageRef = pageRef;
        }
    }

    /**
     * Rows that the pages moved into the toolbar. Accessed on the main thread only.
     */
    private static final Map<ViewGroup, ToolbarRow> toolbarRows = new WeakHashMap<>();

    /**
     * Page that creates its row, just before it moves the row into the toolbar.
     */
    private static WeakReference<Object> rowPageRef = new WeakReference<>(null);

    /**
     * Injection point.
     */
    public static void setRowPage(Object page) {
        rowPageRef = new WeakReference<>(page);
    }

    /**
     * Injection point.
     *
     * @return If the row is added to the toolbar. A page can add its row while it is hidden, such as when it was left
     * before it finished loading, and the row is then added when the page is shown again.
     */
    public static boolean addToolbarRow(ToolbarRows toolbar, ViewGroup row) {
        ToolbarRow toolbarRow = toolbarRows.get(row);
        if (toolbarRow == null) {
            toolbarRow = new ToolbarRow(rowPageRef);
            toolbarRows.put(row, toolbarRow);
        }
        toolbarRow.toolbarRef = new WeakReference<>(toolbar);

        Object page = toolbarRow.pageRef.get();
        for (HiddenPage hidden : hiddenPages) {
            if (page != null && hidden.pageRef.get() == page) {
                Logger.printDebug(() -> "Not adding the row of a hidden page to the toolbar: " + getPageName(page));
                return false;
            }
        }
        return true;
    }

    /**
     * Injection point.
     */
    public static void removeToolbarRow(ViewGroup row) {
        ToolbarRow toolbarRow = toolbarRows.get(row);
        if (toolbarRow != null) {
            toolbarRow.toolbarRef = null;
        }
    }

    /**
     * Takes the rows of the other pages out of the toolbar, as when these pages are destroyed,
     * and puts back the rows of the page shown.
     */
    private static void showToolbarRows(Object pageShown) {
        try {
            for (Map.Entry<ViewGroup, ToolbarRow> entry : toolbarRows.entrySet()) {
                ViewGroup row = entry.getKey();
                ToolbarRow toolbarRow = entry.getValue();
                WeakReference<ToolbarRows> toolbarRef = toolbarRow.toolbarRef;
                ToolbarRows toolbar = toolbarRef == null ? null : toolbarRef.get();
                if (row == null || toolbar == null) {
                    continue;
                }
                if (toolbarRow.pageRef.get() == pageShown) {
                    toolbar.patch_addRow(row);
                } else {
                    toolbar.patch_removeRow(row);
                    toolbarRow.toolbarRef = toolbarRef;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarRows failure", ex);
        }
    }

    /**
     * Page hidden under the page opened from it, and its back stack entry.
     */
    private static final class HiddenPage {
        final WeakReference<Object> pageRef;
        final WeakReference<Object> entryRef;
        /**
         * Tabs that the page showed in the bar of the tabs, or null if the page does not show the toolbar.
         */
        @Nullable
        final TabsBarState tabsBarState;
        /**
         * If the toolbar showed a back button with the page.
         */
        final boolean backButtonVisible;
        final long hiddenTime = SystemClock.uptimeMillis();

        HiddenPage(Object page, Object entry) {
            pageRef = new WeakReference<>(page);
            entryRef = new WeakReference<>(entry);
            tabsBarState = TabsBarState.of(page);
            backButtonVisible = NavigationBar.isBackButtonVisible();
        }
    }

    /**
     * Tabs that a page shows in the bar of the tabs, which the page opened from it replaces with its own tabs.
     */
    private static final class TabsBarState {
        final WeakReference<View> tabsBarRef;
        final WeakReference<View> containerRef;
        final List<View> tabs;
        final int selectedTab;
        final int indicatorTab;
        final float indicatorOffset;
        final Object[] listeners;
        final int tabsBarVisibility;
        final int containerVisibility;

        private TabsBarState(View tabsBar, View container) {
            TabsBar bar = (TabsBar) tabsBar;
            tabsBarRef = new WeakReference<>(tabsBar);
            containerRef = new WeakReference<>(container);
            tabs = new ArrayList<>(bar.patch_getTabs());
            selectedTab = bar.patch_getSelectedTab();
            indicatorTab = bar.patch_getIndicatorTab();
            indicatorOffset = bar.patch_getIndicatorOffset();
            listeners = bar.patch_getListeners();
            tabsBarVisibility = tabsBar.getVisibility();
            containerVisibility = container.getVisibility();
        }

        @Nullable
        static TabsBarState of(Object page) {
            try {
                if (page instanceof PaneFragment paneFragment) {
                    View tabsBar = paneFragment.patch_getTabsBar();
                    View container = paneFragment.patch_getTabsBarContainer();
                    if (tabsBar != null && container != null) {
                        return new TabsBarState(tabsBar, container);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "TabsBarState failure", ex);
            }
            return null;
        }

        /**
         * Puts the tabs of the page back in the bar of the tabs.
         */
        void restore(PaneFragment page) {
            try {
                View tabsBar = page.patch_getTabsBar();
                View container = page.patch_getTabsBarContainer();
                // The toolbar is another one if the activity was recreated.
                if (tabsBar == null || tabsBar != tabsBarRef.get() || container != containerRef.get()) {
                    return;
                }

                TabsBar bar = (TabsBar) tabsBar;
                bar.patch_clearTabs();
                for (View tab : tabs) {
                    if (tab.getParent() instanceof ViewGroup parent) {
                        parent.removeView(tab);
                    }
                    bar.patch_addTab(tab);
                }
                bar.patch_selectTab(selectedTab);
                bar.patch_moveIndicator(indicatorTab, indicatorOffset);
                bar.patch_setListeners(listeners);
                tabsBar.setVisibility(tabsBarVisibility);
                container.setVisibility(containerVisibility);
                tabsBar.requestLayout();
                tabsBar.invalidate();
            } catch (Exception ex) {
                Logger.printException(() -> "restore failure", ex);
            }
        }
    }

    /**
     * How many pages can be hidden under the page shown, as each page keeps its views. Home, Subscriptions and
     * the search results are hidden also above it. The first of the other pages is removed when there are more,
     * and it is then built again from its saved state, as the app does with every page.
     */
    private static final int MAX_HIDDEN_PAGES = 6;

    /**
     * Pages hidden under the page shown, from the first page hidden to the last.
     */
    private static final List<HiddenPage> hiddenPages = new ArrayList<>();

    /**
     * Injection point.
     *
     * @param page Browse fragment of the feed. Only the Home and Subscriptions feeds, the watch history
     *             and the playlists keep their content, other pages are loaded again as usual.
     */
    public static long getFeedExpirationTime(long time, Object page) {
        if (Settings.DISABLE_AUTO_FEED_REFRESH.get() && page instanceof NavigationBar.BrowsePage browsePage) {
            String browseId = browsePage.patch_getBrowseId();
            if (HOME_BROWSE_ID.equals(browseId) || SUBSCRIPTIONS_BROWSE_ID.equals(browseId)
                    || HISTORY_BROWSE_ID.equals(browseId)
                    || (browseId != null && browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX))) {
                Logger.printDebug(() -> "Delaying the feed expiration of: " + browseId);
                return time + DELAY_MILLIS;
            }
        }

        return time;
    }

    /**
     * Back stack entry of the page that the pane navigator shows next.
     */
    private static WeakReference<Object> paneEntryRef = new WeakReference<>(null);

    /**
     * Pane navigator that shows the next page.
     */
    private static WeakReference<PaneNavigator> paneNavigatorRef = new WeakReference<>(null);

    /**
     * Injection point. Replaces the transaction call of the fragment navigator
     * that shows a page in place of the current page.
     *
     * @return The page shown.
     */
    public static Object showPage(Object transactionObject, int containerId, Object page,
                                  @Nullable String tag, Object navigator) {
        Object entry = null;
        List<Object> backStack = null;
        try {
            FragmentNavigator fragmentNavigator = (FragmentNavigator) navigator;
            backStack = new ArrayList<>(fragmentNavigator.patch_getBackStack());
            if (!backStack.isEmpty()) {
                entry = backStack.get(backStack.size() - 1);
            }
            for (List<?> savedBackStack : fragmentNavigator.patch_getSavedBackStacks().values()) {
                backStack.addAll(savedBackStack);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showPage failure", ex);
            backStack = null;
        }

        return showPageOfEntry((FragmentTransaction) transactionObject, containerId, page, tag, entry, backStack, false);
    }

    /**
     * Fragment navigator of the next page shown with {@link #showPage(Object, int, Object)}.
     */
    private static WeakReference<Object> navigatorRef = new WeakReference<>(null);

    /**
     * Injection point. Called when the method that calls {@link #showPage(Object, int, Object)}
     * gets the fragment manager of the transaction from the navigator.
     */
    public static void setNavigator(Object navigator) {
        navigatorRef = new WeakReference<>(navigator);
    }

    /**
     * Injection point. Same as {@link #showPage(Object, int, Object, String, Object)}, before 21.30,
     * when the fragment navigator shows the pages with a transaction call without a tag.
     */
    public static Object showPage(Object transactionObject, int containerId, Object page) {
        Object navigator = navigatorRef.get();
        navigatorRef = new WeakReference<>(null);
        return showPage(transactionObject, containerId, page, null, navigator);
    }

    /**
     * Injection point. Called at the start of the methods that call {@link #showPane(Object, int, Object, String)}.
     *
     * @param entry Descriptor of the page in the back stack of the pane navigator.
     */
    public static void setPaneEntry(PaneNavigator navigator, Object entry) {
        paneNavigatorRef = new WeakReference<>(navigator);
        paneEntryRef = new WeakReference<>(entry);
    }

    /**
     * Injection point. Replaces the transaction call of the pane navigator, which shows the pages
     * in place of the fragment navigator on some app versions, such as 21.30.
     *
     * @return The page shown.
     */
    public static Object showPane(Object transactionObject, int containerId, Object page, @Nullable String tag) {
        Object entry = paneEntryRef.get();
        paneEntryRef = new WeakReference<>(null);

        List<Object> backStack = null;
        try {
            PaneNavigator navigator = paneNavigatorRef.get();
            if (navigator != null) {
                backStack = new ArrayList<>();
                SparseArray<?> tabs = navigator.patch_getTabs();
                for (int i = 0, count = tabs.size(); i < count; i++) {
                    PaneNavigatorTab tab = (PaneNavigatorTab) tabs.valueAt(i);
                    backStack.add(tab.patch_getPageEntry());
                    backStack.add(tab.patch_getOtherPageEntry());
                    for (Object backStackEntry : tab.patch_getBackStack()) {
                        backStack.add(((PaneBackStackEntry) backStackEntry).patch_getPageEntry());
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showPane failure", ex);
            backStack = null;
        }

        return showPageOfEntry((FragmentTransaction) transactionObject, containerId, page, tag, entry, backStack, true);
    }

    /**
     * @return If the list has the object itself, as the entries of the pane navigator can be equal to each other.
     */
    private static boolean containsIdentity(List<?> list, @Nullable Object object) {
        for (Object element : list) {
            if (element == object) {
                return true;
            }
        }
        return false;
    }

    /**
     * A page is rebuilt when it is shown again, which takes long and loses its scroll position.
     * The pages and the search results are instead only hidden under the page opened from them, and going back
     * shows the same page again, except the pages with the content of the user if it was edited in the meantime.
     * The Shorts player is not kept, as it would play under the page opened from it.
     * <p>
     * The app takes the last page added to the container as the page shown, so a hidden page is shown again only
     * after the pages added after it are removed, also if another tab can still show them.
     *
     * @param entry     Back stack entry of the page, that tells when a hidden page is shown again.
     * @param backStack Back stack entries of the navigator, that tell which hidden pages can still be shown again,
     *                  or null if they are not known, and no page is then kept.
     * @return The page shown.
     */
    private static Object showPageOfEntry(FragmentTransaction transaction, int containerId, Object page,
                                          @Nullable String tag, @Nullable Object entry, @Nullable List<?> backStack,
                                          boolean paneNavigator) {
        Object shownPage = shownPageRef.get();
        Object shownPageEntry = shownPageEntryRef.get();
        final boolean hadHiddenPages = !hiddenPages.isEmpty();
        Object pageShown = page;
        String action;
        try {
            // The fragment manager check skips the pages of an activity that was recreated.
            // A hidden page whose entry left the back stack can no longer be shown again.
            // The content of the user can be edited in the pages above it, such as a video removed from a playlist
            // that the 'You' tab shows, so the page is then built again to show the changes, as the app does.
            for (int i = hiddenPages.size() - 1; i >= 0; i--) {
                HiddenPage hidden = hiddenPages.get(i);
                Object hiddenPage = hidden.pageRef.get();
                if (hiddenPage == null || !transaction.patch_isAddedToManager(hiddenPage)) {
                    hiddenPages.remove(i);
                    continue;
                }
                Object hiddenEntry = hidden.entryRef.get();
                if (hiddenEntry == null || backStack == null || !containsIdentity(backStack, hiddenEntry)
                        || (hiddenEntry == entry && userContentEditTime >= hidden.hiddenTime
                        && isUserContentPage(hiddenPage))) {
                    transaction.patch_remove(hiddenPage);
                    hiddenPages.remove(i);
                }
            }

            int hiddenIndex = -1;
            for (int i = 0; entry != null && i < hiddenPages.size(); i++) {
                if (hiddenPages.get(i).entryRef.get() == entry) {
                    hiddenIndex = i;
                    break;
                }
            }

            final boolean shownPageAdded = shownPage != null && transaction.patch_isAddedToManager(shownPage);
            // The entry is the same if the navigator builds the page shown again, such as to refresh it.
            // The entry is not in the back stack if the page is left by going back, or replaced.
            final boolean keepShownPage = entry != null && shownPageEntry != null && shownPageAdded
                    && entry != shownPageEntry
                    && backStack != null && containsIdentity(backStack, shownPageEntry)
                    && (shownPage instanceof NavigationBar.BrowsePage
                    || shownPage instanceof NavigationBar.SearchResultsPage);

            if (hiddenIndex < 0) {
                // The back button the toolbar shows is the one of the page opened, even if the toolbar
                // has not yet removed the back button of the previous page.
                NavigationBar.pageOpened();
            }

            if (hiddenIndex >= 0) {
                // The pages hidden after it were added after it.
                for (int i = hiddenPages.size() - 1; i > hiddenIndex; i--) {
                    Object hiddenPage = hiddenPages.remove(i).pageRef.get();
                    if (hiddenPage != null) {
                        transaction.patch_remove(hiddenPage);
                    }
                }
                HiddenPage hiddenPageShown = hiddenPages.remove(hiddenIndex);
                pageShown = hiddenPageShown.pageRef.get();
                if (shownPageAdded && shownPage != pageShown) {
                    transaction.patch_remove(shownPage);
                }
                transaction.patch_show(pageShown);
                // The back button of the previous page stays a moment after the page sets its toolbar buttons.
                // Only Home, Subscriptions and the 'You' tab show no back button. The other kept pages show their own
                // back button, and the toolbar shows every back button in the same view, so it is not the one of
                // the previous page.
                if (isKeptBrowsePage(pageShown, HOME_BROWSE_ID) || isKeptBrowsePage(pageShown, SUBSCRIPTIONS_BROWSE_ID)
                        || (isKeptBrowsePage(pageShown, LIBRARY_BROWSE_ID) && !hiddenPageShown.backButtonVisible)) {
                    transaction.patch_runOnCommit(NavigationBar::keptPageShown);
                }
                // The hooks of the page that is opened run first, as when the page is created.
                if (pageShown instanceof NavigationBar.BrowsePage browsePage) {
                    transaction.patch_runOnCommit(browsePage::patch_showBrowseId);
                } else if (pageShown instanceof NavigationBar.SearchResultsPage searchResultsPage) {
                    transaction.patch_runOnCommit(searchResultsPage::patch_showSearchResults);
                }
                // Other search results that stopped cleared the search query of the search button.
                if (pageShown instanceof SearchQueryPage searchQueryPage) {
                    transaction.patch_runOnCommit(searchQueryPage::patch_setSearchQuery);
                }
                PaneFragment paneFragment = (PaneFragment) pageShown;
                // The app lowers the page that the Shorts player opens over, as the page is then removed. If it
                // stays lowered, the inline player is drawn over the page and hides the badges of the thumbnails.
                transaction.patch_runOnCommit(() -> {
                    View pageView = paneFragment.patch_getView();
                    if (pageView != null) {
                        pageView.setTranslationZ(0f);
                    }
                });
                TabsBarState tabsBarState = hiddenPageShown.tabsBarState;
                if (tabsBarState != null) {
                    transaction.patch_runOnCommit(() -> tabsBarState.restore(paneFragment));
                }
                transaction.patch_runOnCommit(paneFragment::patch_onShown);
                // The page style sets the background of the theme while the page is shown, and the page sets
                // the color of the server after it, as when it resumes.
                if (pageShown instanceof ServerBackgroundColorPage serverBackgroundColorPage) {
                    transaction.patch_runOnCommit(() -> Utils.runOnMainThread(
                            serverBackgroundColorPage::patch_setServerBackgroundColor));
                }
                // Telling the app that the page is shown can remove the panels.
                if (pageShown instanceof PanelsPage panelsPage) {
                    transaction.patch_runOnCommit(() -> Utils.runOnMainThread(panelsPage::patch_registerPanels));
                }
                action = "Showing the hidden page again";
            } else if (keepShownPage) {
                transaction.patch_hide(shownPage);
                transaction.patch_add(containerId, page, tag);
                hiddenPages.add(new HiddenPage(shownPage, shownPageEntry));
                for (int i = 0; i < hiddenPages.size() - 1 && hiddenPages.size() > MAX_HIDDEN_PAGES; i++) {
                    Object hiddenPage = hiddenPages.get(i).pageRef.get();
                    if (hiddenPage != null && !isKeptBrowsePage(hiddenPage, HOME_BROWSE_ID)
                            && !isKeptBrowsePage(hiddenPage, SUBSCRIPTIONS_BROWSE_ID)
                            && !(hiddenPage instanceof NavigationBar.SearchResultsPage)) {
                        transaction.patch_remove(hiddenPage);
                        hiddenPages.remove(i--);
                    }
                }
                transaction.patch_runOnCommit(DisableAutoFeedRefreshPatch::stopInlinePlayback);
                action = "Hiding the previous page under the page";
            } else if (!hiddenPages.isEmpty()) {
                // Replacing the page would also remove the hidden pages.
                if (shownPageAdded) {
                    transaction.patch_remove(shownPage);
                }
                transaction.patch_add(containerId, page, tag);
                action = "Replacing the page above the hidden pages";
            } else {
                transaction.patch_replace(containerId, page, tag);
                hiddenPages.clear();
                action = "Replacing the page";
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showPageOfEntry failure", ex);
            // Replacing removes every other page, so the page is shown as usual.
            pageShown = page;
            transaction.patch_replace(containerId, page, tag);
            hiddenPages.clear();
            action = "Replacing the page after a failure";
        }

        // Every page change checks the rows, also when no page is hidden or shown again.
        final Object pageOfRows = pageShown;
        transaction.patch_runOnCommit(() -> showToolbarRows(pageOfRows));

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && (hadHiddenPages || !hiddenPages.isEmpty())) {
            Object pageShownOnCommit = pageShown;
            transaction.patch_runOnCommit(() -> moveHiddenPagesAfterShownPage(containerId, pageShownOnCommit));
        }

        if (Logger.isDebugEnabled()) {
            Object pageShownFinal = pageShown;
            String actionFinal = action;
            final int hiddenCount = hiddenPages.size();
            Logger.printDebug(() -> actionFinal + " (" + (paneNavigator ? "pane" : "fragment") + " navigator): "
                    + getPageName(pageShownFinal) + ", previous page: " + getPageName(shownPage)
                    + ", hidden pages: " + hiddenCount + ", entry: " + (entry != null)
                    + ", back stack: " + (backStack == null ? "none" : backStack.size()));
            // The time until the transaction is executed tells if showing the page is slow.
            final long startTime = SystemClock.uptimeMillis();
            transaction.patch_runOnCommit(() -> Logger.printDebug(() -> "Page transaction executed after: "
                    + (SystemClock.uptimeMillis() - startTime) + "ms"));
        }

        shownPageRef = new WeakReference<>(pageShown);
        shownPageEntryRef = new WeakReference<>(entry);
        return pageShown;
    }

    /**
     * Before Android 11, a view gives the window insets to its children in order, and stops at the first child
     * that consumes them, also if that child is hidden. A hidden page is before the page opened from it in the
     * container of the pages and takes the insets, so the page shown gets no room for the status bar, and its
     * search bar is behind the status bar (<a href="https://github.com/MorpheApp/morphe-patches/issues/6086">issue 6086</a>).
     * The hidden pages are moved after the page shown, which then gets the insets first, as when it is the only page.
     * <p>
     * The hidden pages then get the insets that the page shown leaves, so the insets are applied again
     * also when a hidden page is shown again.
     */
    private static void moveHiddenPagesAfterShownPage(int containerId, Object pageShown) {
        try {
            ViewGroup container = getPageContainer(pageShown, containerId);
            for (HiddenPage hidden : hiddenPages) {
                if (!(hidden.pageRef.get() instanceof PaneFragment paneFragment)) {
                    continue;
                }
                ViewGroup parent = getPageContainer(paneFragment, containerId);
                if (parent != null) {
                    paneFragment.patch_getView().bringToFront();
                    container = parent;
                }
            }
            if (container != null) {
                container.requestApplyInsets();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "moveHiddenPagesAfterShownPage failure", ex);
        }
    }

    /**
     * @return The container of the pages that holds the view of the page, or null if the page is not in it.
     */
    @Nullable
    private static ViewGroup getPageContainer(@Nullable Object page, int containerId) {
        if (page instanceof PaneFragment paneFragment) {
            View view = paneFragment.patch_getView();
            if (view != null && view.getParent() instanceof ViewGroup parent && parent.getId() == containerId) {
                return parent;
            }
        }
        return null;
    }

    /**
     * @return If the page shows the content of the user, such as the 'You' tab, the watch history and the playlists,
     * and not a feed, a channel or the Shorts player.
     */
    private static boolean isUserContentPage(@Nullable Object page) {
        if (!(page instanceof NavigationBar.BrowsePage browsePage)) {
            return false;
        }
        String browseId = browsePage.patch_getBrowseId();
        return browseId != null && !browseId.equals(HOME_BROWSE_ID) && !browseId.equals(SUBSCRIPTIONS_BROWSE_ID)
                && (browseId.startsWith("FE") || browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX));
    }

    private static boolean isKeptBrowsePage(Object page, String browseId) {
        return page instanceof NavigationBar.BrowsePage browsePage && browseId.equals(browsePage.patch_getBrowseId());
    }

    /**
     * @return The browse id of the page, or its class name.
     */
    private static String getPageName(@Nullable Object page) {
        if (page == null) {
            return "none";
        }
        if (page instanceof NavigationBar.BrowsePage browsePage) {
            String browseId = browsePage.patch_getBrowseId();
            if (browseId != null) {
                return browseId;
            }
        }
        return page.getClass().getSimpleName();
    }

    /**
     * Injection point.
     * <p>
     * When the app comes back from the background, the hidden pages start again with the page shown.
     * A hidden page that told the app it is the current page would take the place of the page shown,
     * and for example the back button of the search would no longer work.
     *
     * @param original Whether the page does not tell the app that it is the current page.
     */
    public static boolean skipCurrentPageListeners(boolean original, Object page) {
        if (original) {
            return true;
        }
        for (HiddenPage hidden : hiddenPages) {
            if (hidden.pageRef.get() == page) {
                Logger.printDebug(() -> "Hidden page is not the current page: " + getPageName(page));
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * Without the refresh, the Home button only scrolls the feed to the top.
     */
    public static boolean refreshFeedWithHomeButton(boolean original) {
        return original && !Settings.DISABLE_HOME_BUTTON_FEED_REFRESH.get();
    }
}
