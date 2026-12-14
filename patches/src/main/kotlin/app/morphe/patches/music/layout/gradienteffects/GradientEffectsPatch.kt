/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.gradienteffects

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.layout.miniplayer.SwitchToggleColorFingerprint
import app.morphe.patches.music.layout.miniplayer.SwitchToggleColorLegacyFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.music.misc.playservice.is_9_32_or_greater
import app.morphe.patches.music.misc.playservice.is_9_50_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/GradientEffectsPatch;"

private const val GRADIENT_EFFECTS_FILTER =
    "Lapp/morphe/extension/music/patches/components/GradientEffectsFilter;"

@Suppress("unused")
val gradientEffectsPatch = patch(
    name = "Gradient effects",
    description = "Adds options to disable gradient background effects in the player, Home tab, and playlist or album headers."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        lithoFilterPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.APPEARANCE.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_gradient_effects_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_disable_player_background_gradient", summary = true),
                    SwitchPreference("morphe_music_disable_home_tab_gradient", summary = true),
                    SwitchPreference("morphe_music_disable_header_gradient", summary = true),
                )
            )
        )

        addLithoFilter(GRADIENT_EFFECTS_FILTER)

        PlayerBackgroundGradientFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->disablePlayerBackgroundGradient()Z
                move-result t0
                if-eqz t0, :skip
                invoke-static {}, $EXTENSION_CLASS->getPlayerBackgroundColor()I
                move-result p1
                move p2, p1
                :skip
                nop
            """
        )

        val playerBottomSheetColorFingerprint = if (is_9_50_or_greater) {
            PlayerBottomSheetColorStaticFingerprint
        } else {
            PlayerBottomSheetColorFingerprint
        }
        playerBottomSheetColorFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->disablePlayerBackgroundGradient()Z
                move-result t0
                if-eqz t0, :skip
                invoke-static {}, $EXTENSION_CLASS->getPlayerBackgroundColor()I
                move-result t0
                return t0
                :skip
                nop
            """
        )

        // The colors of the album art also color the audio/video switch.
        // Give it the colors the app uses without album art.
        val (switchToggleColorFingerprint, colorSchemeMatchIndex) = if (is_9_32_or_greater) {
            SwitchToggleColorFingerprint to 1
        } else {
            SwitchToggleColorLegacyFingerprint to 0
        }
        switchToggleColorFingerprint.let {
            val colorSchemeField = it.instructionMatches[colorSchemeMatchIndex].fieldReference

            it.method.addInstructions(
                0,
                """
                    invoke-static {}, $EXTENSION_CLASS->disablePlayerBackgroundGradient()Z
                    move-result t0
                    if-eqz t0, :skip
                    sget-object p1, $colorSchemeField
                    :skip
                    nop
                """
            )
        }

        HomeTabBackdropFingerprint.let {
            it.method.apply {
                val checkCastIndex = it.instructionMatches.last().index
                val viewRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

                addInstruction(
                    checkCastIndex + 1,
                    "invoke-static { v$viewRegister }, " +
                            "$EXTENSION_CLASS->hideHomeBackdrop(Landroid/view/View;)V"
                )
            }
        }
    }
}
