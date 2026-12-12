/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.postbuttons.PostDetailActionBarFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_43_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import com.android.tools.smali.dexlib2.AccessFlags

private const val EXTENSION_FEED_CLICK_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostClick;"
private const val EXTENSION_FEED_POST_MENU_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostMenu;"
private const val EXTENSION_FEED_POST_MENU_HANDLER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostMenuHandler;"
private const val EXTENSION_FEED_POST_MENU_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostMenuItem;"
private const val EXTENSION_POST_DETAIL_VIEW_MODEL_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$PostDetailViewModel;"

private const val OVERFLOW_EVENT_CLASS = "Lcom/reddit/feeds/ui/events/OnOverflowMenuOpened;"
private const val OVERFLOW_MENU_TYPE = "Lcom/reddit/feeds/ui/OverflowMenuType;"
private const val OVERFLOW_MENU_TRIGGER = "Lcom/reddit/feeds/ui/OverflowMenuTrigger;"
private const val FUNCTION1_TYPE = "Lkotlin/jvm/functions/Function1;"

/**
 * Adds to the click of the buttons of posts in the feeds a method that opens the menu of its post.
 */
internal fun hookFeedPostClick() {
    val repostMatches = FeedRepostClickFingerprint.instructionMatches
    val sinkField = repostMatches[0].fieldReference
    val linkIdField = repostMatches[1].fieldReference
    val promotedField = repostMatches[2].fieldReference
    val uniqueIdField = repostMatches[3].fieldReference
    val holderField = FeedRepostClickHolderFieldFingerprint.instructionMatches.first().fieldReference
    val elementField = FeedRepostClickElementFieldFingerprint.instructionMatches.first().fieldReference
    val postIdField = FeedPostIdFieldFingerprint.instructionMatches.first().fieldReference
    val overflowCtor = OverflowMenuOpenedConstructorFingerprint.method

    FeedRepostClickFingerprint.classDef.addPatchInterface(
        EXTENSION_FEED_CLICK_INTERFACE,
        "patch_getLinkId",
        """
            iget-object v0, p0, $elementField
            if-eqz v0, :no_link
            iget-object v0, v0, $linkIdField
            return-object v0
            :no_link
            const/4 v0, 0x0
            return-object v0
        """
    )

    FeedRepostClickFingerprint.classDef.addPatchInterface(
        EXTENSION_FEED_CLICK_INTERFACE,
        "patch_openPostMenu",
        """
            iget-object v8, p0, $holderField
            if-eqz v8, :not_feed
            iget-object v8, v8, $sinkField
            if-eqz v8, :not_feed
            iget-object v7, p0, $elementField
            if-eqz v7, :not_feed
            new-instance v0, $OVERFLOW_EVENT_CLASS
            iget-object v1, v7, $linkIdField
            iget-object v2, v7, $uniqueIdField
            iget-boolean v3, v7, $promotedField
            sget-object v4, $OVERFLOW_MENU_TYPE->POST_DEFAULT:$OVERFLOW_MENU_TYPE
            sget-object v5, $OVERFLOW_MENU_TRIGGER->MENU_ICON:$OVERFLOW_MENU_TRIGGER
            iget-object v6, v7, $postIdField
            const/4 v7, 0x0
            invoke-direct/range { v0 .. v${overflowCtor.parameterTypes.size} }, $overflowCtor
            invoke-interface { v8, v0 }, $FUNCTION1_TYPE->invoke(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v0
            return-object v0
            :not_feed
            const/4 v0, 0x0
            return-object v0
        """
    )
}

/**
 * Runs the chosen action in place of showing the post menu.
 */
internal fun hookFeedPostMenu() = ShowActionSheetFingerprint.let {
    val handlerField = it.instructionMatches.first().fieldReference
    val unitField = it.instructionMatches[1].fieldReference

    it.classDef.addPatchInterface(
        EXTENSION_FEED_POST_MENU_INTERFACE,
        "patch_getHandler",
        handlerField
    )

    mutableClassDefBy(handlerField.type).apply {
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_HANDLER_INTERFACE,
            "patch_getMenuItems",
            HandleActionFingerprint.instructionMatches.first().fieldReference
        )
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_HANDLER_INTERFACE,
            "patch_handleAction",
            HandleActionFingerprint.method
        )
    }

    it.method.addInstructions(
        0,
        """
            invoke-static { p0 }, $EXTENSION_CLASS->runFeedMenuAction($EXTENSION_FEED_POST_MENU_INTERFACE)Z
            move-result t0
            if-eqz t0, :show
            sget-object t0, $unitField
            return-object t0
            :show
            nop
        """
    )
}

internal fun hookFeedPostMenuItems() = OverflowItemToStringFingerprint.let {
    val matches = it.instructionMatches
    it.classDef.apply {
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_ITEM_INTERFACE,
            "patch_getText",
            matches[2].fieldReference
        )
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_ITEM_INTERFACE,
            "patch_getContentDescription",
            matches[4].fieldReference
        )
    }
}

/**
 * Remembers the clicks of the buttons of post pages, and replaces their events with the chosen action.
 */
internal fun hookPostDetail() {
    val postIdField = if (is_2026_47_0_or_greater) hookPostDetailActionState() else null
    PostDetailActionBarFingerprint.let {
        it.clearMatch()
        val actionBarIndex = it.instructionMatches.last().index
        val registers = it.method.getInstruction(actionBarIndex).registersUsed
        val repostRegister = registers[4]
        val shareRegister = registers[5]
        val registerButtons = if (postIdField != null) {
            val actionType = ActionBarActionFieldsFingerprint.originalClassDef.type
            it.classDef.addMethod(
                name = "patch_registerPostDetailButtons",
                accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                parameters = listOf(actionType, actionType, postIdField.definingClass),
                smali = """
                    iget-object v0, p2, $postIdField
                    invoke-static { p0, p1, v0 }, $EXTENSION_CLASS->setPostDetailButtons(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)V
                    return-void
                """
            ).toString()
        } else {
            "$EXTENSION_CLASS->setPostDetailButtons(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)V"
        }

        it.method.addInstructionsAtControlFlowLabel(
            actionBarIndex,
            """
                move-object/from16 t0, v$repostRegister
                move-object/from16 t1, v$shareRegister
                ${if (postIdField != null) "move-object/from16 t2, p0" else "const/16 t2, 0x0"}
                invoke-static/range { t0 .. t2 }, $registerButtons
            """
        )
        it.clearMatch()
    }

    val eventFingerprint =
        if (is_2026_43_0_or_greater) PostDetailEventFingerprint else PostDetailEventLegacyFingerprint
    eventFingerprint.method.apply {
        addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $EXTENSION_CLASS->replacePostDetailEvent(${EXTENSION_POST_DETAIL_VIEW_MODEL_INTERFACE}Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object p1
                check-cast p1, ${parameterTypes[0]}
            """
        )
    }

    val stateProducerField = PostDetailViewModelStateFingerprint.instructionMatches.first().fieldReference
    val linkHelper = PostDetailLinkFingerprint.instructionMatches[1].methodReference
    PostDetailViewModelStateFingerprint.classDef.addPatchInterface(
        EXTENSION_POST_DETAIL_VIEW_MODEL_INTERFACE,
        "patch_getLink",
        """
            iget-object v0, p0, $stateProducerField
            if-eqz v0, :null_state
            invoke-static { v0 }, $linkHelper
            move-result-object v0
            return-object v0
            :null_state
            const/4 v0, 0x0
            return-object v0
        """
    )
}
