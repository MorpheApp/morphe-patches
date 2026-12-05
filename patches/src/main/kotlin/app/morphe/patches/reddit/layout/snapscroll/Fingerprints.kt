/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.snapscroll

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Coroutine of ScrollingLogic.doFlingAnimation, which invokes FlingBehavior.performFling.
 */
internal object FlingAnimationFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/foundation/gestures/ScrollingLogic$doFlingAnimation$2;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Ljava/lang/Object;",
            parameters = listOf("L", "F", "Lkotlin/coroutines/jvm/internal/ContinuationImpl;")
        )
    )
)

/**
 * ScrollingLogic constructor, storing the scrollable state, fling behavior and orientation.
 */
internal object ScrollingLogicConstructorFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/foundation/gestures/",
    name = "<init>",
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;-><init>()V", location = MatchFirst()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { FlingAnimationFingerprint.instructionMatches[1].methodReference.definingClass }
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroidx/compose/foundation/gestures/Orientation;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Coroutine of SnapFlingBehavior.fling, which calls SnapLayoutInfoProvider methods.
 */
internal object SnapFlingResultFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/foundation/gestures/snapping/SnapFlingBehavior$fling$result$1;",
    name = "invokeSuspend",
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "F", parameters = listOf("F", "F")),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "F", parameters = listOf("F"))
    )
)

/**
 * SnapFlingBehavior constructor taking provider, decay spec and snap animation spec.
 */
internal object SnapFlingBehaviorConstructorFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/foundation/gestures/snapping/",
    name = "<init>",
    parameters = listOf("L", "L", "L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { SnapFlingResultFingerprint.instructionMatches[0].methodReference.definingClass }
        )
    )
)

/**
 * Coroutine of DefaultFlingBehavior.performFling, reading its decay animation spec field.
 */
internal object DefaultFlingDecayFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/foundation/gestures/DefaultFlingBehavior$performFling$2;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { SnapFlingBehaviorConstructorFingerprint.originalMethod.parameterTypes[1].toString() }
        )
    )
)

/**
 * AnimationSpecKt.spring$default factory with default damping ratio 1.0f and stiffness 1500.0f.
 */
internal object SpringFactoryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("F", "F", "Ljava/lang/Object;", "I"),
    filters = listOf(
        literal(1.0f),
        literal(1500.0f),
        opcode(Opcode.NEW_INSTANCE)
    )
)
