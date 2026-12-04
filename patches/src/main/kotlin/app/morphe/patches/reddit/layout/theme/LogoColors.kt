/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5616
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourceFile

/**
 * Prefix of the accent copies of the logos, followed by the accent palette number.
 * The extension looks them up by this name.
 */
private const val ACCENT_LOGO_PREFIX = "morphe_theme_accent"

/**
 * One logo set for each Material You accent palette (system_accent1 to system_accent3).
 */
private val ACCENT_PALETTES = 1..3

/**
 * Orange of the logo body and of its outline, and the accent shades that replace them.
 */
private val LOGO_SHADES = mapOf(
    "ff4500" to 500,
    "ff6101" to 300
)

/**
 * Stops of the radial gradients of the eyes, and the accent shades that replace them.
 */
private val EYE_SHADES = mapOf(
    "ff6600" to 300,
    "ff4500" to 400,
    "fc4301" to 500,
    "f43f07" to 500,
    "e53812" to 600,
    "d4301f" to 700
)

/**
 * Gradients aapt extracted from the logos, by the suffix of their generated name.
 */
private val EYE_GRADIENTS = mapOf(
    "__3" to "_eye_l",
    "__4" to "_eye_r"
)

/**
 * Adds a copy of each logo for each accent palette, whose orange is replaced with the accent color.
 */
internal fun addAccentLogos(names: List<String>) {
    ACCENT_PALETTES.forEach { palette ->
        names.forEach { name ->
            val accentName = "$ACCENT_LOGO_PREFIX${palette}_$name"

            var logo = readDrawable(name).replaceColors(LOGO_SHADES, palette)
            EYE_GRADIENTS.forEach { (gradientSuffix, eyeSuffix) ->
                val gradient = "\$$name$gradientSuffix"
                writeDrawable(accentName + eyeSuffix, readDrawable(gradient).replaceColors(EYE_SHADES, palette))
                logo = logo.replace("@drawable/$gradient\"", "@drawable/$accentName$eyeSuffix\"")
            }
            writeDrawable(accentName, logo)
        }
    }
}

private fun readDrawable(name: String): String {
    val file = resourceFile("res/drawable/$name.xml")
    if (!file.exists()) throw PatchException("Could not find drawable $name")
    return file.readText()
}

private fun writeDrawable(name: String, text: String) {
    resourceFile("res/drawable/$name.xml", false).writeText(text)
}

/**
 * Replaces opaque colors, written with or without their alpha, with shades of an accent palette.
 */
private fun String.replaceColors(shades: Map<String, Int>, palette: Int): String =
    shades.entries.fold(this) { text, (rgb, shade) ->
        text.replace(
            Regex("#(ff)?$rgb\"", RegexOption.IGNORE_CASE),
            "@android:color/system_accent${palette}_$shade\""
        )
    }
