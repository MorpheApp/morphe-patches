/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.loadingstyle

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.util.setExtensionIsPatchIncluded

internal val loadingStylePatch = patch {
    dependsOn(settingsPatch)

    execute {
        LottieRawResourceFingerprint.let {
            val match = it.instructionMatches.first()
            val (resourcesRegister, idRegister) = match.instruction.registersUsed

            it.method.replaceInstruction(
                match.index,
                "invoke-static { v$resourcesRegister, v$idRegister }, " +
                    "$EXTENSION_CLASS->openRawResource(Landroid/content/res/Resources;I)Ljava/io/InputStream;"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
