/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.privacy.ghostplay

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * VideoStats2Client sendPing. Sends or queues the playback, watchtime and delayplay pings.
 */
internal object VideoStats2SendPingFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        anyInstruction(
            string("Final ping for playback "),
            string("Final ping for playback %s has already been sent - Ignoring request") // 21.20+
        )
    )
)

/**
 * VideoStats2Client method that adds the common query parameters of the pings.
 * The String field read right before "docid" is the video id.
 */
internal object VideoStats2DocIdFingerprint : Fingerprint(
    classFingerprint = VideoStats2SendPingFingerprint,
    returnType = "V",
    filters = listOf(
        string("cpn"),
        string("ns", location = MatchAfterWithin(6)),
        string("yt", location = MatchAfterWithin(3)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(6)
        ),
        string("docid", location = MatchAfterWithin(3)),
        string("ver", location = MatchAfterWithin(6))
    )
)

/**
 * VideoStats2Client method that logs the watchtime ping as a log event.
 * Older app versions log it at the end of the watchtime flush method, newer versions in a method of its own.
 */
internal object VideoStats2LogEventFingerprint : Fingerprint(
    classFingerprint = VideoStats2SendPingFingerprint,
    returnType = "V",
    filters = listOf(
        methodCall(name = "createBuilder"),
        // Log event field number of the watchtime ping.
        literal(0x1eb)
    )
)

/**
 * VideoStats3Client finishWatchTimeSegment.
 */
internal object VideoStats3FinishSegmentFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z", "J"),
    filters = listOf(
        string("finishWatchTimeSegment called after client was already released."),
        string("Attempting to finish a WatchTimeSegment with an unset start time")
    )
)

/**
 * VideoStats3Client method that sets the CPN and the video id of the WatchTimeSegment.
 */
internal object VideoStats3SegmentIdsFingerprint : Fingerprint(
    classFingerprint = VideoStats3FinishSegmentFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // CPN.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        methodCall(
            smali = "Ljava/lang/Object;->getClass()Ljava/lang/Class;",
            location = MatchAfterImmediately()
        ),
        // Video id.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(15)
        ),
        methodCall(
            smali = "Ljava/lang/Object;->getClass()Ljava/lang/Class;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * PtrackingClient method that sends the playback tracking ping.
 */
internal object PtrackingSendFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "J"),
    filters = listOf(
        string("cmt"),
        string("conn"),
        string("cpn"),
        string("remarketing")
    )
)

/**
 * The activity that opens the links of other apps resolves its link with this method,
 * before it opens the main activity.
 */
internal object UrlActivityResolveLinkFingerprint : Fingerprint(
    definingClass = URL_ACTIVITY_CLASS,
    returnType = "Z",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(smali = "Landroid/content/Intent;->getData()Landroid/net/Uri;")
    )
)

/**
 * The activity that opens the links of other apps opens the main activity with this method.
 */
internal object UrlActivityStartActivityFingerprint : Fingerprint(
    definingClass = URL_ACTIVITY_CLASS,
    name = "startActivity",
    returnType = "V",
    parameters = listOf("Landroid/content/Intent;")
)

private const val URL_ACTIVITY_CLASS = "Lcom/google/android/apps/youtube/app/application/Shell_UrlActivity;"

/**
 * Generated protobuf extension of AutoplaySwitchButtonRenderer (field 301667256).
 */
internal object AutoplaySwitchButtonExtensionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        opcode(Opcode.CONST_CLASS),
        literal(301667256, location = MatchAfterWithin(4)),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(6))
    )
)

/**
 * Extracts AutoplaySwitchButtonRenderer from a WatchNextResponseModel.
 */
internal fun autoplaySwitchButtonExtractFingerprint(
    extensionField: FieldReference,
) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Lj\$/util/Optional;",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = extensionField.definingClass,
            name = extensionField.name,
            type = extensionField.type
        )
    )
)

/**
 * Constructor of WatchNextResponseModel. The matched IGET_OBJECT field is its videoId field.
 */
internal fun watchNextResponseModelVideoIdFingerprint(
    watchNextModelType: String,
) = Fingerprint(
    definingClass = watchNextModelType,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        literal(50631000),
        // Some versions, such as 21.40, have other code between the literal and this.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        methodCall(
            smali = "Ljava/lang/String;->hashCode()I",
            location = MatchAfterWithin(4)
        )
    )
)

/**
 * Reads the server-supplied AutoplaySwitchButtonRenderer.enabled flag from a WatchNextResponseModel.
 * Older app versions also keep a legacy flag path that reads the same field, so callers use matchAll().
 */
internal fun autoplayServerStateFingerprint(
    extractMethod: MethodReference,
    rendererType: String,
) = Fingerprint(
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = extractMethod.definingClass,
            name = extractMethod.name,
            parameters = extractMethod.parameterTypes.map { it.toString() },
            returnType = extractMethod.returnType
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = rendererType,
            location = MatchAfterWithin(25)
        )
    )
)
