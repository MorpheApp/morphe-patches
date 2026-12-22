/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public final class PlayerFlyoutMenuComponentsFilter extends Filter {

    public static final class HideAmbientModeFlyoutMenuAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.DISABLE_AMBIENT_MODE.get() && !Settings.HIDE_SETTINGS_BUTTON.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.DISABLE_AMBIENT_MODE, Settings.HIDE_SETTINGS_BUTTON);
        }
    }

    public static final class HideAudioTrackFlyoutMenuAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !SpoofVideoStreamsPatch.spoofingToClientWithNoMultiAudioStreams()
                    && !Settings.HIDE_SETTINGS_BUTTON.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.SPOOF_VIDEO_STREAMS, Settings.HIDE_SETTINGS_BUTTON);
        }
    }

    public static final class HideAudioTrackFlyoutMenuFooterAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.HIDE_PLAYER_FLYOUT_AUDIO_TRACK.get()
                    && !Settings.HIDE_SETTINGS_BUTTON.get()
                    && !SpoofVideoStreamsPatch.spoofingToClientWithNoMultiAudioStreams();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(
                    Settings.HIDE_PLAYER_FLYOUT_AUDIO_TRACK,
                    Settings.HIDE_SETTINGS_BUTTON,
                    SharedYouTubeSettings.SPOOF_VIDEO_STREAMS
            );
        }
    }

    public static final class HideCaptionsFlyoutMenuHeaderFooterAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.HIDE_PLAYER_FLYOUT_CAPTIONS.get() && !Settings.HIDE_SETTINGS_BUTTON.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.HIDE_PLAYER_FLYOUT_CAPTIONS, Settings.HIDE_SETTINGS_BUTTON);
        }
    }

    public static final class HideQualityFlyoutMenuHeaderFooterAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.HIDE_PLAYER_FLYOUT_QUALITY.get() && !Settings.HIDE_SETTINGS_BUTTON.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.HIDE_PLAYER_FLYOUT_QUALITY, Settings.HIDE_SETTINGS_BUTTON);
        }
    }

    /**
     * Path of the divider flag in the element of a menu item (overflow_menu_item.e). The divider item
     * has the flag instead of the icon and text of an item, and draws the divider component (divider.e).
     */
    private static final int[] MENU_ITEM_DIVIDER_PATH = {1, 168777401, 5, 407694004, 15};

    private static boolean topFlyoutMenuVisible;

    private final StringFilterGroup audioTrackMenuFooter;
    private final StringFilterGroup divider;
    private final ByteArrayFilterGroup flyoutLoopVideoMenuBuffer;
    private final StringFilterGroup flyoutMenu;
    private final ByteArrayFilterGroupList flyoutMenuBufferGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup qualityMenuFooter;
    private final ByteArrayFilterGroup shortsPlayerSettingsAudioTrackButton = new ByteArrayFilterGroup(
            null,
            "audio_track_sheet_content.e"
    );
    private final ByteArrayFilterGroup shortsPlayerSettingsCaptionsButton = new ByteArrayFilterGroup(
            null,
            "closed_captions",
            "closed_caption_" // 20.21
    );
    private final ByteArrayFilterGroup videoPlayerSettingsQualityButton = new ByteArrayFilterGroup(
            null,
            "quality_sheet_header",
            "quick_quality_sheet_content"
    );
    /**
     * Speed item of the video player menu. The quality item of downloaded videos is disabled
     * and has no quality sheet, while live streams have no speed item.
     */
    private final ByteArrayFilterGroup videoPlayerSettingsSpeedButton = new ByteArrayFilterGroup(
            null,
            "playback_rate_selector_menu_sheet",
            "playback_speed_sheet_content"
    );


    public PlayerFlyoutMenuComponentsFilter() {
        audioTrackMenuFooter = new StringFilterGroup(
                Settings.HIDE_PLAYER_FLYOUT_AUDIO_TRACK_FOOTER,
                "audio_track_sheet_footer.e"
        );

        divider = new StringFilterGroup(
                null,
                "|divider.e"
        );

        flyoutMenu = new StringFilterGroup(
                null,
                "overflow_menu_item.e"
        );

        qualityMenuFooter = new StringFilterGroup(
                Settings.HIDE_PLAYER_FLYOUT_QUALITY_FOOTER,
                "quality_sheet_footer.e"
        );

        addPathCallbacks(
                audioTrackMenuFooter,
                divider,
                flyoutMenu,
                qualityMenuFooter
        );

        flyoutLoopVideoMenuBuffer = new ByteArrayFilterGroup(
                null,
                "yt_outline_arrow_repeat_1_",
                "yt_outline_experimental_repeat1_",
                "yt_outline_experimental_play_circle_black_",
                // 21.x: Base64-encoded Protobuf entity key fragment for "_video_loop_entity"
                "X3ZpZGVvX2xvb3BfZW50aXR5"
        );

        flyoutMenuBufferGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_ADDITIONAL_SETTINGS,
                        new String[]{
                                "yt_outline_gear_",
                                "yt_outline_experimental_gear_"
                        },
                        // 21.x: Command that opens the submenu (field 469660771),
                        // when the icon has no name in the buffer.
                        new byte[]{(byte) 0x9A, (byte) 0xC6, (byte) 0xCE, (byte) 0xFF, 0x0D}
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_AMBIENT_MODE,
                        new String[]{
                                "yt_outline_screen_light_",
                                "yt_outline_experimental_ambient_mode_"
                        },
                        // 21.x: Ambient mode toggle command (field 456628506),
                        // when the icon has no name in the buffer.
                        new byte[]{(byte) 0xD2, (byte) 0x91, (byte) 0xF3, (byte) 0xCD, 0x0D}
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_AUDIO_TRACK,
                        "yt_outline_person_",
                        "yt_outline_experimental_person_",
                        "audio_track_sheet_content"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_CAPTIONS,
                        "closed_caption_",
                        "yt_outline_experimental_closed_captions_",
                        "captions_sheet_content"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_HELP,
                        "yt_outline_question_circle_",
                        "yt_outline_experimental_help_circle_",
                        "yt_android_watch"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_LISTEN_WITH_YOUTUBE_MUSIC,
                        "yt_outline_youtube_music_",
                        "yt_outline_experimental_youtube_music_",
                        // 21.x: Link that opens the playing video in YouTube Music,
                        // when the icon has no name in the buffer.
                        "vnd.youtube.music://music.youtube.com/watch?v="
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_LOCK_SCREEN,
                        "yt_outline_lock_",
                        "yt_outline_experimental_lock_",
                        // 21.x: Base64-encoded Protobuf entity key fragment for "lock_mode_state_entity_key"
                        "bG9ja19tb2RlX3N0YXRlX2VudGl0eV9rZXkg"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_ON_THE_GO,
                        "yt_outline_headset_",
                        "yt_outline_experimental_headset_",
                        // 21.x: Premium upsell parameters of the item, when the icon has no name
                        // in the buffer. Each Premium feature has its own parameters.
                        "igkCCA8%3D"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_QUALITY,
                        "yt_outline_adjust_",
                        "yt_outline_experimental_adjust_",
                        "quick_quality_sheet_content",
                        "quality_sheet_header"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_SLEEP_TIMER,
                        "yt_outline_moon_z_",
                        "yt_outline_experimental_sleep_timer_",
                        "sleep_timer_sheet_content"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_SPEED,
                        "yt_outline_play_arrow_half_circle_",
                        "yt_outline_experimental_play_circle_half_dashed_",
                        "playback_rate_selector_menu_sheet"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_STABLE_VOLUME,
                        new String[]{
                                "volume_stable_",
                                "yt_fill_experimental_stable_volume_",
                                "yt_outline_experimental_stable_volume_"
                        },
                        // 21.x: Stable volume toggle command (field 449823757),
                        // when the icon has no name in the buffer.
                        new byte[]{(byte) 0xEA, (byte) 0xC0, (byte) 0xF8, (byte) 0xB3, 0x0D},
                        // 21.x: Stable volume icon types, outline (676) and fill (677), when the icon
                        // has no name in the buffer. The disabled item has no toggle command.
                        new byte[]{(byte) 0xD2, 0x3E, 0x05, 0x0A, 0x03, 0x08, (byte) 0xA4, 0x05},
                        new byte[]{(byte) 0xD2, 0x3E, 0x05, 0x0A, 0x03, 0x08, (byte) 0xA5, 0x05}
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYER_FLYOUT_WATCH_IN_VR,
                        "yt_outline_vr_",
                        "yt_outline_experimental_vr_"
                )
        );
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        if (matchedGroup == audioTrackMenuFooter || matchedGroup == qualityMenuFooter) {
            return true;
        }

        if (matchedGroup == divider) {
            if (Utils.contains(path, "captions_sheet_content.e")) {
                return Settings.HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER.get();
            }
            if (Utils.contains(path, "quick_quality_sheet_content.e")) {
                return Settings.HIDE_PLAYER_FLYOUT_QUALITY_FOOTER.get();
            }
            return Utils.contains(path, "overflow_menu_item.e");
        }

        if (matchedGroup == flyoutMenu) {
            if (contentIndex != 0) {
                return false; // Overflow menu is always the start of the path.
            }

            if (RenderNextElementsPatch.isRenderNextContext(contextInterface) && isMenuItemDivider(buffer)) {
                // RenderNext only has the root, whose buffer is the whole element. The divider item is then
                // drawn with Litho, and its divider component is hidden there.
                return true;
            }

            // Verify that the open flyout menu is the first one and not the 'others'
            // one, by checking the filtering of its quality or speed button.
            // The path already starts with the overflow menu item, while the buffer
            // does not always contain it (20.21 keeps it in a separate buffer).
            boolean videoPlayerFlyout = PlayerType.getCurrent().isMaximizedOrFullscreen()
                    && (videoPlayerSettingsQualityButton.check(buffer).isFiltered()
                    || videoPlayerSettingsSpeedButton.check(buffer).isFiltered());
            boolean shortsPlayerFlyout = ShortsPlayerState.isOpen()
                    && shortsPlayerSettingsCaptionsButton.check(buffer).isFiltered();
            if (videoPlayerFlyout || shortsPlayerFlyout) {
                topFlyoutMenuVisible = true;
            }

            // Shorts also use this player flyout panel
            if (ShortsPlayerState.isOpen()) {
                return (Settings.HIDE_SHORTS_FLYOUT_CAPTIONS.get()
                        && shortsPlayerSettingsCaptionsButton.check(buffer).isFiltered())
                        || (Settings.HIDE_SHORTS_FLYOUT_AUDIO_TRACK.get()
                        && shortsPlayerSettingsAudioTrackButton.check(buffer).isFiltered());
            }

            // 21.x+ fix.
            if (VersionCheckPatch.IS_20_31_OR_GREATER && Utils.contains(path, "bottom_sheet_list_option.e")) {
                return false;
            }

            if (Settings.HIDE_PLAYER_FLYOUT_LOOP_VIDEO.get() || Settings.LOOP_VIDEO_BUTTON.get()) {
                if (flyoutLoopVideoMenuBuffer.check(buffer).isFiltered()) {
                    return true;
                }
            }

            return flyoutMenuBufferGroupList.check(buffer).isFiltered();
        }

        return false;
    }

    /**
     * @param element The bytes of a menu item element (overflow_menu_item.e).
     * @return If the element is the divider item, by its divider flag.
     */
    private static boolean isMenuItemDivider(byte[] element) {
        try {
            int start = 0;
            int end = element.length;
            for (int depth = 0; depth < MENU_ITEM_DIVIDER_PATH.length; depth++) {
                final int field = MENU_ITEM_DIVIDER_PATH[depth];
                final boolean isFlag = depth == MENU_ITEM_DIVIDER_PATH.length - 1;
                CodedInputStream input = CodedInputStream.newInstance(element, start, end - start);
                int messageStart = -1;
                while (!input.isAtEnd()) {
                    final int tag = input.readTag();
                    final int wireType = WireFormat.getTagWireType(tag);
                    if (WireFormat.getTagFieldNumber(tag) != field) {
                        input.skipField(tag);
                    } else if (isFlag && wireType == WireFormat.WIRETYPE_VARINT) {
                        return input.readBool();
                    } else if (!isFlag && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        final int length = input.readRawVarint32();
                        messageStart = start + input.getTotalBytesRead();
                        end = messageStart + length;
                        break;
                    } else {
                        input.skipField(tag);
                    }
                }
                if (messageStart < 0) {
                    return false;
                }
                start = messageStart;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "isMenuItemDivider failure", ex);
        }
        return false;
    }

    public static boolean getTopFlyoutMenuVisible() {
        return topFlyoutMenuVisible;
    }

    public static void resetTopFlyoutMenuVisible() {
        topFlyoutMenuVisible = false;
    }
}
