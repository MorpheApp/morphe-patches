/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7395
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import java.util.List;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

@SuppressWarnings("unused")
public final class HideForYouSearchSuggestionsPatch {
    /**
     * Title if Reddit does not translate it, or if the app string is not found.
     */
    private static final String FOR_YOU_TITLE = "For You";

    /**
     * App string with the translated title, or zero if not found.
     */
    private static final int FOR_YOU_TITLE_ID = getForYouTitleId();

    private static int getForYouTitleId() {
        final int id = ResourceUtils.getStringIdentifier("for_you");
        // 2026.10.0 only has the string of the home tab.
        return id != 0 ? id : ResourceUtils.getStringIdentifier("home_revamp_tab_home");
    }

    /**
     * Injection point.
     * Reddit does not show a group without suggestions, which also hides the group title.
     *
     * @param title Title of the suggestion group.
     * @param suggestions Suggestions of the group, which can be modified.
     */
    public static void hideForYouSuggestions(String title, List<?> suggestions) {
        try {
            if (Settings.HIDE_FOR_YOU_SEARCH_SUGGESTIONS.get() && isForYouTitle(title)) {
                suggestions.clear();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideForYouSuggestions failure", ex);
        }
    }

    private static boolean isForYouTitle(String title) {
        return FOR_YOU_TITLE.equalsIgnoreCase(title) || (FOR_YOU_TITLE_ID != 0
                && ResourceUtils.getString(FOR_YOU_TITLE_ID).equalsIgnoreCase(title));
    }
}
