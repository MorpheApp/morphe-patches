/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.shapes

import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.layout.avatarshape.avatarShapePatch
import app.morphe.patches.reddit.layout.cornerstyle.cornerStylePatch
import app.morphe.patches.reddit.layout.loadingstyle.loadingStylePatch
import app.morphe.patches.reddit.layout.titlestyle.titleStylePatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT

@Suppress("unused")
val customizeShapesAndTextPatch = patch(
    name = "Customize shapes and text",
    description = "Adds options to make the corners of boxes, pictures, sheets and menus rounder, " +
        "to show round user and community pictures as soft squares or squares, " +
        "to make page titles and headings larger and bolder, " +
        "and to replace the loading and refresh animations with Material 3 Expressive shapes. " +
        "Changing the shape of the pictures works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        cornerStylePatch,
        avatarShapePatch,
        titleStylePatch,
        loadingStylePatch
    )
}
