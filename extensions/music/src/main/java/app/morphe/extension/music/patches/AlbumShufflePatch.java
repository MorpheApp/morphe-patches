/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.album.PlayAlbumSongsPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class AlbumShufflePatch {
    public interface QueueAccess {
        Executor patch_albumShuffleExecutor();
        boolean patch_albumShuffleLocal();
        List<?> patch_albumShuffleItems();
        String patch_albumShuffleVideoId(Object item);
        void patch_albumShuffleMove(int from, int to);
        void patch_albumShuffleNotifyMove(Object item, Object predecessor);
    }

    private static final int SHUFFLE_OFF = 0;
    private static final int SHUFFLE_ALL = 1;
    private static final int RESPONSE_HISTORY_LIMIT = 16;
    private static final int QUEUE_POLL_MILLISECONDS = 250;
    private static final int MAX_QUEUE_POLLS = 20;
    private static final Map<String, String> playlists = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final AtomicInteger clicks = new AtomicInteger();
    private static volatile QueueAccess queue;

    // Accessed only by the native queue executor.
    private static String album;
    private static QueueAccess owner;
    private static final Set<String> started = new HashSet<>();
    private static List<String> unshuffled;

    private AlbumShufflePatch() {}

    public static void setQueue(QueueAccess value) {
        queue = value;
    }

    public static void onPlaylist(String videoId, String playlistId, int index) {
        if (!Settings.SHUFFLE_UNPLAYED_ALBUMS.get() || videoId == null) {
            return;
        }
        synchronized (playlists) {
            playlists.remove(videoId);
            playlists.put(videoId, playlistId);
            if (playlists.size() > RESPONSE_HISTORY_LIMIT) {
                playlists.remove(playlists.keySet().iterator().next());
            }
        }
    }

    public static void onPlaybackTime(long milliseconds) {
        if (milliseconds <= 0 || !Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
            return;
        }
        QueueAccess access = queue;
        String video = VideoInformation.getVideoId();
        runOnQueue(access, () -> {
            List<String> order = readOrder(access, video);
            if (order != null && inAlbum(access, video, order)) {
                started.add(video);
            }
        });
    }

    public static void onShuffleClick() {
        if (!Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
            return;
        }
        try {
            captureShuffleClick();
        } catch (Exception ex) {
            Logger.printException(() -> "onShuffleClick failure", ex);
        }
    }

    private static void captureShuffleClick() {
        int state = RememberShuffleStatePatch.albumShuffleOrdinal();
        if (state != SHUFFLE_OFF && state != SHUFFLE_ALL) {
            return;
        }
        int ticket = clicks.incrementAndGet();
        QueueAccess access = queue;
        String video = VideoInformation.getVideoId();
        if (access == null) {
            return;
        }
        // The native click can replace the queue before the queued callback runs.
        List<String> before = readOrder(access, video);
        if (before == null) {
            return;
        }
        runOnQueue(access, () -> {
            if (ticket != clicks.get() || !inAlbum(access, video, before)) {
                return;
            }
            if (state == SHUFFLE_OFF) {
                if (!started.isEmpty()) {
                    awaitQueueChange(access, before, video, ticket, SHUFFLE_ALL,
                            new HashSet<>(started), MAX_QUEUE_POLLS);
                }
            } else if (unshuffled != null) {
                awaitQueueChange(access, before, video, ticket, SHUFFLE_OFF,
                        Collections.emptySet(), MAX_QUEUE_POLLS);
            }
        });
    }

    private static void awaitQueueChange(QueueAccess access, List<String> before, String video,
                                         int ticket, int target, Set<String> heard, int remainingPolls) {
        Utils.runOnMainThreadDelayed(() -> {
            if (ticket != clicks.get() || access != queue || !video.equals(VideoInformation.getVideoId()) ||
                    !Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                return;
            }
            boolean stateChanged = RememberShuffleStatePatch.albumShuffleOrdinal() == target;
            runOnQueue(access, () -> {
                if (ticket != clicks.get() || !video.equals(VideoInformation.getVideoId()) ||
                        owner != access || album == null || !album.equals(playlists.get(video))) {
                    return;
                }
                List<String> after = stateChanged ? readOrder(access, video) : null;
                // Server shuffle can update the button before returning the new order.
                if (AlbumShuffleOrder.awaitingReplacement(before, after, remainingPolls > 1)) {
                    if (remainingPolls > 1) {
                        awaitQueueChange(access, before, video, ticket, target, heard, remainingPolls - 1);
                    }
                    return;
                }
                if (target == SHUFFLE_ALL) {
                    unshuffled = before;
                    reorder(access, AlbumShuffleOrder.excludeStarted(before, after, video, heard), video);
                } else {
                    List<String> original = unshuffled;
                    unshuffled = null;
                    if (original != null && AlbumShuffleOrder.sameItems(original, after)) {
                        reorder(access, original, video);
                    }
                }
            });
        }, QUEUE_POLL_MILLISECONDS);
    }

    private static boolean inAlbum(QueueAccess access, String video, List<String> order) {
        String playlist = playlists.get(video);
        if (access != owner || playlist == null || !playlist.equals(album)) {
            started.clear();
            unshuffled = null;
            album = playlist;
            owner = access;
        }
        started.retainAll(order);
        return playlist != null && playlist.startsWith(PlayAlbumSongsPatch.YOUTUBE_MUSIC_ALBUM_PREFIX);
    }

    private static void reorder(QueueAccess access, List<String> desired, String video) {
        for (int i = 0; i < desired.size() * 2; i++) {
            List<String> actual = readOrder(access, video);
            if (actual == null || !AlbumShuffleOrder.sameItems(actual, desired)) {
                return;
            }
            int[] move = AlbumShuffleOrder.nextMove(actual, desired, video);
            if (move == null) {
                return;
            }
            access.patch_albumShuffleMove(move[0], move[1]);
            List<?> moved = access.patch_albumShuffleItems();
            if (moved.size() != desired.size()) {
                return;
            }
            access.patch_albumShuffleNotifyMove(moved.get(move[1]), move[1] == 0 ? null : moved.get(move[1] - 1));
        }
    }

    private static List<String> readOrder(QueueAccess access, String video) {
        if (video == null || !video.equals(VideoInformation.getVideoId()) || !access.patch_albumShuffleLocal()) {
            return null;
        }
        List<?> items = access.patch_albumShuffleItems();
        // The native shuffle can rebuild the queue entries. Video IDs identify the
        // same album tracks across that rebuild, unlike the occurrence IDs.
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

    private static void runOnQueue(QueueAccess access, Runnable action) {
        if (access == null) {
            return;
        }
        try {
            access.patch_albumShuffleExecutor().execute(() -> {
                if (access == queue && Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                    try {
                        action.run();
                    } catch (Exception ex) {
                        Logger.printException(() -> "Album shuffle queue action failed", ex);
                    }
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "Album shuffle queue executor unavailable", ex);
        }
    }
}
