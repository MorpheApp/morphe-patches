/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5616
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.patch.resourceXml

/**
 * Prefix of the styles. The extension looks them up by this name, the theme and the preset.
 */
private const val LEGACY_STYLE_PREFIX = "MorpheThemeLegacy"

/**
 * A Material You preset, with the system palette and shades of its dark and light backgrounds,
 * the same as the Compose screens use.
 */
private class LegacyPreset(
    val name: String,
    val palette: String,
    val darkShade: Int,
    val lightShade: Int
)

private val LEGACY_PRESETS = listOf(
    LegacyPreset("Neutral", "system_neutral1", 900, 100),
    LegacyPreset("Primary", "system_accent1", 800, 200),
    LegacyPreset("Secondary", "system_accent2", 800, 200),
    LegacyPreset("Tertiary", "system_accent3", 800, 200)
)

/**
 * Background attributes, with the offset of their shade from the background shade
 * in the dark and the light theme.
 */
private val BACKGROUND_ATTRIBUTES = listOf(
    Triple("rdt_ds_color_canvas", 0, 0),
    Triple("rdt_ds_color_tone8", 0, 0),
    Triple("rdt_ds_color_tone7", -100, 0),
    Triple("rdt_ds_color_tone6", -100, 100),
    Triple("rdt_ds_color_tone5", -200, 200),
    Triple("rdt_ds_color_tone4", -200, 200)
)

/**
 * Text and accent attributes, with their Material 3 system color in the light and the dark theme.
 */
private val TEXT_ATTRIBUTES = listOf(
    Triple("rdt_ds_color_tone3", "system_on_surface_variant_light", "system_on_surface_variant_dark"),
    Triple("rdt_ds_color_tone2", "system_on_surface_variant_light", "system_on_surface_variant_dark"),
    Triple("rdt_ds_color_tone1", "system_on_surface_light", "system_on_surface_dark"),
    Triple("rdt_ds_color_highlight", "system_secondary_container_light", "system_secondary_container_dark"),
    Triple("rdt_ds_color_primary", "system_primary_light", "system_primary_dark"),
    Triple("rdt_ds_color_secondary", "system_primary_light", "system_primary_dark")
)

/**
 * Adds a style for each Material You preset and theme, that the extension applies on top of
 * the XML theme of an activity. The Material 3 system colors need Android 14,
 * so the styles are empty on older versions.
 */
internal fun addLegacyThemeStyles() {
    fun styleName(preset: LegacyPreset, dark: Boolean) =
        LEGACY_STYLE_PREFIX + (if (dark) "Dark" else "Light") + preset.name

    resourceXml("res/values/styles.xml", copy = false).use { styles ->
        LEGACY_PRESETS.forEach { preset ->
            listOf(false, true).forEach { dark ->
                styles.root.appendChild("style") {
                    setAttribute("name", styleName(preset, dark))
                }
            }
        }
    }

    resourceXml("res/values-v34/styles.xml", copy = false).use { styles ->
        LEGACY_PRESETS.forEach { preset ->
            listOf(false, true).forEach { dark ->
                val shade = if (dark) preset.darkShade else preset.lightShade
                val colors = BACKGROUND_ATTRIBUTES.map { (attribute, darkOffset, lightOffset) ->
                    attribute to "${preset.palette}_${shade + if (dark) darkOffset else lightOffset}"
                } + TEXT_ATTRIBUTES.map { (attribute, light, darkColor) ->
                    attribute to if (dark) darkColor else light
                }

                styles.root.appendChild("style") {
                    setAttribute("name", styleName(preset, dark))
                    colors.forEach { (attribute, color) ->
                        appendChild("item") {
                            setAttribute("name", attribute)
                            text = "@android:color/$color"
                        }
                    }
                }
            }
        }
    }
}
