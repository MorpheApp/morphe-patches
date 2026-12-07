/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.playerbackground

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.layout.miniplayer.SwitchToggleColorFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/DisablePlayerBackgroundGradientPatch;"

@Suppress("unused")
val disablePlayerBackgroundGradientPatch = patch(
    name = "Disable player background gradient",
    description = "Adds an option to disable the album-art gradient background color effect in the music player."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_disable_player_background_gradient", summary = true)
        )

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

        PlayerBottomSheetColorFingerprint.method.addInstructions(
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

        SwitchToggleColorFingerprint.methodOrNull?.apply {
            val defaultColorSchemeIndex = indexOfFirstInstructionOrThrow(Opcode.SGET_OBJECT)
            val defaultColorSchemeField =
                getInstruction<ReferenceInstruction>(defaultColorSchemeIndex).getReference<FieldReference>()!!

            addInstructions(
                0,
                """
                    invoke-static {}, $EXTENSION_CLASS->disablePlayerBackgroundGradient()Z
                    move-result t0
                    if-eqz t0, :skip
                    sget-object p1, $defaultColorSchemeField
                    :skip
                    nop
                """
            )
        }
    }
}
