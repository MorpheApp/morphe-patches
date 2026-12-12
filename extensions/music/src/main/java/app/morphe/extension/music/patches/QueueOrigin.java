/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.PlaylistDisplay.append;
import static app.morphe.extension.music.patches.PlaylistDisplay.utf8;
import static app.morphe.extension.music.patches.PlaylistDisplay.without;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.ReplacementMappings.Selection;
import app.morphe.extension.shared.Logger;

/**
 * Plays the replacement of a queue item, and keeps the source track with the item.
 * The source is saved in the item payload, so it survives the app saving and restoring the queue.
 */
public final class QueueOrigin {
    /**
     * Payload of a queue item.
     */
    public interface Payload {
        Object patch_parseQueuePayload(byte[] bytes);

        @Nullable
        Object patch_queueOriginState();

        void patch_queueOriginState(@Nullable Object state);
    }

    /**
     * Not a field of the app. Holds the original payload, the target and if the video version was chosen.
     */
    private static final int ORIGIN = 500_000_044;
    private static final int ORIGIN_PAYLOAD = 1;
    private static final int ORIGIN_TARGET = 2;
    private static final int ORIGIN_VIDEO = 3;
    private static final String ORIGIN_VIDEO_VALUE = "v";
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024;

    // A payload is a renderer, or a wrapper with the renderer in field 1 > 51779701.
    private static final int RENDERER_VIDEO_ID = 10;
    private static final int RENDERER_NAVIGATION = 7;
    private static final int WRAPPER_RENDERER = 1;
    private static final int WRAPPER_FIELD_2 = 2;
    private static final int WRAPPED_RENDERER = 51_779_701;

    /**
     * @param video If the user switched to the source video with the audio/video switch.
     */
    record Source(byte[] original, Entry entry, String target, boolean video) {
    }

    /**
     * Cached state of a payload without a source.
     */
    private static final Object NO_SOURCE = new Object();

    private QueueOrigin() {
    }

    static ProtoMessage renderer(byte[] payload) {
        var root = new ProtoMessage(payload);
        return root.stringField(RENDERER_VIDEO_ID).isEmpty() ? root.messagePath(WRAPPER_RENDERER, WRAPPED_RENDERER) : root;
    }

    @Nullable
    static Entry entry(byte[] payload) {
        return PlaylistTagsProto.entry(renderer(payload).messageField(RENDERER_NAVIGATION).serializedBytes());
    }

    @Nullable
    private static Source source(@Nullable byte[] payload) {
        if (payload == null) return null;
        try {
            var marker = new ProtoMessage(payload).messageField(ORIGIN);
            if (marker.isEmpty()) return null;
            byte[] original = marker.messageField(ORIGIN_PAYLOAD).serializedBytes();
            if (original.length == 0 || original.length > MAX_PAYLOAD_BYTES) return null;
            Entry entry = entry(original);
            String target = marker.stringField(ORIGIN_TARGET);
            if (entry == null || !ReplacementMappings.isVideoId(target) || entry.video().equals(target)) return null;

            boolean video = ORIGIN_VIDEO_VALUE.equals(marker.stringField(ORIGIN_VIDEO));
            String current = renderer(payload).stringField(RENDERER_VIDEO_ID);
            if (!current.equals(target) && !(video && current.equals(entry.video()))) return null;
            return new Source(original, entry, target, video);
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid queue origin", ex);
            return null;
        }
    }

    /**
     * @return The payload with the source saved in it.
     */
    static byte[] mark(byte[] payload, byte[] original, String target, boolean video) {
        byte[] marker = append(new byte[0], ORIGIN_PAYLOAD, without(original, ORIGIN));
        marker = append(marker, ORIGIN_TARGET, utf8(target));
        if (video) marker = append(marker, ORIGIN_VIDEO, utf8(ORIGIN_VIDEO_VALUE));
        return append(without(payload, ORIGIN), ORIGIN, marker);
    }

    @Nullable
    static byte[] payload(Object row) {
        return row instanceof ManualSongReplacementPatch.Row nativeRow
                ? PlaylistTagsPatch.serialize(nativeRow.patch_playlistPayload())
                : null;
    }

    /**
     * @return The source of a queue item that plays a replacement, or null if it plays its own track.
     */
    @Nullable
    static Source source(Object row) {
        if (!(row instanceof ManualSongReplacementPatch.Row nativeRow)) return null;
        Object payload = nativeRow.patch_playlistPayload();
        if (!(payload instanceof Payload cache)) return source(PlaylistTagsPatch.serialize(payload));

        Object state = cache.patch_queueOriginState();
        if (state instanceof Source known) return known;
        if (state == NO_SOURCE) return null;
        Source decoded = source(PlaylistTagsPatch.serialize(payload));
        cache.patch_queueOriginState(decoded == null ? NO_SOURCE : decoded);
        return decoded;
    }

    /**
     * Injection point.
     * Called before a queue item uses its payload, also when the app restores a saved queue.
     *
     * @return The payload to use.
     */
    public static Object prepare(Object payload) {
        if (!(payload instanceof Payload parser)) return payload;
        try {
            Object state = parser.patch_queueOriginState();
            if (!ManualSongReplacementPatch.enabled() && state == NO_SOURCE) return payload;
            var queue = EnableAudioVideoSwitchPatch.capturedQueue();
            if (queue != null && !queue.patch_atvLocal()) return payload;

            Source saved = state instanceof Source known ? known : null;
            byte[] bytes = saved == null ? PlaylistTagsPatch.serialize(payload) : null;
            if (saved == null && bytes == null) return payload;
            if (state == null) {
                saved = source(bytes);
                parser.patch_queueOriginState(saved == null ? NO_SOURCE : saved);
            }
            byte[] original = saved == null ? bytes : saved.original;
            if (original.length > MAX_PAYLOAD_BYTES) return payload;

            Entry entry = saved == null ? entry(original) : saved.entry;
            if (entry == null) return payload;
            Selection selection = ManualSongReplacementPatch.enabled()
                    ? ReplacementMappings.selection(entry.video())
                    : null;

            if (selection == null) {
                // Restore the source of a replacement that was removed.
                return saved == null ? payload : parser.patch_parseQueuePayload(original);
            }
            if (saved != null && saved.target.equals(selection.target())) return payload;
            if (saved != null && saved.video) {
                return parser.patch_parseQueuePayload(
                        mark(PlaylistTagsPatch.serialize(payload), original, selection.target(), true));
            }
            // An item the replacement just enqueued gets its source from the replacement itself.
            if (ManualSongReplacement.isRequestedTarget(renderer(original).stringField(RENDERER_VIDEO_ID))) {
                return payload;
            }

            boolean wrapped = new ProtoMessage(original).stringField(RENDERER_VIDEO_ID).isEmpty();
            byte[] replaced = wrapped
                    ? append(without(original, WRAPPER_RENDERER, WRAPPER_FIELD_2, ORIGIN), WRAPPER_RENDERER,
                            append(new byte[0], WRAPPED_RENDERER, selection.renderer()))
                    : selection.renderer();
            return parser.patch_parseQueuePayload(mark(replaced, original, selection.target(), false));
        } catch (Exception ex) {
            Logger.printException(() -> "prepare failure", ex);
            return payload;
        }
    }
}
