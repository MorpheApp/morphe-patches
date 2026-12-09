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
        int patch_albumShuffleCurrent();
        List<?> patch_albumShuffleItems();
        long patch_albumShuffleItemId(Object item);
        String patch_albumShuffleVideoId(Object item);
        void patch_albumShuffleMove(int from, int to);
        void patch_albumShuffleNotifyMove(Object item, Object predecessor);
    }

    private static final int SHUFFLE_OFF = 0;
    private static final int SHUFFLE_ALL = 1;
    private static final int RESPONSE_HISTORY_LIMIT = 16;
    private static final int SETTLE_MILLISECONDS = 400;
    private static final int MAX_RETRIES = 2;
    private static final Map<String, String> playlists = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final AtomicInteger clicks = new AtomicInteger();
    private static volatile QueueAccess queue;

    // Accessed only by the native queue executor.
    private static String album;
    private static QueueAccess owner;
    private static final Set<Long> started = new HashSet<>();
    private static List<Long> unshuffled;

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
            Snapshot state = snapshot(access, video);
            if (state != null && inAlbum(access, video, state.order)) {
                started.add(state.current);
            }
        });
    }

    public static void onShuffleClick() {
        if (!Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
            return;
        }
        int state = RememberShuffleStatePatch.albumShuffleOrdinal();
        if (state != SHUFFLE_OFF && state != SHUFFLE_ALL) {
            return;
        }
        int ticket = clicks.incrementAndGet();
        QueueAccess access = queue;
        String video = VideoInformation.getVideoId();
        runOnQueue(access, () -> {
            Snapshot before = snapshot(access, video);
            if (before == null || !inAlbum(access, video, before.order)) {
                return;
            }
            if (state == SHUFFLE_OFF) {
                if (!started.isEmpty()) {
                    afterShuffle(access, before, video, ticket, SHUFFLE_ALL, MAX_RETRIES);
                }
            } else if (unshuffled != null) {
                afterShuffle(access, before, video, ticket, SHUFFLE_OFF, MAX_RETRIES);
            }
        });
    }

    private static void afterShuffle(QueueAccess access, Snapshot before, String video,
                                     int ticket, int target, int retries) {
        Utils.runOnMainThreadDelayed(() -> {
            if (ticket != clicks.get() || access != queue || !Settings.SHUFFLE_UNPLAYED_ALBUMS.get()) {
                return;
            }
            if (RememberShuffleStatePatch.albumShuffleOrdinal() != target) {
                if (retries > 0) {
                    afterShuffle(access, before, video, ticket, target, retries - 1);
                }
                return;
            }
            runOnQueue(access, () -> {
                Snapshot after = snapshot(access, video);
                if (ticket != clicks.get() || after == null || before.current != after.current ||
                        !AlbumShuffleOrder.sameItems(before.order, after.order) ||
                        !inAlbum(access, video, after.order)) {
                    return;
                }
                if (target == SHUFFLE_ALL) {
                    unshuffled = before.order;
                    reorder(access, after, AlbumShuffleOrder.excludeStarted(before.order, after.order,
                            after.current, started), video);
                } else {
                    List<Long> original = unshuffled;
                    unshuffled = null;
                    if (original != null && AlbumShuffleOrder.sameItems(original, after.order)) {
                        reorder(access, after, original, video);
                    }
                }
            });
        }, SETTLE_MILLISECONDS);
    }

    private static boolean inAlbum(QueueAccess access, String video, List<Long> order) {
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

    private static void reorder(QueueAccess access, Snapshot state, List<Long> desired, String video) {
        for (int i = 0; i < state.order.size() * 2; i++) {
            Snapshot actual = snapshot(access, video);
            if (actual == null || actual.current != state.current ||
                    !AlbumShuffleOrder.sameItems(actual.order, desired)) {
                return;
            }
            int[] move = AlbumShuffleOrder.nextMove(actual.order, desired, actual.current);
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

    private static Snapshot snapshot(QueueAccess access, String video) {
        if (!access.patch_albumShuffleLocal() || video == null) {
            return null;
        }
        List<?> items = access.patch_albumShuffleItems();
        int index = access.patch_albumShuffleCurrent();
        if (index < 0 || index >= items.size() || !video.equals(access.patch_albumShuffleVideoId(items.get(index)))) {
            return null;
        }
        List<Long> order = new ArrayList<>(items.size());
        for (Object item : items) {
            order.add(access.patch_albumShuffleItemId(item));
        }
        return new Snapshot(order.get(index), order);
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

    private static final class Snapshot {
        final long current;
        final List<Long> order;

        Snapshot(long current, List<Long> order) {
            this.current = current;
            this.order = order;
        }
    }
}
