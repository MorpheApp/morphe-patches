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
        val match = LottieRawResourceFingerprint.instructionMatches.first()
        val regs = match.instruction.registersUsed
        LottieRawResourceFingerprint.method.replaceInstruction(
            match.index,
            "invoke-static { v${regs[0]}, v${regs[1]} }, " +
                "$EXTENSION_CLASS->openRawResource(Landroid/content/res/Resources;I)Ljava/io/InputStream;"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
