/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6339
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.FullscreenVideoScaleButton.ScaleButtonMode;
import app.morphe.extension.youtube.videoplayer.PlaybackSpeedDialogButton.SpeedButtonMode;
import app.morphe.extension.youtube.videoplayer.VideoQualityDialogButton.QualityButtonMode;

/**
 * Buttons that can be moved between the top and the bottom of the player.
 * Declared in the default order, from left to right. The names are saved in the settings.
 */
public enum PlayerButton {
    DEARROW_VOTE(true, Settings.DEARROW_VOTE_BUTTON, "morphe_yt_dearrow"),
    SPONSOR_BLOCK_CREATE_SEGMENT(true, Settings.SB_PLAYER_BUTTON, "morphe_sb_logo"),
    SLEEP_TIMER(true, Settings.SLEEP_TIMER_BUTTON, "morphe_sleep_timer_button",
            "yt_outline_moon_z_vd_theme_24", "yt_outline_experimental_sleep_timer_vd_theme_24"),
    SERIES_TRACKER(true, Settings.SERIES_TRACKER_BUTTON, "morphe_series_tracker_button"),
    SAVE_TO_WATCH_LATER(true, Settings.SAVE_TO_WATCH_LATER_OVERLAY_BUTTON, "morphe_save_to_watch_later_button",
            "yt_outline_clock_black_24", "yt_outline_experimental_clock_vd_theme_24"),
    RELOAD_VIDEO(true, Settings.RELOAD_VIDEO_BUTTON, "morphe_reload_video_button"),
    PLAYLIST_PANEL(true, Settings.PLAYLIST_PANEL_BUTTON, "morphe_playlist_panel_button",
            "yt_outline_list_play_arrow_black_24", "yt_outline_experimental_playlist_vd_theme_24"),
    PLAY_ALL(true, Settings.PLAY_ALL_BUTTON, "morphe_play_all_button"),
    PICTURE_IN_PICTURE(true, Settings.PIP_OVERLAY_BUTTON, "morphe_pip_button",
            "yt_outline_picture_in_picture_black_24", "yt_outline_experimental_picture_in_picture_vd_theme_24"),
    LOOP_VIDEO(true, Settings.LOOP_VIDEO_BUTTON, "morphe_loop_video_button_on"),
    EXTERNAL_DOWNLOAD(true, Settings.EXTERNAL_DOWNLOADER_OVERLAY_BUTTON, "morphe_yt_download_button",
            "yt_outline_download_black_24", "yt_outline_experimental_download_vd_theme_24"),

    AUTOPLAY(false, Settings.AUTOPLAY_CONTROL, null),
    COPY_VIDEO_LINK(false, Settings.COPY_VIDEO_LINK_BUTTON, "morphe_yt_copy"),
    FULLSCREEN_VIDEO_SCALE(false, Settings.FULLSCREEN_VIDEO_SCALE_BUTTON,
            () -> Settings.FULLSCREEN_VIDEO_SCALE_BUTTON.get() != ScaleButtonMode.OFF, "morphe_fullscreen_video_scale_fit"),
    FULLSCREEN_VIDEO_ALIGNMENT(false, Settings.FULLSCREEN_VIDEO_ALIGNMENT_BUTTON,
            "morphe_fullscreen_video_alignment_center"),
    GHOST_PLAY(false, Settings.GHOST_PLAY_PLAYER_BUTTON, "morphe_ghost_play_button_off"),
    MUTE_VIDEO(false, Settings.MUTE_VIDEO_BUTTON, "morphe_mute_video_button_off",
            "yt_outline_volume_on_black_24", "yt_outline_experimental_volume_max_vd_theme_24"),
    NICONICO_COMMENTS(false, Settings.NICONICO_COMMENTS, "morphe_niconico_comments_button_on"),
    PLAYBACK_SPEED(false, Settings.PLAYBACK_SPEED_BUTTON,
            () -> Settings.PLAYBACK_SPEED_BUTTON.get() != SpeedButtonMode.OFF, null),
    REPLAY_VIDEO(false, Settings.REPLAY_VIDEO_BUTTON, "morphe_replay_video_button"),
    VIDEO_BOOKMARKS_LIBRARY(false, Settings.VIDEO_BOOKMARKS_LIBRARY_BUTTON, "morphe_video_bookmark_library"),
    VIDEO_BOOKMARK(false, Settings.VIDEO_BOOKMARKS_BUTTON, "morphe_video_bookmark"),
    VIDEO_DELAY(false, Settings.VIDEO_DELAY_OVERLAY_BUTTON, null),
    VIDEO_QUALITY(false, Settings.VIDEO_QUALITY_BUTTON,
            () -> Settings.VIDEO_QUALITY_BUTTON.get() != QualityButtonMode.OFF, null),
    VOICE_OVER_TRANSLATION(false, Settings.VOT_ENABLED, "morphe_yt_vot");

    final boolean topByDefault;

    /**
     * Setting that turns the button on.
     */
    public final Setting<?> setting;

    private final BooleanSupplier isSettingOn;

    /**
     * Base name of the icon, or null if the button shows text.
     */
    @Nullable
    public final String iconBaseName;

    /**
     * Icons of the app for the thin and bold styles, or null if the patch of the button adds these icons.
     */
    @Nullable
    private final String appRegularIcon;
    @Nullable
    private final String appBoldIcon;

    PlayerButton(boolean topByDefault, BooleanSetting setting, @Nullable String iconBaseName) {
        this(topByDefault, setting, iconBaseName, null, null);
    }

    PlayerButton(boolean topByDefault, Setting<?> setting, BooleanSupplier isSettingOn, @Nullable String iconBaseName) {
        this(topByDefault, setting, isSettingOn, iconBaseName, null, null);
    }

    PlayerButton(boolean topByDefault, BooleanSetting setting, @Nullable String iconBaseName,
                 @Nullable String appRegularIcon, @Nullable String appBoldIcon) {
        this(topByDefault, setting, setting::get, iconBaseName, appRegularIcon, appBoldIcon);
    }

    PlayerButton(boolean topByDefault, Setting<?> setting, BooleanSupplier isSettingOn, @Nullable String iconBaseName,
                 @Nullable String appRegularIcon, @Nullable String appBoldIcon) {
        this.topByDefault = topByDefault;
        this.setting = setting;
        this.isSettingOn = isSettingOn;
        this.iconBaseName = iconBaseName;
        this.appRegularIcon = appRegularIcon;
        this.appBoldIcon = appBoldIcon;
    }

    /**
     * @return If the thin and bold icons are icons of the app, which can be black or have the color of the theme.
     */
    boolean hasAppIcons() {
        return appRegularIcon != null && appBoldIcon != null;
    }

    /**
     * @return Drawable name of the selected icon style. Only for a button that has an icon.
     */
    public String getIconName() {
        Objects.requireNonNull(iconBaseName);
        return hasAppIcons()
                ? PlayerIcons.name(iconBaseName, appRegularIcon, appBoldIcon)
                : PlayerIcons.name(iconBaseName);
    }

    /**
     * @return Drawable of the selected icon style. Only for a button that has an icon.
     */
    public int getIconId() {
        return ResourceUtils.getIdentifierOrThrow(ResourceType.DRAWABLE, getIconName());
    }

    /**
     * @return If the button is turned on in the settings and has its icon.
     */
    public boolean isTurnedOn() {
        // The setting stays on if the app is patched again without the patch that adds the icon.
        return setting.isAvailable() && isSettingOn.getAsBoolean()
                && (iconBaseName == null
                || ResourceUtils.getIdentifier(ResourceType.DRAWABLE, getIconName()) != 0);
    }
}
