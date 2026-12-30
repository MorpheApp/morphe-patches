/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5082
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 * https://github.com/MorpheApp/morphe-patches/pull/6001
 * https://github.com/MorpheApp/morphe-patches/pull/6024
 * https://github.com/MorpheApp/morphe-patches/pull/6651
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.animatedartwork

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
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
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/animatedartwork/AnimatedArtworkPatch;"

@Suppress("unused")
val animatedArtworkPatch = patch(
    name = "Animated artwork",
    description = "Adds options to show the animated artwork of Spotify (Canvas), " +
            "Apple Music and Yandex Music (video shots) in the player, " +
            "to show the player action buttons with a glass style, " +
            "and to show the album art of the player with square corners."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        mediaSessionHookPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.GLASS_PLACES.addPreferences(
            SwitchPreference("morphe_music_glass_action_buttons", titleKey = "morphe_action_buttons_screen_title", summary = true)
        )
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_animated_artwork_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    seekBarPreference(
                        "morphe_music_artwork_background_brightness",
                        summaryKey = null,
                        selectable = true
                    ),
                    SwitchPreference("morphe_music_artwork_background_hide_bottom_gradient", summary = true),
                    SwitchPreference("morphe_music_sharp_album_art_corners", summary = true),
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

        // The player card that holds the artwork rounds its corners.
        WatchWhileLayoutConstructorFingerprint.method.hookGetDimensionPixelSize(TYPED_ARRAY_CLASS)

        // The artwork pages shown while swiping to another track round their corners too.
        SwipeableThumbnailAdapterConstructorFingerprint.method.hookGetDimensionPixelSize(RESOURCES_CLASS)
    }
}

/**
 * Replaces every getDimensionPixelSize call of the method with a static extension call
 * that takes the same arguments.
 */
private fun MutableMethod.hookGetDimensionPixelSize(definingClass: String) {
    findInstructionIndicesReversedOrThrow(
        methodCall(definingClass = definingClass, name = "getDimensionPixelSize")
    ).forEach { index ->
        val instruction = getInstruction(index)
        val parameters = instruction.getReference<MethodReference>()!!.parameterTypes.joinToString("")
        val registers = instruction.registersUsed.joinToString { "v$it" }

        replaceInstruction(
            index,
            "invoke-static { $registers }, " +
                    "$EXTENSION_CLASS->getDimensionPixelSize($definingClass$parameters)I"
        )
    }
}
