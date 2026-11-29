/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.wallpapercolors

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.registersUsed

private const val LEGACY_LIGHT_STYLE = "MorpheWallpaperLegacyLight"
private const val LEGACY_DARK_STYLE = "MorpheWallpaperLegacyDark"

private val LEGACY_THEME_ATTRS = listOf(
    Triple("rdt_ds_color_canvas", "system_surface_container_light", "system_surface_container_lowest_dark"),
    Triple("rdt_ds_color_tone8", "system_surface_container_lowest_light", "system_surface_dark"),
    Triple("rdt_ds_color_tone7", "system_surface_container_low_light", "system_surface_container_low_dark"),
    Triple("rdt_ds_color_tone6", "system_surface_container_high_light", "system_surface_container_dark"),
    Triple("rdt_ds_color_tone5", "system_outline_variant_light", "system_outline_variant_dark"),
    Triple("rdt_ds_color_tone4", "system_surface_container_highest_light", "system_surface_container_highest_dark"),
    Triple("rdt_ds_color_tone3", "system_on_surface_variant_light", "system_on_surface_variant_dark"),
    Triple("rdt_ds_color_tone2", "system_on_surface_variant_light", "system_on_surface_variant_dark"),
    Triple("rdt_ds_color_tone1", "system_on_surface_light", "system_on_surface_dark"),
    Triple("rdt_ds_color_highlight", "system_secondary_container_light", "system_secondary_container_dark"),
    Triple("rdt_ds_color_primary", "system_primary_light", "system_primary_dark"),
    Triple("rdt_ds_color_secondary", "system_primary_light", "system_primary_dark")
)

internal fun generateLegacyThemes() {
    appendLegacyStyles(
        "res/values/styles.xml",
        listOf(
            LEGACY_LIGHT_STYLE to emptyList(),
            LEGACY_DARK_STYLE to emptyList()
        )
    )

    val lightItems = LEGACY_THEME_ATTRS.map { (attr, light, _) -> attr to light }
    val darkItems = LEGACY_THEME_ATTRS.map { (attr, _, dark) -> attr to dark }
    appendLegacyStyles(
        "res/values-v34/styles.xml",
        listOf(
            LEGACY_LIGHT_STYLE to lightItems,
            LEGACY_DARK_STYLE to darkItems
        )
    )
}

private fun appendLegacyStyles(
    path: String,
    styles: List<Pair<String, List<Pair<String, String>>>>
) {
    resourceXml(path, copy = false).use { doc ->
        styles.forEach { (name, items) ->
            doc.root.appendChild("style") {
                setAttribute("name", name)
                items.forEach { (attr, color) ->
                    appendChild("item") {
                        setAttribute("name", attr)
                        text = "@android:color/$color"
                    }
                }
            }
        }
    }
}

internal fun hookLegacyTheme() {
    ThemeDelegateOnCreateFingerprint.let {
        val setThemeMatch = it.instructionMatches.last()
        val registers = setThemeMatch.instruction.registersUsed
        val contextRegister = registers[0]
        val themeIdRegister = registers[1]
        val invoke = if (maxOf(contextRegister, themeIdRegister) > 15 && themeIdRegister == contextRegister + 1) {
            "invoke-static/range { v$contextRegister .. v$themeIdRegister }"
        } else {
            "invoke-static { v$contextRegister, v$themeIdRegister }"
        }

        // Insert after setTheme so branches jumping to the following label skip this call.
        it.method.addInstructions(
            setThemeMatch.index + 1,
            "$invoke, $EXTENSION_CLASS->onThemeSet(Landroid/content/Context;I)V"
        )
    }
}
