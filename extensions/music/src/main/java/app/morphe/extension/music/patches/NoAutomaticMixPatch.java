/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5712
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
     * Playlist ids of mixes and radios start with this.
     */
    private static final String MIX_PLAYLIST_ID_PREFIX = "RD";

    /**
     * Field of the reply's song list that holds its playlist id.
     */
    private static final int PLAYLIST_ID_FIELD = 5;
    private static final int WIRE_TYPE_VARINT = 0;
    private static final int WIRE_TYPE_FIXED64 = 1;
    private static final int WIRE_TYPE_LENGTH_DELIMITED = 2;
    private static final int WIRE_TYPE_FIXED32 = 5;

    /**
     * The last watch reply that answers a playback of only a song.
     */
    private static volatile WeakReference<Object> singleSongReply = new WeakReference<>(null);

    /**
     * The queue is loading that reply.
     */
    private static volatile boolean loadingSingleSongReply;

    /**
     * The mix of the reply being loaded was moved to the autoplay lane.
     */
    private static volatile boolean mixMoved;

    private static volatile Method toByteArrayMethod;

    /**
     * Injection point. Called with each watch reply and the playback start it answers.
     *
     * @param playbackStart What was chosen: a song, and possibly the playlist it is part of.
     * @param reply         The server reply.
     */
    public static void onWatchReply(Object playbackStart, Object reply) {
        try {
            if (!Settings.NO_AUTOMATIC_MIX.get() || playbackStart == null || reply == null) return;

            // For example "PlaybackStartDescriptor:\n  VideoId:abc\n  PlaylistId:\n  Index:0\n ..."
            String description = playbackStart.toString();
            String videoId = readValue(description, "VideoId:");
            String playlistId = readValue(description, "PlaylistId:");

            if (!videoId.isEmpty() && playlistId.isEmpty()) {
                singleSongReply = new WeakReference<>(reply);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchReply failure", ex);
        }
    }

    /**
     * Injection point. Called when the queue starts loading a watch reply.
     */
    public static void onQueueLoad(Object reply) {
        loadingSingleSongReply = reply != null && reply == singleSongReply.get();
    }

    /**
     * Injection point. Called before the songs of a server reply are put in the queue.
     *
     * @param songList The song list of the reply.
     * @param parsed   The parsed songs: holds the list of songs and the index of the current song.
     * @return The songs taken off the list, which go to the autoplay lane, or null to load the
     * reply as it is.
     */
    public static List<Object> takeMix(Object songList, Object parsed) {
        try {
            if (!loadingSingleSongReply) return null;
            loadingSingleSongReply = false;

            String playlistId = getPlaylistId(toByteArray(songList));
            if (!playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX)) return null;

            List<Object> songs = null;
            Integer currentIndex = null;
            for (Field field : parsed.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);

                if (field.getType() == int.class) {
                    currentIndex = field.getInt(parsed);
                } else if (!field.getType().isPrimitive()) {
                    Object value = field.get(parsed);
                    if (value instanceof List) {
                        //noinspection unchecked
                        songs = (List<Object>) value;
                    }
                }
            }

            // The chosen song comes first in its mix.
            if (songs == null || currentIndex == null || currentIndex > 0 || songs.size() < 2) {
                return null;
            }

            List<Object> mix = songs.subList(1, songs.size());
            List<Object> autoplaySongs = new ArrayList<>(mix);
            mix.clear();

            final int movedCount = autoplaySongs.size();
            Logger.printDebug(() -> "Moved " + movedCount + " songs of " + playlistId + " to autoplay");
            mixMoved = true;
            return autoplaySongs;
        } catch (Exception ex) {
            Logger.printException(() -> "takeMix failure", ex);
            return null;
        }
    }

    /**
     * Injection point. Called when the songs of a server reply are in the queue.
     *
     * @return If the mix of the reply was moved to the autoplay lane, so the queue is to be marked
     * as having autoplay songs and as not endless.
     */
    public static boolean wasMixMoved() {
        boolean moved = mixMoved;
        mixMoved = false;
        return moved;
    }

    /**
     * Returns the text after the key, up to the end of its line, or an empty string.
     */
    private static String readValue(String text, String key) {
        int start = text.indexOf(key);
        if (start < 0) return "";
        start += key.length();

        int end = text.indexOf('\n', start);
        String value = (end < 0 ? text.substring(start) : text.substring(start, end)).trim();
        return value.equals("null") ? "" : value;
    }

    private static byte[] toByteArray(Object message) throws Exception {
        Method method = toByteArrayMethod;
        if (method == null || !method.getDeclaringClass().isInstance(message)) {
            method = message.getClass().getMethod("toByteArray");
            method.setAccessible(true);
            toByteArrayMethod = method;
        }
        return (byte[]) method.invoke(message);
    }

    /**
     * Returns the text of a top level field of a protobuf message, or an empty string.
     */
    private static String getPlaylistId(byte[] bytes) {
        int i = 0;
        while (i < bytes.length) {
            long tag = 0;
            int shift = 0;
            while (i < bytes.length) {
                int b = bytes[i++] & 0xff;
                tag |= (long) (b & 0x7f) << shift;
                shift += 7;
                if ((b & 0x80) == 0) break;
            }
            int field = (int) (tag >>> 3);
            int wireType = (int) (tag & 7);

            if (wireType == WIRE_TYPE_VARINT) {
                while (i < bytes.length && (bytes[i++] & 0x80) != 0) {
                    // Skip the value.
                }
            } else if (wireType == WIRE_TYPE_LENGTH_DELIMITED) {
                int length = 0;
                shift = 0;
                while (i < bytes.length) {
                    int b = bytes[i++] & 0xff;
                    length |= (b & 0x7f) << shift;
                    shift += 7;
                    if ((b & 0x80) == 0) break;
                }
                if (length < 0 || i + length > bytes.length) return "";
                if (field == PLAYLIST_ID_FIELD) {
                    return new String(bytes, i, length, StandardCharsets.UTF_8);
                }
                i += length;
            } else if (wireType == WIRE_TYPE_FIXED32) {
                i += 4;
            } else if (wireType == WIRE_TYPE_FIXED64) {
                i += 8;
            } else {
                return "";
            }
        }
        return "";
    }
}
