/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.AllowVideoDownloadsPatch;
import app.morphe.extension.reddit.patches.DefaultVideoQualityPatch;
import app.morphe.extension.reddit.patches.DownloadAllFromGalleryPatch;
import app.morphe.extension.reddit.patches.DownloadLocationPatch;
import app.morphe.extension.reddit.patches.HideMediaViewerComponentsPatch;
import app.morphe.extension.reddit.patches.KeepMediaViewerInSubredditPatch;
import app.morphe.extension.reddit.patches.MediaViewerBlackBackgroundPatch;
import app.morphe.extension.reddit.patches.MediaViewerFadePatch;
import app.morphe.extension.reddit.patches.RedgifsAudioPatch;
import app.morphe.extension.reddit.patches.VideoPipPatch;
import app.morphe.extension.reddit.patches.VideoPlaybackSpeedPatch;
import app.morphe.extension.reddit.patches.VideoPlaybackSpeedPatch.PlaybackSpeedControls;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.DownloadLocationPreference;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class MediaPreferenceCategory extends ConditionalPreferenceCategory {
    public MediaPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_media_screen",
                "morphe_media_screen_title", "morphe_media_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return MediaViewerFadePatch.isPatchIncluded() ||
                HideMediaViewerComponentsPatch.isPatchIncluded() ||
                MediaViewerBlackBackgroundPatch.isPatchIncluded() ||
                KeepMediaViewerInSubredditPatch.isPatchIncluded() ||
                VideoPlaybackSpeedPatch.isPatchIncluded() ||
                DefaultVideoQualityPatch.isPatchIncluded() ||
                RedgifsAudioPatch.isPatchIncluded() ||
                VideoPipPatch.isPatchIncluded() ||
                AllowVideoDownloadsPatch.isPatchIncluded() ||
                DownloadAllFromGalleryPatch.isPatchIncluded() ||
                DownloadLocationPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_layout_media_viewer_title",
                group -> addMediaViewerPreferences(context, group));
        addSection(context, "morphe_media_section_video_title",
                group -> addVideoPreferences(context, group));
        addSection(context, "morphe_media_section_downloads_title",
                group -> addDownloadsPreferences(context, group));
    }

    private void addMediaViewerPreferences(Context context, PreferenceGroup group) {
        if (MediaViewerFadePatch.isPatchIncluded()) {
            group.addPreference(new NumberSettingPreference(
                    context,
                    Settings.MEDIA_VIEWER_FADE
            ));
        }

        if (HideMediaViewerComponentsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_JOIN_CONVERSATION_BUTTON
            ));

            if (HideMediaViewerComponentsPatch.isHideOverlayIncluded()) {
                group.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.HIDE_MEDIA_VIEWER_OVERLAY
                ));
            }

            if (HideMediaViewerComponentsPatch.isHideStatusBarIncluded()) {
                group.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.HIDE_MEDIA_VIEWER_STATUS_BAR
                ));
            }
        }

        if (MediaViewerBlackBackgroundPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.MEDIA_VIEWER_BLACK_BACKGROUND
            ));
        }

        if (KeepMediaViewerInSubredditPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.KEEP_MEDIA_VIEWER_IN_SUBREDDIT
            ));
        }
    }

    private void addVideoPreferences(Context context, PreferenceGroup group) {
        if (VideoPlaybackSpeedPatch.isPatchIncluded()) {
            group.addPreference(createPlaybackSpeedControlsPreference(context));
        }

        if (DefaultVideoQualityPatch.isPatchIncluded()) {
            group.addPreference(createVideoQualityPreference(
                    context,
                    Settings.VIDEO_QUALITY_DEFAULT_WIFI
            ));
            group.addPreference(createVideoQualityPreference(
                    context,
                    Settings.VIDEO_QUALITY_DEFAULT_MOBILE
            ));
        }

        if (RedgifsAudioPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.REDGIFS_AUDIO
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.REDGIFS_HD
            ));
        }

        if (VideoPipPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.VIDEO_PIP
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.VIDEO_BACKGROUND_PLAYBACK
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.VIDEO_PIP_SKIP_NSFW
            ));
        }
    }

    private void addDownloadsPreferences(Context context, PreferenceGroup group) {
        if (AllowVideoDownloadsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.ALLOW_VIDEO_DOWNLOADS
            ));
        }

        if (DownloadAllFromGalleryPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DOWNLOAD_ALL_FROM_GALLERY
            ));
        }

        if (DownloadLocationPatch.isPatchIncluded()) {
            group.addPreference(new DownloadLocationPreference(context));
        }
    }

    /**
     * Older app versions cannot speed up a video while it is held, so they only offer the menu.
     */
    private static CustomDialogListPreference createPlaybackSpeedControlsPreference(Context context) {
        CustomDialogListPreference preference = new CustomDialogListPreference(
                context,
                Settings.VIDEO_PLAYBACK_SPEED_CONTROLS
        );
        if (VideoPlaybackSpeedPatch.isHoldToSpeedSupported()) {
            return preference;
        }

        // Without holding, it works the same as the menu.
        if (Settings.VIDEO_PLAYBACK_SPEED_CONTROLS.get() == PlaybackSpeedControls.MENU_AND_HOLD) {
            Settings.VIDEO_PLAYBACK_SPEED_CONTROLS.save(PlaybackSpeedControls.MENU);
        }

        final String holdValue = PlaybackSpeedControls.MENU_AND_HOLD.name();
        final CharSequence[] entries = preference.getEntries();
        final CharSequence[] values = preference.getEntryValues();
        List<CharSequence> keptEntries = new ArrayList<>();
        List<CharSequence> keptValues = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            if (!holdValue.contentEquals(values[i])) {
                keptEntries.add(entries[i]);
                keptValues.add(values[i]);
            }
        }
        preference.setEntries(keptEntries.toArray(new CharSequence[0]));
        preference.setEntryValues(keptValues.toArray(new CharSequence[0]));

        return preference;
    }

    /**
     * Both default video quality settings use the same quality entries.
     */
    private static CustomDialogListPreference createVideoQualityPreference(Context context, IntegerSetting setting) {
        CustomDialogListPreference preference = new CustomDialogListPreference(context);
        preference.setKey(setting.key);
        preference.setTitle(str(setting.key + "_title"));
        preference.setEntries(ResourceUtils.getStringArray("morphe_video_quality_default_entries"));
        preference.setEntryValues(ResourceUtils.getStringArray("morphe_video_quality_default_entry_values"));
        return preference;
    }
}
