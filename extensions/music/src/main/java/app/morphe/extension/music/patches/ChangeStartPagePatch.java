/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static java.lang.Boolean.TRUE;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseChangeStartPagePatch;

@SuppressWarnings("unused")
public final class ChangeStartPagePatch extends BaseChangeStartPagePatch {

    public enum StartPage {
        DEFAULT("", null),
        CHARTS("FEmusic_charts", TRUE),
        DEVICE_FILES("FEmusic_library_sideloaded_tracks", TRUE),
        DOWNLOADS("FEmusic_offline", TRUE),
        EXPLORE("FEmusic_explore", TRUE),
        HISTORY("FEmusic_history", TRUE),
        LIBRARY("FEmusic_library_landing", TRUE),
        MOODS_AND_GENRES("FEmusic_moods_and_genres", TRUE),
        NEW_RELEASES("FEmusic_new_releases", TRUE),
        NEW_RELEASES_ALBUMS("FEmusic_new_releases_albums", TRUE),
        NEW_RELEASES_VIDEOS("FEmusic_new_releases_videos", TRUE),
        PLAYLISTS("FEmusic_liked_playlists", TRUE),
        PODCASTS("FEmusic_non_music_audio", TRUE),
        SUBSCRIPTIONS("FEmusic_library_corpus_artists", TRUE),
        UPLOADS("FEmusic_library_privately_owned_landing", TRUE),
        EPISODES_FOR_LATER("VLSE", TRUE),
        LIKED_MUSIC("VLLM", TRUE),
        SEARCH("", false);

        final String id;

        @Nullable
        final Boolean isBrowseId;

        StartPage(String id, @Nullable Boolean isBrowseId) {
            this.id = id;
            this.isBrowseId = isBrowseId;
        }
    }

    private static final String SETTINGS_CLASS = "com.google.android.apps.youtube.music.settings.SettingsCompatActivity";
    private static final String SETTINGS_ATTRIBUTION_FRAGMENT_KEY = ":android:show_fragment";
    private static final String SETTINGS_ATTRIBUTION_FRAGMENT_VALUE = "com.google.android.apps.youtube.music.settings.fragment.SettingsHeadersFragment";
    private static final String SETTINGS_ATTRIBUTION_HEADER_KEY = ":android:no_headers";
    private static final int SETTINGS_ATTRIBUTION_HEADER_VALUE = 1;

    private static final String SHORTCUT_ACTION = "com.google.android.youtube.music.action.shortcut";
    private static final String SHORTCUT_CLASS = "com.google.android.apps.youtube.music.activities.InternalMusicActivity";
    private static final String SHORTCUT_TYPE = "com.google.android.youtube.music.action.shortcut_type";
    private static final String SHORTCUT_ID_SEARCH = "Eh4IBRDTnQEYmgMiEwiZn+H0r5WLAxVV5OcDHcHRBmPqpd25AQA=";
    private static final int SHORTCUT_TYPE_SEARCH = 1;

    private static void openSearch() {
        Activity mActivity = Utils.getActivity();
        if (mActivity == null) {
            return;
        }
        Intent intent = new Intent();
        setSearchIntent(mActivity, intent);
        mActivity.startActivity(intent);
    }

    private static void openSetting() {
        Activity mActivity = Utils.getActivity();
        if (mActivity == null) {
            return;
        }
        Intent intent = new Intent();
        intent.setPackage(mActivity.getPackageName());
        intent.setClassName(mActivity, SETTINGS_CLASS);
        intent.putExtra(SETTINGS_ATTRIBUTION_FRAGMENT_KEY, SETTINGS_ATTRIBUTION_FRAGMENT_VALUE);
        intent.putExtra(SETTINGS_ATTRIBUTION_HEADER_KEY, SETTINGS_ATTRIBUTION_HEADER_VALUE);
        mActivity.startActivity(intent);
    }

    private static void setSearchIntent(Activity mActivity, Intent intent) {
        intent.setAction(SHORTCUT_ACTION);
        intent.setClassName(mActivity, SHORTCUT_CLASS);
        intent.setPackage(mActivity.getPackageName());
        intent.putExtra(SHORTCUT_TYPE, SHORTCUT_TYPE_SEARCH);
        intent.putExtra(SHORTCUT_ACTION, SHORTCUT_ID_SEARCH);
    }

    public static String overrideBrowseId(@Nullable String original) {
        if (!"FEmusic_home".equals(original)) {
            return original;
        }

        StartPage startPage = Settings.CHANGE_START_PAGE.get();
        return processBrowseId(original, TRUE.equals(startPage.isBrowseId), startPage.id, startPage.name());
    }

    /**
     * Injection point.
     * Only called for library pages that are not a Library tab root, such as Subscriptions.
     * On cold start no root tab is active yet, and the first page that opens is the start page.
     *
     * @param activeRootTag The tag of the active root tab, or null if no root tab is active yet.
     */
    @Nullable
    public static String overrideActiveRootTag(@Nullable String activeRootTag) {
        if (activeRootTag == null && Settings.CHANGE_START_PAGE.get() == StartPage.SUBSCRIPTIONS) {
            Logger.printDebug(() -> "Opening start page in the Library tab");
            return StartPage.LIBRARY.id;
        }

        return activeRootTag;
    }

    public static void overrideIntentActionOnCreate(Activity activity, @Nullable Bundle savedInstanceState) {
        if (savedInstanceState != null) return;

        StartPage startPage = Settings.CHANGE_START_PAGE.get();
        if (startPage != StartPage.SEARCH) return;

        Intent originalIntent = activity.getIntent();
        if (originalIntent == null) return;

        if (ACTION_MAIN.equals(originalIntent.getAction())) {
            Logger.printDebug(() -> "Cold start: Firing search activity directly");
            Intent searchIntent = new Intent();
            setSearchIntent(activity, searchIntent);
            activity.startActivity(searchIntent);
        }
    }
}
