package app.morphe.extension.music.patches;

import java.nio.charset.StandardCharsets;
import static app.morphe.extension.music.patches.NativePlaylistReplacement.*;

/** Source identity travels with the item through native queue persistence, never by reverse ID. */
public final class QueueOrigin {
    public interface Payload {
        Object patch_parseQueuePayload(byte[] bytes);
        Object patch_queueOriginState();
        void patch_queueOriginState(Object state);
    }
    private static final int ORIGIN = 500_000_044;
    record Source(byte[] original, PlaylistTagsProto.Entry entry, String target, boolean video) {}

    static ProtoMessage renderer(byte[] payload) {
        var root = new ProtoMessage(payload);
        return root.stringField(10).isEmpty() ? root.messagePath(1, 51779701) : root;
    }
    static Source source(byte[] payload) {
        if (payload == null) return null;
        try {
            var marker = new ProtoMessage(payload).messageField(ORIGIN);
            byte[] original = marker.messageField(1).serializedBytes();
            if (original.length == 0 || original.length > 64 * 1024
                    || !new ProtoMessage(original).messageField(ORIGIN).isEmpty()) return null;
            var row = renderer(original);
            var entry = PlaylistTagsProto.entry(row.messageField(7).serializedBytes());
            String target = marker.stringField(2);
            if (entry == null || !entry.video().equals(row.stringField(10))
                    || !GlobalSongMappings.validPair(entry.video(), target)) return null;
            String current = renderer(payload).stringField(10);
            boolean video = "v".equals(marker.stringField(3));
            if (!current.equals(target) && !(video && current.equals(entry.video()))) return null;
            return new Source(original, entry, target, video);
        } catch (Exception invalid) { return null; }
    }
    static byte[] mark(byte[] payload, byte[] original, String target, boolean video) {
        if (payload == null || original == null || original.length > 64 * 1024) return payload;
        byte[] marker = appendBytes(new byte[0], 1, without(original, ORIGIN));
        marker = appendBytes(marker, 2, target.getBytes(StandardCharsets.UTF_8));
        marker = appendBytes(marker, 3, (video ? "v" : "a").getBytes(StandardCharsets.UTF_8));
        return appendBytes(without(payload, ORIGIN), ORIGIN, marker);
    }
    static byte[] payload(Object row) {
        return row instanceof PlaylistReplacement.Row nativeRow
                ? PlaylistTagsPatch.serialize(nativeRow.patch_playlistPayload()) : null;
    }
    static Source source(Object row) {
        if (!(row instanceof PlaylistReplacement.Row nativeRow)) return null;
        Object payload = nativeRow.patch_playlistPayload();
        if (payload instanceof Payload nativePayload) {
            Object cached = nativePayload.patch_queueOriginState();
            if (cached instanceof Source known) return known;
            if (cached == Boolean.FALSE) return null;
            Source decoded = source(PlaylistTagsPatch.serialize(payload));
            nativePayload.patch_queueOriginState(decoded == null ? Boolean.FALSE : decoded);
            return decoded;
        }
        return source(PlaylistTagsPatch.serialize(payload));
    }

    /** Called before a native item consumes its payload, including native cold restore. */
    public static Object prepare(Object payload) {
        if (!(payload instanceof Payload parser)) return payload;
        try {
            // A known unmarked payload needs no serialization while the feature is off.
            if (!PlaylistReplacement.enabled() && parser.patch_queueOriginState() == Boolean.FALSE) return payload;
            var queue = EnableAudioVideoSwitchPatch.capturedQueue();
            if (queue != null && !queue.patch_atvLocal()) return payload;
            Object cached = parser.patch_queueOriginState();
            Source saved = cached instanceof Source known ? known : null;
            byte[] bytes = saved == null ? PlaylistTagsPatch.serialize(payload) : null;
            if (saved == null && bytes == null) return payload;
            if (cached == null) {
                saved = source(bytes);
                parser.patch_queueOriginState(saved == null ? Boolean.FALSE : saved);
            }
            byte[] original = saved == null ? bytes : saved.original;
            if (original.length > 64 * 1024) return payload;
            var row = renderer(original);
            var entry = saved == null ? PlaylistTagsProto.entry(row.messageField(7).serializedBytes()) : saved.entry;
            if (entry == null) return payload;
            var selection = PlaylistReplacement.enabled() ? PlaylistReplacement.mappings.selection(entry) : null;
            if (saved != null && saved.video && selection != null) {
                if (saved.target.equals(selection.target())) return payload;
                return parser.patch_parseQueuePayload(mark(PlaylistTagsPatch.serialize(payload),
                        original, selection.target(), true));
            }
            if (selection == null) return saved == null ? payload : parser.patch_parseQueuePayload(original);
            // A native enqueue/explicit A/V transaction owns its exact returned item.
            // Do not chain B->C or remap its requested A. Its receipt transfers origin.
            if (ManualSongReplacement.requestedTarget(row.stringField(10))) return payload;
            if (saved != null && saved.target.equals(selection.target())) return payload;
            byte[] target = selection.renderer();
            if (!NativePlaylistReplacement.validRenderer(selection.target(), target)) return payload;
            boolean wrapped = new ProtoMessage(original).stringField(10).isEmpty();
            byte[] replaced = wrapped ? appendBytes(without(original, 1, 2, ORIGIN), 1,
                    appendBytes(new byte[0], 51779701, target)) : target;
            return parser.patch_parseQueuePayload(mark(replaced, original, selection.target(), false));
        } catch (Exception invalid) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not prepare native replacement payload", invalid);
            return payload;
        }
    }
}
