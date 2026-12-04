/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.subredditdialog

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/RemoveSubRedditDialogPatch;"

@Suppress("unused")
val removeSubRedditDialogPatch = patch(
    name = "Remove subreddit dialog",
    description = "Adds options to remove the NSFW community warning, mature post and notifications suggestion dialogs by dismissing them automatically."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch
    )

    execute {
        mapOf(
            FrequentUpdatesHandlerFingerprint to "spoofLoggedInStatus",
            NSFWAlertEmitFingerprint to "spoofHasBeenVisitedStatus"
        ).forEach { (fingerprint, methodName) ->
            fingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[2].index
                    val register =
                        getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->$methodName(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        NSFWAlertShowDialogFingerprint.matchAll(1 .. 2).forEach { match ->
            match.let {
                it.method.apply {
                    val index = it.instructionMatches[3].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstruction(
                        index + 1,
                        "invoke-static { v$register }, " +
                                "$EXTENSION_CLASS->dismissNSFWDialog(Ljava/lang/Object;)V"
                    )
                }
            }
        }

        ContinueVerifyNsfwIncognitoFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[0].index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->spoofShownOver18Dialog(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
