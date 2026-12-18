/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.swipeposts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/SwipePostsPatch;"

/**
 * Clickable modifier of feed post cards. Use with matchAll().
 */
internal object FeedCardClickFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "post_a11y_long_click_label_more_actions"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "L",
                "L",
                "L",
                "Z",
                "Ljava/lang/String;",
                "L",
                "Ljava/lang/String;",
                "Lkotlin/jvm/functions/Function0;",
                "Lkotlin/jvm/functions/Function0;",
                "I"
            ),
            returnType = "L"
        )
    )
)

/**
 * Modifier.draggable(...)
 */
internal object DraggableModifierFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/foundation/gestures/",
    isStatic = true,
    returnType = "L",
    parameters = listOf(
        "L",
        "L",
        "Landroidx/compose/foundation/gestures/Orientation;",
        "Z",
        "L",
        "Z",
        "L",
        "L",
        "Z",
        "I"
    )
)

/**
 * Single method of the obfuscated Function3 interface used by onDragStarted and onDragStopped.
 */
internal object DragCallbackMethodFingerprint : Fingerprint(
    definingClass = { DraggableModifierFingerprint.originalMethod.parameterTypes[6].toString() },
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;")
)

/**
 * Coroutine of DefaultDraggableState.drag, which captures the DefaultDraggableState instance.
 */
internal object DraggableStateDragFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/foundation/gestures/DefaultDraggableState$drag$2;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            name = $$"this$0"
        )
    )
)

/**
 * Calls onDragStarted with a boxed Compose Offset.
 */
private object DraggableOnDragStartedFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/foundation/gestures/DraggableNode$onDragStarted$1;",
    name = "invokeSuspend",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("J")
        )
    )
)

/**
 * Boxed Compose Offset constructor, which sets its packed long field.
 */
internal object OffsetPackedFieldFingerprint : Fingerprint(
    definingClass = {
        DraggableOnDragStartedFingerprint.instructionMatches.first().methodReference.definingClass
    },
    name = "<init>",
    parameters = listOf("J"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J"
        )
    )
)

private object HiddenPostElementToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("HiddenPostElement(linkId=")
    )
)

/**
 * Feed reducer branch that builds the "Post hidden" row and adds it to the feed element list.
 */
internal object HiddenPostRowFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            definingClass = "Lcom/reddit/feeds/ui/events/PostHidden;",
            type = "Lcom/reddit/feeds/ui/events/PostHiddenSource;"
        ),
        methodCall(
            definingClass = { HiddenPostElementToStringFingerprint.originalClassDef.type },
            name = "<init>"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Ljava/util/ArrayList;",
            name = "add",
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Z",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * PostHidden constructor. The last parameter is the default arguments mask,
 * and the number of parameters before it depends on the app version.
 */
internal object PostHiddenConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/PostHidden;",
    name = "<init>",
    filters = listOf(
        opcode(Opcode.AND_INT_LIT8)
    )
)

internal object NewDraggableStateFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newDraggableState",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Lkotlin/jvm/functions/Function1;")
)
