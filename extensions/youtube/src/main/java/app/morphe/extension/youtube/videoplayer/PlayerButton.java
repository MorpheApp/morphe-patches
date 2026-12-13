/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6339
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Buttons that can be moved between the top and the bottom of the player.
 * Declared in the default order, from left to right. The names are saved in the settings.
 */
public enum PlayerButton {
    DEARROW_VOTE(true, Settings.DEARROW_VOTE_BUTTON, "morphe_yt_dearrow"),
    SPONSOR_BLOCK_VOTING(true, Settings.SB_VOTING_BUTTON, "morphe_sb_voting"),
    SPONSOR_BLOCK_CREATE_SEGMENT(true, Settings.SB_CREATE_NEW_SEGMENT, "morphe_sb_logo"),
    SERIES_TRACKER(true, Settings.SERIES_TRACKER_BUTTON, "morphe_series_tracker_button"),
    SAVE_TO_WATCH_LATER(true, Settings.SAVE_TO_WATCH_LATER_OVERLAY_BUTTON, "morphe_save_to_watch_later_button"),
    RELOAD_VIDEO(true, Settings.RELOAD_VIDEO_BUTTON, "morphe_reload_video_button"),
    PLAYLIST_PANEL(true, Settings.PLAYLIST_PANEL_BUTTON, "yt_outline_experimental_playlist_vd_theme_24"),
    PLAY_ALL(true, Settings.PLAY_ALL_BUTTON, "morphe_play_all_button"),
    PICTURE_IN_PICTURE(true, Settings.PIP_OVERLAY_BUTTON, "morphe_pip_button"),
    LOOP_VIDEO(true, Settings.LOOP_VIDEO_BUTTON, "morphe_loop_video_button_on"),
    EXTERNAL_DOWNLOAD(true, Settings.EXTERNAL_DOWNLOADER_OVERLAY_BUTTON, "morphe_yt_download_button"),

    AUTOPLAY(false, Settings.AUTOPLAY_CONTROL, null),
    COPY_VIDEO_LINK(false, Settings.COPY_VIDEO_LINK_BUTTON, "morphe_yt_copy"),
    FULLSCREEN_VIDEO_SCALE(false, Settings.FULLSCREEN_VIDEO_SCALE_BUTTON, "morphe_fullscreen_video_scale_fit"),
    FULLSCREEN_VIDEO_ALIGNMENT(false, Settings.FULLSCREEN_VIDEO_ALIGNMENT_BUTTON,
            "morphe_fullscreen_video_alignment_center"),
    GHOST_PLAY(false, Settings.GHOST_PLAY_PLAYER_BUTTON, "morphe_ghost_play_button_off"),
    MUTE_VIDEO(false, Settings.MUTE_VIDEO_BUTTON, "morphe_mute_video_button_off"),
    NICONICO_COMMENTS(false, Settings.NICONICO_COMMENTS, "morphe_niconico_comments_button_on"),
    PLAYBACK_SPEED(false, Settings.PLAYBACK_SPEED_DIALOG_BUTTON, null),
    REPLAY_VIDEO(false, Settings.REPLAY_VIDEO_BUTTON, "morphe_replay_video_button"),
    VIDEO_BOOKMARKS_LIBRARY(false, Settings.VIDEO_BOOKMARKS_LIBRARY_BUTTON, "morphe_video_bookmark_library"),
    VIDEO_BOOKMARK(false, Settings.VIDEO_BOOKMARKS_BUTTON, "morphe_video_bookmark"),
    VIDEO_DELAY(false, Settings.VIDEO_DELAY_OVERLAY_BUTTON, null),
    VIDEO_QUALITY(false, Settings.VIDEO_QUALITY_DIALOG_BUTTON, null),
    VOICE_OVER_TRANSLATION(false, Settings.VOT_ENABLED, "morphe_yt_vot");

    final boolean topByDefault;

    /**
     * Setting that turns the button on.
     */
    public final BooleanSetting setting;

    /**
     * Base name of the icon, or null if the button shows text.
     */
    @Nullable
    public final String iconBaseName;

    PlayerButton(boolean topByDefault, BooleanSetting setting, @Nullable String iconBaseName) {
        this.topByDefault = topByDefault;
        this.setting = setting;
        this.iconBaseName = iconBaseName;
    }

    /**
     * @return If the button is turned on in the settings.
     */
    public boolean isTurnedOn() {
        return setting.isAvailable() && setting.get();
    }
}
