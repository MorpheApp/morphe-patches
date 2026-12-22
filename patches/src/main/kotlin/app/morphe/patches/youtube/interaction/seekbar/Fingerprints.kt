/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.seekbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.OpcodesFilter
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.shared.FormatStreamModelToStringFingerprint
import app.morphe.patches.shared.VideoStreamingDataToStringFingerprint
import app.morphe.patches.youtube.shared.SeekbarFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private object SwipingUpGestureParentFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45379021) // Swipe up fullscreen feature flag
    )
)

internal object ShowSwipingUpGuideFingerprint : Fingerprint(
    classFingerprint = SwipingUpGestureParentFingerprint,
    accessFlags = listOf(AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(1)
    )
)

internal object AllowSwipingUpGestureFingerprint : Fingerprint(
    classFingerprint = SwipingUpGestureParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L")
)

internal object DisableFastForwardGestureFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.IF_EQZ,
        Opcode.INVOKE_VIRTUAL,
        Opcode.MOVE_RESULT,
    )
)

internal object OnTouchEventHandlerFingerprint : Fingerprint(
    name = "onTouchEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.PUBLIC),
    returnType = "Z",
    parameters = listOf("L"),
    filters = listOf(
        opcode(Opcode.INVOKE_VIRTUAL), // nMethodReference
        // Skip over a return (21.41 and lower) or goto (21.42+).
        opcode(Opcode.IGET_OBJECT, location = MatchAfterWithin(1)),
        opcode(Opcode.IGET_BOOLEAN, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterImmediately()),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterWithin(1)),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterImmediately()), // oMethodReference
    )
)

internal object TapToSeekFingerprint : Fingerprint(
    name = "onTouchEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        literal(Int.MAX_VALUE),

        newInstance("Landroid/graphics/Point;"),
        methodCall(
            smali = "Landroid/graphics/Point;-><init>(II)V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            smali = "Lj$/util/Optional;->of(Ljava/lang/Object;)Lj$/util/Optional;",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Lj$/util/Optional;",
            location = MatchAfterImmediately()
        ),

        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterWithin(10))
    )
)

/**
 * The touch handler of the time bar, where the scrub is completed when the time bar cannot be
 * used, such as while the player controls are hidden. The first instruction match is the
 * getter of the scrubbing state and the call right after it completes the scrub.
 */
internal object TimeBarCompleteHiddenScrubFingerprint : Fingerprint(
    classFingerprint = TapToSeekFingerprint,
    name = "onTouchEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z"
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterImmediately())
    )
)

internal object SlideToSeekFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "F"),
    filters = listOf(
        methodCall(
            returnType = "Z",
            parameters = listOf(),
            location = MatchAfterWithin(10) // Match close to start of method.
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        literal(67108864)
    )
)

internal object FullscreenLargeSeekbarFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45691569) // 20.28 - 21.35
    )
)

internal object ShortsDisableSeekbarThumbnailsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45787901)
    )
)

internal object ShortsSeekbarDetachFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45421233)
    )
)

internal object VideoStreamingDataAllowSeekingFingerprint : Fingerprint(
    classFingerprint = VideoStreamingDataToStringFingerprint,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(8),
        opcode(Opcode.IF_EQ, location = MatchAfterImmediately()),
        // Another method in the same class almost matches this fingerprint but uses literal(0) here.
        literal(1, location = MatchAfterImmediately()),
    )
)

// DVR window duration in seconds; 0 for non-DVR streams.
// Caller multiplies result by 1e6 with 4-hour fallback when <= 0, logs "windowMaxMediaTimeUs".
internal object FormatStreamModelMaxDVRDurationFingerprint : Fingerprint(
    classFingerprint = FormatStreamModelToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "D",
    parameters = listOf(),
    filters = listOf(
        opcode(Opcode.IGET_OBJECT),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "D", location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_WIDE, location = MatchAfterImmediately()),
    )
)

internal object SeekbarHandlerOnTouchFingerprint : Fingerprint (
    classFingerprint = SeekbarFingerprint,
    name = "onTouchEvent"
)

internal object SeekbarUpdatePointFingerprint : Fingerprint (
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = "Landroid/graphics/Point;"
        ),
        methodCall( // Get seekbar point.
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Landroid/graphics/Point;"),
            returnType = "V",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Rect;",
            location = MatchAfterWithin(10)
        ),
        fieldAccess(
            opcode = Opcode.IGET,
            smali = "Landroid/graphics/Rect;->left:I",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Constructor of the touch handler of slide to seek (press and hold the player, then slide).
 */
internal object SlideSeekbarHandlerConstructorFingerprint : Fingerprint (
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "seek_easy_horizontal_touch_offset_to_start_scrubbing")
    )
)

internal object SlideSeekbarHandlerOnTouchFingerprint : Fingerprint (
    classFingerprint = SlideSeekbarHandlerConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/View;", "Landroid/view/MotionEvent;")
)

internal object SlideSeekbarGetViewControllerFingerprint : Fingerprint (
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "F"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(10) // Match close to start of method.
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(10)
        ),
        literal(124587, location = MatchAfterWithin(20)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(10)
        ),
        literal(67108864)
    )
)

/**
 * Where a storyboard frame is cut from its storyboard image: the frame rectangle, then the region decode.
 */
internal object StoryboardFrameRegionFingerprint : Fingerprint (
    returnType = "Landroid/graphics/Bitmap;",
    parameters = listOf("L", "I", "Landroid/graphics/Bitmap;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "Landroid/graphics/Rect;"
        ),
        opcode(opcode = Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            smali = $$"Landroid/graphics/BitmapRegionDecoder;->decodeRegion(Landroid/graphics/Rect;Landroid/graphics/BitmapFactory$Options;)Landroid/graphics/Bitmap;"
        ),
        string("Storyboard regionDecoder.decodeRegion exception - ")
    )
)

internal object SeekbarFineScrubbingBitmapFingerprint : Fingerprint (
    classFingerprint = StoryboardFrameRegionFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Bitmap;")
)

internal object SeekbarBigBoardsUpdateFingerprint : Fingerprint (
    classFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "Ljava/lang/String;",
        parameters = listOf(),
        filters = listOf(
            string("player_overlay_big_boards")
        )
    ),
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(1),
        opcode(opcode = Opcode.SGET_OBJECT),
        // 21.50+ sets a constant before the first check.
        opcode(opcode = Opcode.IF_EQ, location = MatchAfterWithin(3)),
        opcode(opcode = Opcode.SGET_OBJECT, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.IF_EQ, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.SGET_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Where the full screen seek preview (big boards) sets the scale of its image: center crop or fit center.
 */
internal object SeekbarBigBoardsScaleTypeFingerprint : Fingerprint (
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = $$"Landroid/widget/ImageView$ScaleType;->CENTER_CROP:Landroid/widget/ImageView$ScaleType;"
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = $$"Landroid/widget/ImageView$ScaleType;->FIT_CENTER:Landroid/widget/ImageView$ScaleType;"
        )
    )
)

internal object SeekbarBigBoardsUpdateLegacyFingerprint : Fingerprint (
    classFingerprint = SeekbarBigBoardsScaleTypeFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(1),
        opcode(opcode = Opcode.IF_NEZ, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.RETURN, location = MatchAfterImmediately())
    )
)

/**
 * Where the full screen seek preview handles a scrub start (1), move (2) or end (3, 4).
 * A scrub start shows the preview, then seeks it, and that is the last call of the seek method.
 * 21.49+
 */
internal object SeekbarBigBoardsScrubFingerprint : Fingerprint (
    classFingerprint = SeekbarBigBoardsScaleTypeFingerprint,
    returnType = "V",
    parameters = listOf("I", "L", "J"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            parameters = listOf("L", "J"),
            returnType = "V"
        )
    )
)

/**
 * [SeekbarBigBoardsScrubFingerprint] for 21.48 and older.
 */
internal object SeekbarBigBoardsScrubLegacyFingerprint : Fingerprint (
    classFingerprint = SeekbarBigBoardsScaleTypeFingerprint,
    returnType = "V",
    parameters = listOf("I", "J"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            parameters = listOf("J"),
            returnType = "V"
        )
    )
)

internal object PreciseSeekingRecyclerViewFingerprint : Fingerprint (
    classFingerprint = Fingerprint(
        accessFlags = listOf(
            AccessFlags.PUBLIC,
            AccessFlags.FINAL,
            AccessFlags.BRIDGE,
            AccessFlags.SYNTHETIC
        ),
        filters = listOf(
            resourceLiteral(ResourceType.LAYOUT, "film_strip_thumbnail_item")
        )
    ),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/support/v7/widget/RecyclerView;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/support/v7/widget/RecyclerView;"),
        opcode(opcode = Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * Where a progress update of the player seekbar copies the played part for drawing.
 * The first instruction match reads the drawing state of the seekbar, the second one sets the buffered part
 * for drawing, which is the one the seekbar keeps, and the last one sets the copy of the played part.
 */
internal object SeekbarCopyPlayedRectFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        newInstance("Landroid/graphics/Rect;", location = MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/graphics/Rect;-><init>(Landroid/graphics/Rect;)V",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * The player seekbar drawing: where the drawing starts after the checks that skip it,
 * and the x of the thumb, kept between the ends of the seekbar.
 */
internal object SeekbarOnDrawThumbXFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    name = "onDraw",
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Canvas;->save()I"),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        methodCall(smali = "Ljava/lang/Math;->max(II)I", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/lang/Math;->min(II)I", location = MatchAfterImmediately())
    )
)

/**
 * Publishes the position of the player seekbar thumb, if it changed. The first instruction match reads the x of the thumb.
 * The pill with the seeked seconds follows this position.
 */
internal object SeekbarPublishThumbPositionFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        methodCall(name = "getLeft", parameters = listOf(), returnType = "I"),
        methodCall(name = "getTop", parameters = listOf(), returnType = "I"),
        methodCall(smali = "Landroid/graphics/Point;-><init>(II)V")
    )
)

/**
 * The progress update of the player seekbar. The second instruction match reads the bounds of the whole seekbar,
 * the fourth calls the getter of the time of the played part (followed by the getter of the time of the thumb),
 * the eighth calls the getter of whether the thumb is dragged, which then is at the time of the thumb,
 * and the last two read the holder of the duration the seekbar stands for and set its duration on change.
 */
internal object SeekbarProgressScaleFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/graphics/Rect;"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V",
            location = MatchAfterImmediately()
        ),
        methodCall(parameters = listOf(), returnType = "J"),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        methodCall(parameters = listOf(), returnType = "J", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        // Whether the thumb is dragged. Then the thumb is at the time of the thumb, else at the time of the played part.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQ, location = MatchAfterWithin(1)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J", location = MatchAfterImmediately()),
        opcode(Opcode.CMP_LONG, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_WIDE, type = "J", location = MatchAfterImmediately())
    )
)
