/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5572
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.sponsorblock

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterLast
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeImmediately
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.player.overlay.CreatePlayerOverviewFingerprint
import app.morphe.patches.youtube.misc.chapters.TimelineMarkerFingerprint
import app.morphe.patches.youtube.misc.chapters.TimelineMarkersArrayFingerprint
import app.morphe.patches.youtube.misc.playercontrols.PlayerBottomGradientScrimFingerprint
import app.morphe.patches.youtube.shared.LayoutConstructorFingerprint
import app.morphe.patches.youtube.shared.SeekbarFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object AppendTimeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/CharSequence;", "Ljava/lang/CharSequence;", "Ljava/lang/CharSequence;"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "total_time"),

        methodCall(smali = "Landroid/content/res/Resources;->getString(I[Ljava/lang/Object;)Ljava/lang/String;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Matches same method as [CreatePlayerOverviewFingerprint] and [PlayerBottomGradientScrimFingerprint].
 */
internal object ControlsOverlayFingerprint : Fingerprint(
    classFingerprint = LayoutConstructorFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "inset_overlay_view_layout"),
        checkCast("Landroid/widget/FrameLayout;", MatchAfterWithin(20))
    )
)

internal object RectangleFieldInvalidatorFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(name = "invalidate"),
        fieldAccess(type = "Landroid/graphics/Rect;", location = MatchBeforeImmediately())
    )
)

internal object AdProgressTextViewVisibilityFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/google/android/libraries/youtube/ads/player/ui/AdProgressTextView;",
            name = "setVisibility"
        )
    )
)

/**
 * Constructor of the class that stores the timeline markers of the current video.
 */
internal object TimelineMarkerStoreConstructorFingerprint : Fingerprint(
    classFingerprint = TimelineMarkersArrayFingerprint,
    name = "<init>",
    returnType = "V",
    filters = listOf(
        opcode(Opcode.RETURN_VOID, location = MatchAfterLast())
    )
)

/**
 * Stores timeline markers of a marker type with a key.
 */
internal object SetTimelineMarkersFingerprint : Fingerprint(
    classFingerprint = TimelineMarkersArrayFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "L", "L"),
    filters = listOf(
        methodCall(smali = "Lj$/util/DesugarCollections;->synchronizedMap(Ljava/util/Map;)Ljava/util/Map;")
    )
)

/**
 * Shows or hides the timeline markers of a key.
 */
internal object SetTimelineMarkersVisibleFingerprint : Fingerprint(
    classFingerprint = TimelineMarkersArrayFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Z"),
    filters = listOf(
        methodCall(smali = "Landroid/text/TextUtils;->equals(Ljava/lang/CharSequence;Ljava/lang/CharSequence;)Z")
    )
)

/**
 * Removes all timeline markers.
 */
internal object ClearTimelineMarkersFingerprint : Fingerprint(
    classFingerprint = TimelineMarkersArrayFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Ljava/util/Deque;->clear()V")
    )
)

/**
 * Static initializer of the timeline marker type enum. Matches the chapter enum value.
 */
internal object TimelineMarkerTypeFingerprint : Fingerprint(
    definingClass = { TimelineMarkersArrayFingerprint.originalMethod.parameterTypes.first() },
    name = "<clinit>",
    filters = listOf(
        string("CHAPTER"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
    )
)

/**
 * Constructor of the timeline marker list class that takes a list of markers.
 */
internal object TimelineMarkerListConstructorFingerprint : Fingerprint(
    definingClass = { SetTimelineMarkersFingerprint.originalMethod.parameterTypes[2] },
    name = "<init>",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT)
    )
)

internal object TimelineMarkerConstructorFingerprint : Fingerprint(
    definingClass = { TimelineMarkerFingerprint.originalClassDef.type },
    name = "<init>",
    parameters = listOf("J", "J", "I", "Ljava/lang/CharSequence;", "L")
)

/**
 * Updates the chapter title next to the video time. Also sets the command to run when the
 * chapter title is tapped, which only the chapter lists of the app have.
 */
internal object ChapterTitleUpdateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = { "V" },
    parameters = { listOf(TimelineMarkersArrayFingerprint.originalMethod.parameterTypes.first()) },
    filters = listOf(
        opcode(Opcode.INSTANCE_OF),
        methodCall(smali = "Lj\$/util/Optional;->empty()Lj\$/util/Optional;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z")
    )
)

/**
 * Creates the controller of the chapter title next to the video time, from the player controls view.
 */
internal object ChapterTitleControllerFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "time_bar_chapter_title"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById", location = MatchAfterWithin(3)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { ChapterTitleUpdateFingerprint.originalClassDef.type }
        )
    )
)

/**
 * Constructor of the timeline marker list class of chapters that have a chapter list.
 * It gets the thumbnails of the chapters, but does not keep them.
 */
internal object ChapterListConstructorFingerprint : Fingerprint(
    definingClass = { ChapterTitleUpdateFingerprint.instructionMatches[4].fieldReference!!.definingClass },
    name = "<init>",
    parameters = listOf("Ljava/util/List;", "Ljava/util/List;", "L"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>", parameters = listOf("Ljava/util/List;"))
    )
)
