/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5616
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.registersUsed

private const val LEGACY_STYLE_PREFIX = "MorpheThemeLegacy"

private data class LegacyPreset(
    val suffix: String,
    val palette: String,
    val darkBgShade: Int,
    val lightBgShade: Int
)

private val LEGACY_PRESETS = listOf(
    LegacyPreset("Neutral", "system_neutral1", 900, 100),
    LegacyPreset("Primary", "system_accent1", 800, 200),
    LegacyPreset("Secondary", "system_accent2", 800, 200),
    LegacyPreset("Tertiary", "system_accent3", 800, 200)
)

// Shade offsets relative to the preset's dark and light background shades.
private val LEGACY_BACKGROUND_ATTRS = listOf(
    Triple("rdt_ds_color_canvas", 0, 0),
    Triple("rdt_ds_color_tone8", 0, 0),
    Triple("rdt_ds_color_tone7", -100, 0),
    Triple("rdt_ds_color_tone6", -100, 100),
    Triple("rdt_ds_color_tone5", -200, 200),
    Triple("rdt_ds_color_tone4", -200, 200)
)

private val LEGACY_TEXT_ACCENT_ATTRS = listOf(
    Triple("rdt_ds_color_tone3", "system_on_surface_variant_light", "system_on_surface_variant_dark"),
    Triple("rdt_ds_color_tone2", "system_on_surface_variant_light", "system_on_surface_variant_dark"),
    Triple("rdt_ds_color_tone1", "system_on_surface_light", "system_on_surface_dark"),
    Triple("rdt_ds_color_highlight", "system_secondary_container_light", "system_secondary_container_dark"),
    Triple("rdt_ds_color_primary", "system_primary_light", "system_primary_dark"),
    Triple("rdt_ds_color_secondary", "system_primary_light", "system_primary_dark")
)

internal fun generateLegacyThemes() {
    val emptyStyles = LEGACY_PRESETS.flatMap { preset ->
        listOf(
            "${LEGACY_STYLE_PREFIX}Light${preset.suffix}" to emptyList<Pair<String, String>>(),
            "${LEGACY_STYLE_PREFIX}Dark${preset.suffix}" to emptyList()
        )
    }
    appendLegacyStyles("res/values/styles.xml", emptyStyles)

    val lightSharedItems = LEGACY_TEXT_ACCENT_ATTRS.map { (attr, light, _) -> attr to light }
    val darkSharedItems = LEGACY_TEXT_ACCENT_ATTRS.map { (attr, _, dark) -> attr to dark }
    val v34Styles = LEGACY_PRESETS.flatMap { preset ->
        val lightBgItems = LEGACY_BACKGROUND_ATTRS.map { (attr, _, lightOffset) ->
            attr to "${preset.palette}_${preset.lightBgShade + lightOffset}"
        }
        val darkBgItems = LEGACY_BACKGROUND_ATTRS.map { (attr, darkOffset, _) ->
            attr to "${preset.palette}_${preset.darkBgShade + darkOffset}"
        }
        listOf(
            "${LEGACY_STYLE_PREFIX}Light${preset.suffix}" to (lightBgItems + lightSharedItems),
            "${LEGACY_STYLE_PREFIX}Dark${preset.suffix}" to (darkBgItems + darkSharedItems)
        )
    }
    appendLegacyStyles("res/values-v34/styles.xml", v34Styles)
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
