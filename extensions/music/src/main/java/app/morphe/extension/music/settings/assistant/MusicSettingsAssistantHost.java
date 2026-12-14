/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.assistant;

import android.app.Activity;
import android.content.Intent;

import java.util.List;
import java.util.Set;

import androidx.annotation.Nullable;

import app.morphe.extension.assistant.ActivitySettingsAssistantHost;
import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.assistant.SettingsAssistant;
import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

public final class MusicSettingsAssistantHost extends ActivitySettingsAssistantHost {
    private static final String APP_NAME = "YouTube Music";
    private static final String YOUTUBE_MUSIC_SETTINGS_ACTIVITY_CLASS =
            "com.google.android.apps.youtube.music.settings.SettingsCompatActivity";
    private static final String EXTRA_SHOW_FRAGMENT = ":android:show_fragment";
    private static final String EXTRA_NO_HEADERS = ":android:no_headers";

    private static final Set<String> LOOK_SCREEN_KEYS = Set.of(
            "morphe_general_screen",
            "morphe_appearance_screen",
            "morphe_navigation_screen",
            "morphe_feed_screen"
    );

    private static final List<String> EXTRA_APP_WORDS = List.of(
            "music", "song", "songs", "album", "artist", "playlist", "lyrics",
            "player", "playback", "quality", "video", "sponsor", "dislike",
            "scrobbling", "discord", "feed", "tab", "ads"
    );

    private static final List<String> EXTRA_STOP_WORDS = List.of("youtube", "music");

    /**
     * Injection point.
     */
    @SuppressWarnings("unused")
    public static void onMainActivityCreated(Activity activity) {
        SettingsAssistant.onMainActivityCreated(activity,
                !SharedYouTubeSettings.SETTINGS_INITIALIZED.get());
    }

    /**
     * Adds the assistant to the search bar of the settings.
     */
    public static void attach(Activity activity, BaseSearchViewController controller) {
        controller.setSearchAssistant(SettingsAssistant.createSearchAssistant(
                new MusicSettingsAssistantHost(activity)));
    }

    private MusicSettingsAssistantHost(Activity activity) {
        super(activity);
    }

    @Nullable
    @Override
    public BaseSearchViewController getSearchController() {
        return MusicActivityHook.searchViewController;
    }

    @Override
    public String getAppName() {
        return APP_NAME;
    }

    @Override
    public Set<String> getLookScreenKeys() {
        return LOOK_SCREEN_KEYS;
    }

    @Override
    public List<String> getExtraAppWords() {
        return EXTRA_APP_WORDS;
    }

    @Override
    public List<String> getExtraStopWords() {
        return EXTRA_STOP_WORDS;
    }

    @Override
    public List<BuiltInSetting> getBuiltInSettings() {
        return MusicBuiltInSettings.get(this::openBuiltIn);
    }

    private void openBuiltIn(@Nullable String page) {
        Activity activity = getActivity();
        if (activity == null || AbstractPreferenceFragment.showRestartDialogIfNeeded(activity)) {
            return;
        }
        try {
            Intent intent = new Intent();
            intent.setClassName(activity, YOUTUBE_MUSIC_SETTINGS_ACTIVITY_CLASS);
            if (canLoadPage(activity, page)) {
                intent.putExtra(EXTRA_SHOW_FRAGMENT, page);
                intent.putExtra(EXTRA_NO_HEADERS, true);
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            }
            activity.startActivity(intent);
            activity.finish();
        } catch (Exception ex) {
            Logger.printDebug(() -> "openBuiltIn failure", ex);
        }
    }

    private static boolean canLoadPage(Activity activity, @Nullable String page) {
        if (page == null) {
            return false;
        }
        try {
            Class.forName(page, false, activity.getClassLoader());
            return true;
        } catch (Exception | LinkageError ex) {
            Logger.printDebug(() -> "canLoadPage failure: " + ex);
            return false;
        }
    }
}
