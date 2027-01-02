/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.common.util.concurrent.ListenableFuture;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

import app.morphe.extension.music.patches.subscriptions.SubscriptionsFeed.Entry;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.BrowseClient;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Page with everything the subscribed artists and channels published, the newest first.
 * The app opens the page like any other page, and the extension answers the request of it.
 */
@SuppressWarnings("unused")
public final class SubscriptionsFeedPatch {

    /**
     * Added to the class that reads the rows for a list of the app.
     */
    public interface RowsReader {
        /**
         * Does the same as pulling down the list.
         */
        void patch_refreshList();
    }

    private static final class PageFuture extends CompletableFuture<BrowseClient.Response>
            implements ListenableFuture<BrowseClient.Response> {
        @Override
        public void addListener(@NonNull Runnable listener, @NonNull Executor executor) {
            whenComplete((response, ex) -> executor.execute(listener));
        }
    }

    /**
     * Browse id of the page, which the server does not have.
     */
    public static final String BROWSE_ID = "FEmusic_morphe_subscriptions";

    /**
     * Name of the string with the title of the page.
     */
    public static final String TITLE_STRING_NAME = "morphe_change_start_page_entry_subscriptions";

    private static final boolean BUTTON_SHOWN = Settings.SHOW_NAVIGATION_BAR_SUBSCRIPTIONS_BUTTON.get()
            && !Settings.HIDE_NAVIGATION_BAR.get();

    /**
     * Kept until the app is closed.
     */
    private static volatile FeedFilter selectedFilter = FeedFilter.RELEASES;

    /**
     * The list of the page that was opened last, known when it requested its next rows.
     */
    private static volatile WeakReference<RowsReader> openList = new WeakReference<>(null);

    /**
     * Ids of the first entries in the list of the page that was opened last.
     */
    private static volatile List<String> firstShownIds = Collections.emptyList();

    /**
     * If the list is refreshed to show new entries, which are loaded already. Only used on the main thread.
     */
    private static boolean showingNewEntries;

    private SubscriptionsFeedPatch() {
    }

    /**
     * Injection point.
     *
     * @return The response of the page, or null if the app must send the request.
     */
    @Nullable
    public static ListenableFuture<BrowseClient.Response> getPage(BrowseClient client, @Nullable String browseId) {
        try {
            if (!BROWSE_ID.equals(browseId)) {
                if (BUTTON_SHOWN) SubscriptionsFeed.updateIfOld(client);
                return null;
            }

            // The list of the new page is not known yet.
            openList = new WeakReference<>(null);
            PageFuture future = new PageFuture();
            Utils.runOnBackgroundThread(() -> {
                try {
                    final boolean complete = SubscriptionsFeed.load(client);
                    if (!complete) Utils.showToastLong(str("morphe_music_subscriptions_loading"));

                    FeedFilter filter = selectedFilter;
                    List<Entry> entries = getFirstEntries(filter);
                    future.complete(createResponse(SubscriptionsPage.create(filter, entries, complete).toByteArray()));
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not load the subscriptions page", ex);
                    // The app shows that the page could not be loaded, with a button to try again.
                    future.completeExceptionally(ex);
                }
            });
            return future;
        } catch (Exception ex) {
            Logger.printException(() -> "getPage failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     * Called for the requests of an open page, which the app sends in another way than the ones for a new page.
     *
     * @param rowsReader Reads the rows of the response.
     * @param callback   Shows the rows of the response.
     * @return If the request is for rows of the page, which the app must not send.
     */
    public static boolean loadRows(BrowseClient client, @Nullable String continuation,
                                   Object rowsReader, Object callback) {
        try {
            RowsRequest request = RowsRequest.fromContinuation(continuation);
            if (request == null) return false;

            // The app can also load rows in the background, without a list.
            if (rowsReader instanceof RowsReader list) openList = new WeakReference<>(list);
            if (request.type() == RowsRequest.Type.FILTER) {
                selectedFilter = request.filter();
            }
            final boolean update = request.type() == RowsRequest.Type.REFRESH && !showingNewEntries;
            Utils.runOnBackgroundThread(() -> {
                try {
                    if (update) SubscriptionsFeed.updateAndWait(client);

                    final boolean nextRows = request.type() == RowsRequest.Type.NEXT;
                    List<Entry> entries = nextRows
                            ? SubscriptionsFeed.getEntries(request.filter())
                            : getFirstEntries(request.filter());
                    BrowseClient.Response response = createResponse(
                            SubscriptionsPage.createRows(request, entries).toByteArray());
                    // The app changes the list on the thread that has the response.
                    Utils.runOnMainThread(() -> deliverRows(rowsReader, callback, response));

                    // The feed can be updated before the list is known.
                    if (nextRows && !SubscriptionsFeed.isUpdating()) showNewEntries();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not load the rows", ex);
                }
            });
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "loadRows failure", ex);
            return false;
        }
    }

    /**
     * @return All entries of the filter, of which the first ones are shown now.
     */
    private static List<Entry> getFirstEntries(FeedFilter filter) {
        List<Entry> entries = SubscriptionsFeed.getEntries(filter);
        firstShownIds = getFirstIds(entries);
        return entries;
    }

    /**
     * @return Ids of the rows that are always loaded, as the page requests the second ones at once.
     */
    private static List<String> getFirstIds(List<Entry> entries) {
        return entries.stream()
                .limit(2 * SubscriptionsPage.ROWS_PER_REQUEST)
                .map(entry -> entry.item().id())
                .collect(Collectors.toList());
    }

    static void feedUpdated() {
        NewEntriesDot.update();
        showNewEntries();
    }

    /**
     * Refreshes the open page if there are entries it does not show yet.
     */
    private static void showNewEntries() {
        RowsReader list = openList.get();
        if (list == null) return;

        List<String> firstIds = getFirstIds(SubscriptionsFeed.getEntries(selectedFilter));
        if (firstIds.equals(firstShownIds)) return;

        Utils.runOnMainThread(() -> {
            showingNewEntries = true;
            try {
                list.patch_refreshList();
            } finally {
                showingNewEntries = false;
            }
        });
    }

    private static void deliverRows(Object rowsReader, Object callback, BrowseClient.Response response) {
        throw new UnsupportedOperationException(); // Modified during patching.
    }

    /**
     * @param page Browse response.
     */
    private static BrowseClient.Response createResponse(byte[] page) {
        throw new UnsupportedOperationException(); // Modified during patching.
    }
}
