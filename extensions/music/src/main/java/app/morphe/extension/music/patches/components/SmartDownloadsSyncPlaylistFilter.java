/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.components;

import app.morphe.extension.music.patches.smartdownloads.sync.InnerTubeSyncClient;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;

/**
 * Hides the private Smart Downloads cloud backup playlist from the YouTube Music Library UI.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsSyncPlaylistFilter extends Filter {

    private static final ByteArrayFilterGroup SYNC_PLAYLIST_TITLE = new ByteArrayFilterGroup(
            null,
            InnerTubeSyncClient.SYNC_PLAYLIST_TITLE
    );

    public SmartDownloadsSyncPlaylistFilter() {
        addPathCallbacks(
                new StringFilterGroup(
                        null,
                        "music_list_item",
                        "list_item",
                        "playlist_item",
                        "library"
                )
        );
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        try {
            if (accessibility != null && accessibility.contains(InnerTubeSyncClient.SYNC_PLAYLIST_TITLE)) {
                return true;
            }
            if (buffer != null && SYNC_PLAYLIST_TITLE.check(buffer).isFiltered()) {
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadsSyncPlaylistFilter failure", ex);
        }
        return false;
    }
}
