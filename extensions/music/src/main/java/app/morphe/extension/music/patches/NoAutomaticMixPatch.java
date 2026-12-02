/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5712
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Keeps a single song from turning into a mix.
 *
 * <p>When only a song is chosen (tapped in search results or on the home page), the server answers
 * with a mix of that song and many similar songs, and the app puts all of them in the queue. The
 * autoplay setting does not apply, because it only controls the separate lane of autoplay songs.
 *
 * <p>This class keeps the chosen song in the queue and moves the rest of the mix to the autoplay
 * lane. With autoplay on, the mix still plays after the song. With autoplay off, it does not.
 * Mixes the user starts on purpose ('Start mix'), playlists and albums are not touched, because
 * those are started with a playlist.
 */
@SuppressWarnings("unused")
public final class NoAutomaticMixPatch {

    /**
     * Implemented by the playback start descriptor during patching.
     */
    public interface PlaybackStart {
        @Nullable
        String patch_getVideoId();

        @Nullable
        String patch_getPlaylistId();
    }

    /**
     * Implemented during patching by the songs the queue parsed from a server reply.
     */
    public interface ParsedSongs {
        List<Object> patch_getSongs();

        int patch_getCurrentIndex();
    }

    /**
     * Implemented by the playback queue during patching.
     */
    public interface Queue {
        int patch_getLaneSize(int lane);

        void patch_removeFromLane(int lane, int index, int count);

        void patch_addToLane(int lane, int index, Collection<?> songs);

        void patch_setAutoplayLaneHasMix(boolean hasMix);

        void patch_setEndless(boolean endless);
    }

    /**
     * Playlist ids of mixes and radios start with this.
     */
    private static final String MIX_PLAYLIST_ID_PREFIX = "RD";

    /**
     * Field of the song list of a reply that holds its playlist id.
     */
    private static final int SONG_LIST_PLAYLIST_ID_FIELD = 5;

    /**
     * Queue lane of the songs that autoplay adds. Lane 0 holds the songs that were chosen.
     */
    private static final int AUTOPLAY_LANE = 1;

    /**
     * The last watch reply that answers a playback of only a song.
     */
    private static volatile WeakReference<Object> singleSongReply = new WeakReference<>(null);

    /**
     * The queue is loading that reply.
     */
    private static boolean loadingSingleSongReply;

    /**
     * The mix of the reply being loaded was moved to the autoplay lane.
     */
    private static boolean mixMoved;

    /**
     * Injection point. Called with each watch reply and the playback start it answers.
     */
    public static void onWatchReply(@Nullable PlaybackStart playbackStart, @Nullable Object reply) {
        try {
            if (playbackStart == null || reply == null || !Settings.NO_AUTOMATIC_MIX.get()) return;

            if (!TextUtils.isEmpty(playbackStart.patch_getVideoId())
                    && TextUtils.isEmpty(playbackStart.patch_getPlaylistId())) {
                singleSongReply = new WeakReference<>(reply);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchReply failure", ex);
        }
    }

    /**
     * Injection point. Called when the queue starts loading a watch reply.
     */
    public static void onWatchReplyLoading(@Nullable Object reply) {
        loadingSingleSongReply = reply != null && reply == singleSongReply.get();
    }

    /**
     * Injection point. Called before the songs of the watch reply are put in the queue.
     *
     * @param songList    The song list of the reply.
     * @param parsedSongs The songs parsed from the song list.
     */
    public static void moveMixToAutoplay(Queue queue, MessageLite songList, ParsedSongs parsedSongs) {
        mixMoved = false;
        if (!loadingSingleSongReply) return;
        loadingSingleSongReply = false;

        try {
            String playlistId = new ProtoMessage(songList.toByteArray())
                    .stringField(SONG_LIST_PLAYLIST_ID_FIELD);
            if (!playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX)) return;

            // The chosen song comes first in its mix.
            List<Object> songs = parsedSongs.patch_getSongs();
            if (parsedSongs.patch_getCurrentIndex() > 0 || songs.size() < 2) return;

            List<Object> mix = songs.subList(1, songs.size());
            List<Object> autoplaySongs = new ArrayList<>(mix);
            mix.clear();

            final int oldAutoplaySongCount = queue.patch_getLaneSize(AUTOPLAY_LANE);
            if (oldAutoplaySongCount > 0) {
                queue.patch_removeFromLane(AUTOPLAY_LANE, 0, oldAutoplaySongCount);
            }
            queue.patch_addToLane(AUTOPLAY_LANE, 0, autoplaySongs);
            mixMoved = true;

            Logger.printDebug(() -> "Moved " + autoplaySongs.size() + " songs of " + playlistId + " to autoplay");
        } catch (Exception ex) {
            Logger.printException(() -> "moveMixToAutoplay failure", ex);
        }
    }

    /**
     * Injection point. Called when the songs of the watch reply are in the queue.
     */
    public static void onWatchReplyLoaded(Queue queue) {
        try {
            if (!mixMoved) return;
            mixMoved = false;

            // Mark the autoplay lane as holding the mix, like the app does when it adds autoplay
            // songs. The queue is the chosen song and autoplay, so it is not endless anymore.
            queue.patch_setAutoplayLaneHasMix(true);
            queue.patch_setEndless(false);
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchReplyLoaded failure", ex);
        }
    }
}
