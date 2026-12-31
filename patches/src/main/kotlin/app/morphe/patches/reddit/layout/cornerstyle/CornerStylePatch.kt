/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.cornerstyle

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.compose.RoundedCornerShapeFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

@Suppress("unused")
val cornerStylePatch = patch(
    name = "Corner style",
    description = "Adds an option to make corners of boxes, pictures, sheets and menus rounder " +
        "while keeping circles and pill buttons unchanged."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        RoundedCornerShapeFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->getCornerSize(F)F
                move-result p0
            """
        )

        RoundedCornerShapeFourCornersFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->getCornerSize(F)F
                move-result p0
                invoke-static { p1 }, $EXTENSION_CLASS->getCornerSize(F)F
                move-result p1
                invoke-static { p2 }, $EXTENSION_CLASS->getCornerSize(F)F
                move-result p2
                invoke-static { p3 }, $EXTENSION_CLASS->getCornerSize(F)F
                move-result p3
            """
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
