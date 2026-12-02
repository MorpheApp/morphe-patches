/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5590
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.videoquality

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * ExoPlayer Format.toString().
 */
internal object FormatToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Format("),
        string(", ["),
        // Width.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(3)),
        // Height.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(4)),
        string("], [")
    )
)

/**
 * ExoPlayer AdaptiveTrackSelection constructor.
 */
internal object AdaptiveTrackSelectionConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        string("Adjusting minDurationToRetainAfterDiscardMs to be at least minDurationForQualityIncreaseMs")
    )
)

/**
 * ExoPlayer AdaptiveTrackSelection.determineIdealSelectedIndex().
 */
internal object AdaptiveTrackSelectionIdealIndexFingerprint : Fingerprint(
    classFingerprint = AdaptiveTrackSelectionConstructorFingerprint,
    returnType = "I",
    filters = listOf(
        // Long.MIN_VALUE as the time to ignore excluded tracks.
        literal(Long.MIN_VALUE),
        // Formats of the tracks.
        opcode(Opcode.IGET_OBJECT, location = MatchAfterWithin(10)),
        opcode(Opcode.AGET_OBJECT, location = MatchAfterImmediately()),
        // Bitrate of the format.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterImmediately())
    )
)

/**
 * Sets the video size limit of the app's Data Saver in the track selector.
 */
internal object DataSaverVideoLimitFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/mediacomponent/initializer/trackselector/RedditTrackSelector$init$1$1$1;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            name = $$"$enabled"
        )
    )
)

/**
 * Cache-aware track selection, which can select an already cached track.
 * The class extends the ExoPlayer AdaptiveTrackSelection.
 */
internal object CacheAwareTrackSelectionChunkCoverageFingerprint : Fingerprint(
    returnType = "Lcom/reddit/exokit/internal/abr/ChunkCoverage;",
    parameters = listOf("I", "J", "["),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/exokit/internal/abr/ChunkCoverage;",
            name = "NONE"
        )
    )
)

/**
 * Cache-aware track selection updateSelectedTrack().
 */
internal object CacheAwareTrackSelectionUpdateFingerprint : Fingerprint(
    classFingerprint = CacheAwareTrackSelectionChunkCoverageFingerprint,
    returnType = "V",
    parameters = listOf("J", "J", "J", "Ljava/util/List;", "["),
    filters = listOf(
        // AdaptiveTrackSelection.updateSelectedTrack().
        opcode(Opcode.INVOKE_SUPER_RANGE),
        // Cached track to select instead, set to none.
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterImmediately())
    )
)
