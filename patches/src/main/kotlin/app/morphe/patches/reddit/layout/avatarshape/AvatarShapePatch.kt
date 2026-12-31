/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.avatarshape

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.compose.RoundedCornerShapePercentFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

internal val avatarShapePatch = patch {
    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Avatar shape' does not work with Reddit 2026.23.0 and earlier"
            )
        }

        val percentFactory = RoundedCornerShapePercentFingerprint.originalMethod
        AvatarOutlineFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->getCornerPercent(Ljava/lang/Enum;)I
                move-result t0
                if-ltz t0, :original
                invoke-static { t0 }, $percentFactory
                move-result-object t0
                return-object t0
                :original
                nop
            """
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
