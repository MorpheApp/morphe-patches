/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.video.audio.loudness.AudioSinkHandleBufferFingerprint
import com.android.tools.smali.dexlib2.Opcode

private const val AUDIO_TAP_CLASS = "$EXTENSION_PACKAGE/AudioTap;"
private const val PARAMETERS_INTERFACE = $$"$$EXTENSION_PACKAGE/AudioTap$ParametersAccess;"
private const val SINGLE_OUTPUT_CLASS = "$EXTENSION_PACKAGE/SingleOutput;"

internal fun MutableMethod.addInstructionsBeforeReturns(smali: String) =
    findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN_VOID)).forEach { addInstructions(it, smali) }

// the player's one AudioTrack becomes a stream of a single output that never stops
// whatever the app's audio sink takes passes through the crossfade first
internal fun hookAudioOutput() {

    // every player shares one audio session so eq apps cover both sides of a transition
    GenerateAudioSessionFingerprint.let {
        val call = it.instructionMatches.first()
        it.method.replaceInstruction(
            call.index,
            "invoke-static { v${call.instruction.registersUsed.single()} }, " +
                    "$ADAPTIVE_CLASS->audioSessionId(Landroid/media/AudioManager;)I"
        )
    }

    // effect helper closes a session, on release too
    CloseAudioEffectSessionFingerprint.method.addInstructions(
        0,
        """
            invoke-static { p1 }, $ADAPTIVE_CLASS->keepAudioSession(I)Z
            move-result v0
            if-eqz v0, :close
            return-void
            :close
            nop
        """
    )

    AudioTrackBuildFingerprint.let {
        val build = it.instructionMatches.first()
        it.method.replaceInstruction(
            build.index,
            "invoke-static { v${build.instruction.registersUsed.single()} }, " +
                    $$"$$SINGLE_OUTPUT_CLASS->build(Landroid/media/AudioTrack$Builder;)$$AUDIO_TRACK_TYPE"
        )
    }

    val audioSinkClass = AudioSinkHandleBufferFingerprint.classDef

    AudioSinkHandleBufferFingerprint.constructors().forEach {
        it.addInstructionsBeforeReturns("invoke-static { p0 }, $AUDIO_TAP_CLASS->onSinkCreated(Ljava/lang/Object;)V")
    }

    // sink keeps its output by the output's class, or by its interface in older versions
    val output = classDefBy(AudioTrackBuildFingerprint.instructionMatches.last().methodReference.definingClass)
    val outputField = audioSinkClass.fields.single { it.type == output.type || it.type in output.interfaces }
    val trackField = output.fields.single { it.type == AUDIO_TRACK_TYPE }
    // not through an interface, smart loudness finds the sink by the only one it has
    val getAudioTrack = audioSinkClass.addMethod(
        name = "patch_getAudioTrack",
        returnType = AUDIO_TRACK_TYPE,
        smali = """
            iget-object v0, p0, $outputField
            if-eqz v0, :none
            check-cast v0, ${output.type}
            iget-object v0, v0, $trackField
            return-object v0
            :none
            const/4 v0, 0x0
            return-object v0
        """
    )
    Fingerprint(definingClass = AUDIO_TAP_CLASS, name = "trackOf").method.addInstructions(
        0,
        """
            check-cast p0, ${audioSinkClass.type}
            invoke-virtual { p0 }, $getAudioTrack
            move-result-object p0
            return-object p0
        """
    )

    val parametersType = playbackParametersType
    val sinkParametersField = audioSinkClass.fields.single { it.type == parametersType }
    mutableClassDefBy(parametersType).apply {
        addPatchInterface(PARAMETERS_INTERFACE, "patch_getSpeed", playbackSpeedField)
        addPatchInterface(PARAMETERS_INTERFACE, "patch_getPitch", playbackPitchField)
    }

    // tap can refuse a buffer like a full sink does, the renderer offers it again later
    AudioSinkHandleBufferFingerprint.method.addInstructions(
        0,
        """
            iget-object v0, p0, $sinkParametersField
            invoke-static { p0, v0 }, $AUDIO_TAP_CLASS->onSinkParameters(Ljava/lang/Object;Ljava/lang/Object;)V
            invoke-static { p0, p1, p2, p3 }, $AUDIO_TAP_CLASS->writable(Ljava/lang/Object;Ljava/nio/ByteBuffer;J)Ljava/nio/ByteBuffer;
            move-result-object p1
            invoke-static { p0, p1, p2, p3 }, $AUDIO_TAP_CLASS->onHandleBuffer(Ljava/lang/Object;Ljava/nio/ByteBuffer;J)Z
            move-result v0
            if-eqz v0, :take
            const/4 v0, 0x0
            return v0
            :take
            nop
        """
    )

    AudioSinkStreamOffsetFingerprint.method.addInstruction(
        0,
        "invoke-static { p0, p1, p2 }, $AUDIO_TAP_CLASS->onSinkStreamOffset(Ljava/lang/Object;J)V"
    )

    AudioSinkConfigureFingerprint.let {
        val formatField = it.instructionMatches.first().fieldReference
        val encodingField = it.instructionMatches.last().fieldReference
        val configureTap = audioSinkClass.addMethod(
            name = "patch_tapConfigure",
            parameters = it.method.parameterTypes.map { type -> type.toString() },
            smali = """
                iget-object v0, p1, $formatField
                iget v1, v0, $encodingField
                invoke-static { p0, v0, v1 }, $AUDIO_TAP_CLASS->onSinkConfigure(Ljava/lang/Object;Ljava/lang/Object;I)V
                return-void
            """
        )
        it.method.addInstruction(0, "invoke-virtual { p0, p1 }, $configureTap")
    }

}
