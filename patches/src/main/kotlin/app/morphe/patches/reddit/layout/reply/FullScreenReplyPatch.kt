/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5191
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.reply

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.flag.featureFlagHookPatch
import app.morphe.patches.reddit.misc.flag.hookFeatureFlag
import app.morphe.patches.reddit.misc.settings.IconComposableFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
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

        // 2026.24.0 has no quote action in the editor.
        if (is_2026_37_0_or_greater) {
            addQuoteButton()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun addQuoteButton() {
    val iconComposable = IconComposableFingerprint.originalMethod
    val quoteIconField = QuoteIconFingerprint.instructionMatches[1].fieldReference

    // Icon, content description, modifier, tint, ?, composer, changed, defaults.
    // The modifier, tint and the flag use their defaults, so the icon has the content color of the button.
    DrawQuoteIconFingerprint.method.addFreeRegisters(9).first.addInstructions(
        0,
        """
            sget-object v0, $quoteIconField
            const/4 v1, 0x0
            const/4 v2, 0x0
            const-wide/16 v3, 0x0
            const/4 v5, 0x0
            move-object v6, p0
            check-cast v6, ${iconComposable.parameterTypes[5]}
            const/4 v7, 0x0
            const/16 v8, 0x1c
            invoke-static/range { v0 .. v8 }, $iconComposable
            return-void
        """
    )

    // All parameters except the text and the composer use their defaults,
    // so the text has the style of the button.
    val textMethod = TextFingerprint.originalMethod
    DrawTextFingerprint.method.addFreeRegisters(25).first.addInstructions(
        0,
        """
            move-object/from16 v0, p0
            const/4 v1, 0x0
            const-wide/16 v2, 0x0
            const-wide/16 v4, 0x0
            const/4 v6, 0x0
            const/4 v7, 0x0
            const/4 v8, 0x0
            const-wide/16 v9, 0x0
            const/4 v11, 0x0
            const/4 v12, 0x0
            const-wide/16 v13, 0x0
            const/4 v15, 0x0
            const/16 v16, 0x0
            const/16 v17, 0x0
            const/16 v18, 0x0
            const/16 v19, 0x0
            const/16 v20, 0x0
            move-object/from16 v21, p1
            check-cast v21, ${textMethod.parameterTypes[17]}
            const/16 v22, 0x0
            const/16 v23, 0x0
            const v24, 0x3fffe
            invoke-static/range { v0 .. v24 }, $textMethod
            return-void
        """
    )

    // Click action, modifier, content and leading icon, with the small size and secondary style.
    // 0x19f0 uses the defaults for all other parameters.
    val buttonMethod = ButtonFingerprint.originalMethod
    val buttonParameters = buttonMethod.parameterTypes
    val secondaryStyleField = ButtonStyleSecondaryFingerprint.instructionMatches[2].fieldReference
    DrawButtonFingerprint.method.addFreeRegisters(17).first.addInstructions(
        0,
        """
            move-object/from16 v0, p0
            check-cast v0, ${buttonParameters[0]}
            move-object/from16 v1, p1
            check-cast v1, ${buttonParameters[1]}
            move-object/from16 v2, p2
            check-cast v2, ${buttonParameters[2]}
            move-object/from16 v3, p3
            check-cast v3, ${buttonParameters[3]}
            const/4 v4, 0x0
            const/4 v5, 0x0
            const/4 v6, 0x0
            const/4 v7, 0x0
            const/4 v8, 0x0
            sget-object v9, $secondaryStyleField
            sget-object v10, ${buttonParameters[10]}->Small:${buttonParameters[10]}
            const/4 v11, 0x0
            const/4 v12, 0x0
            move-object/from16 v13, p4
            check-cast v13, ${buttonParameters[13]}
            const/4 v14, 0x0
            const/4 v15, 0x0
            const/16 v16, 0x19f0
            invoke-static/range { v0 .. v16 }, $buttonMethod
            return-void
        """
    )

    ReplyPreviewFingerprint.let {
        val commentTextMatch = it.instructionMatches[2]
        val registers = commentTextMatch.instruction.registersUsed

        // Same arguments as the comment text.
        it.method.addInstruction(
            commentTextMatch.index + 1,
            "invoke-static/range { v${registers.first()} .. v${registers.last()} }, " +
                "$QUOTE_EXTENSION_CLASS->drawQuoteButton(Ljava/lang/String;Lkotlin/jvm/functions/Function1;" +
                "Ljava/lang/Object;Ljava/lang/Object;JLjava/lang/Object;II)V"
        )
    }
}
