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
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.feedcards.graphicsLayerScopeType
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
    ),
    custom = { _, classDef ->
        classDef.type.startsWith("Landroidx/compose/foundation/gestures/")
    }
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
 * ReusableGraphicsLayerScope.reset, where the 9th float setter is rotationZ.
 */
internal object GraphicsLayerRotationZFingerprint : Fingerprint(
    definingClass = { graphicsLayerScopeType },
    isStatic = false,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(1.0f),
        // scaleX
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // scaleY
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // alpha
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // translationX
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(6)
        ),
        // translationY
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // shadowElevation
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // rotationX
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // rotationY
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // rotationZ
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("F"),
            returnType = "V",
            location = MatchAfterWithin(4)
        )
    )
)

private object OffsetUnspecifiedFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Offset.Unspecified")
    )
)

/**
 * Boxed Compose Offset constructor, which sets its packed long field.
 */
internal object OffsetPackedFieldFingerprint : Fingerprint(
    classFingerprint = OffsetUnspecifiedFingerprint,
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
            opcode = Opcode.INVOKE_DIRECT_RANGE,
            name = "<init>",
            parameters = listOf(
                "Ljava/lang/String;",
                "Ljava/lang/String;",
                "Z",
                "L",
                "Z",
                "L",
                "Lcom/reddit/feeds/ui/events/PostHiddenSource;",
                "L",
                "L",
                "Z"
            )
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Ljava/util/ArrayList;",
            name = "add",
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Z",
            location = MatchAfterWithin(12)
        )
    )
)

/**
 * PostHidden constructor whose bitmask parameter includes bit 0x8 (hiddenFromFeed).
 */
internal object PostHiddenConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/PostHidden;",
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Z",
        "Z",
        "Lcom/reddit/ads/analytics/HideAdCaller;",
        "Lcom/reddit/feeds/ui/events/PostHiddenSource;",
        "L",
        "L",
        "I"
    ),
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
