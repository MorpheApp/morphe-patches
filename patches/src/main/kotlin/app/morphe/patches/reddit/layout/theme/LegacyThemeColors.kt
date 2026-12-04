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
 * Shades of the system palettes, light to dark.
 */
private val SHADE_LADDER = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)

/**
 * Strength of the Material You presets, with the shades of their dark and light backgrounds.
 * Same as ThemeStrength of the extension.
 */
private enum class LegacyStrength(
    val styleName: String,
    val neutralDarkShade: Int,
    val neutralLightShade: Int,
    val accentDarkShade: Int,
    val accentLightShade: Int
) {
    LIGHT("Light", 900, 50, 900, 100),
    MEDIUM("Medium", 900, 100, 800, 200),
    VIVID("Vivid", 800, 200, 700, 300)
}

/**
 * A Material You preset, with the system palette of its backgrounds, the same as the Compose screens use.
 */
private class LegacyPreset(
    val name: String,
    val palette: String,
    val isNeutral: Boolean = false
) {
    fun baseShade(dark: Boolean, strength: LegacyStrength): Int = when {
        isNeutral && dark -> strength.neutralDarkShade
        isNeutral -> strength.neutralLightShade
        dark -> strength.accentDarkShade
        else -> strength.accentLightShade
    }
}

private val LEGACY_PRESETS = listOf(
    LegacyPreset("Neutral", "system_neutral1", isNeutral = true),
    LegacyPreset("Primary", "system_accent1"),
    LegacyPreset("Secondary", "system_accent2"),
    LegacyPreset("Tertiary", "system_accent3")
)

/**
 * Background attributes, with the step offset of their shade on [SHADE_LADDER]
 * in the dark and the light theme.
 */
private val BACKGROUND_ATTRIBUTES = listOf(
    Triple("rdt_ds_color_canvas", 0, 0),
    Triple("rdt_ds_color_tone8", 0, 0),
    Triple("rdt_ds_color_tone7", -1, 0),
    Triple("rdt_ds_color_tone6", -1, 1),
    Triple("rdt_ds_color_tone5", -2, 2),
    Triple("rdt_ds_color_tone4", -2, 2)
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
    fun styleName(preset: LegacyPreset, dark: Boolean, strength: LegacyStrength) =
        LEGACY_STYLE_PREFIX + (if (dark) "Dark" else "Light") + strength.styleName + preset.name

    resourceXml("res/values/styles.xml", copy = false).use { styles ->
        LEGACY_PRESETS.forEach { preset ->
            listOf(false, true).forEach { dark ->
                LegacyStrength.entries.forEach { strength ->
                    styles.root.appendChild("style") {
                        setAttribute("name", styleName(preset, dark, strength))
                    }
                }
            }
        }
    }

    resourceXml("res/values-v34/styles.xml", copy = false).use { styles ->
        LEGACY_PRESETS.forEach { preset ->
            listOf(false, true).forEach { dark ->
                LegacyStrength.entries.forEach { strength ->
                    val baseIndex = SHADE_LADDER.indexOf(preset.baseShade(dark, strength))
                    val colors = BACKGROUND_ATTRIBUTES.map { (attribute, darkStep, lightStep) ->
                        val shade = SHADE_LADDER[baseIndex + if (dark) darkStep else lightStep]
                        attribute to "${preset.palette}_$shade"
                    } + TEXT_ATTRIBUTES.map { (attribute, light, darkColor) ->
                        attribute to if (dark) darkColor else light
                    }

                    styles.root.appendChild("style") {
                        setAttribute("name", styleName(preset, dark, strength))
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
}
