/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.titlestyle

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val TEXT_STYLE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/TitleStylePatch$TextStyle;"

// display, title1, title2, title3, headingReg18, headingReg24, headingReg32,
// headingBold18, headingBold24, headingBold32.
private val HEADING_FIELD_MATCH_INDEXES = listOf(1, 3, 5, 6, 9, 11, 12, 15, 17, 18)

@Suppress("unused")
val titleStylePatch = patch(
    name = "Title style",
    description = "Adds an option to make page titles and headings larger and bolder " +
        "while keeping post titles unchanged."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        val headingFields = HEADING_FIELD_MATCH_INDEXES.map {
            TypographyToStringFingerprint.instructionMatches[it].fieldReference
        }

        val textStyleClass = TextStyleToStringFingerprint.classDef
        val textStyleType = textStyleClass.type
        val spanStyleField = TextStyleToStringFingerprint.instructionMatches[2].fieldReference
        val fontSizeField = TextStyleToStringFingerprint.instructionMatches[4].fieldReference
        val copyDefaultMethod = TextStyleCopyDefaultFingerprint.originalMethod
        val fontWeightType = copyDefaultMethod.parameterTypes[3].toString()

        textStyleClass.apply {
            addPatchInterface(
                TEXT_STYLE_INTERFACE,
                "patch_getFontSize",
                """
                    iget-object v0, p0, $spanStyleField
                    iget-wide v0, v0, $fontSizeField
                    return-wide v0
                """
            )
            // Mask 0xFDFFF9 keeps defaults except fontSize (0x2), fontWeight (0x4) and lineHeight (0x20000).
            addPatchInterface(
                TEXT_STYLE_INTERFACE,
                "patch_copyTitle",
                if (is_2026_24_0_or_greater) {
                    """
                        move-object/from16 v0, p0
                        const-wide/16 v1, 0x0
                        move-wide/from16 v3, p1
                        new-instance v5, $fontWeightType
                        const/16 v6, 0x2bc
                        invoke-direct { v5, v6 }, $fontWeightType-><init>(I)V
                        const/4 v6, 0x0
                        const-wide/16 v7, 0x0
                        const/4 v9, 0x0
                        const/4 v10, 0x0
                        const/4 v11, 0x0
                        const/4 v12, 0x0
                        move-wide/from16 v13, p3
                        const/4 v15, 0x0
                        const/16 v16, 0x0
                        const/16 v17, 0x0
                        const v18, 0xfdfff9
                        invoke-static/range { v0 .. v18 }, $copyDefaultMethod
                        move-result-object v0
                        return-object v0
                    """
                } else {
                    """
                        move-object/from16 v0, p0
                        const-wide/16 v1, 0x0
                        move-wide/from16 v3, p1
                        new-instance v5, $fontWeightType
                        const/16 v6, 0x2bc
                        invoke-direct { v5, v6 }, $fontWeightType-><init>(I)V
                        const/4 v6, 0x0
                        const-wide/16 v7, 0x0
                        const/4 v9, 0x0
                        const/4 v10, 0x0
                        const/4 v11, 0x0
                        move-wide/from16 v12, p3
                        const/4 v14, 0x0
                        const/4 v15, 0x0
                        const/16 v16, 0x0
                        const v17, 0xfdfff9
                        invoke-static/range { v0 .. v17 }, $copyDefaultMethod
                        move-result-object v0
                        return-object v0
                    """
                }
            )
        }

        TypographyConstructorFingerprint.let { match ->
            val putIndex = match.instructionMatches[0].index
            val returnIndex = match.instructionMatches[1].index
            val putInstruction = match.method.getInstruction<TwoRegisterInstruction>(putIndex)
            val scratchRegister = putInstruction.registerA
            val thisRegister = putInstruction.registerB
            val instructions = headingFields.joinToString("\n") { field ->
                """
                    iget-object v$scratchRegister, v$thisRegister, $field
                    invoke-static { v$scratchRegister }, $EXTENSION_CLASS->getTitleStyle(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$scratchRegister
                    check-cast v$scratchRegister, $textStyleType
                    iput-object v$scratchRegister, v$thisRegister, $field
                """
            }
            match.method.addInstructions(returnIndex, instructions)
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
