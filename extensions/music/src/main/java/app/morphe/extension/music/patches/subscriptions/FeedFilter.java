/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import app.morphe.extension.music.patches.subscriptions.FeedItem.Release;
import app.morphe.extension.music.patches.subscriptions.FeedItem.Video;

/**
 * What the page shows, selected in the filter bar at the top of it.
 */
public enum FeedFilter {
    ALL("morphe_music_subscriptions_filter_all"),
    RELEASES("morphe_music_subscriptions_filter_releases"),
    VIDEOS("morphe_videos");

    /**
     * Name of the string with the label of the filter.
     */
    final String labelName;

    FeedFilter(String labelName) {
        this.labelName = labelName;
    }

    boolean includes(FeedItem item) {
        return switch (this) {
            case ALL -> true;
            case RELEASES -> item instanceof Release;
            case VIDEOS -> item instanceof Video;
        };
    }
}
