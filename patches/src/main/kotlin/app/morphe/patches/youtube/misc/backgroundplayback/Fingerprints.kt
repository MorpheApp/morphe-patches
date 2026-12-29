/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.backgroundplayback

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.OpcodesFilter
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.hide.shorts.ReelWatchFragmentClassFingerprint
import app.morphe.patches.youtube.layout.shortsautoplay.ReelEnumConstructorFingerprint
import app.morphe.patches.youtube.misc.fix.mediasession.BackgroundPlaybackStopFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object BackgroundPlaybackManagerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("L"),
    filters = listOf(
        opcode(Opcode.AND_INT_LIT16),
        // Case number of a proto oneof field.
        literal(64657230, location = MatchAfterWithin(10)),
        opcode(Opcode.IF_NE, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(10)),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z")
    )
)

/**
 * 21.23+
 */
internal object BackgroundPlaybackSettingsFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        // Background playback allowed.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", parameters = listOf()),
        methodCall(
            smali = "Ljava/lang/Boolean;->booleanValue()Z",
            location = MatchAfterWithin(2)
        ),
        resourceLiteral(
            ResourceType.STRING,
            "pref_background_and_offline_category",
            location = MatchAfterWithin(10)
        ),
        resourceLiteral(ResourceType.STRING, "pref_background_category")
    )
)

/**
 * 21.22 and lower.
 */
internal object BackgroundPlaybackSettingsLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        methodCall(returnType = "Z"),
        // Background playback allowed.
        methodCall(returnType = "Z"),
        resourceLiteral(ResourceType.STRING, "pref_background_and_offline_category"),
        resourceLiteral(ResourceType.STRING, "pref_background_category")
    )
)

internal const val AUTOMATIC_FOREGROUND_PLAYBACK_RESUME_FLAG = 45770945L

/**
 * 21.50 and older. 21.51+ always does what this flag enables.
 */
internal object AutomaticForegroundPlaybackResumeFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(AUTOMATIC_FOREGROUND_PLAYBACK_RESUME_FLAG)
    )
)

/**
 * Calls of the flag accessor of [AutomaticForegroundPlaybackResumeFeatureFlagFingerprint] in a class.
 * 21.29 and older only.
 */
internal fun automaticForegroundPlaybackResumeFlagAccessorCallFingerprint(classType: String) = Fingerprint(
    definingClass = classType,
    filters = listOf(
        methodCall(reference = { AutomaticForegroundPlaybackResumeFeatureFlagFingerprint.originalMethod })
    )
)

/**
 * Saves and restores if the video was playing when the app went to the background. Its class and
 * the class of the main activity that restores it read the automatic foreground playback resume flag
 * when the app goes to the background and returns to the foreground.
 */
internal object PlayingWhenBackgroundedFingerprint : Fingerprint(
    filters = listOf(
        string("was_playing_when_backgrounded")
    )
)

/**
 * Restores if the video was playing when the app went to the background.
 * 21.51+, older versions read [AutomaticForegroundPlaybackResumeFeatureFlagFingerprint] first.
 */
internal object RestorePlayingWhenBackgroundedFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        string("was_playing_when_backgrounded"),
        methodCall(
            smali = "Landroid/os/Bundle;->getBoolean(Ljava/lang/String;)Z",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, location = MatchAfterWithin(5))
    )
)

/**
 * Saves if the video was playing when the app went to the background.
 * 21.51+, older versions read [AutomaticForegroundPlaybackResumeFeatureFlagFingerprint] first.
 */
internal object SavePlayingWhenBackgroundedFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            reference = { RestorePlayingWhenBackgroundedFingerprint.instructionMatches.last().fieldReference },
            opcode = Opcode.IGET_BOOLEAN
        ),
        string("was_playing_when_backgrounded", location = MatchAfterWithin(5))
    )
)

/**
 * The app goes to the background. The match is the call that keeps if the video is playing.
 * 21.51+, older versions read [AutomaticForegroundPlaybackResumeFeatureFlagFingerprint] first.
 */
internal object KeepPlayingWhenBackgroundedFingerprint : Fingerprint(
    classFingerprint = RestorePlayingWhenBackgroundedFingerprint,
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(
            definingClass = {
                RestorePlayingWhenBackgroundedFingerprint.instructionMatches.last().fieldReference.definingClass
            },
            parameters = listOf(),
            returnType = "V"
        )
    )
)

/**
 * The app returns to the foreground. The last call resumes the video if it was playing
 * when the app went to the background, and the first one after a configuration change.
 * 21.51+, older versions read [AutomaticForegroundPlaybackResumeFeatureFlagFingerprint] first.
 */
internal object ResumePlayingWhenForegroundedFingerprint : Fingerprint(
    classFingerprint = RestorePlayingWhenBackgroundedFingerprint,
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(smali = "Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V"),
        opcode(Opcode.GOTO, location = MatchAfterImmediately()),
        // If a video is loaded.
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V")
    )
)

/**
 * Returns if the background playback setting of YouTube (Settings > Background & downloads) allows
 * background playback now: always, or only with headphones and headphones are connected.
 */
internal object BackgroundPlaybackSettingAllowedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("L", "L", "L"),
    filters = listOf(
        methodCall(definingClass = "Landroid/media/AudioManager;", name = "isWiredHeadsetOn"),
        methodCall(definingClass = "Landroid/media/AudioManager;", name = "isBluetoothA2dpOn"),
        methodCall(definingClass = "Landroid/media/AudioManager;", name = "isBluetoothScoOn")
    )
)

/**
 * Reads the background playback setting of the account and calls [BackgroundPlaybackSettingAllowedFingerprint].
 */
internal object BackgroundPlaybackSettingFingerprint : Fingerprint(
    classFingerprint = BackgroundPlaybackSettingAllowedFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        // Setting store of the account.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Lcom/google/protobuf/MessageLite;",
            parameters = listOf()
        ),
        methodCall(reference = { BackgroundPlaybackSettingAllowedFingerprint.originalMethod })
    )
)

/**
 * Constructor of the class of [BackgroundPlaybackSettingFingerprint]. The class is merged with other classes,
 * and this is the constructor that takes the setting store and the audio manager the setting method reads.
 * The number of other parameters differs between app versions.
 */
internal object BackgroundPlaybackSettingConstructorFingerprint : Fingerprint(
    definingClass = { BackgroundPlaybackSettingFingerprint.originalClassDef.type },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        // Super constructor.
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>")
    ),
    custom = { method, _ ->
        val parameters = method.parameterTypes
        parameters.size >= 2 &&
                parameters[0].toString() == BackgroundPlaybackSettingFingerprint.instructionMatches.first()
                    .methodReference.definingClass &&
                parameters[1].toString() == BackgroundPlaybackSettingAllowedFingerprint.originalMethod
                    .parameterTypes[1].toString()
    }
)

/**
 * Sets if the player plays when ready: the only call of setPlayWhenReady of ExoPlayer in the player.
 */
internal object PlayerSetPlayWhenReadyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z", "Z"),
    filters = listOf(
        // Requested play when ready state.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, type = "Z"),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        opcode(Opcode.CONST_4, location = MatchAfterImmediately()),
        // Resume after seek state, cleared when playback starts.
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, type = "Z", location = MatchAfterImmediately()),
        methodCall(
            definingClass = "Landroidx/media3/exoplayer/ExoPlayer;",
            returnType = "V",
            parameters = listOf("Z")
        )
    )
)

/**
 * Loads a video in the player of [PlayerSetPlayWhenReadyFingerprint], and sets the requested
 * play when ready state from the load request.
 */
internal object PlayerLoadVideoFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        string("loadVideo."),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            reference = { PlayerSetPlayWhenReadyFingerprint.instructionMatches.first().fieldReference }
        ),
        // Applies the state to ExoPlayer.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("L"),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Starts the reload that recovers from a playback error: logs the error and stops the player.
 */
internal object PlaybackRecoveryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "L"),
    filters = listOf(
        string("sabr.fallback"),
        string("c.")
    )
)

/**
 * Calls [PlaybackRecoveryFingerprint] and reloads the video with a load request that starts playback.
 */
internal object PlaybackRecoveryReloadFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(reference = { PlaybackRecoveryFingerprint.originalMethod })
    )
)

internal object AutomaticPlaybackPausedInFlyoutFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45741823L)
    )
)

/**
 * 21.46+
 */
internal object KidsBackgroundPlaybackPolicyControllerFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I", "Z", "Z", "Z", "L"),
    filters = listOf(
        opcode(Opcode.IGET),
        literal(5, location = MatchAfterWithin(8)),
        literal(2, location = MatchAfterWithin(5)),
        literal(3, location = MatchAfterWithin(8)),
        literal(0x13, location = MatchAfterWithin(12)),
    )
)

/**
 * 21.45 and older.
 */
internal object KidsBackgroundPlaybackPolicyControllerLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "L", "L"),
    filters = listOf(
        literal(5),
    ) + OpcodesFilter.opcodesToFilters(
        Opcode.CONST_4,
        Opcode.IF_NE,
        Opcode.SGET_OBJECT,
        Opcode.IF_NE,
        Opcode.IGET,
        Opcode.CONST_4,
        Opcode.IF_NE,
        Opcode.IGET_OBJECT,
    )
)

internal object ShortsBackgroundPlaybackFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45415425)
    )
)

// Fix 'E/InputDispatcher: Window handle pip_input_consumer has no registered input channel'
internal object PipInputConsumerFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        // PiP input consumer feature flag.
        literal(45638483L)
    )
)

internal object NewPlayerTypeEnumFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45698813L)
    )
)

/**
 * Sets the artwork of the state of the playback media session, such as the thumbnail of the playback notification,
 * and returns the change of the state, or 0 if there is no artwork and there was none before.
 */
internal object MediaSessionArtworkStateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("Landroid/graphics/Bitmap;", "Landroid/graphics/Bitmap;"),
    filters = listOf(
        opcode(Opcode.IF_NEZ),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/graphics/Bitmap;", location = MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/graphics/Bitmap;", location = MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        // No change.
        opcode(Opcode.CONST_4, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/graphics/Bitmap;"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/graphics/Bitmap;", location = MatchAfterImmediately()),
        // Change of the artwork.
        opcode(Opcode.CONST_16, location = MatchAfterImmediately())
    ),
    // The state class implements the interface of the state. Some versions have a class
    // with the same method for a second state, which implements nothing.
    custom = { _, classDef ->
        classDef.interfaces.isNotEmpty()
    }
)

/**
 * If the Shorts player keeps its listeners in the picture in picture window.
 */
internal const val SHORTS_KEEP_LISTENERS_FEATURE_FLAG = 45621798L

/**
 * onPause of the Shorts watch fragment. Removes the listeners of the Shorts player,
 * except in the picture in picture window.
 */
internal object ReelWatchFragmentOnPauseFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(SHORTS_KEEP_LISTENERS_FEATURE_FLAG),
        // Picture in picture window.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z"),
        // Removes the listeners.
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "this", parameters = listOf(), returnType = "V"),
        // If the listeners are added again when the picture in picture window opens.
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this", type = "Z")
    )
)

/**
 * onStop of the Shorts watch fragment. Always pauses the Short.
 */
internal object ReelWatchFragmentOnStopFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(SHORTS_KEEP_LISTENERS_FEATURE_FLAG),
        // Removes the listeners.
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "this", parameters = listOf(), returnType = "V"),
        // Pauses the player.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Z", "I"), returnType = "V"),
        methodCall(smali = "Landroid/app/Activity;->isFinishing()Z"),
        // Detaches the player from the activity.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Z"), returnType = "V")
    )
)

/**
 * onResume of the Shorts watch fragment.
 */
internal object ReelWatchFragmentOnResumeFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("r_fr")
    )
)

/**
 * Sets if the player repeats the Short.
 */
internal object ReelWatchFragmentUpdateRepeatFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf("L", "L"),
            returnType = { ReelEnumConstructorFingerprint.originalClassDef.type }
        ),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = listOf("Z"), returnType = "V")
    )
)

/**
 * Starts the transition of the playback to the background, if the video can play in the background.
 */
internal object BackgroundTransitionFingerprint : Fingerprint(
    classFingerprint = BackgroundPlaybackStopFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "L",
    parameters = listOf()
)

/**
 * If the Shorts player uses the background player service and the media notification.
 */
internal object ShortsBackgroundServiceFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45840961L),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Z")
    )
)

/**
 * If the controls of the media session work for Shorts. They do nothing if the flag is off.
 */
internal object ShortsMediaSessionControlsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45728291L)
    )
)

/**
 * If the object that updates the information of a media session uses the events of its own player.
 * If the flag is off it uses the event bus of the app, that does not have the events of the Shorts player.
 */
internal object MediaSessionUpdaterPlayerEventsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45673165L)
    )
)

/**
 * If the changes of the media session information are collected, and then sent together to the media session
 * and to the media notification. If the flag is off they get each change from the information itself.
 */
internal object MediaSessionUpdateBatchingFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45737166L)
    )
)

/**
 * If the media session gets the collected changes of [MediaSessionUpdateBatchingFeatureFlagFingerprint].
 * It only gets them from the watch player, also if another player is the owner of the session.
 */
internal object MediaSessionUpdateBatchingListenerFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45740757L)
    )
)

/**
 * Called with the image of the media session and of the media notification, or null while they are loaded.
 * Sets them for the watch player.
 */
internal object MediaSessionImagesLoadedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Bitmap;", "Landroid/graphics/Bitmap;"),
    filters = listOf(
        // Object that updates the information of the media session.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Landroid/graphics/Bitmap;", "Landroid/graphics/Bitmap;"),
            returnType = "V"
        ),
        // Information of the media session.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Landroid/graphics/Bitmap;", "Landroid/graphics/Bitmap;"),
            returnType = "I"
        )
    )
)

/**
 * Sets the title and the subtitle of the media session.
 */
internal object MediaSessionInformationSetTitleFingerprint : Fingerprint(
    definingClass = { MediaSessionImagesLoadedFingerprint.instructionMatches.last().methodReference.definingClass },
    returnType = "V",
    parameters = listOf("Ljava/lang/CharSequence;", "Ljava/lang/CharSequence;")
)

/**
 * Method of the player that calls [BackgroundTransitionFingerprint].
 */
internal object PlayerMoveToBackgroundFingerprint : Fingerprint(
    definingClass = { ReelWatchFragmentOnStopFingerprint.instructionMatches[2].methodReference.definingClass },
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { BackgroundTransitionFingerprint.originalClassDef.type }
        ),
        methodCall(reference = { BackgroundTransitionFingerprint.originalMethod })
    )
)
