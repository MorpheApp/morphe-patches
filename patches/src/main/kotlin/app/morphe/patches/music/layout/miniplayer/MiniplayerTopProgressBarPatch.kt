/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6958
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.miniplayer

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/MiniplayerTopProgressBarPatch;"

@Suppress("unused")
val miniplayerTopProgressBarPatch = patch(
    name = "Miniplayer top progress bar",
    description = "Adds an option to show the miniplayer progress bar when the miniplayer is at the top of the screen."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.MINIPLAYER.addPreferences(
            SwitchPreference("morphe_music_miniplayer_top_progress_bar", summary = true)
        )

        val mapperRef = MiniplayerTimeBarPlacementCallFingerprint
            .instructionMatches.first().methodReference

        val mapperMethod = MiniplayerTimeBarPlacementCallFingerprint.classDef.methods.first {
            it.name == mapperRef.name && it.parameterTypes == mapperRef.parameterTypes
                    && it.returnType == mapperRef.returnType
        }

        mapperMethod.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->overrideTimeBarPlacement(Ljava/lang/Enum;)I
                move-result v0
                if-ltz v0, :default_placement
                return v0
                :default_placement
                nop
            """
        )
    }
}
