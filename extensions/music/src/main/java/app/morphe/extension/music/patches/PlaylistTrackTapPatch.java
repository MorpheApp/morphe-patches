/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3446
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.QueueAddEndpoints;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Changes what tapping a track inside a playlist or album does.
 *
 * <p>Tapping a track sends a watch endpoint carrying the playlist id, and the app replaces the
 * queue with the whole playlist. The command is swapped before it is resolved, either for the same
 * watch endpoint without the playlist, or for the queue add endpoint the long press
 * 'Add to queue' menu item sends.
 */
@SuppressWarnings("unused")
public final class PlaylistTrackTapPatch {

    /**
     * Added to the app's command class, which holds a watch endpoint or other endpoint extensions.
     * The methods use the obfuscated proto classes of the app, so they are implemented by the patch.
     */
    public interface Command {
        /**
         * @return The watch endpoint of the command, or null if the command is not a watch endpoint.
         */
        @Nullable
        Object patch_getWatchEndpoint();

        /**
         * @return Serialized watch endpoint.
         */
        byte[] patch_serializeWatchEndpoint(Object watchEndpoint);

        /**
         * @return Copy of the command, with the playlist id and index cleared from its watch endpoint.
         */
        Object patch_createSingleTrackCommand(Object watchEndpoint);

        /** Fresh watch endpoint, without the original playlist, occurrence, or tracking params. */
        Object patch_createReplacementTrackCommand(byte[] watchEndpoint);

        /**
         * @param queueAddEndpoint Serialized QueueAddEndpoint.
         * @return New command holding the queue add endpoint.
         */
        Object patch_createQueueAddCommand(byte[] queueAddEndpoint);
    }

    public enum TapAction {
        /**
         * Unpatched behavior, the playlist replaces the queue.
         */
        DEFAULT,
        /**
         * The queue is replaced by the tapped track only.
         */
        PLAY_SINGLE_TRACK,
        /**
         * The tapped track is appended to the current queue.
         */
        ADD_TO_QUEUE
    }

    /**
     * Field numbers of the WatchEndpoint proto.
     */
    private static final int WATCH_ENDPOINT_VIDEO_ID_FIELD = 1;
    private static final int WATCH_ENDPOINT_PLAYLIST_ID_FIELD = 2;
    private static final int WATCH_ENDPOINT_PARAMS_FIELD = 5;
    private static final int WATCH_ENDPOINT_PLAYLIST_SET_VIDEO_ID_FIELD = 13;

    private static final int RENDERER_NAVIGATION = 7;
    private static final int WATCH_ENDPOINT = 48_687_757;
    /**
     * Playlist, index, params, tracking and other context fields a single replacement track does not use.
     */
    private static final int[] REPLACEMENT_WATCH_EXCLUDED_FIELDS = {2, 3, 5, 7, 9, 13, 26, 79_857_908};

    private static final int WIRE_TYPE_VARINT = 0;
    private static final int WIRE_TYPE_FIXED64 = 1;
    private static final int WIRE_TYPE_LENGTH_DELIMITED = 2;
    private static final int WIRE_TYPE_FIXED32 = 5;

    /**
     * The fields of a watch endpoint that tell what was tapped.
     */
    private static final class WatchEndpointFields {
        String videoId = "";
        String playlistId = "";
        String params = "";
        String playlistSetVideoId = "";
    }

    /**
     * Injection point.
     *
     * @param command Command about to be resolved.
     * @return The command to resolve instead, or the original command.
     */
    public static Object overrideCommand(@Nullable Command command) {
        try {
            if (command == null) return null;

            TapAction action = Settings.PLAYLIST_TRACK_TAP_ACTION.get();
            final boolean replacement = ManualSongReplacementPatch.enabled();
            if (action == TapAction.DEFAULT && !replacement) return command;

            Object watchEndpoint = command.patch_getWatchEndpoint();
            if (watchEndpoint == null) {
                // The play and shuffle buttons of a playlist page.
                if (replacement) startReplacementSession(command);
                return command;
            }

            WatchEndpointFields fields = parseWatchEndpoint(command.patch_serializeWatchEndpoint(watchEndpoint));
            if (replacement) {
                if (isPlaylistTrackTap(fields)) {
                    ManualSongReplacementPatch.begin(action == TapAction.DEFAULT ? fields.playlistId : "",
                            fields.playlistSetVideoId, fields.videoId);
                } else if (!fields.params.isEmpty()) {
                    ManualSongReplacementPatch.beginQueueTap(fields.playlistId, fields.playlistSetVideoId, fields.videoId);
                }
            }
            if (action == TapAction.DEFAULT || !isPlaylistTrackTap(fields)) return command;

            ReplacementMappings.Selection selection = replacement && PlaylistTagsProto.isPlaylistId(fields.playlistId)
                    ? ReplacementMappings.selection(fields.videoId)
                    : null;

            if (action == TapAction.PLAY_SINGLE_TRACK) {
                if (selection != null) {
                    return command.patch_createReplacementTrackCommand(replacementWatchEndpoint(selection.renderer()));
                }
                Logger.printDebug(() -> "Playing only video: " + fields.videoId + " of playlist: " + fields.playlistId);
                return command.patch_createSingleTrackCommand(watchEndpoint);
            }

            Logger.printDebug(() -> "Adding to queue video: " + fields.videoId + " of playlist: " + fields.playlistId);
            Object queueAddCommand = command.patch_createQueueAddCommand(
                    QueueAddEndpoints.videoAtEnd(selection == null ? fields.videoId : selection.target()));
            Utils.showToastShort(str("morphe_music_playlist_track_tap_added_to_queue"));
            return queueAddCommand;
        } catch (Exception ex) {
            Logger.printException(() -> "overrideCommand failure", ex);
            return command;
        }
    }

    private static void startReplacementSession(Command command) {
        byte[] data = PlaylistTagsPatch.serialize(command);
        if (data == null) return;
        String playlist = new ProtoMessage(data)
                .messageField(AndroidAutoBrowseResponseParser.WATCH_PLAYLIST)
                .stringField(AndroidAutoBrowseResponseParser.PLAYLIST_ID);
        if (!playlist.isEmpty()) ManualSongReplacementPatch.begin(playlist);
    }

    /**
     * @return The watch endpoint of a replacement, without the playlist, index and tracking params.
     */
    private static byte[] replacementWatchEndpoint(byte[] renderer) {
        byte[] watch = new ProtoMessage(renderer)
                .messagePath(RENDERER_NAVIGATION, WATCH_ENDPOINT).serializedBytes();
        return PlaylistDisplay.without(watch, REPLACEMENT_WATCH_EXCLUDED_FIELDS);
    }

    /**
     * A track listed on a playlist or album page carries the id of its entry in the playlist,
     * and no params. The play and shuffle buttons of the page and mixes carry params and no entry id.
     * A track tapped in the queue carries both, as the queue jumps to the track instead.
     */
    private static boolean isPlaylistTrackTap(WatchEndpointFields fields) {
        return !fields.videoId.isEmpty()
                && !fields.playlistId.isEmpty()
                && !fields.playlistSetVideoId.isEmpty()
                && fields.params.isEmpty();
    }

    private static WatchEndpointFields parseWatchEndpoint(byte[] data) {
        WatchEndpointFields fields = new WatchEndpointFields();
        int[] position = {0};
        while (position[0] < data.length) {
            long key = readVarint(data, position);
            int field = (int) (key >>> 3);
            int wireType = (int) (key & 0x7);

            switch (wireType) {
                case WIRE_TYPE_VARINT -> readVarint(data, position);
                case WIRE_TYPE_FIXED64 -> position[0] += 8;
                case WIRE_TYPE_FIXED32 -> position[0] += 4;
                case WIRE_TYPE_LENGTH_DELIMITED -> {
                    int length = (int) readVarint(data, position);
                    switch (field) {
                        case WATCH_ENDPOINT_VIDEO_ID_FIELD ->
                                fields.videoId = readString(data, position[0], length);
                        case WATCH_ENDPOINT_PLAYLIST_ID_FIELD ->
                                fields.playlistId = readString(data, position[0], length);
                        case WATCH_ENDPOINT_PARAMS_FIELD ->
                                fields.params = readString(data, position[0], length);
                        case WATCH_ENDPOINT_PLAYLIST_SET_VIDEO_ID_FIELD ->
                                fields.playlistSetVideoId = readString(data, position[0], length);
                    }
                    position[0] += length;
                }
                default -> throw new IllegalArgumentException("Unsupported wire type: " + wireType);
            }
        }
        return fields;
    }

    private static long readVarint(byte[] data, int[] position) {
        long result = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            byte b = data[position[0]++];
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return result;
        }
        throw new IllegalArgumentException("Malformed varint");
    }

    private static String readString(byte[] data, int offset, int length) {
        return new String(data, offset, length, StandardCharsets.UTF_8);
    }
}
