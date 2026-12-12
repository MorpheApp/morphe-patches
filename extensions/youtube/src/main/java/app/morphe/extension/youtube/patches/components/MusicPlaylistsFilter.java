/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6056
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.patches.HideMusicPlaylistsPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Hides the music playlists from the Save to playlist menu.
 */
@SuppressWarnings("unused")
public final class MusicPlaylistsFilter extends Filter {

    public MusicPlaylistsFilter() {
        addIdentifierCallbacks(new StringFilterGroup(
                Settings.HIDE_MUSIC_PLAYLISTS,
                "toggleable_list_item.eml"
        ));
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface, String identifier, String accessibility,
                              CharSequence path, byte[] buffer, BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup, FilterContentType contentType, int contentIndex) {
        String name = SaveToPlaylistFilter.getPlaylistRowName(buffer);
        if (name == null) {
            return false;
        }
        if (HideMusicPlaylistsPatch.hasMusicPlaylistWord(name)) {
            Logger.printDebug(() -> "Hiding music playlist by its name: " + name);
            return true;
        }
        // The id of the playlist is a string field of the row, as is the id of the video to save.
        for (String playlistId : HideMusicPlaylistsPatch.getMarkedIds()) {
            if (SaveToPlaylistFilter.hasStringField(buffer, playlistId)) {
                Logger.printDebug(() -> "Hiding marked music playlist: " + name);
                return true;
            }
        }
        return false;
    }
}
