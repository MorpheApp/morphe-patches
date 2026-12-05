/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.assistant;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.Drawable;

import java.util.List;
import java.util.Set;

import app.morphe.extension.assistant.ToolbarSettingsAssistantHost;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.youtube.patches.HideStatusBarPatch;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;
import app.morphe.extension.youtube.settings.preference.YouTubePreferenceFragment;

final class YouTubeSettingsAssistantHost extends ToolbarSettingsAssistantHost {
    private static final String APP_NAME = "YouTube";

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
            "title", "miniplayer", "seekbar", "gesture", "swipe"
    );

    private static final List<String> EXTRA_STOP_WORDS = List.of("youtube");

    YouTubeSettingsAssistantHost(Context context) {
        super(context);
    }

    @Override
    protected Drawable getBackButtonDrawable() {
        return YouTubePreferenceFragment.getBackButtonDrawable();
    }

    @Override
    public BaseSearchViewController getSearchController() {
        return YouTubeActivityHook.searchViewController;
    }

    @Override
    public String getAppName() {
        return APP_NAME;
    }

    @Override
    public void styleDialog(Dialog dialog) {
        super.styleDialog(dialog);
        HideStatusBarPatch.hideStatusBar(dialog);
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
}
