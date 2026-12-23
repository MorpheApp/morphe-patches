/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2094
 * https://github.com/MorpheApp/morphe-patches/pull/2688
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.spoof

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.parametersMatch
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val CUEPOINT_LIST_CLASS =
    $$"Lcom/google/android/apps/youtube/proto/streaming/CuepointListOuterClass$CuepointList;"

private const val STREAMING_DATA_OUTER_CLASS =
    $$"Lcom/google/protos/youtube/api/innertube/StreamingDataOuterClass$StreamingData;"

internal object CuepointListFingerprint : Fingerprint(
    definingClass = CUEPOINT_LIST_CLASS,
    name = "<clinit>",
    filters = listOf(
        methodCall(name = "registerDefaultInstance")
    )
)

/**
 * Called by native code when a media response asks the player to load the player response again.
 * Older app versions also have a native implementation of the callbacks.
 */
internal object ReloadPlayerResponseFingerprint : Fingerprint(
    superclass = "Lcom/google/android/libraries/youtube/media/interfaces/PlaybackControllerCallbacks;",
    returnType = "V",
    parameters = listOf(
        $$"Lcom/google/android/apps/youtube/proto/streaming/ReloadPlayerResponseOuterClass$ReloadPlayerResponse;"
    ),
    custom = { _, classDef ->
        !classDef.type.endsWith($$"$CppProxy;")
    }
)

/**
 * Native check of whether the Onesie response of a video, which the app fetches with its own player request,
 * can be used with the streams of the player response.
 */
internal object OnesieResponseCompatibilityFingerprint : Fingerprint(
    definingClass = $$"Lcom/google/android/libraries/youtube/media/interfaces/OnesieResponseSelector$CppProxy;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(
        "Ljava/lang/String;",
        "Lcom/google/android/libraries/youtube/media/interfaces/PlayerResponseCompatibilityRequirements;"
    )
)

private object CreateStreamingDataParentFingerprint : Fingerprint(
    strings = listOf("Invalid playback type; streaming data is not playable")
)

internal object CreateStreamingDataFingerprint : Fingerprint(
    classFingerprint = CreateStreamingDataParentFingerprint,
    name = "<init>",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = STREAMING_DATA_OUTER_CLASS
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = STREAMING_DATA_OUTER_CLASS,
            location = MatchAfterWithin(7)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.IF_NEZ,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.AND_INT_LIT8),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * The type of the player config set by [CreateStreamingDataFingerprint].
 */
private fun playerConfigType() = CreateStreamingDataFingerprint.instructionMatches.last().fieldReference.type

/**
 * Returns a long, or 21.49+ an object.
 */
internal object AbrStateDataFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { playerConfigType() }
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { playerConfigType() },
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5)
        ),
        string("/videoplayback"),
        string("AbrStateDataSpec: Unexpected http body.")
    )
)


internal object PlayerConfigBuilderFingerprint : Fingerprint(
    returnType = "Lcom/google/protobuf/MessageLite;",
    filters = listOf(
        string("com.google.android.libraries.youtube.innertube.pref.player_config_supplier"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            name = "decode",
            returnType = "[B"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "createBuilder",
            parameters = listOf(),
            location = MatchAfterWithin(5)
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            smali = "Lcom/google/protobuf/ExtensionRegistryLite;->getGeneratedRegistry()Lcom/google/protobuf/ExtensionRegistryLite;",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "mergeFrom",
            parameters = listOf("[B", "Lcom/google/protobuf/ExtensionRegistryLite;"),
            location = MatchAfterWithin(5)
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "build",
            parameters = listOf(),
            location = MatchAfterWithin(3)
        )
    )
)

internal object BuildMediaDataSourceFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/net/Uri;"
        ),
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IPUT,
            type = "I"
        ),
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IPUT_OBJECT,
            type = "[B"
        ),
        opcode(Opcode.RETURN_VOID)
    ),
    custom = { method, _ ->
        parametersMatch(
            method.parameters,
            listOf(
                "Landroid/net/Uri;",
                "J",
                "I",
                "[B",
                "Ljava/util/Map;",
                "J",
                "J",
                "Ljava/lang/String;",
                "I",
                "Ljava/lang/Object;",
            )
        ) || parametersMatch(
            method.parameters,
            listOf( // YT 21.37+
                "Landroid/net/Uri;",
                "J",
                "Ljava/lang/String;",
                "I",
                "[B",
                "Ljava/util/Map;",
                "J",
                "J",
                "Ljava/lang/String;",
                "I",
                "Ljava/lang/Object;",
            )
        )
    }
)

internal object HlsCurrentTimeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Z", "L"),
    filters = listOf(
        literal(45355374L) // HLS current time feature flag.
    )
)

internal object MediaFetchEnumConstructorFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf(
        "ENABLED",
        "DISABLED_FOR_PLAYBACK",
        "DISABLED_BY_SABR_STREAMING_URI"
    )
)

internal object NerdsStatsVideoFormatBuilderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf("L"),
    filters = listOf(
        string("codecs=\"")
    ),
    custom = { method, _ ->
        // 21.42+ has a mime type codecs parser with the same string.
        method.parameterTypes.first() != "Ljava/lang/String;"
    }
)

// Feature flag that enables different code for parsing and starting video playback,
// but its exact purpose is not known. If this flag is enabled while stream spoofing
// then videos will never start playback and load forever.
// Flag does not seem to affect playback if spoofing is off.
internal object PlaybackStartDescriptorFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45665455L)
    )
)

internal object MediaSessionFeatureFlagFingerprint : Fingerprint(
    parameters = listOf(),
    returnType = "Z",
    filters = listOf(
        literal(45640404L),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterWithin(3)
        ),
        opcode(
            opcode = Opcode.RETURN,
            location = MatchAfterWithin(5)
        )
    )
)

// Feature flag that causes Shorts content to freeze and fail to load when scrolling.
// Flag does not seem to affect Shorts if spoofing is off.
internal object ReelItemWatchResponseFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45638126L)
    )
)

/**
 * Builds a Cronet url request, which every network request of the app is made with.
 */
internal object CronetUrlRequestBuildFingerprint : Fingerprint(
    superclass = $$"Lorg/chromium/net/ExperimentalUrlRequest$Builder;",
    name = "build",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Lorg/chromium/net/ExperimentalUrlRequest;",
    parameters = listOf(),
    filters = listOf(
        // Creates the request with the url and the other values of the builder.
        methodCall(returnType = "Lorg/chromium/net/ExperimentalUrlRequest;")
    )
)

internal object CronetUrlRequestSetHttpMethodFingerprint : Fingerprint(
    classFingerprint = CronetUrlRequestBuildFingerprint,
    name = "setHttpMethod",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = $$"Lorg/chromium/net/ExperimentalUrlRequest$Builder;",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        )
    )
)

/**
 * Reads the response of a Cronet data source.
 * If the response is finished, the remaining byte count is cleared and the end of the data is returned.
 */
internal object CronetDataSourceReadFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf("[B", "I", "I"),
    filters = listOf(
        methodCall(definingClass = "Ljava/nio/ByteBuffer;", name = "clear"),
        // Reads the next part of the response.
        methodCall(
            definingClass = "this",
            parameters = listOf("Ljava/nio/ByteBuffer;", "L"),
            returnType = "V"
        ),
        // If the response is finished.
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // Remaining byte count of the request.
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Reads the response of a Cronet data source into a buffer.
 * If the response is finished, the remaining byte count is cleared and the end of the data is returned.
 */
internal object CronetDataSourceReadBufferFingerprint : Fingerprint(
    classFingerprint = CronetDataSourceReadFingerprint,
    returnType = "I",
    parameters = listOf("Ljava/nio/ByteBuffer;"),
    filters = listOf(
        // Reads the next part of the response.
        methodCall(
            definingClass = "this",
            parameters = listOf("Ljava/nio/ByteBuffer;", "L"),
            returnType = "V"
        ),
        // If the response is finished.
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // Remaining byte count of the request.
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Exception to a response with an HTTP error status. For a server error, the app requests
 * the stream again from a fallback host.
 */
internal object InvalidResponseCodeExceptionFingerprint : Fingerprint(
    name = "<init>",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("I", "Ljava/io/IOException;", "Ljava/util/Map;", "L"),
    filters = listOf(
        string("Response code: ")
    )
)

/**
 * Exception that pauses a transfer for a task of a higher priority.
 * A saved video continues from the last byte it got, after it is paused.
 */
internal object PriorityTooLowExceptionFingerprint : Fingerprint(
    superclass = "Ljava/io/IOException;",
    name = "<init>",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        string("Priority too low [priority=")
    )
)

/**
 * Throws the exception to [PriorityTooLowExceptionFingerprint] if a task of a higher priority is running.
 */
internal object PriorityTaskManagerProceedOrThrowFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(reference = { PriorityTooLowExceptionFingerprint.originalMethod })
    )
)

/**
 * Opens the data source a priority data source wraps, after it checks the priority of its task.
 * Only saved videos are transferred through a priority data source.
 */
internal object PriorityDataSourceOpenFingerprint : Fingerprint(
    returnType = "J",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(reference = { PriorityTaskManagerProceedOrThrowFingerprint.originalMethod }),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "J", location = MatchAfterWithin(3))
    )
)

internal object ServiceBindIntentUtilsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("Ljava/lang/String;", "Ljava/util/concurrent/Executor;"),
    filters = listOf(
        string("ServiceBindIntentUtils"),
        string("serviceActionBundleKey"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/os/Bundle;->putString(Ljava/lang/String;Ljava/lang/String;)V",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * The action of the token service, in the class of the app that connects to it.
 */
internal object PoTokenServiceActionFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("com.google.android.gms.potokens.service.START")
    )
)

/**
 * Connects to any service of Google Play services. The extras are what the app sends to the service.
 */
internal object GetRemoteServiceFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Set;"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Landroid/os/Bundle;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        string("mServiceBroker is null, client disconnected")
    )
)

/**
 * Waits for the token service. The first field is how long to wait until the service is available,
 * and the second is how long to wait for the token.
 */
internal object RequestPoTokenFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("[B", "I", "L", "L", "L", "L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        string("Generating PO Token failed.")
    )
)

/**
 * Matches where [RequestPoTokenFingerprint] returns the token.
 */
internal object ReturnPoTokenFingerprint : Fingerprint(
    classFingerprint = RequestPoTokenFingerprint,
    returnType = "L",
    parameters = listOf("[B", "I", "L", "L", "L", "L"),
    filters = listOf(
        methodCall(smali = "Lcom/google/common/util/concurrent/ListenableFuture;->get(JLjava/util/concurrent/TimeUnit;)Ljava/lang/Object;"),
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(1)),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

private const val MEDIA_INTERFACES = "Lcom/google/android/libraries/youtube/media/interfaces"
internal const val PLAYER_ERROR_CLASS = "$MEDIA_INTERFACES/QoeError;"

/**
 * The native player calls this when playback stops with an error it does not recover from.
 */
internal object PlayerFatalErrorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(PLAYER_ERROR_CLASS, "$MEDIA_INTERFACES/FallbackConfig;"),
    custom = { _, classDef ->
        // Older versions also have a class that passes the error to native code.
        !classDef.type.endsWith("\$CppProxy;")
    }
)
