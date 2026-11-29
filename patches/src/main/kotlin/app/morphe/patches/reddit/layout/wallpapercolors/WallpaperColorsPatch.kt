/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.wallpapercolors

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

@Suppress("unused")
val wallpaperColorsPatch = patch(
    name = "Wallpaper colors",
    description = "Adds an option to recolor accents and backgrounds to match the wallpaper colors (Android 12+). " +
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Wallpaper colors' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        val paletteClassType = ColorPaletteFingerprint.originalClassDef.type
        val colorMethodRef = ColorPaletteFingerprint.instructionMatches[1].methodReference
        var replacedCount = 0

        Fingerprint(
            definingClass = paletteClassType,
            name = "<clinit>",
            filters = listOf(methodCall(reference = colorMethodRef))
        ).matchAllMethodIndicesForEach { index ->
            val registers = getInstruction(index).registersUsed
            val invoke = if (registers[1] > 15 && registers[1] == registers[0] + 1) {
                "invoke-static/range { v${registers[0]} .. v${registers[1]} }"
            } else {
                "invoke-static { v${registers[0]}, v${registers[1]} }"
            }
            replaceInstruction(index, "$invoke, $EXTENSION_CLASS->color(J)J")
            replacedCount++
        }

        if (replacedCount < 100) {
            throw PatchException(
                "Expected at least 100 Color(long) calls to replace, found $replacedCount"
            )
        }

        val brandMatches = BrandColorGetterFingerprint.matchAll()
        if (brandMatches.size < 2) {
            throw PatchException(
                "Expected at least 2 brand color getters to hook, found ${brandMatches.size}"
            )
        }
        brandMatches.forEach { match ->
            match.method.hookReturnWide(match.instructionMatches.last().index, "brandColor")
        }

        val primaryGetter = PrimaryColorsToStringFingerprint.instructionMatches.first().getMethodCalled()
        Fingerprint(
            definingClass = primaryGetter.definingClass,
            name = primaryGetter.name,
            parameters = listOf(),
            returnType = "J",
            filters = listOf(opcode(Opcode.RETURN_WIDE))
        ).let {
            it.method.hookReturnWide(it.instructionMatches.first().index, "primaryColor")
        }

        // Older versions do not have the search bar logo.
        if (is_2026_46_0_or_greater) {
            generateAccentLogos()
            hookLogoCallSites()
            IsLogoSupportedFingerprint.method.returnEarly(true)
        }
        generateLegacyThemes()
        hookLegacyTheme()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun MutableMethod.hookReturnWide(returnIndex: Int, extensionMethod: String) {
    val register = getInstruction<OneRegisterInstruction>(returnIndex).registerA
    val invoke = if (register + 1 > 15) {
        "invoke-static/range { v$register .. v${register + 1} }"
    } else {
        "invoke-static { v$register, v${register + 1} }"
    }
    addInstructions(
        returnIndex,
        """
            $invoke, $EXTENSION_CLASS->$extensionMethod(J)J
            move-result-wide v$register
        """
    )
}
