/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7384
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.search

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomizeSearchBarPatch;"

@Suppress("unused")
val customizeSearchBarPatch = patch(
    name = "Customize search bar",
    description = "Adds options to change the height and outline of the home search bar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        hookHintFontSize()

        if (is_2026_24_0_or_greater) {
            HomeSearchBarFingerprint.apply {
                hookFloat(8, "scaleSize")
                hookFloat(7, "height")
                hookColor(6)
                hookSolidOutline(2)
                hookFloat(0, "radius")
            }
        } else {
            HomeSearchBarLegacyFingerprint.apply {
                hookFloat(7, "scaleSize")
                hookFloat(6, "height")
                hookFloat(4, "height") // The shape uses half the height.
                hookFloat(3, "glowAlpha")
                hookColor(2)
                hookColor(1)
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookHintFontSize() {
    val hint = HomeSearchBarHintFingerprint
    val copy = hint.instructionMatches[1]
    val fields = HintFontSizeFingerprint.match(copy.getMethodCalled()).instructionMatches
    val spanStyle = fields[2].fieldReference
    val fontSize = fields[3].fieldReference

    // Read the original TextUnit without changing the shared style.
    val scaledSize = hint.classDef.addMethod(
        name = "patch_getSearchHintFontSize",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        parameters = listOf(spanStyle.definingClass),
        returnType = "J",
        smali = """
            iget-object v0, p0, $spanStyle
            iget-wide v0, v0, $fontSize
            invoke-static { v0, v1 }, $EXTENSION_CLASS->scaleFontSize(J)J
            move-result-wide v0
            return-wide v0
        """
    )

    // TextStyle.copy(style, color, fontSize, ...). Clear the font size default bit only when resizing.
    val registers = copy.instruction.registersUsed
    val style = registers.first()
    val size = registers[3]
    val defaults = registers.last()
    hint.method.addInstructions(
        copy.index,
        """
            invoke-static { }, $EXTENSION_CLASS->resizeHint()Z
            move-result t0
            if-eqz t0, :original_size
            invoke-static/range { v$style .. v$style }, $scaledSize
            move-result-wide v$size
            and-int/lit8 v$defaults, v$defaults, -0x3
            :original_size
            nop
        """
    )
}

private fun Fingerprint.hookFloat(matchIndex: Int, name: String) {
    val match = instructionMatches[matchIndex]
    val register = match.getInstruction<OneRegisterInstruction>().registerA
    method.addInstructions(
        match.index + 1,
        """
            invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->$name(F)F
            move-result v$register
        """
    )
}

private fun Fingerprint.hookSolidOutline(matchIndex: Int) {
    val match = instructionMatches[matchIndex]
    val register = match.getInstruction<OneRegisterInstruction>().registerA
    method.addInstructions(
        match.index,
        """
            invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->useSolidOutline(Z)Z
            move-result v$register
        """
    )
}

private fun Fingerprint.hookColor(matchIndex: Int) {
    val match = instructionMatches[matchIndex]
    val register = match.getInstruction<OneRegisterInstruction>().registerA
    method.addInstructions(
        match.index + 1,
        """
            invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->outlineColor(J)J
            move-result-wide v$register
        """
    )
}
