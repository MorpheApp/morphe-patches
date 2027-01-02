/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

/**
 * A video, or an album, EP or single, shown in the feed.
 */
interface FeedItem {

    /**
     * @return Id of the video, or of the playlist with the songs of the release.
     */
    String id();

    String title();

    /**
     * @return When it was published, in milliseconds since 1970, or zero if this is not known yet.
     */
    long time();

    record Video(String id, String title, long time) implements FeedItem {

        String thumbnailUrl() {
            return "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";
        }
    }

    /**
     * @param id       Id of the playlist with the songs.
     * @param browseId Id of the page of the release.
     * @param year     Year shown by the server, or zero if there is none.
     */
    record Release(String id, String browseId, String title, Type type, int year, String thumbnailUrl,
                   long time) implements FeedItem {

        enum Type {
            ALBUM("album_label"),
            EP("ep_label"),
            SINGLE("single_label");

            /**
             * Name of the app string.
             */
            final String labelName;

            Type(String labelName) {
                this.labelName = labelName;
            }
        }

        Release withTime(long newTime) {
            return new Release(id, browseId, title, type, year, thumbnailUrl, newTime);
        }
    }
}
