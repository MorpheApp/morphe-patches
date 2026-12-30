/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.mediasession

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal const val MEDIA_SESSION_OWNER_FEATURE_FLAG = 45857115L

/**
 * 21.42+
 *
 * A/B flag: a player stops the media session only if the session was started by that player.
 */
internal object MediaSessionOwnerFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(MEDIA_SESSION_OWNER_FEATURE_FLAG)
    )
)

/**
 * 21.42+
 *
 * Method of the player that sets the player as the owner of the media session, and starts the session.
 */
internal object MediaSessionOwnerChangedFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("MediaSession owner changed: %s -> %s"),
        // Owner of the session.
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/Object;")
    )
)

/**
 * Starts the media session shared by all players. Does nothing if the session is active.
 */
internal object MediaSessionStartFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // Session.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        // Session is active.
        methodCall(returnType = "Z", parameters = listOf()),
        string("MediaSession setActive(true)")
    )
)

/**
 * Constructor of the class of [MediaSessionStartFingerprint].
 */
internal object MediaSessionConstructorFingerprint : Fingerprint(
    classFingerprint = MediaSessionStartFingerprint,
    name = "<init>",
    filters = listOf(
        // Super constructor.
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "Ljava/lang/Object;", name = "<init>")
    )
)

/**
 * Stops the media session shared by all players (the parameter is true if the playback is destroyed).
 */
internal object MediaSessionStopFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        string("MediaSession setActive(false)")
    )
)

/**
 * Stops the background playback: removes the media notification and stops the background player service.
 * Reads the state of the transition of the playback to the background first.
 */
internal object BackgroundPlaybackStopFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // State of the transition.
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        opcode(Opcode.IF_NE, location = MatchAfterWithin(4)),
        anyInstruction(
            string("About to stop background service while in a pending state."),
            string("%s: About to stop background service while in a pending state.") // 21.04+
        )
    )
)

/**
 * Method of the player that starts the media session.
 */
internal object PlayerMediaSessionStartFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(reference = { MediaSessionStartFingerprint.originalMethod })
    )
)

/**
 * Every method that calls a method of the media session or of the background playback.
 * Use with [Fingerprint.matchAll].
 */
internal fun methodCallFingerprint(
    definingClass: String,
    methodName: String,
    parameters: List<String>
) = Fingerprint(
    filters = listOf(
        methodCall(
            definingClass = definingClass,
            name = methodName,
            parameters = parameters,
            returnType = "V"
        )
    )
)

/**
 * Binds the background player service, and moves it to the foreground with the media notification
 * if the video is playing and the app is in the background.
 */
internal object BackgroundPlaybackToForegroundFingerprint : Fingerprint(
    classFingerprint = BackgroundPlaybackStopFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/content/Context;->bindService(Landroid/content/Intent;Landroid/content/ServiceConnection;I)Z"),
        // Video is playing.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z"),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // App is in the background.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z", location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // Moves the service to the foreground.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf(),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Prepares the background playback when the video starts playing, if the video can play in the background:
 * binds the background player service and moves it to the foreground with the media notification.
 */
internal object BackgroundPlaybackPrepareFingerprint : Fingerprint(
    classFingerprint = BackgroundPlaybackStopFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // If the video can play in the background.
        methodCall(definingClass = "this", returnType = "Z", parameters = listOf()),
        methodCall(
            reference = { BackgroundPlaybackToForegroundFingerprint.originalMethod },
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Constructor of the class of [BackgroundPlaybackStopFingerprint]. Sets the state of the transition
 * of the playback to the background to idle.
 */
internal fun backgroundPlaybackConstructorFingerprint(transitionStateField: FieldReference) = Fingerprint(
    definingClass = transitionStateField.definingClass,
    name = "<init>",
    filters = listOf(
        // Super constructor.
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "Ljava/lang/Object;", name = "<init>"),
        // Idle.
        opcode(Opcode.CONST_4),
        fieldAccess(opcode = Opcode.IPUT, reference = transitionStateField, location = MatchAfterImmediately())
    )
)

internal object MainActivityOnStartFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onStart",
    returnType = "V",
    parameters = listOf()
)

internal object MainActivityOnResumeFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onResume",
    returnType = "V",
    parameters = listOf()
)

internal object MainActivityOnPauseFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onPause",
    returnType = "V",
    parameters = listOf()
)

internal object MainActivityOnStopFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onStop",
    returnType = "V",
    parameters = listOf()
)
