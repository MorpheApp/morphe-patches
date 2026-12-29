/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.voiceovertranslation

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.information.videoTimeHook
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.volume.playerVolumeHookPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/voiceovertranslation/VoiceOverTranslationPatch;"

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/VoiceOverTranslationButton;"

val voiceOverTranslationPatch = patch(
    name = "Voice over translation",
    description = "Adds additional voice over languages using text-to-speech synchronized to the video playback.",
) {
    dependsOn(
        sharedExtensionPatch,
        videoInformationPatch,
        playerTypeHookPatch,
        playerOverlayButtonsHookPatch,
        playerVolumeHookPatch,
        // Used to download the audio of videos for Yandex.
        authHookPatch,
        fixProtoLibraryPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        copyPlayerButtonIcons("voiceovertranslationbutton", "morphe_yt_vot")

        PreferenceScreen.VIDEO_AUDIO.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_vot_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_vot_enabled", titleKey = "morphe_vot_screen_title", summary = true),
                    ListPreference("morphe_vot_caption_language"),
                    // Has the key of a setting, so the settings that depend on the voice lead to it.
                    NonInteractivePreference("morphe_vot_yandex_voice",
                        titleKey = "morphe_vot_tts_voice_type",
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.VoiceOverTranslationVoicePreference",
                        selectable = true),
                    seekBarPreference("morphe_vot_max_speech_rate", selectable = true),
                    ListPreference("morphe_vot_translation_service"),
                    NonInteractivePreference("morphe_vot_openrouter_info",
                        titleKey = "morphe_vot_service_openrouter",
                        tag = "app.morphe.extension.youtube.settings.preference.VoiceOverTranslationOpenRouterInfoPreference",
                        selectable = true),
                    TextPreference("morphe_vot_openrouter_api_key"),
                    TextPreference("morphe_vot_openrouter_model",
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.VoiceOverTranslationModelPreference"),
                    NonInteractivePreference("morphe_vot_mymemory_info",
                        titleKey = "morphe_vot_service_mymemory",
                        tag = "app.morphe.extension.youtube.settings.preference.VoiceOverTranslationMyMemoryInfoPreference",
                        selectable = true),
                    TextPreference("morphe_vot_mymemory_email"),
                    PreferenceCategory(
                        key = "morphe_vot_yandex_category",
                        titleKey = "morphe_vot_yandex_voice_regular",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = setOf(
                            ListPreference("morphe_vot_yandex_source_language", tag = EXPLAINED_LIST_PREFERENCE),
                            SwitchPreference("morphe_vot_yandex_fallback", summary = true),
                            ListPreference("morphe_vot_yandex_server"),
                            TextPreference("morphe_vot_yandex_custom_server"),
                            NonInteractivePreference("morphe_vot_yandex_account",
                                summaryKey = null,
                                tag = "app.morphe.extension.youtube.settings.preference.VoiceOverTranslationYandexAccountPreference",
                                selectable = true)
                        )
                    )
                )
            )
        )

        hookVideoId("$EXTENSION_CLASS->newVideoLoaded(Ljava/lang/String;)V")
        videoTimeHook(EXTENSION_CLASS, "videoTimeChanged")

        addPlayerBottomButton(EXTENSION_BUTTON)
    }
}
