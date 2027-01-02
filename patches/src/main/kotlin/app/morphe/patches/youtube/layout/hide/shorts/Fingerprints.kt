/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/654
 * https://github.com/MorpheApp/morphe-patches/pull/1275
 * https://github.com/MorpheApp/morphe-patches/pull/4696
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 * https://github.com/MorpheApp/morphe-patches/pull/6164
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.shorts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.misc.playservice.is_21_51_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * The Shorts watch fragment. 21.47+ no longer uses the layout reel_watch_fragment.
 */
internal object ReelWatchFragmentClassFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string($$"$ReelSequenceControllerStateKey")
    )
)

/**
 * Reads from the configuration of a Shorts page whether the navigation bar is hidden.
 * The first instruction match is the field of the navigation bar settings in the configuration,
 * and the fourth one is the mode of the navigation bar.
 */
internal object ShortsNavigationBarModeFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        opcode(Opcode.SGET_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I"),
            returnType = "I",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        opcode(Opcode.CONST_4, location = MatchAfterImmediately()),
        opcode(Opcode.ADD_INT_LIT8, location = MatchAfterImmediately())
    )
)

/**
 * Sets up the Shorts player when its layout is created. The first parameter is the layout.
 */
internal object ShortsPlayerViewCreatedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("r_pfvc")
    )
)

/**
 * Looks up the Shorts header with the back button, title, search and menu buttons,
 * which the app then sets up and shows.
 */
internal object ShortsStaticHeaderFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "reel_static_header_group"),
        methodCall(
            smali = "Landroid/view/View;->findViewById(I)Landroid/view/View;",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/view/View;",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Looks up the container of the Shorts header element, which is used instead of [ShortsStaticHeaderFingerprint]
 * if the server sends the header as an element.
 */
internal object ShortsHeaderElementContainerFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "elements_top_bar_container"),
        methodCall(
            smali = "Landroid/view/View;->findViewById(I)Landroid/view/View;",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Reads the height of the navigation bar, the bottom bar container, for the room below the Shorts player.
 * 21.48 and older read it in the method of [ShortsPlayerViewCreatedFingerprint].
 */
internal object ShortsBottomBarContainerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("r_pfvc"),
        resourceLiteral(ResourceType.ID, "bottom_bar_container"),
        methodCall(name = "getHeight"),
        opcode(Opcode.MOVE_RESULT)
    )
)

/**
 * 21.49+ reads the height of [ShortsBottomBarContainerFingerprint] in its own method.
 */
internal object ShortsBottomBarContainerHeightFingerprint : Fingerprint(
    classFingerprint = ShortsPlayerViewCreatedFingerprint,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "bottom_bar_container"),
        methodCall(name = "getHeight", location = MatchAfterWithin(5)),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

internal object ReelWatchFragmentInitPlaybackFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("r_fs"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "V",
            location = MatchAfterWithin(3)
        )
    )
)

private object SetPivotBarVisibilityParentFingerprint : Fingerprint(
    parameters = listOf("Z"),
    filters = listOf(
        string("FEnotifications_inbox")
    )
)

internal object SetPivotBarVisibilityFingerprint : Fingerprint(
    classFingerprint = SetPivotBarVisibilityParentFingerprint,
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        // Needs additional check to be unique.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Lj$/util/Optional;->isPresent()Z",
            location = MatchAfterWithin(20) // Near start of the method.
        ),
        checkCast("Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;")
    )
)

internal object SetPivotBarVisibilityLegacyFingerprint : Fingerprint(
    classFingerprint = SetPivotBarVisibilityParentFingerprint,
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        // Other methods of the class also cast to the pivot bar. This one moves it back when it is shown.
        methodCall(smali = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;->setTranslationY(F)V"),
        checkCast(
            "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
            location = MatchBeforeWithin(5)
        )
    )
)

/**
 * Keeps the first tap of a double tap in one of two fields, depending on whether the taps are traced.
 */
internal object DoubleTapToLikeLogicFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        literal(255),
        methodCall("Landroid/view/MotionEvent;->getEventTime()J"),
        methodCall("Ljava/lang/Math;->hypot(DD)D"),
        // If the taps are traced.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(),
            returnType = "Z",
            location = MatchAfterWithin(15)
        ),
        // Traced first tap.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(15)
        ),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        // If there is a first tap that is not traced.
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.IF_NEZ, location = MatchAfterWithin(5))
    )
)

/**
 * 21.50 and older.
 */
internal object DoubleTapToLikeLogicLegacyFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        literal(255),
        methodCall("Landroid/view/MotionEvent;->getEventTime()J"),
        methodCall("Ljava/lang/Math;->hypot(DD)D"),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(25)
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(5))
    )
)

/**
 * The views of the Shorts player that give the touches no view over the video handles to the double tap logic.
 */
internal object ShortsPlayerTouchEventFingerprint : Fingerprint(
    name = "onTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        methodCall(
            reference = {
                if (is_21_51_or_greater) {
                    DoubleTapToLikeLogicFingerprint.originalMethod
                } else {
                    DoubleTapToLikeLogicLegacyFingerprint.originalMethod
                }
            }
        )
    )
)

internal object ReelSpeedmasterEduContainerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "reel_speedmaster_edu_stub"),
        resourceLiteral(ResourceType.ID, "reel_speedmaster_edu_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "setInflatedId",
            location = MatchAfterWithin(5)
        )
    )
)

internal object SpeedmasterIndicatorChipFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "reel_speedmaster_indicator_chip_stub"),
        resourceLiteral(ResourceType.ID, "speedmaster_indicator_chip"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "setInflatedId",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Every read of the navigation bar mode of [ShortsNavigationBarModeFingerprint],
 * such as by the Shorts pager and by the page of the Short.
 */
internal object ShortsNavigationBarModeReadFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            reference = { ShortsNavigationBarModeFingerprint.instructionMatches.first().fieldReference }
        ),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        opcode(Opcode.SGET_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET,
            reference = { ShortsNavigationBarModeFingerprint.instructionMatches[3].fieldReference },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 21.23+
 */
internal object ReelSequenceControllerClassFingerprint : Fingerprint(
    filters = listOf(
        string("Request is already in flight")
    )
)

/**
 * 21.23+
 *
 * Handles a ReelWatchSequenceResponse, the first parameter, before the Shorts are added.
 * Runs the commands of the response, then adds the Shorts on the executor.
 * 21.42+ has an additional boolean parameter.
 */
internal object ReelSequenceResponseFingerprint : Fingerprint(
    classFingerprint = ReelSequenceControllerClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = "Ljava/util/Iterator;",
            name = "hasNext"
        ),
        methodCall(
            definingClass = "Ljava/util/concurrent/Executor;",
            name = "execute"
        )
    )
)

/**
 * 20.26 - 21.22
 */
internal object ReelSequenceResponseLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "J",
        $$"Lcom/google/android/libraries/youtube/reel/internal/pager/ReelSequenceController$PendingContinuation;"
    ),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/util/Iterator;",
            name = "hasNext"
        ),
        methodCall(
            definingClass = "Ljava/util/concurrent/Executor;",
            name = "execute"
        )
    )
)

internal const val REEL_RECYCLER_VIEW_CLASS =
    "Lcom/google/android/libraries/youtube/reel/internal/pager/ReelRecyclerView;"

private const val RECYCLER_VIEW_CLASS = "Landroid/support/v7/widget/RecyclerView;"

/**
 * Reads canScrollHorizontally() and canScrollVertically() of the layout manager before handling a touch.
 */
private fun layoutManagerCanScrollFilters() = listOf(
    // canScrollHorizontally()
    methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", parameters = listOf()),
    opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    // The layout manager field, read from this RecyclerView.
    fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(5)),
    // canScrollVertically()
    methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", parameters = listOf(), location = MatchAfterImmediately()),
    opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    fieldAccess(
        opcode = Opcode.IGET_OBJECT,
        definingClass = "this",
        type = "Landroid/view/VelocityTracker;",
        location = MatchAfterWithin(5)
    )
)

internal object RecyclerViewOnInterceptTouchEventFingerprint : Fingerprint(
    definingClass = RECYCLER_VIEW_CLASS,
    name = "onInterceptTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = layoutManagerCanScrollFilters()
)

internal object RecyclerViewOnTouchEventFingerprint : Fingerprint(
    definingClass = RECYCLER_VIEW_CLASS,
    name = "onTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = layoutManagerCanScrollFilters()
)

/**
 * Reads canScrollVertically() of the layout manager before handling a mouse wheel scroll.
 */
internal object RecyclerViewOnGenericMotionEventFingerprint : Fingerprint(
    definingClass = RECYCLER_VIEW_CLASS,
    name = "onGenericMotionEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        // Mouse wheel and other pointer scrolls.
        methodCall(smali = "Landroid/view/MotionEvent;->getSource()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        // The layout manager field, read from this RecyclerView.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(5)),
        // canScrollVertically()
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", parameters = listOf(), location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        // MotionEvent.AXIS_VSCROLL
        literal(9L, location = MatchAfterWithin(2))
    )
)

internal object SwipeRefreshLayoutCanChildScrollUpFingerprint : Fingerprint(
    definingClass = "Landroidx/swiperefreshlayout/widget/SwipeRefreshLayout;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/view/View;"
        ),
        methodCall(smali = "Landroid/widget/ListView;->canScrollList(I)Z"),
        methodCall(smali = "Landroid/view/View;->canScrollVertically(I)Z")
    )
)

/**
 * Checks if a push notification of the notification library of Google (Chime) can be shown. The second instruction
 * match is the ID of its notification channel, read from the notification, the only parameter of the call before it.
 */
internal object NotificationThreadChannelFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L"),
            returnType = "Ljava/lang/String;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z",
            location = MatchAfterImmediately()
        ),
        string("Skipping thread [%s]. Channel not found error.")
    )
)

/**
 * The last instruction match is the payload of a push notification of the notification library of Google.
 */
internal object NotificationThreadToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("ChimeSystemTrayThread(id="),
        string(", payload="),
        fieldAccess(opcode = Opcode.IGET_OBJECT)
    )
)
