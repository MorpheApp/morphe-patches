/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.assistant;

import android.app.Activity;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Set;

import app.morphe.extension.assistant.ActivitySettingsAssistantHost;
import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.assistant.SettingsAssistant;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;

public final class YouTubeSettingsAssistantHost extends ActivitySettingsAssistantHost {
    private static final String APP_NAME = "YouTube";
    private static final String YOUTUBE_SETTINGS_ACTIVITY_CLASS =
            "com.google.android.apps.youtube.app.settings.SettingsActivity";
    private static final String EXTRA_NAVIGATE_BACK_FINISHES =
            "com.google.android.apps.youtube.app.settings.NavigateBackFinishes";

    private static final Set<String> LOOK_SCREEN_KEYS = Set.of(
            "morphe_appearance_screen",
            "morphe_general_screen",
            "morphe_navigation_screen",
            "morphe_feed_screen"
    );

    private static final List<String> EXTRA_APP_WORDS = List.of(
            "youtube", "video", "videos", "short", "shorts", "player", "playback",
            "quality", "subtitle", "subtitles", "caption", "captions", "channel",
            "playlist", "comment", "feed", "sponsor", "dislike", "thumbnail",
            "title", "miniplayer", "seekbar", "gesture", "swipe", "discord"
    );

    private static final List<String> EXTRA_STOP_WORDS = List.of("youtube");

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
                new YouTubeSettingsAssistantHost(activity)));
    }

    private YouTubeSettingsAssistantHost(Activity activity) {
        super(activity);
    }

    @Nullable
    @Override
    public BaseSearchViewController getSearchController() {
        return YouTubeActivityHook.searchViewController;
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
        return YouTubeBuiltInSettings.get(page -> openSettingsPage(
                YOUTUBE_SETTINGS_ACTIVITY_CLASS, EXTRA_NAVIGATE_BACK_FINISHES, page));
    }
}
