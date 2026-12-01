/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.infocards

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/HideInfoCardsPatch;"
private const val EXTENSION_FILTER = "Lapp/morphe/extension/youtube/patches/components/InfoCardsFilter;"

@Suppress("unused")
val hideInfoCardsPatch = patch(
    name = "Hide info cards",
    description = "Adds an option to hide info cards that creators add in the video player."
) {
    dependsOn(
        sharedExtensionPatch,
        lithoFilterPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_hide_info_cards"),
        )

        // Edit: This old non-litho code may be obsolete and no longer used by any supported versions.
        InfoCardsIncognitoFingerprint.method.apply {
            val filter = methodCall(smali = "Landroid/view/View;->setVisibility(I)V")
            val invokeInstructionIndex = indexOfFirstInstructionOrThrow(filter = filter)
            val register = getInstruction<FiveRegisterInstruction>(invokeInstructionIndex).registerC

            addInstruction(
                invokeInstructionIndex,
                "invoke-static { v$register }, $EXTENSION_CLASS->" +
                        "hideInfoCardsIncognito(Landroid/view/View;)V",
            )
        }

        // Edit: This old non-litho code may be obsolete and no longer used by any supported versions.
        InfoCardsMethodCallFingerprint.let {
            val invokeInterfaceIndex = it.instructionMatches[2].index

            it.method.apply {
                addInstructionsWithLabels(
                    invokeInterfaceIndex,
                    """
                        invoke-static {}, $EXTENSION_CLASS->hideInfoCardsMethodCall()Z
                        move-result t0
                        if-nez t0, :hide_info_cards
                    """,
                    ExternalLabel(
                        "hide_info_cards",
                        getInstruction(invokeInterfaceIndex + 1)
                    )
                )
            }
        }

        // Info cards can also appear as Litho components.
        addLithoFilter(EXTENSION_FILTER)
    }
}
