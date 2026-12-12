/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.player.fullscreen

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val NEXT_GEN_WATCH_LAYOUT_CLASS =
    "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;"

/**
 * 19.46+
 */
internal object OpenVideosFullscreenPortraitFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Lj$/util/Optional;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "Z",
            parameters = listOf()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()), // Conditional check to modify.
        // Open videos fullscreen portrait feature flag.
        literal(45666112L, location = MatchAfterWithin(10)),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterWithin(10)),
    )
)

internal object AdPlayerFullscreenFingerprint : Fingerprint(
    filters = listOf(
        string("Ad player fullscreen state entity is null in onSuccess on exit"),
        methodCall(
            name = "getFullscreenForced", // Oddly only this method is not obfuscated.
            returnType = "Ljava/lang/Boolean;",
            parameters = listOf()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterWithin(10)
        )
    )
)

internal object PlayerDragGestureTypeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf("I"),
    strings = listOf(
        "FULLSCREEN_DRAGGED_DOWN",
        "MAXIMIZED_PULLED_UP"
    )
)

internal object PlayerDragGestureInitFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("I", "I", "I", "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = NEXT_GEN_WATCH_LAYOUT_CLASS
        )
    )
)

internal object YouTubePlayerOverlaysLayoutConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/player/overlay/YouTubePlayerOverlaysLayout;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * The video view is a field of a superclass with an obfuscated name.
 */
internal object PlayerViewConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/player/ui/PlayerView;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    filters = listOf(
        string("videoView has already been set"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/view/View;",
            location = MatchAfterWithin(5)
        )
    )
)

internal object YouTubePlayerViewOnLayoutFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/player/YouTubePlayerViewNotForReflection;",
    name = "onLayout",
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

internal object FullscreenGestureZoomFingerprint : Fingerprint (
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        opcode(opcode = Opcode.IF_NEZ),
        opcode(opcode = Opcode.IF_EQZ, location = MatchAfterWithin(3)),
        opcode(opcode = Opcode.MOVE, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.GOTO, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.MOVE, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.IPUT_BOOLEAN, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", location = MatchAfterImmediately()),
        opcode(opcode = Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", location = MatchAfterWithin(12)),
        // Visual element id of the logging at the end of the method.
        literal(267894L)
    )
)

/**
 * YouTube player pinch-to-zoom listener.
 *
 * Unique among other ScaleGestureDetector listeners (photo picker, creation, etc.):
 * it implements only OnScaleGestureListener and has both ScaleGestureDetector and GestureDetector fields.
 */
internal object VideoZoomScaleBeginFingerprint : Fingerprint(
    interfaces = listOf($$"Landroid/view/ScaleGestureDetector$OnScaleGestureListener;"),
    name = "onScaleBegin",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/ScaleGestureDetector;"),
    custom = { _, classDef ->
        classDef.interfaces.size == 1 &&
            classDef.fields.any { it.type == "Landroid/view/ScaleGestureDetector;" } &&
            classDef.fields.any { it.type == "Landroid/view/GestureDetector;" }
    }
)

/**
 * Touch events of the player, in the class of [VideoZoomScaleBeginFingerprint].
 */
internal object VideoZoomTouchFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/View;", "Landroid/view/MotionEvent;")
)

/**
 * Shorts pinch-to-zoom flag, 20.51 - 21.29.
 */
internal object ShortsPinchToZoomLegacyFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45729199L)
    )
)

/**
 * Shorts pinch-to-zoom flag, 21.28+.
 */
internal object ShortsPinchToZoomFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45797801L)
    )
)

/**
 * The method of the fullscreen controller that [AdPlayerFullscreenFingerprint] calls to exit fullscreen.
 */
private val exitFullscreenMethod
    get() = AdPlayerFullscreenFingerprint.instructionMatches.last().methodReference

/**
 * Click handler that calls a method of the fullscreen controller of [AdPlayerFullscreenFingerprint]
 * to enter fullscreen, and its method to exit fullscreen.
 */
internal object EnterFullscreenClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { exitFullscreenMethod.definingClass }
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { exitFullscreenMethod.definingClass },
            returnType = "V",
            parameters = listOf(),
            location = MatchAfterWithin(3)
        ),
        methodCall(
            reference = { exitFullscreenMethod },
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Constructor of the watch layout, which casts to the fullscreen controller of [AdPlayerFullscreenFingerprint].
 */
internal object NextGenWatchLayoutConstructorFingerprint : Fingerprint(
    definingClass = NEXT_GEN_WATCH_LAYOUT_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        checkCast({ exitFullscreenMethod.definingClass })
    )
)
