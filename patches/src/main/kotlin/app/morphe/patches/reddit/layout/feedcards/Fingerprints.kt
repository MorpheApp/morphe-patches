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
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patches.reddit.layout.tabletgrid.FEED_TYPE_CLASS
import app.morphe.patches.reddit.misc.compose.modifierType
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch;"

/**
 * Post unit composables of the feed post sections: FeedPostSection, PostPreviewSection and
 * (2026.49.0+) PostPreviewLayoutSection. Use with matchAll().
 * The filters after "_unit" match backwards, so they find the last calls before it.
 */
internal object PostUnitFingerprint : Fingerprint(
    returnType = "V",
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
        // PostContentViewport.containerModifier(composer, modifier). Only makes the match precise:
        // the preview sections skip this call when they have no viewport.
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
 * LazyColumn of a feed.
 */
internal object FeedLazyColumnFingerprint : Fingerprint(
    filters = listOf(
        string("feed_lazy_column"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = FEED_TYPE_CLASS
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "L",
                "Landroidx/compose/foundation/lazy/",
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
 * Modifier.pointerInteropFilter(onTouchEvent, requestDisallowInterceptTouchEvent), 2026.45.0+
 * The unused receiver is removed.
 */
internal object PointerInteropFilterFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/ui/input/pointer/",
    isStatic = true,
    returnType = { modifierType },
    parameters = listOf("Lkotlin/jvm/functions/Function1;", "L"),
    filters = listOf(
        newInstance($$"Landroidx/compose/ui/input/pointer/PointerInteropFilter_androidKt$pointerInteropFilter$2;")
    )
)

/**
 * Modifier.pointerInteropFilter(requestDisallowInterceptTouchEvent, onTouchEvent).
 */
internal object LegacyPointerInteropFilterFingerprint : Fingerprint(
    isStatic = true,
    returnType = { modifierType },
    parameters = { listOf(modifierType, "L", "Lkotlin/jvm/functions/Function1;") },
    filters = listOf(
        newInstance($$"Landroidx/compose/ui/input/pointer/PointerInteropFilter_androidKt$pointerInteropFilter$2;")
    )
)

/**
 * Graphics layer block of Modifier.blur(), which creates a BlurEffect.
 */
internal object BlurLayerBlockFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/ui/draw/BlurKt$blur$1;",
    name = "invoke",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        // GraphicsLayerScope
        opcode(Opcode.CHECK_CAST),
        // BlurEffect(radiusX, radiusY, edgeTreatment)
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("F", "F", "I")
        )
    )
)

internal val graphicsLayerScopeType
    get() = BlurLayerBlockFingerprint.instructionMatches[0].instruction.getReference<TypeReference>()!!.type

internal val blurEffectType
    get() = BlurLayerBlockFingerprint.instructionMatches[1].methodReference.definingClass

/**
 * ReusableGraphicsLayerScope.reset, which calls the setters of the graphics layer properties.
 */
internal object GraphicsLayerScopeResetFingerprint : Fingerprint(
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
            location = MatchAfterWithin(6)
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
        ),
        // shape
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("L"),
            returnType = "V",
            location = MatchAfterWithin(20)
        ),
        // clip
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf("Z"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        // renderEffect
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = { listOf(blurEffectType) },
            returnType = "V",
            location = MatchAfterWithin(4)
        )
    )
)

internal object NewBlurEffectFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newBlurEffect",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F")
)
