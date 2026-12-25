/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.misc.spoof

import app.morphe.patches.music.misc.extension.hooks.YouTubeMusicApplicationInitFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_24_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.request.mediaRequestPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.spoof.microGStreamSpoofingPreferences
import app.morphe.patches.shared.misc.spoof.spoofVideoStreamsPatch

val spoofVideoStreamsPatch = spoofVideoStreamsPatch(
    extensionClass = "Lapp/morphe/extension/music/patches/spoof/SpoofVideoStreamsPatch;",
    mainActivityFingerprint = MusicActivityOnCreateFingerprint,
    mainActivityOnCreateFingerprints = listOf(
        MusicActivityOnCreateFingerprint,
        YouTubeMusicApplicationInitFingerprint
    ),
    fixParsePlaybackResponseFeatureFlag = { !is_9_24_or_greater },
    fixMediaSessionFeatureFlag = { true },
    fixReelItemWatchResponseFeatureFlag = { false },
    // Only 8.35 to 9.11 needed this, and those versions are no longer supported.
    restoreMissingCuepointMethod = { false },

    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            versionCheckPatch,
            userAgentClientSpoofPatch,
            mediaRequestPatch,
            microGStreamSpoofingPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    },

    executeBlock = {
        PreferenceScreen.MISC.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_spoof_video_streams_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    noTitleUnsortedPreferenceCategory(microGStreamSpoofingPreferences),
                    SwitchPreference(
                        key = "morphe_spoof_video_streams",
                        titleKey = "morphe_spoof_video_streams_screen_title",
                        summary = true,
                        tag = "app.morphe.extension.shared.settings.preference.SpoofVideoStreamsSwitchPreference"
                    ),
                    ListPreference("morphe_spoof_video_streams_client_type"),
                    NonInteractivePreference(
                        key = "morphe_spoof_video_streams_sign_in_android_vr_about",
                        tag = "app.morphe.extension.music.settings.preference.SpoofVideoStreamsSignInPreference",
                        selectable = true,
                    ),
                    NonInteractivePreference(
                        key = "morphe_spoof_video_streams_sign_in_mweb_about",
                        tag = "app.morphe.extension.music.settings.preference.SpoofVideoStreamsWebsiteSignInPreference",
                        selectable = true,
                    ),
                    SwitchPreference("morphe_spoof_video_streams_player_js_quack", summary = true),
                    TextPreference(
                        "morphe_spoof_video_streams_player_js_scriptlets",
                        inputType = InputType.TEXT_MULTI_LINE,
                        hintKey = "morphe_spoof_video_streams_player_js_scriptlets_hint"
                    ),
                    TextPreference(
                        "morphe_spoof_video_streams_website_scriptlets",
                        inputType = InputType.TEXT_MULTI_LINE,
                        hintKey = "morphe_spoof_video_streams_website_scriptlets_hint"
                    ),
                )
            )
        )
    }
)
