/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5082
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 * https://github.com/MorpheApp/morphe-patches/pull/6001
 * https://github.com/MorpheApp/morphe-patches/pull/6024
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.animatedartwork

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.mediasession.addSetMetadataHook
import app.morphe.patches.shared.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/animatedartwork/AnimatedArtworkPatch;"

@Suppress("unused")
val animatedArtworkPatch = patch(
    name = "Animated artwork",
    description = "Adds options to show the animated artwork of Spotify (Canvas), " +
            "Apple Music and Yandex Music (video shots) in the player, " +
            "and to show the player action buttons with a glass style."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        mediaSessionHookPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_animated_artwork_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_music_artwork_background_brightness",
                        summaryKey = null,
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    SwitchPreference("morphe_music_glass_action_buttons", summary = true),
                    PreferenceCategory(
                        key = "morphe_music_animated_artwork_sources_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_music_apple_music_artwork", summary = true),
                            SwitchPreference("morphe_music_spotify_canvas", summary = true),
                            NonInteractivePreference(
                                key = "morphe_music_animated_artwork_spotify_token",
                                tag = "app.morphe.extension.music.settings.preference.SpotifyTokenPreference",
                                selectable = true,
                                dependency = "morphe_music_spotify_canvas"
                            ),
                            SwitchPreference("morphe_music_yandex_music_video_shot", summary = true),
                            ListPreference("morphe_music_animated_artwork_priority")
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_music_animated_artwork_fullscreen_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_music_fullscreen_animated_player", summary = true),
                            SwitchPreference("morphe_music_fullscreen_exclude_apple_artwork", summary = true),
                            SwitchPreference("morphe_music_fullscreen_hide_status_bar", summary = true)
                        )
                    ),
                    screenInfoPreferenceCategory(
                        key = "morphe_music_animated_artwork_about_category",
                        preferences = setOf(
                            NonInteractivePreference(
                                key = "morphe_music_animated_artwork_about",
                                titleKey = null,
                                tag = "app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkAboutPreference"
                            )
                        )
                    )
                )
            )
        )

        PlayerThumbnailFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, " +
                            "$EXTENSION_CLASS->setPlayerThumbnail(Landroid/widget/ImageView;)V"
                )
            }
        }

        addSetMetadataHook("$EXTENSION_CLASS->onSetMetadata(Landroid/media/MediaMetadata;)V")
        addSetPlaybackStateHook("$EXTENSION_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V")
    }
}
