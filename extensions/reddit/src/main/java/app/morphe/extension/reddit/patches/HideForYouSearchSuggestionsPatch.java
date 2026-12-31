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
    // Resolve the key only when needed. The translated title can change with the app language.
    private static final class ForYouTitle {
        // Reddit 2026.10.0 uses the home tab label instead of a dedicated "For You" string.
        private static final String KEY = ResourceUtils.getStringIdentifier("for_you") != 0
                ? "for_you" : "home_revamp_tab_home";
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point. Reddit skips empty suggestion groups, including their headers.
     *
     * @param title The group title supplied by Reddit.
     * @param suggestions The mutable list of suggestions belonging to this group.
     */
    public static void filterSuggestions(String title, List<?> suggestions) {
        try {
            if (!Settings.HIDE_FOR_YOU_SEARCH_SUGGESTIONS.get()) {
                return;
            }

            if ("For You".equalsIgnoreCase(title)
                    || ResourceUtils.getString(ForYouTitle.KEY).equalsIgnoreCase(title)) {
                suggestions.clear();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "filterSuggestions failure", ex);
        }
    }
}
