/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5796
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.patches.playback.quality.AdvancedVideoQualityMenuPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * LithoFilter for {@link AdvancedVideoQualityMenuPatch}.
 * <p>
 * Finds the position of the "Advanced" item of the quick quality menu. The server picks the items,
 * and each item has the key of its kind, so the position is found from the key and not assumed.
 */
@SuppressWarnings("unused")
public final class AdvancedVideoQualityMenuFilter extends Filter {
    /**
     * Separators of the path from the quick quality menu to the list of its items,
     * such as "quick_quality_sheet_content.eml-js-fe|hash|ContainerType|".
     */
    private static final int ITEM_LIST_PATH_SEPARATORS = 3;
    /**
     * Separators of the path from the quick quality menu to an item of the list,
     * such as "quick_quality_sheet_content.eml-js-fe|hash|ContainerType|bottom_sheet_list_option.eml-js-fe|hash|".
     */
    private static final int ITEM_PATH_SEPARATORS = 5;

    // Litho filtering runs off the main thread, and the fields are used on the main thread.
    /**
     * Position of the "Advanced" item in the quick quality menu, or -1 if no menu is shown.
     */
    public static volatile int advancedQualityItemIndex = -1;
    /**
     * Items of the quick quality menu, to find the views of the menu among the views of other menus.
     */
    public static volatile int qualityItemCount;

    private final ByteArrayFilterGroup qualityItem = new ByteArrayFilterGroup(
            null,
            "quick_quality_sheet_content_option_key_"
    );

    private final ByteArrayFilterGroup advancedQualityItem = new ByteArrayFilterGroup(
            null,
            "quick_quality_sheet_content_option_key_3"
    );

    public AdvancedVideoQualityMenuFilter() {
        addPathCallbacks(new StringFilterGroup(
                Settings.ADVANCED_VIDEO_QUALITY_MENU,
                "quick_quality_sheet_content.e"
        ));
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
        final int separators = countPathSeparators(path, contentIndex);
        if (separators == ITEM_LIST_PATH_SEPARATORS) {
            // The list is filtered before its items, and the items in the order they are shown.
            advancedQualityItemIndex = -1;
            qualityItemCount = 0;
        } else if (separators == ITEM_PATH_SEPARATORS && qualityItem.check(buffer).isFiltered()) {
            final int itemIndex = qualityItemCount;
            if (advancedQualityItem.check(buffer).isFiltered()) {
                advancedQualityItemIndex = itemIndex;
            }
            qualityItemCount = itemIndex + 1;
        }

        return false;
    }

    private static int countPathSeparators(CharSequence path, int fromIndex) {
        int count = 0;
        for (int i = fromIndex, length = path.length(); i < length; i++) {
            if (path.charAt(i) == '|') {
                count++;
            }
        }
        return count;
    }
}
