/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7257
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidepanel

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.reply.ButtonFingerprint
import app.morphe.patches.reddit.misc.settings.IconComposableFingerprint

internal const val REFRESH_EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/PostRefreshButton;"

private const val ICON_ENUM_CLASS = "Lcom/reddit/ui/compose/icons/IconEnum;"

/**
 * Compose group key of the refresh button in the post top bar.
 */
private const val REFRESH_BUTTON_GROUP_KEY = 0x62310001

/**
 * Draws a refresh button in the post top bar when the post is shown in a bottom sheet.
 */
internal fun addPostRefreshButton() {
    val iconMethod = IconComposableFingerprint.originalMethod

    // Icon, content description, modifier, tint, ?, composer, changed, defaults.
    // The modifier and the flag use their defaults.
    DrawRefreshIconFingerprint.method.addInstructions(
        0,
        """
            sget-object t0, $ICON_ENUM_CLASS->Refresh:$ICON_ENUM_CLASS
            invoke-virtual { t0 }, $ICON_ENUM_CLASS->getIcon()Lkotlin/jvm/functions/Function2;
            move-result-object t0
            const/4 t1, 0x0
            invoke-static { t1 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
            move-result-object t1
            invoke-interface { t0, p0, t1 }, Lkotlin/jvm/functions/Function2;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object t0
            check-cast t0, ${iconMethod.parameterTypes[0]}
            move-object t1, p1
            const/4 t2, 0x0
            move-wide t3, p2
            const/4 t5, 0x0
            move-object t6, p0
            check-cast t6, ${iconMethod.parameterTypes[5]}
            const/4 t7, 0x0
            const/16 t8, 0x14
            invoke-static/range { t0 .. t8 }, $iconMethod
            return-void
        """
    )

    // All parameters except the click action, the icon and the composer use their defaults,
    // so the button has the same style and size as the search button.
    val buttonMethod = ButtonFingerprint.originalMethod
    val buttonParameters = buttonMethod.parameterTypes

    DrawRefreshButtonFingerprint.method.addInstructions(
        0,
        """
            move-object/from16 t0, p0
            check-cast t0, ${buttonParameters[0]}
            const/4 t1, 0x0
            const/4 t2, 0x0
            move-object/from16 t3, p1
            check-cast t3, ${buttonParameters[3]}
            const/4 t4, 0x0
            const/4 t5, 0x0
            const/4 t6, 0x0
            const/4 t7, 0x0
            const/4 t8, 0x0
            const/4 t9, 0x0
            const/4 t10, 0x0
            const/4 t11, 0x0
            const/4 t12, 0x0
            move-object/from16 t13, p2
            check-cast t13, ${buttonParameters[13]}
            const/4 t14, 0x0
            const/4 t15, 0x0
            const/16 t16, 0x1ff6
            invoke-static/range { t0 .. t16 }, $buttonMethod
            return-void
        """
    )

    PostTopBarActionsFingerprint.let {
        val startGroupMatch = it.instructionMatches[0]
        val eventHandlerMatch = it.instructionMatches[2]
        val composerRegister = startGroupMatch.instruction.registersUsed.first()
        val colorRegister = it.instructionMatches[1].instruction.registersUsed.first()
        val eventHandlerRegister = eventHandlerMatch.instruction.registersUsed.first()

        // Before the check if the search button is shown, so the refresh button is always
        // drawn and is left of the search button.
        it.method.addInstructions(
            eventHandlerMatch.index + 1,
            """
                const t0, $REFRESH_BUTTON_GROUP_KEY
                invoke-virtual { v$composerRegister, t0 }, ${startGroupMatch.methodReference}
                sget-object t0, ${LocalViewFingerprint.instructionMatches.last().fieldReference}
                invoke-virtual { v$composerRegister, t0 }, ${ReadCompositionLocalFingerprint.originalMethod}
                move-result-object t0
                invoke-static { v$composerRegister, v$colorRegister, v${colorRegister + 1}, v$eventHandlerRegister, t0 }, $REFRESH_EXTENSION_CLASS->drawRefreshButton(Ljava/lang/Object;JLkotlin/jvm/functions/Function1;Ljava/lang/Object;)V
                const/4 t0, 0x0
                invoke-virtual { v$composerRegister, t0 }, ${it.instructionMatches.last().methodReference}
            """
        )
    }
}
