/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

/**
 * Decides if a feed card is a regular video. Anything not known to be a video is not one,
 * so a card type that YouTube adds later is never hidden by mistake.
 * <p>
 * No Android imports, so this can be unit tested.
 */
public final class FeedVideoRules {

    /**
     * {@code LockupViewModel.contentType} of a regular video, read from a real Home feed.
     * Mixes and playlists have other values (a mix card was seen as 2).
     */
    static final int LOCKUP_CONTENT_TYPE_VIDEO = 1;

    /**
     * {@code VideoWithContextData.collectionStack} of a regular video.
     * Playlists and mixes draw a stack of thumbnails and have a non zero value.
     */
    static final int NO_COLLECTION_STACK = 0;

    /**
     * @param contentType {@code LockupViewModel.contentType}. Zero if the field is missing.
     * @return If the card layout item is a regular video.
     */
    public static boolean isVideoLockup(int contentType) {
        return contentType == LOCKUP_CONTENT_TYPE_VIDEO;
    }

    /**
     * @param collectionStack {@code VideoWithContextData.collectionStack}.
     * @return If the classic layout item is a regular video.
     */
    public static boolean isVideoWithContext(int collectionStack) {
        return collectionStack == NO_COLLECTION_STACK;
    }

    private FeedVideoRules() {
    }
}
