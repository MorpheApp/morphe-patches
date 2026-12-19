/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.PlaylistDisplay.append;
import static app.morphe.extension.music.patches.PlaylistDisplay.without;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.ReplacementMappings.Selection;
import app.morphe.extension.shared.Logger;

/**
 * Shows queue items of replaced tracks as their replacement, until the queue plays the replacement.
 */
public final class ReplacementQueueDisplay {
    /**
     * Queue item.
     */
    public interface Item {
        Object patch_queueRenderer();

        @Nullable
        Object patch_queueDisplayState();

        void patch_queueDisplayState(@Nullable Object state);

        Object patch_parseQueueRenderer(byte[] bytes);
    }

    /**
     * Title, short byline, thumbnails, length and long byline of a queue renderer.
     */
    private static final int[] METADATA_FIELDS = {1, 2, 3, 4, 12};
    private static final int RENDERER_NAVIGATION = 7;

    private record State(Object source, @Nullable Entry entry, @Nullable Selection selection,
                         long version, Object display) {
    }

    private ReplacementQueueDisplay() {
    }

    /**
     * Injection point.
     * Called when a queue item gets its renderer.
     */
    public static void prepare(Item item) {
        display(item, item.patch_queueRenderer());
    }

    /**
     * Injection point.
     * Called when a queue row binds its item.
     *
     * @return The renderer to show.
     */
    public static Object display(Object row, @Nullable Object source) {
        if (!(row instanceof Item item) || source == null) return source;
        boolean enabled = ManualSongReplacementPatch.enabled();
        if (!enabled && item.patch_queueDisplayState() == null) return source;

        long version = enabled ? ReplacementMappings.version : -1;
        State old = item.patch_queueDisplayState() instanceof State state && state.source == source ? state : null;
        if (old != null && old.version == version) return old.display;

        Entry entry = old == null ? null : old.entry;
        Selection selection = null;
        Object display = source;
        try {
            if (enabled && !ReplacementMappings.isEmpty()) {
                byte[] bytes = null;
                if (entry == null) {
                    bytes = PlaylistTagsPatch.serialize(source);
                    // Only the item's own command, never the tracks of its menu.
                    entry = bytes == null ? null : PlaylistTagsProto.entry(
                            new ProtoMessage(bytes).messageField(RENDERER_NAVIGATION).serializedBytes());
                }
                selection = entry == null ? null : ReplacementMappings.selection(entry.video());
                if (selection != null) {
                    if (old != null && old.selection == selection) {
                        display = old.display;
                    } else {
                        if (bytes == null) bytes = PlaylistTagsPatch.serialize(source);
                        display = item.patch_parseQueueRenderer(render(bytes, selection.renderer()));
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "display failure", ex);
            display = source;
            selection = null;
        }
        item.patch_queueDisplayState(new State(source, entry, selection, version, display));
        return display;
    }

    /**
     * @return The source renderer with the metadata of the target. The command still plays the source.
     */
    private static byte[] render(byte[] source, byte[] target) {
        var metadata = new ProtoMessage(target);
        byte[] result = without(source, METADATA_FIELDS);
        for (int field : METADATA_FIELDS) {
            byte[] value = metadata.messageField(field).serializedBytes();
            if (value.length != 0) result = append(result, field, value);
        }
        return result;
    }
}
