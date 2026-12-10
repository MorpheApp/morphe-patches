/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedcards

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeAnywhere
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patches.reddit.misc.compose.modifierType
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch;"

/**
 * Post unit composable. Matches backwards from "_unit" so earlier modifier or background calls are skipped.
 */
internal object FeedPostUnitFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "L",
        "L",
        "L",
        "Lkotlin/jvm/functions/Function0;",
        "L",
        "L",
        "L",
        "L",
        "I"
    ),
    filters = listOf(
        string("_unit"),
        // Modifier.background(color, shape)
        methodCall(
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            parameters = listOf("L", "J", "L"),
            returnType = "L",
            location = MatchBeforeAnywhere()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // Outer modifier call before background().
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
            parameters = listOf("L", "L"),
            returnType = "L",
            location = MatchBeforeAnywhere()
        )
    )
)

/**
 * Divider composable between feed posts.
 */
internal object FeedDividerFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    parameters = listOf(
        "L",
        "Lcom/reddit/feeds/ui/composables/PostDividerStyle;",
        "L",
        "I",
        "I"
    )
)

/**
 * Feed item lambda that constructs RoundedCornerShape(FFFFI) and clips.
 */
internal object FeedItemLambdaFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;"
    ),
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            parameters = listOf("F", "F", "F", "F", "I"),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
            parameters = listOf("L", "L", "I"),
            returnType = "V"
        )
    )
)

internal object NewRoundedCornerShapeFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newRoundedCornerShape",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F")
)

/**
 * Modifier.graphicsLayer(block).
 */
internal object GraphicsLayerBlockFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/ui/graphics/",
    isStatic = true,
    returnType = { modifierType },
    parameters = listOf("L", "Lkotlin/jvm/functions/Function1;")
)

/**
 * Modifier.onGloballyPositioned(callback).
 */
internal object OnPositionedUserFingerprint : Fingerprint(
    filters = listOf(
        newInstance(
            $$"Lcom/reddit/mediacomponent/composables/extensions/" +
                $$"PausableUpdatesKt$onGloballyPositionedUnlessPaused$1$1;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "Lkotlin/jvm/functions/Function1;"),
            returnType = "L"
        )
    )
)

/**
 * LayoutCoordinatesKt.positionInParent, exposing parentLayoutCoordinates and localPositionOf.
 */
internal object PositionInParentFingerprint : Fingerprint(
    isStatic = true,
    returnType = "J",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L", "J"),
            returnType = "J",
            location = MatchAfterWithin(5)
        )
    )
)

private val coordsType
    get() = PositionInParentFingerprint.originalMethod.parameterTypes[0].toString()

internal object CoordsAttachedFingerprint : Fingerprint(
    definingClass = { coordsType },
    parameters = listOf(),
    returnType = "Z"
)

internal object CoordsSizeFingerprint : Fingerprint(
    definingClass = { coordsType },
    parameters = listOf(),
    returnType = "J"
)

/**
 * ShadowGraphicsLayerElement$createBlock$1.invoke, exposing GraphicsLayerScope and shadow/shape/clip setters.
 */
internal object ShadowLayerBlockFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/ui/draw/ShadowGraphicsLayerElement$createBlock$1;",
    name = "invoke",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        opcode(Opcode.CHECK_CAST),
        // shadowElevation
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("F"),
            returnType = "V"
        ),
        // shape
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "V"
        ),
        // clip
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Z"),
            returnType = "V"
        )
    )
)

internal val layerScopeType
    get() = ShadowLayerBlockFingerprint.instructionMatches[0]
        .instruction.getReference<TypeReference>()!!.type

/**
 * ReusableGraphicsLayerScope.reset, exposing scaleX, scaleY, alpha and translationY setters.
 */
internal object LayerScopeResetFingerprint : Fingerprint(
    definingClass = { layerScopeType },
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
        literal(0x7fc000007fc00000L)
    )
)

/**
 * Feed LazyColumn invocation.
 */
internal object FeedLazyColumnFingerprint : Fingerprint(
    filters = listOf(
        string("feed_lazy_column"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "L",
                "Landroidx/compose/foundation/lazy/b;",
                "L",
                "Z",
                "L",
                "L",
                "L",
                "Z",
                "L",
                "Lkotlin/jvm/functions/Function1;",
                "L",
                "I",
                "I"
            ),
            returnType = "V"
        )
    )
)

internal object SpacedAlignedToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Arrangement#spacedAligned(", StringComparisonType.STARTS_WITH)
    )
)

/**
 * Arrangement.spacedBy(Dp).
 */
internal object SpacedByFingerprint : Fingerprint(
    isStatic = true,
    returnType = { SpacedAlignedToStringFingerprint.originalClassDef.type },
    parameters = listOf("F"),
    filters = listOf(
        newInstance(type = { SpacedAlignedToStringFingerprint.originalClassDef }),
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterImmediately()),
        literal(1),
        methodCall(name = "<init>", parameters = listOf("F", "Z", "L"))
    )
)

/**
 * Modifier.wrapContentHeight(align, unbounded).
 */
internal object WrapContentHeightFingerprint : Fingerprint(
    isStatic = true,
    returnType = { modifierType },
    parameters = { listOf(modifierType, "L", "Z") },
    filters = listOf(
        fieldAccess(
            definingClass = "Landroidx/compose/foundation/layout/Direction;",
            name = "Vertical"
        ),
        methodCall(
            name = "<init>",
            parameters = listOf(
                "Landroidx/compose/foundation/layout/Direction;",
                "Z",
                "Lkotlin/jvm/functions/Function2;",
                "Ljava/lang/Object;"
            )
        )
    )
)

internal object BiasVerticalToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Vertical(bias=", StringComparisonType.STARTS_WITH)
    )
)

internal object NewBiasVerticalFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newBiasVertical",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F")
)

/**
 * Modifier.requiredHeight(dp).
 */
internal object RequiredHeightFingerprint : Fingerprint(
    classFingerprint = WrapContentHeightFingerprint,
    isStatic = true,
    returnType = { modifierType },
    parameters = { listOf(modifierType, "F") },
    filters = listOf(
        literal(5),
        literal(0),
        literal(0),
        literal(0),
        methodCall(
            name = "<init>",
            parameters = listOf("F", "F", "F", "F", "Z", "Lkotlin/jvm/functions/Function1;", "I")
        )
    )
)

/**
 * Modifier.pointerInteropFilter(requestDisallowInterceptTouchEvent, onTouchEvent).
 */
internal object PointerInteropFilterFingerprint : Fingerprint(
    returnType = "L",
    filters = listOf(
        newInstance($$"Landroidx/compose/ui/input/pointer/PointerInteropFilter_androidKt$pointerInteropFilter$3;")
    )
)

internal object NewTouchFilterFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newTouchFilter",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Lkotlin/jvm/functions/Function1;")
)

internal object BlurEffectToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("BlurEffect(renderEffect=", StringComparisonType.STARTS_WITH)
    )
)

internal object NewBlurEffectFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newBlurEffect",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F", "F")
)
