/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1065
 * https://github.com/MorpheApp/morphe-patches/pull/3635
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.string
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal const val EXO_PLAYER_TYPE = "Landroidx/media3/exoplayer/ExoPlayer;"
internal const val OBJECT_TYPE = "Ljava/lang/Object;"
internal const val COPY_ON_WRITE_SET_TYPE = "Ljava/util/concurrent/CopyOnWriteArraySet;"

// region Hooks

internal object StopVideoFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf(
        string("MedialibPlayer.stopVideo()", StringComparisonType.STARTS_WITH)
    )
)

internal object PlayNextInQueueFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        opcode(Opcode.IGET_OBJECT)
    ),
    strings = listOf("gapless.seek.next", "playNextInQueue.")
)

/**
 * Sets the player volume, which includes the app's volume normalization, and stores it in a field.
 */
internal object PlayerVolumeFingerprint : Fingerprint(
    classFingerprint = PlayNextInQueueFingerprint,
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        methodCall(definingClass = EXO_PLAYER_TYPE, returnType = "V", parameters = listOf("F")),
        fieldAccess(opcode = Opcode.IPUT, type = "F", location = MatchAfterImmediately())
    )
)

internal object AudioVideoToggleFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("Failed to update user last selected audio")
)

internal object PauseVideoFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf(
        string("MedialibPlayer.pauseVideo()", StringComparisonType.STARTS_WITH)
    )
)

internal object PlayVideoFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("playVideo", "MedialibPlayer.playVideo()")
)

/**
 * A synthetic Runnable also logs with the "ExoPlayerImpl" tag, so the interface check is required.
 * Matches seekTo, since newer app versions log with this tag in more than one method.
 */
internal object ExoPlayerImplFingerprint : Fingerprint(
    interfaces = listOf(EXO_PLAYER_TYPE),
    strings = listOf("ExoPlayerImpl", "seekTo ignored because an ad is playing")
)

internal object LoadVideoFingerprint : Fingerprint(
    classFingerprint = StopVideoFingerprint,
    returnType = "V",
    filters = listOf(
        string("MedialibPlayer.loadVideo(", StringComparisonType.STARTS_WITH)
    )
)

/**
 * MediaSession loop-state adapter. It runs on every repeat mode change, which is the only
 * place the live repeat mode can be read from.
 */
internal object LoopStateAdapterFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        string("attempted to update repeat mode but media session was null", StringComparisonType.STARTS_WITH)
    )
)

/**
 * DismissWatchEvent handler. Unlike clearQueue it never runs on a normal skip, so it tells
 * a queue dismissal apart from a track change (#1671).
 */
internal object HandleDismissWatchEventFingerprint : Fingerprint(
    name = "handleDismissWatchEvent",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Lcom/google/android/apps/youtube/music/watchpage/ui/WatchWhileLayout;",
        )
    )
)

/**
 * The sleep timer state enum keeps its constant names, which makes it stable to match.
 */
internal object SleepTimerStateFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("INACTIVE", "ACTIVE_TIMER", "ACTIVE_END_OF_TRACK")
)

/**
 * The sleep timer manager's state getter, which falls back to the inactive state.
 */
private object SleepTimerStateGetterFingerprint : Fingerprint(
    classFingerprint = null,
    isStatic = false,
    returnType = { SleepTimerStateFingerprint.originalClassDef.type },
    parameters = { listOf() },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = { SleepTimerStateFingerprint.originalClassDef.type },
            type = { SleepTimerStateFingerprint.originalClassDef.type }
        )
    )
)

/**
 * The UI also has a (state)V method, the timer manager is the class with the getter too.
 */
internal object SleepTimerStateSetterFingerprint : Fingerprint(
    classFingerprint = SleepTimerStateGetterFingerprint,
    isStatic = false,
    returnType = { "V" },
    parameters = { listOf(SleepTimerStateFingerprint.originalClassDef.type) }
)

internal object AudioEffectSessionFingerprint : Fingerprint(
    name = "<init>",
    strings = listOf(
        "android.media.action.OPEN_AUDIO_EFFECT_CONTROL_SESSION",
        "android.media.action.CLOSE_AUDIO_EFFECT_CONTROL_SESSION"
    )
)

internal object CloseAudioEffectSessionFingerprint : Fingerprint(
    classFingerprint = AudioEffectSessionFingerprint,
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        string("android.media.extra.AUDIO_SESSION"),
        methodCall(smali = "Landroid/content/Context;->sendBroadcast(Landroid/content/Intent;)V")
    )
)

internal object MusicActivityOnStartFingerprint : Fingerprint(
    classFingerprint = MusicActivityOnCreateFingerprint,
    name = "onStart",
    returnType = "V",
    parameters = listOf()
)

internal object MusicActivityOnStopFingerprint : Fingerprint(
    classFingerprint = MusicActivityOnCreateFingerprint,
    name = "onStop",
    returnType = "V",
    parameters = listOf()
)

internal object MusicActivityOnDestroyFingerprint : Fingerprint(
    classFingerprint = MusicActivityOnCreateFingerprint,
    name = "onDestroy",
    returnType = "V",
    parameters = listOf()
)

// endregion

// region Medialib player and player coordinator

/**
 * MedialibPlayer.playNextInQueue(), which the extension calls to advance the queue.
 */
internal object MedialibPlayNextInQueueFingerprint : Fingerprint(
    classFingerprint = StopVideoFingerprint,
    returnType = "V",
    parameters = listOf(),
    strings = listOf("playNextInQueue")
)

/**
 * The medialib player's chain of players, which ends at the player coordinator.
 */
internal val playerChainField: Field
    get() = StopVideoFingerprint.originalClassDef.fields.first {
        !it.isStatic() && it.type.startsWith("L") && it.type != OBJECT_TYPE
    }

/**
 * A decorator in the player chain, which wraps another player of the chain.
 */
internal object PlayerChainDelegateFingerprint : Fingerprint(
    classFingerprint = null,
    interfaces = { listOf(playerChainField.type) },
    name = "<init>",
    custom = { _, classDef ->
        classDef.fields.any { it.type == playerChainField.type }
    }
)

/**
 * Creates an ExoPlayer from the player coordinator, its LoadControl and an index.
 */
internal object PlayerFactoryFingerprint : Fingerprint(
    classFingerprint = null,
    returnType = { EXO_PLAYER_TYPE },
    parameters = { listOf(PlayNextInQueueFingerprint.originalClassDef.type, "L", "I") }
)

/**
 * The session, which playNextInQueue reads first.
 */
internal val coordinatorSessionField: FieldReference
    get() = PlayNextInQueueFingerprint.instructionMatches.first().fieldReference

internal val coordinatorExoPlayerField: Field
    get() = PlayNextInQueueFingerprint.originalClassDef.fields.single { it.type == EXO_PLAYER_TYPE }

internal val coordinatorLoadControlField: Field
    get() {
        val fields = PlayNextInQueueFingerprint.originalClassDef.fields
        val loadControlType = PlayerFactoryFingerprint.originalMethod.parameterTypes[1].toString()
        return fields.singleOrNull { it.type == loadControlType } ?: fields.first { field ->
            classDefByOrNull(field.type)?.interfaces?.contains(loadControlType) == true
        }
    }

/**
 * The other coordinator fields that the player factory reads: the shared state and then the
 * AnalyticsCollector.
 */
private val factoryCoordinatorFields: List<FieldReference>
    get() {
        val coordinatorType = PlayNextInQueueFingerprint.originalClassDef.type
        val knownTypes = setOf(
            coordinatorSessionField.type,
            coordinatorExoPlayerField.type,
            coordinatorLoadControlField.type
        )
        return PlayerFactoryFingerprint.originalMethod.implementation!!.instructions
            .filter { it.opcode == Opcode.IGET_OBJECT }
            .map { (it as ReferenceInstruction).reference as FieldReference }
            .filter { it.definingClass == coordinatorType && it.type !in knownTypes }
    }

internal val coordinatorSharedStateField: FieldReference
    get() = factoryCoordinatorFields.first()

internal val coordinatorAnalyticsCollectorField: FieldReference
    get() = factoryCoordinatorFields.first { it.type != coordinatorSharedStateField.type }

private object SharedStateImplementationFingerprint : Fingerprint(
    classFingerprint = null,
    interfaces = { listOf(coordinatorSharedStateField.type) },
    name = "<init>",
    custom = { _, classDef -> classDef.isConcrete() }
)

/**
 * The class of the coordinator's shared state.
 */
internal val sharedStateClassType: String
    get() = coordinatorSharedStateField.type.let { type ->
        if (AccessFlags.INTERFACE.isSet(classDefBy(type).accessFlags)) {
            SharedStateImplementationFingerprint.originalClassDef.type
        } else {
            type
        }
    }

private object AnalyticsCollectorImplementationFingerprint : Fingerprint(
    classFingerprint = null,
    interfaces = { listOf(coordinatorAnalyticsCollectorField.type) },
    name = "<init>",
    custom = { _, classDef -> classDef.isConcrete() }
)

/**
 * The class of the coordinator's AnalyticsCollector. 9.30 and older type the field with the
 * AnalyticsCollector interface, and 9.46 and newer with the class.
 */
internal val analyticsCollectorClassType: String
    get() = coordinatorAnalyticsCollectorField.type.let { type ->
        if (AccessFlags.INTERFACE.isSet(classDefBy(type).accessFlags)) {
            AnalyticsCollectorImplementationFingerprint.originalClassDef.type
        } else {
            type
        }
    }

// endregion

// region ExoPlayer listeners

/**
 * ExoPlayer's ListenerSet. 9.28+ merges it with unrelated classes and types the set field
 * as AbstractCollection, so only its (CopyOnWriteArraySet, Looper, Thread, ...) constructor is stable.
 */
internal object ListenerSetConstructorFingerprint : Fingerprint(
    name = "<init>",
    custom = { method, classDef ->
        val parameters = method.parameterTypes.map { it.toString() }
        parameters.firstOrNull() == COPY_ON_WRITE_SET_TYPE
                && "Landroid/os/Looper;" in parameters
                && "Ljava/lang/Thread;" in parameters
                && ExoPlayerImplFingerprint.originalClassDef.fields.any {
            !it.isStatic() && it.type == classDef.type
        }
    }
)

/**
 * ListenerSet.add, which wraps the listener in a holder before adding it.
 */
internal object ListenerSetAddFingerprint : Fingerprint(
    classFingerprint = ListenerSetConstructorFingerprint,
    returnType = "V",
    parameters = listOf(OBJECT_TYPE),
    filters = listOf(
        opcode(Opcode.NEW_INSTANCE),
        methodCall(definingClass = COPY_ON_WRITE_SET_TYPE, name = "add")
    )
)

internal object ListenerSetRemoveFingerprint : Fingerprint(
    classFingerprint = ListenerSetConstructorFingerprint,
    returnType = "V",
    parameters = listOf(OBJECT_TYPE),
    filters = listOf(
        methodCall(definingClass = COPY_ON_WRITE_SET_TYPE, name = "remove")
    )
)

/**
 * AnalyticsCollector.addListener, recognized by forwarding to ListenerSet.add instead of by name.
 */
internal object AnalyticsCollectorAddListenerFingerprint : Fingerprint(
    definingClass = { analyticsCollectorClassType },
    returnType = { "V" },
    parameters = { listOf("L") },
    filters = listOf(
        methodCall(reference = { ListenerSetAddFingerprint.originalMethod })
    ),
    custom = { method, _ ->
        method.parameterTypes.first().toString() != OBJECT_TYPE
    }
)

/**
 * The audio offload listener set. The coordinator's listener lives here and
 * has to move to the new player on a swap.
 */
internal val audioOffloadListenerSetField: Field
    get() = classHierarchy(ExoPlayerImplFingerprint.originalClassDef.type)
        .flatMap { it.fields }
        .first { it.type == COPY_ON_WRITE_SET_TYPE }

/**
 * Adds to the audio offload listener set. Its parameter is the listener type, while
 * ListenerSet.add takes an Object.
 */
internal object AudioOffloadListenerAddFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(reference = { audioOffloadListenerSetField }, opcode = Opcode.IGET_OBJECT),
        methodCall(definingClass = COPY_ON_WRITE_SET_TYPE, name = "add")
    ),
    custom = { _, classDef -> isInExoPlayerImplHierarchy(classDef) }
)

// endregion

// region ExoPlayer methods

private val playerInterfaceType: String
    get() = classDefBy(EXO_PLAYER_TYPE).interfaces.first()

internal object PlayerSetVolumeFingerprint : Fingerprint(
    definingClass = { playerInterfaceType },
    returnType = { "V" },
    parameters = { listOf("F") }
)

internal object PlayerSetPlayWhenReadyFingerprint : Fingerprint(
    definingClass = { playerInterfaceType },
    returnType = { "V" },
    parameters = { listOf("Z") }
)

internal object PlayerSetVideoSurfaceFingerprint : Fingerprint(
    definingClass = { playerInterfaceType },
    returnType = { "V" },
    parameters = { listOf("Landroid/view/Surface;") }
)

internal object ExoPlayerReleaseFingerprint : Fingerprint(
    definingClass = EXO_PLAYER_TYPE,
    returnType = "V",
    parameters = listOf(),
    custom = { method, _ ->
        !AccessFlags.CONSTRUCTOR.isSet(method.accessFlags)
    }
)

internal object ExoPlayerImplReleaseFingerprint : Fingerprint(
    classFingerprint = ExoPlayerImplFingerprint,
    returnType = "V",
    parameters = listOf(),
    custom = { method, _ ->
        method.name == ExoPlayerReleaseFingerprint.originalMethod.name
    }
)

/**
 * Older app versions release the AnalyticsCollector by calling its release method.
 */
internal object ExoPlayerReleaseCallsAnalyticsFingerprint : Fingerprint(
    classFingerprint = ExoPlayerImplFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = { coordinatorAnalyticsCollectorField.type },
            returnType = "V",
            parameters = listOf()
        )
    ),
    custom = { method, _ ->
        method.name == ExoPlayerReleaseFingerprint.originalMethod.name
    }
)

/**
 * Newer app versions inline the AnalyticsCollector release and post it to its handler as a Runnable.
 */
internal object ExoPlayerReleasePostsAnalyticsFingerprint : Fingerprint(
    classFingerprint = ExoPlayerImplFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { coordinatorAnalyticsCollectorField.type }
        ),
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL),
            returnType = "V",
            parameters = listOf("Ljava/lang/Runnable;")
        )
    ),
    custom = { method, _ ->
        method.name == ExoPlayerReleaseFingerprint.originalMethod.name
    }
)

/**
 * PlaybackInfo. The interface check rules out the internal player, which has similar fields.
 */
internal object PlaybackInfoConstructorFingerprint : Fingerprint(
    name = "<init>",
    custom = { _, classDef ->
        classDef.interfaces.isEmpty()
                && classDef.fields.count { it.type == "I" } >= 3
                && classDef.fields.count { it.type == "J" } >= 1
                && classHierarchy(ExoPlayerImplFingerprint.originalClassDef.type).any { exoClass ->
            exoClass.fields.any { it.type == classDef.type }
        }
    }
)

// The getters below can be declared on a superclass of the impl, hence no class fingerprint.

internal object ExoPlayerGetPlaybackStateFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { PlaybackInfoConstructorFingerprint.originalClassDef.type }
        ),
        fieldAccess(
            reference = { PlaybackInfoConstructorFingerprint.originalClassDef.fields.first { it.type == "I" } },
            opcode = Opcode.IGET
        )
    ),
    custom = { _, classDef -> isInExoPlayerImplHierarchy(classDef) }
)

internal object ExoPlayerGetDurationFingerprint : Fingerprint(
    returnType = "J",
    parameters = listOf(),
    filters = listOf(
        literal(-9223372036854775807L) // C.TIME_UNSET
    ),
    custom = { _, classDef -> isInExoPlayerImplHierarchy(classDef) }
)

internal object ExoPlayerGetCurrentPositionFingerprint : Fingerprint(
    returnType = "J",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            parameters = { listOf(PlaybackInfoConstructorFingerprint.originalClassDef.type) },
            returnType = "J",
            opcodes = listOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_VIRTUAL)
        )
    ),
    custom = { method, classDef ->
        method.name != ExoPlayerGetDurationFingerprint.originalMethod.name
                && isInExoPlayerImplHierarchy(classDef)
    }
)

// endregion

// region Audio/video mode

/**
 * 9.28+ merges the audio/video state provider with unrelated classes, so it is found
 * by its enum getter and static mode checks instead of by field position.
 */
internal fun ClassDef.findPlaybackModeStateGetter() = methods.firstOrNull { method ->
    !AccessFlags.STATIC.isSet(method.accessFlags)
            && method.parameterTypes.isEmpty()
            && method.returnType.startsWith("L")
            && classDefByOrNull(method.returnType)?.let { AccessFlags.ENUM.isSet(it.accessFlags) } == true
            && methods.any { check ->
        AccessFlags.STATIC.isSet(check.accessFlags)
                && check.returnType == "Z"
                && check.parameterTypes.map { it.toString() } == listOf(method.returnType)
    }
}

internal val playbackModeStateProviderField: Field
    get() = AudioVideoToggleFingerprint.originalClassDef.fields.first { field ->
        field.type.startsWith("L") && classDefByOrNull(field.type)?.findPlaybackModeStateGetter() != null
    }

/**
 * Sets the audio/video mode state and broadcasts it.
 */
internal object SetPlaybackModeStateFingerprint : Fingerprint(
    definingClass = { playbackModeStateProviderField.type },
    isStatic = false,
    returnType = { "V" },
    parameters = {
        listOf(classDefBy(playbackModeStateProviderField.type).findPlaybackModeStateGetter()!!.returnType)
    },
    filters = listOf(
        opcode(Opcode.IGET_OBJECT),
        methodCall(opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_INTERFACE))
    ),
    custom = { method, _ ->
        !AccessFlags.CONSTRUCTOR.isSet(method.accessFlags)
    }
)

/**
 * The state broadcast, which calls an internal setter that does not notify subscribers.
 */
internal object StateBroadcastFingerprint : Fingerprint(
    definingClass = { SetPlaybackModeStateFingerprint.instructionMatches.last().methodReference.definingClass },
    returnType = { "V" },
    parameters = { listOf(OBJECT_TYPE) },
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_INTERFACE),
            returnType = "V",
            parameters = listOf(OBJECT_TYPE),
        )
    ),
    custom = { method, _ ->
        method.name == SetPlaybackModeStateFingerprint.instructionMatches.last().methodReference.name
    }
)

// endregion

// region Helpers

/**
 * The class and its app superclasses, stopping at the first class that is not in the app.
 */
internal fun classHierarchy(type: String): Sequence<ClassDef> =
    generateSequence(classDefByOrNull(type)) { classDef ->
        classDef.superclass?.takeIf { it != OBJECT_TYPE }?.let { classDefByOrNull(it) }
    }

private fun isInExoPlayerImplHierarchy(classDef: ClassDef) =
    classHierarchy(ExoPlayerImplFingerprint.originalClassDef.type).any { it.type == classDef.type }

internal fun isInterfaceOrAbstract(type: String) =
    classDefByOrNull(type)?.let {
        AccessFlags.INTERFACE.isSet(it.accessFlags) || AccessFlags.ABSTRACT.isSet(it.accessFlags)
    } == true

private fun ClassDef.isConcrete() =
    !AccessFlags.INTERFACE.isSet(accessFlags) && !AccessFlags.ABSTRACT.isSet(accessFlags)

internal fun Field.isStatic() = AccessFlags.STATIC.isSet(accessFlags)

// endregion
