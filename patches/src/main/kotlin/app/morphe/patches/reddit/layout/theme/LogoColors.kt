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
 * Prefix of the accent copies of the logos. The extension looks them up by this name.
 */
private const val ACCENT_LOGO_PREFIX = "morphe_theme_"

/**
 * Orange of the logo body and of its outline.
 */
private val LOGO_COLORS = mapOf(
    "ff4500" to "system_accent1_500",
    "ff6101" to "system_accent1_300"
)

/**
 * Stops of the radial gradients of the eyes.
 */
private val EYE_COLORS = mapOf(
    "ff6600" to "system_accent1_300",
    "ff4500" to "system_accent1_400",
    "fc4301" to "system_accent1_500",
    "f43f07" to "system_accent1_500",
    "e53812" to "system_accent1_600",
    "d4301f" to "system_accent1_700"
)

/**
 * Gradients aapt extracted from the logos, by the suffix of their generated name.
 */
private val EYE_GRADIENTS = mapOf(
    "__3" to "_eye_l",
    "__4" to "_eye_r"
)

/**
 * Adds a copy of each logo whose orange is replaced with the wallpaper accent color.
 */
internal fun addAccentLogos(names: List<String>) {
    names.forEach { name ->
        val accentName = ACCENT_LOGO_PREFIX + name

        var logo = readDrawable(name).replaceColors(LOGO_COLORS)
        EYE_GRADIENTS.forEach { (gradientSuffix, eyeSuffix) ->
            val gradient = "\$$name$gradientSuffix"
            writeDrawable(accentName + eyeSuffix, readDrawable(gradient).replaceColors(EYE_COLORS))
            logo = logo.replace("@drawable/$gradient\"", "@drawable/$accentName$eyeSuffix\"")
        }
        writeDrawable(accentName, logo)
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
 * Replaces opaque colors, written with or without their alpha.
 */
private fun String.replaceColors(colors: Map<String, String>): String =
    colors.entries.fold(this) { text, (rgb, systemColor) ->
        text.replace(Regex("#(ff)?$rgb\"", RegexOption.IGNORE_CASE), "@android:color/$systemColor\"")
    }
