/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5191
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.reply

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.reddit.layout.glassnav.ModifierCompanionFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.flag.featureFlagHookPatch
import app.morphe.patches.reddit.misc.flag.hookFeatureFlag
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/FullScreenReplyPatch;"

@Suppress("unused")
val fullScreenReplyPatch = patch(
    name = "Full-screen reply",
    description = "Adds an option to write replies in the older full-screen editor, which shows the comment you are replying to with a button to quote it. " +
        "This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch,
        featureFlagHookPatch,
        versionCheckPatch,
        composePatch
    )

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Full-screen reply' does not work with Reddit 2026.23.0 and earlier"
            )
        }

        hookFeatureFlag("$EXTENSION_CLASS->useFullScreenReply")

        if (is_2026_40_0_or_greater) {
            addQuoteButton()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun addQuoteButton() {
    val drawIconMethod = ReplyPreviewFingerprint.instructionMatches[1].methodReference
    val composerType = drawIconMethod.parameterTypes[5].toString()
    val selectableTextMatch = ReplyPreviewFingerprint.instructionMatches[4]

    val quoteIconField = QuoteIconFingerprint.instructionMatches[1].fieldReference
    val emptyModifierField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference
    val secondaryStyleField = ButtonStyleSecondaryFingerprint.instructionMatches[2].fieldReference
    val buttonMethod = RedditButtonFingerprint.method
    val textMethod = TextCallSiteFingerprint.instructionMatches[1].methodReference

    fillObjectGetterStub(GetQuoteIconFingerprint, quoteIconField)
    fillObjectGetterStub(GetEmptyModifierFingerprint, emptyModifierField)
    fillDrawIconStub(drawIconMethod)
    fillDrawTextStub(textMethod)
    fillDrawButtonStub(buttonMethod, secondaryStyleField)
    hookReplyPreview(selectableTextMatch, composerType)
}

private fun fillDrawIconStub(drawIconMethod: MethodReference) {
    val drawIconParams = drawIconMethod.parameterTypes.map { it.toString() }
    val iconType = drawIconParams[0]
    val modifierType = drawIconParams[2]
    val composerType = drawIconParams[5]
    val drawIconRegisters = drawIconMethod.parameterTypes.sumOf(::registerSize)

    // 0x18 defaults the colour and tint params so the icon inherits the button's content colour.
    DrawIconFingerprint.method.addFreeRegisters(drawIconRegisters).first.addInstructions(
        0,
        """
            check-cast p0, $iconType
            check-cast p1, $modifierType
            check-cast p2, $composerType
            move-object v0, p0
            const/4 v1, 0x0
            move-object v2, p1
            const-wide/16 v3, 0x0
            const/4 v5, 0x0
            move-object v6, p2
            const/4 v7, 0x0
            const/16 v8, 0x18
            invoke-static/range { v0 .. v8 }, $drawIconMethod
            return-void
        """
    )
}

private fun fillDrawTextStub(textMethod: MethodReference) {
    val textParams = textMethod.parameterTypes.map { it.toString() }
    val textComposerIndex = textParams.size - 4
    val drawTextLines = mutableListOf("check-cast p1, ${textParams[textComposerIndex]}")
    var textReg = 0
    textParams.forEachIndexed { idx, type ->
        when {
            idx == 0 -> drawTextLines.add("move-object/from16 v$textReg, p0")
            idx == textComposerIndex -> drawTextLines.add("move-object/from16 v$textReg, p1")
            idx == textParams.lastIndex -> drawTextLines.add("const v$textReg, 0x3fffe")
            type == "J" || type == "D" -> drawTextLines.add("const-wide/16 v$textReg, 0x0")
            else -> drawTextLines.add(if (textReg <= 15) "const/4 v$textReg, 0x0" else "const/16 v$textReg, 0x0")
        }
        textReg += registerSize(type)
    }
    drawTextLines.add("invoke-static/range { v0 .. v${textReg - 1} }, $textMethod")
    drawTextLines.add("return-void")
    DrawTextFingerprint.method.addFreeRegisters(textReg).first.addInstructions(
        0,
        drawTextLines.joinToString("\n")
    )
}

private fun fillDrawButtonStub(buttonMethod: MutableMethod, secondaryStyleField: FieldReference) {
    val buttonParams = buttonMethod.parameterTypes.map { it.toString() }
    val buttonRegisters = buttonMethod.parameterTypes.sumOf(::registerSize)
    DrawButtonFingerprint.method.addFreeRegisters(buttonRegisters).first.addInstructions(
        0,
        """
            check-cast p0, Lkotlin/jvm/functions/Function0;
            check-cast p1, ${buttonParams[1]}
            check-cast p2, Lkotlin/jvm/functions/Function2;
            check-cast p3, Lkotlin/jvm/functions/Function2;
            check-cast p4, ${buttonParams[13]}
            move-object/from16 v0, p0
            move-object/from16 v1, p1
            move-object/from16 v2, p2
            move-object/from16 v3, p3
            const/4 v4, 0x0
            const/4 v5, 0x0
            const/4 v6, 0x0
            const/4 v7, 0x0
            const/4 v8, 0x0
            sget-object v9, $secondaryStyleField
            sget-object v10, Lcom/reddit/ui/compose/ds/ButtonSize;->Small:Lcom/reddit/ui/compose/ds/ButtonSize;
            const/4 v11, 0x0
            const/4 v12, 0x0
            move-object/from16 v13, p4
            const/4 v14, 0x0
            const/4 v15, 0x0
            const/16 v16, 0x19f0
            invoke-static/range { v0 .. v16 }, $buttonMethod
            return-void
        """
    )
}

private fun hookReplyPreview(selectableTextMatch: Match.InstructionMatch, composerType: String) {
    val selectableTextMethod = selectableTextMatch.methodReference
    ReplyPreviewFingerprint.method.apply {
        val callIndex = selectableTextMatch.index
        val startRegister = getInstruction<RegisterRangeInstruction>(callIndex).startRegister
        val bodyRegister = startRegister
        val callbackRegister = startRegister + 1
        val composerParamIndex = selectableTextMethod.parameterTypes.indexOfFirst {
            it.toString() == composerType
        }
        if (composerParamIndex < 0) {
            throw PatchException("Could not find composer parameter in $selectableTextMethod")
        }
        val composerRegister = startRegister + registerOffsetForParam(
            selectableTextMethod.parameterTypes,
            composerParamIndex
        )
        if (bodyRegister > 15 || callbackRegister > 15 || composerRegister > 15) {
            throw PatchException(
                "ReplyPreview registers exceed 4-bit limit: v$bodyRegister, v$callbackRegister, v$composerRegister"
            )
        }

        addInstruction(
            callIndex + 1,
            "invoke-static { v$bodyRegister, v$callbackRegister, v$composerRegister }, " +
                "$QUOTE_EXTENSION_CLASS->drawQuoteButton(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V"
        )
    }
}

private fun fillObjectGetterStub(stubFingerprint: Fingerprint, field: FieldReference) {
    stubFingerprint.method.addFreeRegisters(1).first.addInstructions(
        0,
        """
            sget-object v0, $field
            return-object v0
        """
    )
}

private fun registerOffsetForParam(parameterTypes: List<CharSequence>, paramIndex: Int): Int =
    parameterTypes.take(paramIndex).sumOf(::registerSize)

private fun registerSize(type: CharSequence): Int =
    if (type.toString().let { it == "J" || it == "D" }) 2 else 1
