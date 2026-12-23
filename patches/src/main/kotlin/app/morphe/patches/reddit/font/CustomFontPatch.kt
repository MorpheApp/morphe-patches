/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2100
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.font

import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFontPatch;"

@Suppress("unused")
val customFontPatch = patch(
    name = "Custom font",
    description = "Adds an option to replace Reddit Sans / Roboto with a custom TTF or OTF font file at runtime.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    extendWith("extensions/reddit.mpe")

    execute {
        hookCreateTypeface(EXTENSION_CLASS, "getCustomTypeface", passResources = true)

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
