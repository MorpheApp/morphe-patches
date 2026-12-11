package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.NativePlaylistReplacement.appendBytes;
import static app.morphe.extension.music.patches.NativePlaylistReplacement.without;

/** Display-only copies owned by native queue items, prepared while native batches materialize. */
public final class ReplacementQueueDisplay {
    private static final int[] METADATA_FIELDS = {1, 2, 3, 4, 12};
    public interface Item {
        Object patch_queueRenderer();
        Object patch_queueDisplayState();
        void patch_queueDisplayState(Object state);
        Object patch_parseQueueRenderer(byte[] bytes);
    }
    private record State(Object source, PlaylistTagsProto.Entry entry,
                         PlaylistMappings.Selection choice, long revision, boolean enabled, Object display) {}

    public static void prepare(Item item) {
        display(item, item.patch_queueRenderer());
    }

    /** A bind normally reads an already prepared copy; no queue traversal or network work. */
    public static Object display(Object row, Object source) {
        if (!(row instanceof Item item) || source == null) return source;
        boolean enabled = PlaylistReplacement.enabled();
        if (!enabled && item.patch_queueDisplayState() == null) return source;
        long revision = PlaylistReplacement.mappings.version;
        State old = item.patch_queueDisplayState() instanceof State state && state.source == source ? state : null;
        if (old != null && old.revision == revision && old.enabled == enabled) return old.display;
        Object display = source;
        PlaylistTagsProto.Entry entry = old == null ? null : old.entry;
        PlaylistMappings.Selection choice = null;
        try {
            if (enabled && !PlaylistReplacement.mappings.isEmpty()) {
                byte[] bytes = null;
                if (entry == null) {
                    bytes = PlaylistTagsPatch.serialize(source);
                    // Only this row's own watch endpoint, never IDs from its menu.
                    entry = PlaylistTagsProto.entry(new ProtoMessage(bytes).messageField(7).serializedBytes());
                }
                choice = entry == null ? null : PlaylistReplacement.mappings.selection(entry);
                if (choice != null) {
                    if (old != null && old.choice == choice) display = old.display;
                    else {
                        if (bytes == null) bytes = PlaylistTagsPatch.serialize(source);
                        display = item.patch_parseQueueRenderer(render(bytes, choice.renderer()));
                    }
                }
            }
        } catch (Exception malformed) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not prepare replacement queue display", malformed);
            display = source; choice = null;
        }
        item.patch_queueDisplayState(new State(source, entry, choice,
                PlaylistReplacement.mappings.version, enabled, display));
        return display;
    }

    static byte[] render(byte[] source, byte[] target) {
        var metadata = new ProtoMessage(target);
        byte[] result = source;
        // Title, short byline, artwork, duration and long byline. Preserve the
        // original native identity and selection command until the queue switches.
        for (int field : METADATA_FIELDS) {
            byte[] value = metadata.messageField(field).serializedBytes();
            result = without(result, field);
            if (value.length != 0) result = appendBytes(result, field, value);
        }
        return result;
    }
}
