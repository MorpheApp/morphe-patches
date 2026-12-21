/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.playercontrols

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val EXTENSION_HIDER_CLASS =
    "Lapp/morphe/extension/youtube/patches/PlayerControlsHider;"

private const val EXTENSION_OVERLAY_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/PlayerControlsHider$Overlay;"

/**
 * Lets a patch stop the player controls from being shown, for the times when the player was asked
 * to pause or seek by something other than the person watching.
 */
internal val playerControlsHiderPatch = bytecodePatch {
    dependsOn(sharedExtensionPatch)

    execute {
        PlayerControlsShowFingerprint.method.addInstructionsWithLabels(
            0,
            """
                invoke-static { p0 }, $EXTENSION_HIDER_CLASS->setControlsOverlay($EXTENSION_OVERLAY_INTERFACE)V
                invoke-static { }, $EXTENSION_HIDER_CLASS->shouldSuppressControls()Z
                move-result t0
                if-eqz t0, :show
                return-void
                :show
                nop
            """
        )

        // Hiding is the player's own, so that controls already on screen when a patch takes over
        // leave the same way they would have on their own.
        PlayerControlsHideFingerprint.classDef.addPatchInterface(
            EXTENSION_OVERLAY_INTERFACE,
            "patch_hideControlsOverlay",
            PlayerControlsHideFingerprint.method
        )
    }
}
