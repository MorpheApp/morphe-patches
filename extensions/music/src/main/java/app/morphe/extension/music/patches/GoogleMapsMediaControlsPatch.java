/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import android.support.v4.media.MediaBrowserCompat;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * Gives the media controls of Google Maps something to play if YTM returns nothing for them.
 * YouTube's server only lets Premium accounts browse from Google Maps.
 * {@link AndroidAutoPatch} loads the items from Home instead.
 */
public final class GoogleMapsMediaControlsPatch {

    /** YTM uses the package name of Google Maps as its root media ID. */
    private static final String GOOGLE_MAPS_ROOT_ID = "com.google.android.apps.maps";

    /**
     * Google Maps shows up to nine playable items. It opens every folder it receives and
     * shows nothing until all of them have loaded, so it gets these items without folders.
     */
    static final int MAX_ITEMS = 9;

    /** YTM's startup tasks for the player, which wait until Home has loaded. */
    public interface PlayerStartup {
        void patch_startPlayer();
    }

    @Nullable
    private static volatile PlayerStartup playerStartup;

    private GoogleMapsMediaControlsPatch() {
    }

    /** Injection point. */
    public static void setPlayerStartup(PlayerStartup startup) {
        playerStartup = startup;
    }

    /**
     * Google Maps starts YTM without a screen. Starts the tasks that report the song and playback state now,
     * otherwise the media controls stay empty while music plays. Each task still runs only once.
     */
    static void onBrowseRequest(@Nullable String parentMediaId) {
        PlayerStartup startup = playerStartup;
        if (startup == null || !isPatchIncluded() || !GOOGLE_MAPS_ROOT_ID.equals(parentMediaId)) return;
        playerStartup = null;
        Logger.printDebug(() -> "Starting the player for Google Maps");
        startup.patch_startPlayer();
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return true if YTM has nothing to show in Google Maps. Keeps what YTM returns for Premium accounts.
     */
    static boolean needsItems(@Nullable String parentMediaId, @Nullable List<MediaBrowserCompat.MediaItem> ytmItems) {
        return isPatchIncluded()
                && GOOGLE_MAPS_ROOT_ID.equals(parentMediaId)
                && (ytmItems == null || ytmItems.isEmpty())
                // An empty list from the patch itself is the final answer.
                && !(ytmItems instanceof AndroidAutoPatch.PreparedItems);
    }
}
