/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.subscriptions.SubscriptionsFeed.Entry;

/**
 * The rows the app requests for the open page, sent as the continuation of the request. The server does not have it.
 *
 * @param time Time of the last entry that is shown, only of {@link Type#NEXT}.
 * @param id   Id of the last entry that is shown, only of {@link Type#NEXT}.
 */
record RowsRequest(Type type, FeedFilter filter, long time, String id) {

    enum Type {
        /**
         * The filter was selected in the filter bar.
         */
        FILTER,
        /**
         * The page was pulled down, or has new entries.
         */
        REFRESH,
        /**
         * The end of the page comes closer.
         */
        NEXT
    }

    private static final String PREFIX = "morphe_subscriptions";
    private static final String SEPARATOR = ":";

    static RowsRequest filter(FeedFilter filter) {
        return new RowsRequest(Type.FILTER, filter, 0, "");
    }

    static RowsRequest refresh(FeedFilter filter) {
        return new RowsRequest(Type.REFRESH, filter, 0, "");
    }

    /**
     * @param rows The last rows of the page.
     */
    static RowsRequest next(FeedFilter filter, List<Entry> rows, long now) {
        if (rows.isEmpty()) return new RowsRequest(Type.NEXT, filter, now, "");

        FeedItem lastItem = rows.get(rows.size() - 1).item();
        return new RowsRequest(Type.NEXT, filter, lastItem.time(), lastItem.id());
    }

    String toContinuation() {
        return String.join(SEPARATOR, PREFIX, type.name(), filter.name(), Long.toString(time), id);
    }

    /**
     * @return The request, or null if the continuation is one of the server.
     */
    @Nullable
    static RowsRequest fromContinuation(@Nullable String continuation) {
        if (continuation == null || !continuation.startsWith(PREFIX + SEPARATOR)) return null;

        String[] parts = continuation.split(SEPARATOR, 5);
        return new RowsRequest(Type.valueOf(parts[1]), FeedFilter.valueOf(parts[2]), Long.parseLong(parts[3]), parts[4]);
    }

    /**
     * @param entries All entries of the filter.
     * @return The requested entries, also if there are new entries or the last entry that is shown is gone.
     */
    List<Entry> select(List<Entry> entries) {
        if (type != Type.NEXT) return entries;

        final int count = entries.size();
        for (int i = 0; i < count; i++) {
            if (entries.get(i).item().id().equals(id)) return entries.subList(i + 1, count);
        }
        for (int i = 0; i < count; i++) {
            if (entries.get(i).item().time() < time) return entries.subList(i, count);
        }
        return List.of();
    }
}
