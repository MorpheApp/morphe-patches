/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import app.morphe.patcher.util.addPatchInterface
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val NAVIGATOR_INTERFACE = $$"$$EXTENSION_PACKAGE/GaplessTransition$Navigator;"
private const val DIRECTOR_INTERFACE = $$"$$EXTENSION_PACKAGE/GaplessTransition$Director;"

/** director seek to a position (position ms, seek source), every user seek ends here */
internal object DirectorSeekFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("J", "L"),
    strings = listOf(";seekTimeUs.")
)

/** seek by an amount, seeks to where that is */
private object DirectorRelativeSeekFingerprint : Fingerprint(
    classFingerprint = DirectorSeekFingerprint,
    parameters = listOf("J", "L"),
    filters = listOf(methodCall(reference = { DirectorSeekFingerprint.originalMethod }))
)

/** queue navigator, moves to the next or previous song */
internal object QueueNavigatorFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("com/google/android/apps/youtube/music/player/sequence/QueuePlaybackLoaderNavigator")
)

/** kinds of queue moves, each made with one of another enum with the same names */
private object MoveKindFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT),
        string("NEXT", location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this"),
        string("PREVIOUS"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this"),
        string("AUTOPLAY"),
        string("AUTONAV"),
        string("JUMP"),
        string("INSERT")
    )
)

/** the moves themselves, each made of its kind */
private object MoveFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(2, 4).flatMap { kind ->
        listOf(
            fieldAccess(
                opcode = Opcode.SGET_OBJECT,
                reference = { MoveKindFingerprint.instructionMatches[kind].fieldReference }
            ),
            methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "this", name = "<init>"),
            fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately())
        )
    }
)

internal fun hookTransitionControls() {
    val director = DirectorSeekFingerprint.classDef
    val seek = DirectorSeekFingerprint.method
    val sourceType = seek.parameterTypes[1].toString()
    val relativeSeek = DirectorRelativeSeekFingerprint.method
    seek.addInstructions(
        0,
        """
            invoke-static { p0, p1, p2, p3 }, $TRANSITION_CLASS->onSeek(Ljava/lang/Object;JLjava/lang/Object;)Z
            move-result v0
            if-eqz v0, :continue
            const/4 v0, 0x1
            return v0
            :continue
            nop
        """
    )
    relativeSeek.addInstruction(0, "invoke-static { p1, p2 }, $TRANSITION_CLASS->onRelativeSeek(J)V")
    director.addPatchInterface(
        DIRECTOR_INTERFACE,
        "patch_seek",
        """
            check-cast p3, $sourceType
            invoke-virtual { p0, p1, p2, p3 }, $seek
            move-result v0
            return v0
        """
    )

    director.addPatchInterface(
        DIRECTOR_INTERFACE,
        "patch_seekSources",
        """
            const-class v0, $sourceType
            return-object v0
        """
    )

    val move = Fingerprint(
        classFingerprint = QueueNavigatorFingerprint,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf(MoveFingerprint.originalClassDef.type)
    )
    mapOf("patch_moveToNext" to 2, "patch_moveToPrevious" to 5).forEach { (bridgeName, match) ->
        QueueNavigatorFingerprint.classDef.addPatchInterface(
            NAVIGATOR_INTERFACE,
            bridgeName,
            """
                sget-object v0, ${MoveFingerprint.instructionMatches[match].fieldReference}
                invoke-virtual { p0, v0 }, ${move.originalMethod}
                return-void
            """
        )
    }

    move.method.addInstructions(
        0,
        """
            sget-object v0, ${MoveFingerprint.instructionMatches[2].fieldReference}
            if-ne v0, p1, :continue
            invoke-static { }, $TRANSITION_CLASS->onNext()Z
            move-result v0
            if-eqz v0, :continue
            return-void
            :continue
            nop
        """
    )

    hookConstructor(DirectorSeekFingerprint, "onDirector")
    hookConstructor(QueueNavigatorFingerprint, "onNavigator")
}

// object right after its super constructor, by the return p0 may hold something else
private fun hookConstructor(fingerprint: Fingerprint, hook: String) = Fingerprint(
    classFingerprint = fingerprint,
    name = "<init>",
    filters = listOf(methodCall(definingClass = fingerprint.classDef.superclass!!, name = "<init>"))
).let {
    it.method.addInstruction(
        it.instructionMatches.single().index + 1,
        "invoke-static { p0 }, $TRANSITION_CLASS->$hook(Ljava/lang/Object;)V"
    )
}
