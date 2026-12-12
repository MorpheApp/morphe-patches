/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1963
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.remember.shufflestate

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * The shuffle states. The third match sets the SHUFFLE_ALL value.
 */
internal object ShuffleEnumFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("SHUFFLE_OFF"),
        string("SHUFFLE_ALL"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this", location = MatchAfterWithin(5)),
        string("SHUFFLE_DISABLED")
    )
)

private val shuffleEnumType = { ShuffleEnumFingerprint.originalMethod.definingClass }

/**
 * The shuffle button's click listener. It toggles shuffle and then gets the new shuffle state
 * from the shuffle controller.
 */
internal object ShuffleOnClickFingerprint : Fingerprint(
    name = "onClick",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = shuffleEnumType),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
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

private val queueManagerType = { ReplaceQueueContentsFingerprint.originalMethod.definingClass }

/**
 * The shuffle controller method that sets the shuffle state, and shuffles or unshuffles the queue.
 * It first reads the queue manager and gets the tracks of the queue from it.
 */
internal object ShuffleControllerSetStateFingerprint : Fingerprint(
    definingClass = { ShuffleOnClickFingerprint.instructionMatches.first().methodReference.definingClass },
    returnType = { "V" },
    parameters = { listOf(shuffleEnumType()) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(definingClass = queueManagerType, parameters = listOf("I")),
        methodCall(definingClass = shuffleEnumType, name = "ordinal")
    )
)

/**
 * The shuffle controller constructor. App classes are merged into the shuffle controller class,
 * so the class has more constructors. Only the shuffle controller's own takes the queue manager,
 * which it reads from right away. The first match sets the queue manager field.
 */
internal object ShuffleControllerConstructorFingerprint : Fingerprint(
    classFingerprint = ShuffleControllerSetStateFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            reference = { ShuffleControllerSetStateFingerprint.instructionMatches.first().fieldReference },
            opcodes = listOf(Opcode.IPUT_OBJECT)
        ),
        methodCall(definingClass = queueManagerType, parameters = listOf("I"))
    )
)
