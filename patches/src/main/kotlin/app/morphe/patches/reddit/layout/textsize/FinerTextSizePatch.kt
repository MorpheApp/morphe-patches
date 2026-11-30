/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5605
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.textsize

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/FinerTextSizePatch;"

@Suppress("unused")
val finerTextSizePatch = patch(
    name = "Finer text size",
    description = "Adds an option to give the Increase text size slider finer steps, from 85% to 200%. " +
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Finer text size' requires Reddit 2026.40.0+"
            )
        }

        TextSizeStepsFingerprint.let {
            val moveResultMatch = it.instructionMatches[5]
            val register = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA
            val invokeInstruction = if (register > 15) {
                "invoke-static/range { v$register .. v$register }"
            } else {
                "invoke-static { v$register }"
            }

            it.method.addInstructions(
                moveResultMatch.index + 1,
                """
                    $invokeInstruction, $EXTENSION_CLASS->getTextSizeSteps(Ljava/util/List;)Ljava/util/List;
                    move-result-object v$register
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
