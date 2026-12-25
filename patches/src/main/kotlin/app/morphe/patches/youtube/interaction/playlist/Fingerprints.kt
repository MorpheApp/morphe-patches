/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4324
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.playlist

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.QueueSaveEditErrorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Touch listener of the drag handle of a list row.
 */
internal object DragHandleTouchListenerFingerprint : Fingerprint(
    interfaces = listOf($$"Landroid/view/View$OnTouchListener;"),
    name = "<init>",
    parameters = listOf("Landroid/view/View;", "L", "L", "Landroid/os/Handler;", "I"),
    filters = listOf(
        methodCall("Landroid/view/ViewConfiguration;->getScaledTouchSlop()I")
    )
)

/**
 * Litho is not obfuscated and the method overrides the framework.
 */
internal object ComponentHostInterceptTouchFingerprint : Fingerprint(
    definingClass = "Lcom/facebook/litho/ComponentHost;",
    name = "onInterceptTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;")
)

/**
 * Constructor of the playlist edit callback, which keeps the playlist id and the edit actions.
 */
internal object PlaylistEditCallbackConstructorFingerprint : Fingerprint(
    classFingerprint = QueueSaveEditErrorFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Scrolls the list of the playlist panel below the player, animated or not, to two rows above the video
 * with an index in the playlist.
 */
internal object PlaylistPanelScrollFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "Z"),
    filters = listOf(
        // The adapter of the list, and the position of a video in it.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(parameters = listOf("I"), returnType = "I", location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/lang/Math;->max(II)I"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/support/v7/widget/RecyclerView;"
        ),
        // The layout manager.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "Landroid/support/v7/widget/RecyclerView;"),
        // scrollToPositionWithOffset
        methodCall(
            definingClass = "Landroid/support/v7/widget/LinearLayoutManager;",
            parameters = listOf("I", "I"),
            returnType = "V"
        )
    )
)

/**
 * findViewByPosition
 */
internal object LinearLayoutManagerFindViewFingerprint : Fingerprint(
    definingClass = "Landroid/support/v7/widget/LinearLayoutManager;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf("I")
)

/**
 * If the playlist below the player is opened with a round button, instead of a bar.
 */
internal object PlaylistRoundButtonFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45798642L)
    )
)
