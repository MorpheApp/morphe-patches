/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6166
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.album.PlayAlbumSongsPatch.YOUTUBE_MUSIC_ALBUM_PREFIX;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * When shuffle is turned on during an album, keeps the tracks that already started before the
 * current track, and keeps the order of the native shuffle for the rest. Turning shuffle off
 * again restores the order from before the shuffle.
 */
@SuppressWarnings("unused")
public final class AlbumShufflePatch {

    /**
     * Implemented by the queue manager during patching.
     */
    public interface QueueAccess {
        /**
         * @return The executor the queue manager changes the queue on.
         */
        Executor patch_albumShuffleExecutor();

        /**
         * @return If the queue plays on this device, and not on a Cast device.
         */
        boolean patch_albumShuffleIsLocal();

        /**
         * @return The items of the main queue.
         */
        List<?> patch_albumShuffleItems();

        @Nullable
        String patch_albumShuffleVideoId(Object item);

        /**
         * Moves an item of the main queue.
         */
        void patch_albumShuffleMove(int from, int to);

        /**
         * Tells the native queue the new predecessor of a moved item.
         */
        void patch_albumShuffleNotifyMove(Object item, @Nullable Object predecessor);
    }

    /** Ordinals of the app's shuffle state enum. */
    private static final int SHUFFLE_OFF_ORDINAL = 0;
    private static final int SHUFFLE_ALL_ORDINAL = 1;

    /** The app loads the player responses of the next tracks before they play. */
    private static final int PLAYLIST_HISTORY_SIZE = 16;

    /** The new order can arrive from the server after the shuffle state changes. */
    private static final long QUEUE_POLL_MILLISECONDS = 250;
    private static final int MAX_QUEUE_POLLS = 20;

    /** Video ID to the playlist ID of its player response. */
    private static final Map<String, String> playlists = Collections.synchronizedMap(
            new LinkedHashMap<>(PLAYLIST_HISTORY_SIZE, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > PLAYLIST_HISTORY_SIZE;
                }
            });

    /** Counts shuffle state changes, so a pending reorder stops when the state changes again. */
    private static final AtomicInteger shuffleChanges = new AtomicInteger();

    @Nullable
    private static volatile QueueAccess queue;

    /** The last video checked by {@link #onPlaybackTime(long)}. */
    @Nullable
    private static volatile String lastStartedVideo;

    /** The queue order before the shuffle button was clicked. Only used on the main thread. */
    @Nullable
    private static List<String> orderBeforeClick;

    // Only used on the queue executor.
    @Nullable
    private static String album;
    @Nullable
    private static QueueAccess albumQueue;
    private static final Set<String> startedTracks = new HashSet<>();
    @Nullable
    private static List<String> unshuffledOrder;

    private AlbumShufflePatch() {
    }

    /**
     * Injection point.
     */
    public static void setQueue(QueueAccess access) {
        queue = access;
    }

    /**
     * Injection point.
     */
    public static void onPlaylistLoaded(@Nullable String videoId, @Nullable String playlistId, int index) {
        try {
            if (videoId != null && Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                playlists.put(videoId, playlistId);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPlaylistLoaded failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onPlaybackTime(long milliseconds) {
        try {
            if (milliseconds <= 0 || !Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                return;
            }

            String video = VideoInformation.getVideoId();
            if (video.equals(lastStartedVideo)) {
                return;
            }
            lastStartedVideo = video;

            QueueAccess access = queue;
            runOnQueue(access, () -> {
                List<String> order = readOrder(access, video);
                if (order != null && isAlbum(access, video, order)) {
                    startedTracks.add(video);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onPlaybackTime failure", ex);
        }
    }

    /**
     * Injection point. Called before the shuffle button changes the shuffle state.
     */
    public static void onShuffleClick() {
        try {
            orderBeforeClick = null;
            if (!Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                return;
            }

            QueueAccess access = queue;
            if (access != null) {
                // The click can replace the queue before a task on the queue executor runs.
                orderBeforeClick = readOrder(access, VideoInformation.getVideoId());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onShuffleClick failure", ex);
        }
    }

    /**
     * Injection point. Called after the shuffle button changed the shuffle state.
     */
    public static void onShuffleStateChanged(Enum<?> state) {
        try {
            if (!Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                return;
            }

            List<String> before = orderBeforeClick;
            orderBeforeClick = null;
            final int change = shuffleChanges.incrementAndGet();
            final int ordinal = state.ordinal();
            QueueAccess access = queue;
            if (before == null || access == null
                    || (ordinal != SHUFFLE_OFF_ORDINAL && ordinal != SHUFFLE_ALL_ORDINAL)) {
                return;
            }

            String video = VideoInformation.getVideoId();
            runOnQueue(access, () -> {
                if (change != shuffleChanges.get() || !isAlbum(access, video, before)) {
                    return;
                }

                if (ordinal == SHUFFLE_ALL_ORDINAL) {
                    if (!startedTracks.isEmpty()) {
                        awaitNewOrder(access, video, change, before,
                                new HashSet<>(startedTracks), MAX_QUEUE_POLLS);
                    }
                } else if (unshuffledOrder != null) {
                    awaitNewOrder(access, video, change, before, null, MAX_QUEUE_POLLS);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onShuffleStateChanged failure", ex);
        }
    }

    /**
     * Waits for the queue to change from {@code before}, then reorders it.
     *
     * @param started The started tracks when shuffle was turned on, or null if it was turned off.
     */
    private static void awaitNewOrder(QueueAccess access, String video, int change, List<String> before,
                                      @Nullable Set<String> started, int remainingPolls) {
        Utils.runOnMainThreadDelayed(() -> {
            if (change != shuffleChanges.get() || !video.equals(VideoInformation.getVideoId())) {
                return;
            }

            runOnQueue(access, () -> {
                if (change != shuffleChanges.get() || access != albumQueue
                        || album == null || !album.equals(playlists.get(video))) {
                    return;
                }

                List<String> after = readOrder(access, video);
                final boolean canWait = remainingPolls > 1;
                if (AlbumShuffleOrder.awaitingReplacement(before, after, canWait)) {
                    if (canWait) {
                        awaitNewOrder(access, video, change, before, started, remainingPolls - 1);
                    }
                    return;
                }

                if (started != null) {
                    unshuffledOrder = before;
                    reorder(access, video, AlbumShuffleOrder.excludeStarted(before, after, video, started));
                } else {
                    List<String> original = unshuffledOrder;
                    unshuffledOrder = null;
                    if (original != null && AlbumShuffleOrder.sameItems(original, after)) {
                        reorder(access, video, original);
                    }
                }
            });
        }, QUEUE_POLL_MILLISECONDS);
    }

    /**
     * @return If the queue plays an album. Forgets the started tracks if the album or queue changed.
     */
    private static boolean isAlbum(QueueAccess access, String video, List<String> order) {
        String playlist = playlists.get(video);
        if (access != albumQueue || playlist == null || !playlist.equals(album)) {
            startedTracks.clear();
            unshuffledOrder = null;
            album = playlist;
            albumQueue = access;
        }
        startedTracks.retainAll(order);
        return playlist != null && playlist.startsWith(YOUTUBE_MUSIC_ALBUM_PREFIX);
    }

    private static void reorder(QueueAccess access, String video, List<String> desired) {
        // Each move puts at least one track in place.
        for (int i = 0, maxMoves = desired.size() * 2; i < maxMoves; i++) {
            List<String> actual = readOrder(access, video);
            if (actual == null || !AlbumShuffleOrder.sameItems(actual, desired)) {
                return;
            }

            int[] move = AlbumShuffleOrder.nextMove(actual, desired, video);
            if (move == null) {
                return;
            }

            final int to = move[1];
            access.patch_albumShuffleMove(move[0], to);
            List<?> items = access.patch_albumShuffleItems();
            access.patch_albumShuffleNotifyMove(items.get(to), to == 0 ? null : items.get(to - 1));
        }
    }

    /**
     * @return The video IDs of the main queue, or null if the queue plays elsewhere or does
     *         not have the current video. The native shuffle can create new queue items, so the
     *         video IDs identify the tracks.
     */
    @Nullable
    private static List<String> readOrder(QueueAccess access, String video) {
        if (!Objects.equals(video, VideoInformation.getVideoId()) || !access.patch_albumShuffleIsLocal()) {
            return null;
        }

        List<?> items = access.patch_albumShuffleItems();
        List<String> order = new ArrayList<>(items.size());
        for (Object item : items) {
            String id = access.patch_albumShuffleVideoId(item);
            if (id == null) {
                return null;
            }
            order.add(id);
        }
        return order.contains(video) ? order : null;
    }

    private static void runOnQueue(@Nullable QueueAccess access, Runnable action) {
        if (access == null) {
            return;
        }

        access.patch_albumShuffleExecutor().execute(() -> {
            try {
                if (access == queue && Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                    action.run();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "runOnQueue failure", ex);
            }
        });
    }
}
