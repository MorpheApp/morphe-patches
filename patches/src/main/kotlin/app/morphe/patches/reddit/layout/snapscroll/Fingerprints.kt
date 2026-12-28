/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.snapscroll

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.volumekeys.LazyListRequestScrollToItemFingerprint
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
 * ScrollingLogic constructor. The first field it stores is the scrollable state.
 */
internal object ScrollingLogicConstructorFingerprint : Fingerprint(
    definingClass = { FlingAnimationFingerprint.instructionMatches[0].fieldReference.type },
    name = "<init>",
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;-><init>()V"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { FlingAnimationFingerprint.instructionMatches[1].methodReference.definingClass }
        )
    )
)

/**
 * Coroutine of 'SnapFlingBehavior.fling', which calls the SnapLayoutInfoProvider methods
 * calculateApproachOffset(velocity, decayOffset) and calculateSnapOffset(velocity).
 */
internal object SnapFlingResultFingerprint : Fingerprint(
    definingClass = $$"Landroidx/compose/foundation/gestures/snapping/SnapFlingBehavior$fling$result$1;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "F", parameters = listOf("F", "F")),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "F", parameters = listOf("F"))
    )
)

/**
 * SnapFlingBehavior constructor taking the snap layout info provider, decay animation spec
 * and snap animation spec.
 */
internal object SnapFlingBehaviorConstructorFingerprint : Fingerprint(
    definingClass = { SnapFlingResultFingerprint.instructionMatches[0].fieldReference.type },
    name = "<init>",
    parameters = listOf("L", "L", "L")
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

/**
 * Content of the custom feed screen, which creates the list state of its feed.
 * Custom feeds do not use the feed list state holder of the other feeds.
 */
internal object CustomFeedContentFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/custom/impl/screen/",
    name = "invoke",
    filters = listOf(
        checkCast({ LazyListRequestScrollToItemFingerprint.originalClassDef.type }),
        string("custom_screen_surface"),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/feeds/data/FeedType;",
            name = "CUSTOM",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Remembers the list state of a feed, with the feed list state holder that 'Volume key navigation' tracks.
 */
internal object FeedListStateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/composables/feed/",
    // Not the create method of a holder lambda, which also makes a new instance of its own class.
    isStatic = true,
    filters = listOf(
        newInstance($$"Lcom/reddit/feeds/ui/composables/feed/LazyListStateWithPostTrackingKt$rememberFeedListStateHolder$")
    )
)

/**
 * Coroutine of the community feed screen, which creates its own list state
 * and does not use the feed list state holder of the other feeds.
 */
internal object CommunityFeedListStateFingerprint : Fingerprint(
    // The numbers after 'Content' differ between app versions.
    definingClass = $$"Lcom/reddit/screens/listing/compose/SubredditFeedScreen$Content$",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            name = $$"$listState",
            type = { LazyListRequestScrollToItemFingerprint.originalClassDef.type }
        )
    )
)

/**
 * A post screen, which also shows its comments in a list from [FeedListStateFingerprint].
 */
internal object PostDetailListStateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/",
    filters = listOf(
        methodCall(reference = { FeedListStateFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)
