/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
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
         * @return The back stack entries of the pages. The last entry is the page being shown.
         */
        List<?> patch_getBackStack();
    }

    /**
     * Fragment of a page.
     */
    public interface PaneFragment {
        /**
         * Tells the app that the page is shown again, as the page does when it starts.
         */
        void patch_onShown();
    }

    /**
     * Page of the Shorts player.
     */
    public interface ShortsPaneFragment {
    }

    private static final long DELAY_MILLIS = TimeUnit.DAYS.toMillis(365);

    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";

    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions";

    private static final String HISTORY_BROWSE_ID = "FEhistory";

    /**
     * Last page shown by the navigation, and its back stack entry.
     */
    private static WeakReference<Object> shownPageRef = new WeakReference<>(null);
    private static WeakReference<Object> shownPageEntryRef = new WeakReference<>(null);

    /**
     * Watch history hidden under the Shorts player, and its back stack entry.
     */
    private static WeakReference<Object> hiddenPageRef = new WeakReference<>(null);
    private static WeakReference<Object> hiddenPageEntryRef = new WeakReference<>(null);

    /**
     * Injection point.
     *
     * @param page Browse fragment of the feed. Only the Home and Subscriptions feeds and the watch history
     *             keep their content, other pages are loaded again as usual.
     */
    public static long getFeedExpirationTime(long time, Object page) {
        if (Settings.DISABLE_AUTO_FEED_REFRESH.get() && page instanceof NavigationBar.BrowsePage browsePage) {
            String browseId = browsePage.patch_getBrowseId();
            if (HOME_BROWSE_ID.equals(browseId) || SUBSCRIPTIONS_BROWSE_ID.equals(browseId)
                    || HISTORY_BROWSE_ID.equals(browseId)) {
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
     * Injection point. Replaces the transaction call of the fragment navigator
     * that shows a page in place of the current page.
     *
     * @return The page shown.
     */
    public static Object showPage(Object transactionObject, int containerId, Object page,
                                  @Nullable String tag, Object navigator) {
        Object entry = null;
        if (Settings.DISABLE_AUTO_FEED_REFRESH.get()) {
            try {
                List<?> backStack = ((FragmentNavigator) navigator).patch_getBackStack();
                if (!backStack.isEmpty()) {
                    entry = backStack.get(backStack.size() - 1);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "showPage failure", ex);
            }
        }

        return showPageOfEntry((FragmentTransaction) transactionObject, containerId, page, tag, entry, false);
    }

    /**
     * Injection point. Called at the start of the methods that call {@link #showPane(Object, int, Object, String)}.
     *
     * @param entry Descriptor of the page in the back stack of the pane navigator.
     */
    public static void setPaneEntry(Object entry) {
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
        return showPageOfEntry((FragmentTransaction) transactionObject, containerId, page, tag, entry, true);
    }

    /**
     * A page is rebuilt when it is shown again, and the watch history is also loaded again.
     * The Shorts player is instead shown over the watch history, that is only hidden,
     * and going back shows the same watch history again.
     *
     * @param entry         Back stack entry of the page, that tells when the page hidden under
     *                      the Shorts player is shown again.
     * @param paneNavigator If the pane navigator shows the page, otherwise the fragment navigator.
     * @return The page shown.
     */
    private static Object showPageOfEntry(FragmentTransaction transaction, int containerId, Object page,
                                          @Nullable String tag, @Nullable Object entry, boolean paneNavigator) {
        if (!Settings.DISABLE_AUTO_FEED_REFRESH.get()) {
            transaction.patch_replace(containerId, page, tag);
            return page;
        }

        Object hiddenPage = hiddenPageRef.get();
        Object hiddenPageEntry = hiddenPageEntryRef.get();
        hiddenPageRef = new WeakReference<>(null);
        hiddenPageEntryRef = new WeakReference<>(null);
        Object shownPage = shownPageRef.get();
        boolean showHiddenPage = false;
        boolean hideShownPage = false;
        try {
            // The fragment manager check skips pages of an activity that was recreated.
            showHiddenPage = entry != null && hiddenPage != null && entry == hiddenPageEntry
                    && transaction.patch_isAddedToManager(hiddenPage);
            hideShownPage = !showHiddenPage && entry != null && page instanceof ShortsPaneFragment
                    && shownPage instanceof NavigationBar.BrowsePage browsePage
                    && HISTORY_BROWSE_ID.equals(browsePage.patch_getBrowseId())
                    && transaction.patch_isAddedToManager(shownPage);
        } catch (Exception ex) {
            Logger.printException(() -> "showPageOfEntry failure", ex);
        }

        final String action;
        if (showHiddenPage) {
            // Replacing with a page that is already added keeps it, and removes the Shorts player.
            page = hiddenPage;
            transaction.patch_replace(containerId, page, tag);
            transaction.patch_show(page);
            transaction.patch_runOnCommit(((PaneFragment) page)::patch_onShown);
            action = "Showing the hidden page again";
        } else if (hideShownPage) {
            transaction.patch_hide(shownPage);
            transaction.patch_add(containerId, page, tag);
            hiddenPageRef = new WeakReference<>(shownPage);
            hiddenPageEntryRef = shownPageEntryRef;
            action = "Hiding the watch history under the Shorts player";
        } else {
            transaction.patch_replace(containerId, page, tag);
            action = "Replacing the page";
        }

        if (Logger.isDebugEnabled()) {
            final Object shownPageFinal = page;
            Logger.printDebug(() -> action + " (" + (paneNavigator ? "pane" : "fragment") + " navigator): "
                    + getPageName(shownPageFinal) + ", previous page: " + getPageName(shownPage)
                    + ", hidden page: " + getPageName(hiddenPage) + ", entry: " + (entry != null));
            // The time until the transaction is executed tells if showing the page is slow.
            final long startTime = SystemClock.uptimeMillis();
            transaction.patch_runOnCommit(() -> Logger.printDebug(() -> "Page transaction executed after: "
                    + (SystemClock.uptimeMillis() - startTime) + "ms"));
        }

        shownPageRef = new WeakReference<>(page);
        shownPageEntryRef = new WeakReference<>(entry);
        return page;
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
     * Without the refresh, the Home button only scrolls the feed to the top.
     */
    public static boolean refreshFeedWithHomeButton(boolean original) {
        return original && !Settings.DISABLE_HOME_BUTTON_FEED_REFRESH.get();
    }
}
