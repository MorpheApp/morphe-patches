/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.misc.androidauto

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/GoogleMapsMediaControlsPatch;"
private const val PLAYER_STARTUP =
    "Lapp/morphe/extension/music/patches/GoogleMapsMediaControlsPatch\$PlayerStartup;"

@Suppress("unused")
val googleMapsMediaControlsPatch = patch(
    name = "Google Maps media controls",
    description = "Shows recommendations from Home in the media controls of Google Maps without YouTube Music Premium. " +
            "Google Maps only finds YouTube Music if the app keeps its original package name.",
) {
    // Loads the recommendations and already hooks the browse requests of all media browser apps.
    dependsOn(androidAutoPatch)

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)
        hookPlayerStartup()
    }
}

/**
 * YTM delays the startup tasks that report the current song and playback state until Home has loaded,
 * or for 40 seconds if it has no screen. Google Maps starts YTM without a screen,
 * so music plays but the media controls stay empty.
 * Lets the extension run these tasks when Google Maps connects.
 */
private fun hookPlayerStartup() {
    StartupTasksFingerprint.let {
        val playerTasksField = it.instructionMatches.last().fieldReference

        it.classDef.addPatchInterface(
            PLAYER_STARTUP,
            "patch_startPlayer",
            // YTM uses the same arguments after the delay.
            """
                iget-object v0, p0, $playerTasksField
                const/4 v1, 0x2
                const/4 v2, 0x3
                const/4 v3, 0x0
                invoke-virtual { v0, v1, v2, v3 }, ${RunStartupTasksFingerprint.originalMethod}
                return-void
            """
        )

        it.method.apply {
            val index = it.instructionMatches.last().index
            val register = getInstruction<TwoRegisterInstruction>(index).registerB
            addInstruction(
                index + 1,
                "invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->setPlayerStartup($PLAYER_STARTUP)V"
            )
        }
    }
}
