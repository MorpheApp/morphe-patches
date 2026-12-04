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
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.flag.featureFlagHookPatch
import app.morphe.patches.reddit.misc.flag.hookFeatureFlag
import app.morphe.patches.reddit.misc.settings.IconComposableFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_49_0_or_greater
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
    DrawQuoteIconFingerprint.method.addInstructions(
        0,
        """
            sget-object t0, $quoteIconField
            const/4 t1, 0x0
            const/4 t2, 0x0
            const-wide/16 t3, 0x0
            const/4 t5, 0x0
            move-object t6, p0
            check-cast t6, ${iconComposable.parameterTypes[5]}
            const/4 t7, 0x0
            const/16 t8, 0x1c
            invoke-static/range { t0 .. t8 }, $iconComposable
            return-void
        """
    )

    // All parameters except the text and the composer use their defaults,
    // so the text has the style of the button.
    val textMethod = TextFingerprint.originalMethod
    DrawTextFingerprint.method.addInstructions(
        0,
        """
            move-object/from16 t0, p0
            const/4 t1, 0x0
            const-wide/16 t2, 0x0
            const-wide/16 t4, 0x0
            const/4 t6, 0x0
            const/4 t7, 0x0
            const/4 t8, 0x0
            const-wide/16 t9, 0x0
            const/4 t11, 0x0
            const/4 t12, 0x0
            const-wide/16 t13, 0x0
            const/4 t15, 0x0
            const/16 t16, 0x0
            const/16 t17, 0x0
            const/16 t18, 0x0
            const/16 t19, 0x0
            const/16 t20, 0x0
            move-object/from16 t21, p1
            check-cast t21, ${textMethod.parameterTypes[17]}
            const/16 t22, 0x0
            const/16 t23, 0x0
            const t24, 0x3fffe
            invoke-static/range { t0 .. t24 }, $textMethod
            return-void
        """
    )

    // Click action, modifier, content and leading icon, with the small size and secondary style.
    // 0x19f0 uses the defaults for all other parameters.
    val buttonMethod = ButtonFingerprint.originalMethod
    val buttonParameters = buttonMethod.parameterTypes
    val secondaryStyleField = (
        if (is_2026_49_0_or_greater) ButtonStyleSecondaryFingerprint
        else ButtonStyleSecondaryLegacyFingerprint
    ).instructionMatches[2].fieldReference
    DrawButtonFingerprint.method.addInstructions(
        0,
        """
            move-object/from16 t0, p0
            check-cast t0, ${buttonParameters[0]}
            move-object/from16 t1, p1
            check-cast t1, ${buttonParameters[1]}
            move-object/from16 t2, p2
            check-cast t2, ${buttonParameters[2]}
            move-object/from16 t3, p3
            check-cast t3, ${buttonParameters[3]}
            const/4 t4, 0x0
            const/4 t5, 0x0
            const/4 t6, 0x0
            const/4 t7, 0x0
            const/4 t8, 0x0
            sget-object t9, $secondaryStyleField
            sget-object t10, ${buttonParameters[10]}->Small:${buttonParameters[10]}
            const/4 t11, 0x0
            const/4 t12, 0x0
            move-object/from16 t13, p4
            check-cast t13, ${buttonParameters[13]}
            const/4 t14, 0x0
            const/4 t15, 0x0
            const/16 t16, 0x19f0
            invoke-static/range { t0 .. t16 }, $buttonMethod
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
