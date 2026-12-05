/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.assistant;

import android.content.Context;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.util.List;
import java.util.Set;

import app.morphe.extension.assistant.ToolbarSettingsAssistantHost;
import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.music.settings.preference.MusicPreferenceFragment;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.shared.theme.ThemeUtils;

final class MusicSettingsAssistantHost extends ToolbarSettingsAssistantHost {
    private static final String APP_NAME = "YouTube Music";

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

    MusicSettingsAssistantHost(Context context) {
        super(context);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected Drawable getBackButtonDrawable() {
        Drawable navigationIcon = MusicPreferenceFragment.getBackButtonDrawable();
        int color = ThemeUtils.getAppForegroundColor();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            navigationIcon.setColorFilter(new BlendModeColorFilter(color, BlendMode.SRC_IN));
        } else {
            navigationIcon.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        return navigationIcon;
    }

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
}
