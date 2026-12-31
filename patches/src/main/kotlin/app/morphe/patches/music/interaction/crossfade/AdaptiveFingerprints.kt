/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.string
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.patches.music.video.audio.loudness.AudioSinkHandleBufferFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal const val AUDIO_TRACK_TYPE = "Landroid/media/AudioTrack;"

/** ExoPlayerImpl pause and play, sends its playback thread message 1 with whether to play and why */
internal object SendPlayWhenReadyFingerprint : Fingerprint(
    classFingerprint = ExoPlayerImplFingerprint,
    returnType = "V",
    parameters = listOf("Z", "I"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = listOf("I", "I", "I"), returnType = "L"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

// android.os.Message in the wrapper, shares its class with others in some versions
internal val systemMessageField: FieldReference
    get() {
        val send = SendPlayWhenReadyFingerprint.instructionMatches.last().methodReference
        return Fingerprint(
            definingClass = send.definingClass,
            name = send.name,
            returnType = "V",
            parameters = listOf(),
            filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT))
        ).instructionMatches.single().fieldReference
    }

/** sign in or out event, found through its subscribers whose names the event bus keeps */
internal object SignInEventFingerprint : Fingerprint(
    name = "handleSignInEvent",
    returnType = "V",
    parameters = listOf("L")
)

internal object SignOutEventFingerprint : Fingerprint(
    name = "handleSignOutEvent",
    returnType = "V",
    parameters = listOf("L")
)

/** app's playback service, every pause and play goes through it */
private object PlaybackServiceFingerprint : Fingerprint(
    filters = listOf(
        string("In background pending state with no listener!")
    )
)

/** loaded video state the service checks before asking the player */
private object VideoStateFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("VIDEO_LOADING", "VIDEO_PLAYBACK_LOADED", "VIDEO_WATCH_LOADED")
)

private val playerCheck = listOf(
    methodCall(opcode = Opcode.INVOKE_VIRTUAL, definingClass = "this", returnType = "Z", parameters = listOf()),
    opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
)

/** pauses, with the reason */
internal object PlaybackServicePauseFingerprint : Fingerprint(
    classFingerprint = PlaybackServiceFingerprint,
    returnType = { "V" },
    parameters = { listOf("Z", "I") },
    filters = playerCheck + fieldAccess(
        opcode = Opcode.SGET_OBJECT,
        type = { VideoStateFingerprint.originalClassDef.type }
    )
)

internal object PlaybackServicePlayFingerprint : Fingerprint(
    classFingerprint = PlaybackServiceFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = playerCheck + literal(45726403L)
)

private object PlaybackParametersToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(string("PlaybackParameters(speed=", StringComparisonType.STARTS_WITH))
)

/** PlaybackParameters constructor from speed and pitch */
private object PlaybackParametersConstructorFingerprint : Fingerprint(
    classFingerprint = PlaybackParametersToStringFingerprint,
    name = "<init>",
    parameters = listOf("F", "F"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "F"),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "F")
    )
)

internal val playbackParametersType: String
    get() = PlaybackParametersToStringFingerprint.originalClassDef.type

internal val playbackSpeedField: FieldReference
    get() = PlaybackParametersConstructorFingerprint.instructionMatches.first().fieldReference

// pitch is the second value the constructor stores
internal val playbackPitchField: FieldReference
    get() = PlaybackParametersConstructorFingerprint.instructionMatches.last().fieldReference

/** makes the player's audio session id, in the background */
internal object GenerateAudioSessionFingerprint : Fingerprint(
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/media/AudioManager;->generateAudioSessionId()I")
    )
)

/** media3 AudioTrackAudioOutputProvider, builds the player's AudioTrack and the output the sink keeps it in */
internal object AudioTrackBuildFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            string("AudioTrackAudioOutputProvider accessed on multiple threads: %s and %s")
        )
    ),
    filters = listOf(
        methodCall(smali = $$"Landroid/media/AudioTrack$Builder;->build()Landroid/media/AudioTrack;"),
        methodCall(opcode = Opcode.INVOKE_DIRECT_RANGE, name = "<init>")
    )
)

/** DefaultAudioSink.setOutputStreamOffsetUs, plain setter, later songs on one player run on later offsets */
internal object AudioSinkStreamOffsetFingerprint : Fingerprint(
    classFingerprint = AudioSinkHandleBufferFingerprint,
    returnType = "V",
    parameters = listOf("J"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_WIDE, definingClass = "this", type = "J", location = MatchFirst()),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/** DefaultAudioSink.configure, reads the Format off its config and the pcm encoding is the first int read after the raw check */
internal object AudioSinkConfigureFingerprint : Fingerprint(
    classFingerprint = AudioSinkHandleBufferFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        string("audio/raw", location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET, type = "I")
    )
)

/** media3 AesFlushingCipher, the cache's encrypting sink and decrypting source make one per open */
private object AesFlushingCipherFingerprint : Fingerprint(
    name = "<init>",
    parameters = listOf("I", "[B", "J", "J"),
    filters = listOf(string("AES/CTR/NoPadding"))
)

internal val cipherType: String
    get() = AesFlushingCipherFingerprint.originalClassDef.type

/** encrypting sink write */
internal object CacheSinkWriteFingerprint : Fingerprint(
    returnType = { "V" },
    parameters = { listOf("[B", "I", "I") },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = { cipherType })
    )
)

/** encrypting sink open, makes the cipher for a DataSpec */
internal object CacheSinkOpenFingerprint : Fingerprint(
    classFingerprint = CacheSinkWriteFingerprint,
    returnType = { "V" },
    parameters = { listOf("L") },
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { cipherType })
    )
)

/** decrypting source read, decrypts in place */
internal object CacheSourceReadFingerprint : Fingerprint(
    returnType = { "I" },
    parameters = { listOf("[B", "I", "I") },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = { cipherType }),
        methodCall(definingClass = { cipherType }, returnType = "V")
    )
)

/** decrypting source open, returns the length after making the cipher */
internal object CacheSourceOpenFingerprint : Fingerprint(
    classFingerprint = CacheSourceReadFingerprint,
    returnType = { "J" },
    parameters = { listOf(CacheSinkOpenFingerprint.originalMethod.parameterTypes.first()) }
)

internal object CacheSourceConstructorFingerprint : Fingerprint(
    classFingerprint = CacheSourceReadFingerprint,
    name = "<init>",
    parameters = listOf("[B", "L")
)

internal object CacheSourceCloseFingerprint : Fingerprint(
    classFingerprint = CacheSourceReadFingerprint,
    isStatic = false,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        opcode(Opcode.IGET_OBJECT)
    )
)

/**
 * where the sabr player opens a read of its media cache
 * decrypting source over a reader of the cache spans (caches, priority, name), never goes to the network
 */
internal object SabrCacheReadFingerprint : Fingerprint(
    filters = listOf(
        string("PlatypusCacheRead"),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("Ljava/util/Set;", "I", "Ljava/lang/String;")
        )
    )
)

/** whether a cache that reader reads holds enough, names the cache interface */
internal object SabrCacheCheckFingerprint : Fingerprint(
    definingClass = { SabrCacheReadFingerprint.instructionMatches.last().methodReference.definingClass },
    returnType = { "Z" },
    parameters = { listOf() },
    filters = listOf(
        methodCall(smali = "Ljava/util/Iterator;->next()Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately())
    )
)

/** gapless media source, current song's slot and the next one queued behind it */
internal object GaplessMediaSourceFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Landroid/os/Message;"),
    filters = listOf(string("Unrecognized MedialibMediaSource message: %s"))
)

/** makes the current song's slot from the song and keeps it */
internal object GaplessMediaSourceConstructorFingerprint : Fingerprint(
    classFingerprint = GaplessMediaSourceFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>", parameters = listOf("L", "L", "L")),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately())
    )
)

/** queueNext(source, current end ms, next start ms, events) */
internal object QueueNextFingerprint : Fingerprint(
    classFingerprint = GaplessMediaSourceFingerprint,
    returnType = "V",
    parameters = listOf("L", "J", "J", "L")
)

/** gives the player both slots as they are now if none of its changes is still pending */
internal object RepublishTimelineFingerprint : Fingerprint(
    classFingerprint = GaplessMediaSourceFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(methodCall(smali = "Ljava/util/concurrent/atomic/AtomicInteger;->get()I"))
)

/** media segment of the director, names where it hands over to the next one */
internal object MediaSegmentToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(string(", transitionNextPosMillis: "))
)

/**
 * the player's playback of one song, built for the current one and the next
 * matches 1 whether sabr feeds it, 2 and 3 the video id read as this.streamingData.videoId
 */
internal object PlaybackConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "[B"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterImmediately())
    ),
    strings = listOf("ctype", "noopytm", "ytm", "simple")
)

internal fun Fingerprint.constructors() =
    Fingerprint(classFingerprint = this, name = "<init>").matchAll().map { it.method }

/** media3 Sonic, periods between rate / 400 and rate / 65 */
internal object SonicConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf("I", "I", "F", "F", "I", "Z"),
    filters = listOf(
        literal(400),
        literal(65)
    )
)
