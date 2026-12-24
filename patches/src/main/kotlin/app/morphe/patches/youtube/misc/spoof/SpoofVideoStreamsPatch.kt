/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.spoof

import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.spoof.microGStreamSpoofingPreferences
import app.morphe.patches.shared.misc.spoof.spoofVideoStreamsPatch
import app.morphe.patches.youtube.misc.extension.hooks.YouTubeApplicationInitFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_39_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_11_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.request.mediaRequestPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint

val spoofVideoStreamsPatch = spoofVideoStreamsPatch(
    extensionClass = "Lapp/morphe/extension/youtube/patches/spoof/SpoofVideoStreamsPatch;",
    mainActivityFingerprint = YouTubeActivityOnCreateFingerprint,
    mainActivityOnCreateFingerprints = listOf(
        YouTubeActivityOnCreateFingerprint,
        YouTubeApplicationInitFingerprint
    ),
    fixParsePlaybackResponseFeatureFlag = {
        true
    },
    fixMediaSessionFeatureFlag = {
        is_20_39_or_greater
    },
    fixReelItemWatchResponseFeatureFlag = {
        // Flag has existed since at least 20.05,
        // but only recently has been causing issues.
        is_20_31_or_greater
    },
    // 21.11 and 21.12 do not have the cuepoint list class, and pass the cuepoint list as bytes.
    restoreMissingCuepointMethod = { is_20_35_or_greater && !is_21_11_or_greater },

    block = {
        compatibleWith(COMPATIBILITY_YOUTUBE)

        dependsOn(
            sharedExtensionPatch,
            userAgentClientSpoofPatch,
            settingsPatch,
            versionCheckPatch,
            mediaRequestPatch,
            microGStreamSpoofingPatch
        )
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
                        // Requires a key and title but the actual text is chosen at runtime.
                        key = "morphe_spoof_video_streams_about",
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.SpoofVideoStreamsSideEffectsPreference"
                    ),
                    NonInteractivePreference(
                        key = "morphe_spoof_video_streams_sign_in_android_vr_about",
                        tag = "app.morphe.extension.youtube.settings.preference.SpoofVideoStreamsSignInPreference",
                        selectable = true,
                    ),
                    NonInteractivePreference(
                        key = "morphe_spoof_video_streams_sign_in_mweb_about",
                        tag = "app.morphe.extension.youtube.settings.preference.SpoofVideoStreamsWebsiteSignInPreference",
                        selectable = true,
                    ),
                    SwitchPreference("morphe_spoof_video_streams_av1", summary = true),
                    SwitchPreference("morphe_spoof_video_streams_player_js_quack", summary = true),
                    ListPreference("morphe_spoof_video_streams_player_js_variant"),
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
                    SwitchPreference("morphe_spoof_video_streams_stats_for_nerds"),
                )
            )
        )
    }
)
