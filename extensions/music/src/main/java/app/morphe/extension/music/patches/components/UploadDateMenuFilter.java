/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.components;

import app.morphe.extension.music.patches.uploaddate.ShowUploadDatePatch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;

/**
 * Finds the song of a menu, to show its upload date in the menu header.
 */
@SuppressWarnings("unused")
public final class UploadDateMenuFilter extends Filter {

    public UploadDateMenuFilter() {
        if (ShowUploadDatePatch.ENABLED) {
            addIdentifierCallbacks(
                    new StringFilterGroup(
                            null,
                            "panel_header."
                    )
            );
        }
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
            if (contentIndex == 0 && SongMenuFilter.isRootComponent(identifier, path)) {
                ShowUploadDatePatch.onLithoMenuHeader(SongMenuFilter.findLikeButtonVideoId(buffer));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "isFiltered failure", ex);
        }

        return false;
    }
}
