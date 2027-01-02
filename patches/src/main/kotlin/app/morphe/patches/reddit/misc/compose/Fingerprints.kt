/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5272
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.compose

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * DrawScope.drawRoundRect with the default arguments mask.
 */
internal object DrawRoundRectFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.SYNTHETIC),
    returnType = "V",
    parameters = listOf("L", "J", "J", "J", "J", "L", "F", "I"),
    filters = listOf(
        // DrawScope.size
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(),
            returnType = "J"
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE_RANGE,
            parameters = listOf("J", "J", "J", "J", "L", "F"),
            returnType = "V"
        )
    )
)

internal object DrawContentFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string(
            "Attempting to drawContent for a `null` node",
            comparison = StringComparisonType.STARTS_WITH
        )
    )
)

/**
 * Draws a Lottie animation using the native Canvas.
 */
internal object LottieAnimationDrawFingerprint : Fingerprint(
    definingClass = $$"Lcom/airbnb/lottie/compose/LottieAnimationKt$LottieAnimation$2;",
    name = "invoke",
    returnType = "V",
    filters = listOf(
        // DrawScope.drawContext
        methodCall(parameters = listOf(), returnType = "L"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // DrawContext.canvas
        methodCall(parameters = listOf(), returnType = "L", location = MatchAfterWithin(5)),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // AndroidCanvas.internalCanvas
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/graphics/Canvas;")
    )
)

private object ModifierCompanionToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Modifier")
    )
)

/**
 * Creates the empty Modifier.
 */
internal object ModifierCompanionFingerprint : Fingerprint(
    classFingerprint = ModifierCompanionToStringFingerprint,
    name = "<clinit>",
    filters = listOf(
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this")
    )
)

internal object GetEmptyModifierFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/utils/ComposeUtils;",
    name = "getEmptyModifier",
    returnType = "Ljava/lang/Object;",
    parameters = listOf()
)

/**
 * Modifier.offset
 */
internal object OffsetFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L", "F", "F"),
    filters = listOf(
        methodCall(
            name = "<init>",
            parameters = listOf("F", "F", "L")
        ),
        // Modifier.then
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L"),
            returnType = "L",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Modifier.padding
 */
internal object PaddingFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L", "F", "F", "F", "F"),
    filters = listOf(
        methodCall(
            name = "<init>",
            parameters = listOf("F", "F", "F", "F", "Lkotlin/jvm/functions/Function1;")
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L"),
            returnType = "L",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * WindowInsets of only some sides.
 */
private object LimitInsetsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("WindowInsetsSides(")
    )
)

internal object LimitInsetsGetTopFingerprint : Fingerprint(
    classFingerprint = LimitInsetsToStringFingerprint,
    returnType = "I",
    parameters = listOf("L"),
    filters = listOf(
        // WindowInsetsSides.Top
        literal(0x10),
        // WindowInsets.getTop
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L"),
            returnType = "I"
        )
    )
)

/**
 * RowScope.weight / ColumnScope.weight, 2026.40.0+
 */
internal object WeightElementFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("F", "L", "Z"),
    filters = listOf(
        string("invalid weight; must be greater than zero"),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("F", "Z"),
            returnType = "V",
            location = MatchAfterWithin(10)
        )
    )
)

internal object RoundedCornerShapeToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("RoundedCornerShape(topStart = ")
    )
)

/**
 * RoundedCornerShape(size: Dp).
 */
internal object RoundedCornerShapeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = { RoundedCornerShapeToStringFingerprint.originalClassDef.type },
    parameters = listOf("F"),
    filters = listOf(
        // DpCornerSize(size)
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("F")
        )
    )
)

/**
 * RoundedCornerShape(percent: Int).
 */
internal object RoundedCornerShapePercentFingerprint : Fingerprint(
    definingClass = { RoundedCornerShapeFingerprint.originalMethod.definingClass },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = { RoundedCornerShapeToStringFingerprint.originalClassDef.type },
    parameters = { listOf("I") },
    filters = listOf(
        opcode(Opcode.INT_TO_FLOAT)
    )
)

internal object NewRoundedCornerShapeFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/utils/ComposeUtils;",
    name = "newRoundedCornerShape",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F")
)

private object VerticalAlignmentToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Vertical(bias=", comparison = StringComparisonType.STARTS_WITH)
    )
)

/**
 * Compose BiasAlignment.Vertical(bias).
 */
internal object VerticalAlignmentConstructorFingerprint : Fingerprint(
    classFingerprint = VerticalAlignmentToStringFingerprint,
    name = "<init>",
    parameters = listOf("F")
)

internal object NewWeightModifierFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/utils/ComposeUtils;",
    name = "newWeightModifier",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F", "Z")
)

/**
 * Modifier.graphicsLayer, 2026.40.0+
 */
internal object GraphicsLayerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    definingClass = "Landroidx/compose/ui/graphics/",
    parameters = listOf("L", "F", "F", "F", "F", "F", "L", "Z", "I", "I")
)

/**
 * mutableStateOf(value), 2026.40.0+
 */
internal object MutableStateOfFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/runtime/",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        newInstance("Landroidx/compose/runtime/ParcelableSnapshotMutableState;")
    )
)

internal object NewMutableStateFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/utils/ComposeUtils;",
    name = "newMutableState",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;")
)

/**
 * Calls Modifier.onGloballyPositioned(callback), 2026.44.0+
 */
internal object OnGloballyPositionedFingerprint : Fingerprint(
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
 * LazyColumn of a feed, which calls Modifier.onGloballyPositioned(callback) on the list modifier.
 */
internal object LegacyOnGloballyPositionedFingerprint : Fingerprint(
    filters = listOf(
        string("feed_lazy_column"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "Lkotlin/jvm/functions/Function1;"),
            returnType = "L"
        )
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

/**
 * Modifier.requiredHeight(height).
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
 * LayoutCoordinatesKt.positionInParent.
 */
internal object PositionInParentFingerprint : Fingerprint(
    isStatic = true,
    returnType = "J",
    parameters = listOf("L"),
    filters = listOf(
        // LayoutCoordinates.parentLayoutCoordinates
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // LayoutCoordinates.localPositionOf
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L", "J"),
            returnType = "J",
            location = MatchAfterWithin(5)
        )
    )
)

internal val layoutCoordinatesType
    get() = PositionInParentFingerprint.originalMethod.parameterTypes[0].toString()

/**
 * LayoutCoordinates.isAttached
 */
internal object LayoutCoordinatesIsAttachedFingerprint : Fingerprint(
    definingClass = { layoutCoordinatesType },
    parameters = listOf(),
    returnType = "Z"
)

/**
 * LayoutCoordinates.size
 */
internal object LayoutCoordinatesSizeFingerprint : Fingerprint(
    definingClass = { layoutCoordinatesType },
    parameters = listOf(),
    returnType = "J"
)
