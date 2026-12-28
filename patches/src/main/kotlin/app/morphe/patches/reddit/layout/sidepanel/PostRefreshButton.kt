/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7257
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidepanel

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.navigation.HomeTopBarAccountSlotFingerprint
import app.morphe.patches.reddit.layout.sidebar.implementPlaceholder
import app.morphe.patches.reddit.misc.compose.ModifierCompanionFingerprint
import app.morphe.patches.reddit.misc.settings.IconComposableFingerprint

private const val REFRESH_EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/PostRefreshButton;"

private const val ICON_ENUM_CLASS = "Lcom/reddit/ui/compose/icons/IconEnum;"

private const val REFRESH_EVENT_CLASS =
    "Lcom/reddit/postdetail/refactor/events/PostDetailRefreshEvent;"

/**
 * Compose group key of the refresh button in the post top bar.
 */
private const val REFRESH_BUTTON_GROUP_KEY = 0x62310001

/**
 * Draws a refresh button in the post top bar when a post is shown in a bottom sheet.
 */
internal fun addPostRefreshButton() {
    implementButtonPlaceholders()
    implementIconPlaceholder()

    PostTopBarActionsFingerprint.let {
        val startGroupMatch = it.instructionMatches[0]
        val startGroup = startGroupMatch.methodReference
        val endGroup = it.instructionMatches.last().methodReference
        val composerRegister = startGroupMatch.instruction.registersUsed.first()
        val colorRegister = it.instructionMatches[1].instruction.registersUsed.first()
        val onEventRegister = it.instructionMatches[2].instruction.registersUsed.first()

        // Before the search button, so the refresh button is drawn left of it.
        it.method.addInstructions(
            it.instructionMatches[3].index,
            """
                const t0, $REFRESH_BUTTON_GROUP_KEY
                invoke-virtual { v$composerRegister, t0 }, $startGroup
                invoke-static { v$composerRegister, v$colorRegister, v${colorRegister + 1}, v$onEventRegister }, $REFRESH_EXTENSION_CLASS->drawRefreshButton(Ljava/lang/Object;JLkotlin/jvm/functions/Function1;)V
                const/4 t0, 0x0
                invoke-virtual { v$composerRegister, t0 }, $endGroup
            """
        )
    }
}

/**
 * Implements the extension placeholders that draw the button and get the refresh event.
 */
private fun implementButtonPlaceholders() {
    val emptyModifierField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference
    val buttonMethod = HomeTopBarAccountSlotFingerprint.instructionMatches.last().methodReference

    mutableClassDefBy(REFRESH_EXTENSION_CLASS).apply {
        // Parameters: click handler, icon, composer.
        // 0x1ff4 uses the default style and size, matching the search button.
        implementPlaceholder(
            "drawButton",
            """
                move-object/from16 v0, p0
                sget-object v1, $emptyModifierField
                const/4 v2, 0x0
                move-object/from16 v3, p1
                const/4 v4, 0x0
                const/4 v5, 0x0
                const/4 v6, 0x0
                const/4 v7, 0x0
                const/4 v8, 0x0
                const/4 v9, 0x0
                const/4 v10, 0x0
                const/4 v11, 0x0
                const/4 v12, 0x0
                move-object/from16 v13, p2
                check-cast v13, ${buttonMethod.parameterTypes[13]}
                const/4 v14, 0x0
                const/4 v15, 0x0
                const/16 v16, 0x1ff4
                invoke-static/range { v0 .. v16 }, $buttonMethod
                return-void
            """
        )

        implementPlaceholder(
            "getRefreshEvent",
            """
                sget-object v0, $REFRESH_EVENT_CLASS->INSTANCE:$REFRESH_EVENT_CLASS
                return-object v0
            """
        )
    }
}

/**
 * Implements the extension placeholder that draws the refresh icon.
 */
private fun implementIconPlaceholder() {
    val iconComposable = IconComposableFingerprint.originalMethod
    val iconParameters = iconComposable.parameterTypes

    mutableClassDefBy(REFRESH_EXTENSION_CLASS).apply {
        // Parameters: composer, content description, tint color.
        // 0x14 uses the default modifier and applies the passed tint.
        implementPlaceholder(
            "drawRefreshIcon",
            """
                sget-object v0, $ICON_ENUM_CLASS->Refresh:$ICON_ENUM_CLASS
                invoke-virtual { v0 }, $ICON_ENUM_CLASS->getIcon()Lkotlin/jvm/functions/Function2;
                move-result-object v0
                const/4 v1, 0x0
                invoke-static { v1 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                move-result-object v1
                invoke-interface { v0, p0, v1 }, Lkotlin/jvm/functions/Function2;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v0
                check-cast v0, ${iconParameters[0]}
                move-object v1, p1
                const/4 v2, 0x0
                check-cast v2, ${iconParameters[2]}
                move-wide v3, p2
                const/4 v5, 0x0
                move-object v6, p0
                check-cast v6, ${iconParameters[5]}
                const/4 v7, 0x0
                const/16 v8, 0x14
                invoke-static/range { v0 .. v8 }, $iconComposable
                return-void
            """
        )
    }
}
