/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.liquidglass

import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen.Screen
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS = "Lapp/morphe/extension/shared/ui/glass/GlassStyle;"

/**
 * Shared liquid glass patch for YouTube and YT Music.
 *
 * @param glassScreen The screen that holds the settings of every glass of the app.
 * @param previewTag  The preference that shows a preview of the glass.
 */
internal fun baseLiquidGlassPatch(
    description: String,
    glassScreen: Screen,
    previewTag: String,
    tintTitleKey: String,
    tintSummaryKey: String,
    block: PatchDefinition.() -> Unit,
    executeBlock: () -> Unit = {},
) = patch(
    name = "Liquid glass",
    description = "$description Before Android 13 a simpler glass is drawn.",
) {
    block()

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        glassScreen.addPreferences(
            NonInteractivePreference(
                key = "morphe_liquid_glass_preview",
                titleKey = null,
                summaryKey = null,
                tag = previewTag
            ),
            ListPreference(
                key = "morphe_glass_style",
                tag = EXPLAINED_LIST_PREFERENCE
            ),
            seekBarPreference(
                key = "morphe_liquid_glass_tint_opacity",
                titleKey = tintTitleKey,
                summaryKey = tintSummaryKey
            )
        )

        executeBlock()
    }
}
