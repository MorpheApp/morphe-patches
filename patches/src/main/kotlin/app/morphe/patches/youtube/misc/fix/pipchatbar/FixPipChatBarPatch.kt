package app.morphe.patches.youtube.misc.fix.pipchatbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/FixPipChatBarPatch;"

private const val EXTENSION_MAIN_ACTIVITY_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/FixPipChatBarPatch$MainActivityInterface;"

/**
 * Hides the bar that appears over the PiP video after using live chat text entry,
 * and opens the page of a notification that is tapped while the video plays in PiP.
 */
internal val fixPipChatBarPatch = patch{
    dependsOn(sharedExtensionPatch)

    execute {
        PipModeChangedFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onPipModeChanged(Landroid/app/Activity;Z)V"
        )

        MainActivityNewIntentFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_MAIN_ACTIVITY_INTERFACE,
                "patch_onNewIntent",
                it.method
            )

            it.method.addInstructionsWithLabels(
                0,
                """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->postponeNotificationIntent(Landroid/app/Activity;Landroid/content/Intent;)Z
                    move-result v0
                    if-eqz v0, :open
                    return-void
                    :open
                    nop
                """
            )
        }
    }
}
