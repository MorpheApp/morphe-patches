/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.refresh

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/GlassRefreshIndicatorPatch;"

@Suppress("unused")
val glassRefreshIndicatorPatch = patch(
    name = "Glass refresh indicator",
    description = "Adds an option to show the circle of pull to refresh as glass, with the feed blurred behind it."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.GLASS_PLACES.addPreferences(
            SwitchPreference("morphe_refresh_indicator_glass", summary = true)
        )

        SwipeRefreshLayoutConstructorFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val circleRegister = getInstruction<FiveRegisterInstruction>(index).registerD

                addInstruction(
                    index + 1,
                    "invoke-static { v$circleRegister }, $EXTENSION_CLASS->" +
                            "onRefreshIndicatorCreated(Landroid/view/View;)V"
                )
            }
        }
    }
}
