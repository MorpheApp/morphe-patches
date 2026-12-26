/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.fix.verticalscroll

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object ChoreographerPostFrameCallbackFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45782902L)
    )
)

internal object CanScrollVerticallyFingerprint : Fingerprint(
    definingClass = "Landroidx/swiperefreshlayout/widget/SwipeRefreshLayout;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->canScrollVertically(I)Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Scrolls the watch page list to the related videos when the video ends.
 * YouTube 21.33+.
 */
internal object ScrollToRelatedItemsOnVideoEndFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(45825801L),
        literal(45825802L),
        string("related-items")
    )
)

/**
 * Panel of the related videos of the fullscreen player.
 */
internal object RelatedEndScreenResultsFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "app_related_endscreen_results")
    )
)

/**
 * Called when the height of the filter bar or of the list of the related videos panel changes.
 * Sets how much of the panel is shown while it peeks.
 */
internal object RelatedVideosPanelLayoutChangeFingerprint : Fingerprint(
    name = "onLayoutChange",
    returnType = "V",
    filters = listOf(
        // The last height of the view.
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I"),
        // Moves the panel to its current state.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { RelatedEndScreenResultsFingerprint.originalClassDef.type },
            returnType = "V",
            parameters = listOf("I", "Z", "I")
        )
    )
)

/**
 * The second parameter is if the view of the listener is the filter bar.
 */
internal object RelatedVideosPanelLayoutListenerConstructorFingerprint : Fingerprint(
    classFingerprint = RelatedVideosPanelLayoutChangeFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = listOf("L", "Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this")
    )
)

/**
 * Handles the "More videos" button of the fullscreen player.
 * Opens the related videos panel only if the panel peeks.
 */
internal object FullscreenMoreVideosButtonFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    filters = listOf(
        // The state of the panel.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { RelatedEndScreenResultsFingerprint.originalClassDef.type }
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "Z",
            parameters = listOf(),
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        // Opens the panel.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { RelatedEndScreenResultsFingerprint.originalClassDef.type },
            returnType = "V",
            parameters = listOf("I", "I"),
            location = MatchAfterWithin(4)
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)
