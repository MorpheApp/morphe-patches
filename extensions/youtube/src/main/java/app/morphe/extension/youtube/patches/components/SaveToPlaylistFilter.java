/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6056
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.patches.SaveToPlaylistSearchPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Finds the playlist rows of the Save to playlist menu, and gives their names to
 * {@link SaveToPlaylistSearchPatch}. Also reads the playlist rows for {@link MusicPlaylistsFilter}.
 */
@SuppressWarnings("unused")
public final class SaveToPlaylistFilter extends Filter {

    /**
     * Element of each playlist row of the menu. The name of the playlist follows it.
     */
    private static final byte[] PLAYLIST_ROW_ELEMENT = FlyoutUtils.getAsciiBytes("toggleable_list_item.list_item");

    /**
     * Page of the playlist rows, which tells them apart from other toggleable rows.
     */
    private static final byte[] ADD_TO_PLAYLIST_PAGE = FlyoutUtils.getAsciiBytes("add_to_playlist");

    /**
     * How many bytes after the element the name is looked for.
     */
    private static final int NAME_SEARCH_LENGTH = 16;

    /**
     * Separator after the name in the accessibility label of a row, such as "Watch later, Private, Not selected".
     */
    private static final String LABEL_SEPARATOR = ", ";

    private static final int BYTE_MASK = 0xFF;

    /**
     * The lengths of the strings are varints: each byte has 7 bits of the value,
     * and the high bit is set if more bytes follow.
     */
    private static final int VARINT_VALUE_BITS = 7;
    private static final int VARINT_VALUE_MASK = 0x7F;
    private static final int VARINT_CONTINUATION_BIT = 0x80;
    private static final int VARINT_MAX_BYTES = 5;

    public SaveToPlaylistFilter() {
        addIdentifierCallbacks(new StringFilterGroup(
                Settings.SAVE_TO_PLAYLIST_SEARCH,
                "toggleable_list_item.eml"
        ));
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface, String identifier, String accessibility,
                              CharSequence path, byte[] buffer, BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup, FilterContentType contentType, int contentIndex) {
        String name = getPlaylistRowName(buffer);
        if (name != null) {
            SaveToPlaylistSearchPatch.onPlaylistRow(name);
        }
        return false;
    }

    /**
     * @param buffer The buffer of a toggleable Litho element.
     * @return The name of the playlist, or null if the element is not a playlist row of the Save to playlist menu.
     */
    @Nullable
    public static String getPlaylistRowName(byte[] buffer) {
        final int elementIndex = FlyoutUtils.byteIndexOf(buffer, PLAYLIST_ROW_ELEMENT);
        if (elementIndex < 0 || FlyoutUtils.byteIndexOf(buffer, ADD_TO_PLAYLIST_PAGE, elementIndex) < 0) {
            return null;
        }

        String name = getPlaylistName(buffer, elementIndex + PLAYLIST_ROW_ELEMENT.length);
        if (name == null) {
            Logger.printDebug(() -> "Save to playlist row without a name");
        }
        return name;
    }

    /**
     * @return If the buffer has the string as a whole string field, which is its length then its text,
     *         and not only as a part of a longer string.
     */
    public static boolean hasStringField(byte[] buffer, String string) {
        byte[] text = string.getBytes(StandardCharsets.UTF_8);
        byte[] field = new byte[VARINT_MAX_BYTES + text.length];
        int fieldLength = 0;
        int length = text.length;
        while (length > VARINT_VALUE_MASK) {
            field[fieldLength++] = (byte) ((length & VARINT_VALUE_MASK) | VARINT_CONTINUATION_BIT);
            length >>>= VARINT_VALUE_BITS;
        }
        field[fieldLength++] = (byte) length;
        System.arraycopy(text, 0, field, fieldLength, text.length);
        return FlyoutUtils.byteIndexOf(buffer, Arrays.copyOf(field, fieldLength + text.length)) >= 0;
    }

    /**
     * The name is the first string after the element, as a length then the text. The accessibility label
     * of the row, which is also in the buffer, starts with the name and a comma, so the name is the first
     * string that starts the label.
     */
    @Nullable
    private static String getPlaylistName(byte[] buffer, int index) {
        final int end = Math.min(buffer.length, index + NAME_SEARCH_LENGTH);
        for (int lengthIndex = index; lengthIndex < end; lengthIndex++) {
            // The length of a name takes one byte, or two bytes if the name is longer.
            int length = buffer[lengthIndex] & BYTE_MASK;
            int textIndex = lengthIndex + 1;
            if ((length & VARINT_CONTINUATION_BIT) != 0 && textIndex < buffer.length) {
                length = (length & VARINT_VALUE_MASK) | ((buffer[textIndex] & BYTE_MASK) << VARINT_VALUE_BITS);
                textIndex++;
            }
            if (length == 0 || textIndex + length > buffer.length) {
                continue;
            }

            String name = new String(buffer, textIndex, length, StandardCharsets.UTF_8);
            byte[] label = (name + LABEL_SEPARATOR).getBytes(StandardCharsets.UTF_8);
            if (FlyoutUtils.byteIndexOf(buffer, label, textIndex + length) >= 0) {
                return name;
            }
        }
        return null;
    }
}
