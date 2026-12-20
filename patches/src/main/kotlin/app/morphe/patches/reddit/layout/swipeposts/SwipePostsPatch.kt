/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.swipeposts

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.feedcards.GraphicsLayerScopeResetFingerprint
import app.morphe.patches.reddit.layout.feedcards.RequiredHeightFingerprint
import app.morphe.patches.reddit.layout.feedcards.graphicsLayerScopeType
import app.morphe.patches.reddit.layout.hidepost.hookHideReplacedCheck
import app.morphe.patches.reddit.layout.quickbuttons.feedPostMenuPatch
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.compose.modifierType
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val SWIPE_MODIFIER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SwipePostsPatch$SwipeModifier;"
private const val SWIPE_LAYER_SCOPE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SwipePostsPatch$SwipeLayerScope;"
private const val SWIPE_OFFSET_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SwipePostsPatch$SwipeOffset;"
private const val DRAG_CALLBACK_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/SwipePostsPatch$DragCallback;"
private const val ORIENTATION_TYPE = "Landroidx/compose/foundation/gestures/Orientation;"

@Suppress("unused")
val swipePostsPatch = patch(
    name = "Swipe posts",
    description = "Adds an option to swipe posts in the feed left or right to save, hide, " +
        "mark as viewed or run another action. This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch, feedPostMenuPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Swipe posts' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        hookFeedCardClicks()
        hookHiddenPostRow()
        hookPostHidden()
        hookHideReplacedCheck(EXTENSION_CLASS)
        hookPostMenuHideChecks()
        hookSwipeModifier()
        hookSwipeLayerScope()
        hookDragState()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookFeedCardClicks() = FeedCardClickFingerprint.matchAll().forEach { match ->
    val callMatch = match.instructionMatches[1]
    val registers = callMatch.instruction.registersUsed
    val modifierRegister = registers[0]
    val longClickRegister = registers[7]
    val modifierType = callMatch.methodReference.parameterTypes[0].toString()

    match.method.addInstructionsAtControlFlowLabel(
        callMatch.index,
        """
            move-object/from16 t0, v$modifierRegister
            move-object/from16 t1, v$longClickRegister
            invoke-static/range { t0 .. t1 }, $EXTENSION_CLASS->swipeModifier(Ljava/lang/Object;Lkotlin/jvm/functions/Function0;)Ljava/lang/Object;
            move-result-object v$modifierRegister
            check-cast v$modifierRegister, $modifierType
        """
    )
}

private fun hookHiddenPostRow() = HiddenPostRowFingerprint.let {
    val addMatch = it.instructionMatches[2]
    if (validate) {
        check(it.method.getInstruction(addMatch.index + 1).opcode != Opcode.MOVE_RESULT) {
            "Result of ArrayList.add is used in ${it.method}"
        }
    }

    val registers = addMatch.instruction.registersUsed
    it.method.replaceInstruction(
        addMatch.index,
        "invoke-static { v${registers[0]}, v${registers[1]} }, " +
            "$EXTENSION_CLASS->addFeedElement(Ljava/util/ArrayList;Ljava/lang/Object;)V"
    )
}

private fun hookPostHidden() = PostHiddenConstructorFingerprint.method.apply {
    // No parameter is wide, so the register of the last parameter is the number of parameters.
    val maskRegister = "p${parameterTypes.size}"

    addInstructions(
        0,
        """
            invoke-static { p1, $maskRegister }, $EXTENSION_CLASS->getPostHiddenMask(Ljava/lang/String;I)I
            move-result $maskRegister
        """
    )
}

private fun hookPostMenuHideChecks() = PostMenuHideChecksFingerprint.let {
    it.clearMatch()
    val menuTypeMatch = it.instructionMatches[1]
    val ownPostMatch = it.instructionMatches[5]

    it.method.apply {
        val ownPostRegister = getInstruction<OneRegisterInstruction>(ownPostMatch.index).registerA
        addInstructions(
            ownPostMatch.index + 1,
            """
                invoke-static { v$ownPostRegister }, $EXTENSION_CLASS->isOwnPostHideBlocked(Z)Z
                move-result v$ownPostRegister
            """
        )

        val menuTypeRegister = getInstruction<TwoRegisterInstruction>(menuTypeMatch.index).registerA
        addInstructions(
            menuTypeMatch.index + 1,
            """
                invoke-static { v$menuTypeRegister }, $EXTENSION_CLASS->getPostMenuType(Ljava/lang/Enum;)Ljava/lang/Enum;
                move-result-object v$menuTypeRegister
                check-cast v$menuTypeRegister, $OVERFLOW_MENU_TYPE
            """
        )
    }
}

private fun hookSwipeModifier() {
    val draggableMethod = DraggableModifierFingerprint.originalMethod
    val dragStateType = draggableMethod.parameterTypes[1].toString()
    val onDragStartedType = draggableMethod.parameterTypes[6].toString()
    val onDragStoppedType = draggableMethod.parameterTypes[7].toString()

    mutableClassDefBy(modifierType).apply {
        addPatchInterface(
            SWIPE_MODIFIER_INTERFACE,
            "patch_requiredHeight",
            """
                invoke-static { p0, p1 }, ${RequiredHeightFingerprint.originalMethod}
                move-result-object v0
                return-object v0
            """
        )
        // 0x9c mask uses the default enabled, interactionSource, startDragImmediately and reverseDirection.
        addPatchInterface(
            SWIPE_MODIFIER_INTERFACE,
            "patch_draggable",
            """
                check-cast p1, $dragStateType
                check-cast p2, $onDragStartedType
                check-cast p3, $onDragStoppedType
                move-object v0, p0
                move-object v1, p1
                sget-object v2, $ORIENTATION_TYPE->Horizontal:$ORIENTATION_TYPE
                const/4 v3, 0x1
                const/4 v4, 0x0
                const/4 v5, 0x0
                move-object v6, p2
                move-object v7, p3
                const/4 v8, 0x0
                const/16 v9, 0x9c
                invoke-static/range { v0 .. v9 }, $draggableMethod
                move-result-object v0
                return-object v0
            """
        )
    }
}

private fun hookSwipeLayerScope() {
    mutableClassDefBy(graphicsLayerScopeType).apply {
        addPatchInterface(
            SWIPE_LAYER_SCOPE_INTERFACE,
            "patch_setTranslationX",
            GraphicsLayerScopeResetFingerprint.instructionMatches[4].methodReference
        )
        addPatchInterface(
            SWIPE_LAYER_SCOPE_INTERFACE,
            "patch_setRotationZ",
            GraphicsLayerScopeResetFingerprint.instructionMatches[9].methodReference
        )
    }

    OffsetPackedFieldFingerprint.classDef.addPatchInterface(
        SWIPE_OFFSET_INTERFACE,
        "patch_getPackedValue",
        OffsetPackedFieldFingerprint.instructionMatches.first().fieldReference
    )
}

private fun hookDragState() {
    val defaultDragStateType = DraggableStateDragFingerprint.instructionMatches.first().fieldReference.type
    NewDraggableStateFingerprint.method.addInstructions(
        0,
        """
            new-instance t0, $defaultDragStateType
            invoke-direct { t0, p0 }, $defaultDragStateType-><init>(Lkotlin/jvm/functions/Function1;)V
            return-object t0
        """
    )

    val dragCallbackMethod = DragCallbackMethodFingerprint.originalMethod
    mutableClassDefBy(DRAG_CALLBACK_CLASS).apply {
        interfaces.add(dragCallbackMethod.definingClass)
        addMethod(
            name = dragCallbackMethod.name,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = dragCallbackMethod.returnType,
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
            smali = """
                invoke-virtual { p0, p2 }, $DRAG_CALLBACK_CLASS->onCall(Ljava/lang/Object;)V
                const/4 v0, 0x0
                return-object v0
            """
        )
    }
}
