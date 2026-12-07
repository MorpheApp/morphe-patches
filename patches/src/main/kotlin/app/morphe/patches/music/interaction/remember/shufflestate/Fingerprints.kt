/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1963
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.remember.shufflestate

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object ShuffleOnClickFingerprint : Fingerprint(
    name = "onClick",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        literal(45468L)
    )
)

private val replaceQueueContentsParameters =
    listOf("Ljava/util/List;", "Ljava/util/List;", "I", "L")

/**
 * PlaybackQueueManager.replaceQueueContents(). A new playback fills the queue through it.
 * The first field it reads is the queue. The last match is the call that replaces the contents,
 * which the method skips if the queue can't be replaced or the new contents are empty.
 */
internal object ReplaceQueueContentsFingerprint : Fingerprint(
    returnType = "V",
    parameters = replaceQueueContentsParameters,
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        string("Trying to call replaceQueueContents on a non replaceable queue."),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = replaceQueueContentsParameters)
    )
)

/**
 * The queue, the queue manager holds.
 */
private val queueField = { ReplaceQueueContentsFingerprint.instructionMatches.first().fieldReference }

/**
 * The PlaybackQueueManager method that swaps in a different queue. The constructor sets the
 * queue too, but without reading it first.
 */
internal object SetQueueFingerprint : Fingerprint(
    classFingerprint = ReplaceQueueContentsFingerprint,
    returnType = "V",
    filters = listOf(
        fieldAccess(reference = queueField, opcodes = listOf(Opcode.IGET_OBJECT)),
        fieldAccess(reference = queueField, opcodes = listOf(Opcode.IPUT_OBJECT))
    )
)

/**
 * The PlaybackQueueManager method that clears the queue. Playing a track from a playlist page
 * clears the queue and then loads the playlist into it.
 */
internal object ClearQueueFingerprint : Fingerprint(
    classFingerprint = ReplaceQueueContentsFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(reference = queueField, opcodes = listOf(Opcode.IGET_OBJECT)),
        methodCall(
            definingClass = { queueField().type },
            returnType = "V",
            opcodes = listOf(Opcode.INVOKE_INTERFACE),
            location = MatchAfterImmediately()
        )
    )
)

internal object ShuffleEnumFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("SHUFFLE_OFF"),
        string("SHUFFLE_ALL"),
        string("SHUFFLE_DISABLED")
    )
)
