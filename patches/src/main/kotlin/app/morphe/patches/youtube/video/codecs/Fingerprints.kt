/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.codecs

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patches.youtube.video.quality.CLIENT_ABR_STATE_CLASS
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object HDRCapabilityFingerprint : Fingerprint(
    filters = listOf(
        methodCall(
            definingClass = $$"Landroid/view/Display$HdrCapabilities;",
            name = "getSupportedHdrTypes",
        )
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lapp/morphe/")
    }
)

internal object Vp9CapabilityFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    strings = listOf(
        "vp9_supported",
        "video/x-vnd.on2.vp9"
    )
)

/**
 * Codec support check in the class of [Vp9CapabilityFingerprint]. The second parameter is the mime type.
 */
internal object CodecSupportCheckFingerprint : Fingerprint(
    classFingerprint = Vp9CapabilityFingerprint,
    returnType = "Z",
    parameters = listOf(
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Z",
        "Ljava/util/Set;",
        "Ljava/util/Set;",
        "L",
        "I"
    )
)

/**
 * Logs why the AV1 software decoder of the app (dav1d) is used or not, by calling everything that turns it on.
 */
internal object SoftwareAv1ConditionsFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "L", "Ljava/lang/StringBuilder;"),
    filters = listOf(
        methodCall(definingClass = "Landroidx/media3/decoder/av1/Dav1dLibrary;", name = "isAvailable"),
        methodCall(returnType = "Z", parameters = listOf()), // Feature flag.
        methodCall(returnType = "I", parameters = listOf()), // Largest width and height, or 0 to not use it.
        methodCall(returnType = "Z", parameters = listOf()), // Config of the app.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN),
        methodCall(returnType = "Z", parameters = listOf()) // Config of the video.
    )
)

internal const val MEDIA_CAPABILITIES_CLASS =
    $$"Lcom/google/android/apps/youtube/proto/streaming/MediaCapabilitiesOuterClass$MediaCapabilities;"

/**
 * Sets the media capabilities of the client ABR state sent with the SABR requests.
 * One method is used when the video starts, and another while the video plays.
 */
internal object ClientAbrStateMediaCapabilitiesFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_ABR_STATE_CLASS,
            type = MEDIA_CAPABILITIES_CLASS
        )
    ),
    // The message itself also sets the field.
    custom = { _, classDef ->
        classDef.type != CLIENT_ABR_STATE_CLASS
    }
)

/**
 * Media capabilities of the device, with the highest frame rate of the AV1 software decoder.
 */
internal object SoftwareAv1FrameRateFingerprint : Fingerprint(
    filters = listOf(
        literal(45831672L),
        methodCall(
            definingClass = "Ljava/lang/Integer;",
            name = "valueOf",
            parameters = listOf("I"),
            location = MatchAfterWithin(12)
        )
    )
)
