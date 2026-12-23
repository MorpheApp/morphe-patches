/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;

import android.content.Intent;

import androidx.annotation.Nullable;

import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.BaseChangeStartPagePatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class ChangeStartPagePatch extends BaseChangeStartPagePatch {

    public enum StartPage {
        /**
         * Unmodified type, and same as un-patched.
         */
        DEFAULT("", null),

        /**
         * BrowseId.
         */
        ALL_SUBSCRIPTIONS("FEchannels", TRUE),
        BROWSE("FEguide_builder", TRUE),
        HISTORY("FEhistory", TRUE),
        LIBRARY("FElibrary", TRUE),
        MOVIE("FEstorefront", TRUE),
        NOTIFICATIONS("FEactivity", TRUE),
        PLAYLISTS("FEplaylist_aggregation", TRUE),
        PREMIUM_MEMBER_HUB("FEpremium_member_hub", TRUE),
        PURCHASES("FEpurchases", TRUE),
        SUBSCRIPTIONS("FEsubscriptions", TRUE),
        YOUR_CLIPS("FEclips", TRUE),
        YOUR_VIDEOS("FEmy_videos", TRUE),

        /**
         * Channel ID, this can be used as a browseId.
         */
        COURSES("UCtFRv9O2AHqOZjjynzrv-xg", TRUE),
        FASHION("UCrpQ4p1Ql_hG8rKXIKM1MOQ", TRUE),
        GAMING("UCOpNcN46UbXVtpKMrmU4Abg", TRUE),
        LIVE("UC4R8DWoMoI7CAwX8_LjQHig", TRUE),
        MUSIC("UC-9-kyTW8ZkZNDHQJ6FgpwQ", TRUE),
        NEWS("UCYfdidRxbB8Qhf0Nx7ioOYw", TRUE),
        SHOPPING("UCkYQyvc_i9hXEo4xic9Hh2g", TRUE),
        SPORTS("UCEgdi0XIXXZ-qJOFPf4JSKw", TRUE),
        VIRTUAL_REALITY("UCzuqhhs6NWbgTzMuM09WKDQ", TRUE),

        /**
         * Playlist ID, this can be used as a browseId.
         */
        LIKED_VIDEO("VLLL", TRUE),
        WATCH_LATER("VLWL", TRUE),

        /**
         * Intent action.
         */
        SEARCH("com.google.android.youtube.action.open.search", FALSE),
        SHORTS("com.google.android.youtube.action.open.shorts", FALSE);

        final String id;

        @Nullable
        final Boolean isBrowseId;

        StartPage(String id, @Nullable Boolean isBrowseId) {
            this.id = id;
            this.isBrowseId = isBrowseId;
        }
    }

    /**
     * Intent action when YouTube is cold started from the launcher.
     * <p>
     * If you don't check this, the hooking will also apply in the following cases:
     * Case 1. The user clicked Shorts button on the YouTube shortcut.
     * Case 2. The user clicked Shorts button on the YouTube widget.
     * In this case, instead of opening Shorts, the start page specified by the user is opened.
     */
    private static final StartPage START_PAGE = Settings.CHANGE_START_PAGE.get();

    /**
     * Value of the flag of the milestone that the request of the guide waits for, which does not
     * need the homepage to be shown.
     */
    private static final int GUIDE_MILESTONE_NOT_HOMEPAGE = 1;

    /**
     * Index of the Home button in the navigation bar, and of the pages opened before the buttons are loaded.
     */
    private static final Integer HOME_INDEX = 0;

    public static String overrideBrowseId(String original) {
        return processBrowseId(original, TRUE.equals(START_PAGE.isBrowseId), START_PAGE.id, START_PAGE.id);
    }

    /**
     * Injection point.
     * <p>
     * The guide has the buttons of the top bar and of the navigation bar, and the header of the
     * subscriptions page needs it too. Without a guide in the cache, the request waits for a
     * milestone reached when the homepage is shown. So another start page shows the default
     * buttons for about 20 seconds, or until the homepage is opened.
     */
    public static int overrideGuideMilestone(int original) {
        return TRUE.equals(START_PAGE.isBrowseId) ? GUIDE_MILESTONE_NOT_HOMEPAGE : original;
    }

    /**
     * Injection point.
     * <p>
     * The button of the start page gets the index of Home if the start page is opened before the
     * navigation buttons are loaded, such as the first time the app is opened. Home then opens above
     * the start page, and the button of the start page does nothing because its index is already shown.
     * Without the index, the app gives the button its own index.
     *
     * @param indexes Browse ids of the navigation buttons that already have an index. Home is added after this.
     */
    public static void removeHomeIndex(Map<String, Integer> indexes) {
        if (!TRUE.equals(START_PAGE.isBrowseId)) {
            return;
        }

        if (indexes.values().remove(HOME_INDEX)) {
            Logger.printDebug(() -> "Removed the index of Home from the button of the start page");
        }
    }

    public static void overrideIntentAction(Intent intent) {
        if (!FALSE.equals(START_PAGE.isBrowseId)) {
            return;
        }

        if (!ACTION_MAIN.equals(intent.getAction())) {
            Logger.printDebug(() -> "Ignore override intent action" +
                    " as the current activity is not the entry point of the application");
            return;
        }

        String intentAction = START_PAGE.id;
        Logger.printDebug(() -> "Changing intent action to: " + intentAction);
        intent.setAction(intentAction);
    }
}
