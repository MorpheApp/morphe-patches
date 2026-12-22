/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.disableupdates

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.ModernRelateVideoOverlayFingerprint
import app.morphe.patches.youtube.shared.RelateVideoOverlayLayoutParamFingerprint
import app.morphe.util.insertLiteralOverride

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/DisableLayoutUpdatesPatch;"

val disableLayoutUpdatesPatch = patch(
    name = "Disable layout updates",
    description = "Adds an option to disable server side layout updates and use an older UI.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.MISC.addPreferences(
            SwitchPreference("morphe_disable_layout_updates", summary = true)
        )

        CronetHeaderFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index

                addInstructions(
                    index,
                    """
                        invoke-static { p1, p2 }, $EXTENSION_CLASS->disableLayoutUpdates(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
                        move-result-object p2
                    """
                )
            }
        }

        // Without the cold config data, the server sends the related videos of fullscreen for an older layout,
        // and the modern related video overlay is then shown half open over the seekbar (#5871).
        // If the layout updates are not disabled the flags are not changed, as the overlay
        // of the older layout does not show the modern related videos correctly (#6797).
        listOf(
            ModernRelateVideoOverlayFingerprint,
            RelateVideoOverlayLayoutParamFingerprint
        ).forEach { fingerprint ->
            fingerprint.clearMatch()
            fingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->fixRelatedVideoOverlay(Z)Z"
                )
            }
        }
    }
}
