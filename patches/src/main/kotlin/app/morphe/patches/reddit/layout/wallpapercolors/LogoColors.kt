/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.wallpapercolors

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourceFile
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val RESOURCE_PREFIX = "morphe_wallpaper_"

private val LOGO_NAMES = listOf(
    "icon_global_search_snoo",
    "icon_brand_full_color",
    "icon_snoo_logo"
)

private val EYE_STOP_REPLACEMENTS = listOf(
    "#ffff6600" to "@android:color/system_accent1_300",
    "#ffff4500" to "@android:color/system_accent1_400",
    "#fffc4301" to "@android:color/system_accent1_500",
    "#fff43f07" to "@android:color/system_accent1_500",
    "#ffe53812" to "@android:color/system_accent1_600",
    "#ffd4301f" to "@android:color/system_accent1_700"
)

private val EYE_GRADIENT_PARTS = listOf(
    "__3" to "eye_l",
    "__4" to "eye_r"
)

private val LOGO_FINGERPRINTS = listOf(
    SearchSnooLogoFingerprint,
    BrandFullColorLogoFingerprint,
    SnooLogoFingerprint
)

internal fun generateAccentLogos() {
    LOGO_NAMES.forEach { name ->
        val mainReplacements = listOf(
            "#ff4500" to "@android:color/system_accent1_500",
            "#ff6101" to "@android:color/system_accent1_300",
            "@drawable/\$${name}__3" to "@drawable/$RESOURCE_PREFIX${name}_eye_l",
            "@drawable/\$${name}__4" to "@drawable/$RESOURCE_PREFIX${name}_eye_r"
        )
        val mainContent = readResourceText("res/drawable/$name.xml")
            .replaceAllCaseInsensitive(mainReplacements)
        writeResourceText("res/drawable/$RESOURCE_PREFIX$name.xml", mainContent)

        EYE_GRADIENT_PARTS.forEach { (sourceSuffix, targetSuffix) ->
            val eyeContent = readResourceText("res/drawable/\$${name}$sourceSuffix.xml")
                .replaceAllCaseInsensitive(EYE_STOP_REPLACEMENTS)
            writeResourceText("res/drawable/$RESOURCE_PREFIX${name}_$targetSuffix.xml", eyeContent)
        }
    }
}

internal fun hookLogoCallSites() {
    LOGO_FINGERPRINTS.forEach { fingerprint ->
        hookLogoCallSite(fingerprint)
    }
}

private fun hookLogoCallSite(fingerprint: Fingerprint) {
    val match = fingerprint.instructionMatches.first()
    val register = match.getInstruction<OneRegisterInstruction>().registerA
    fingerprint.method.addInstructions(
        match.index + 1,
        """
            invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getLogoResource(I)I
            move-result v$register
        """
    )
}

private fun readResourceText(path: String): String {
    val file = resourceFile(path)
    if (!file.exists()) throw PatchException("Missing resource: $path")
    return file.readText()
}

private fun writeResourceText(path: String, content: String) {
    val file = resourceFile(path, false)
    file.parentFile?.mkdirs()
    file.writeText(content)
}

private fun String.replaceAllCaseInsensitive(replacements: List<Pair<String, String>>): String =
    replacements.fold(this) { acc, (from, to) -> acc.replace(from, to, ignoreCase = true) }
