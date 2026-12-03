/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.audio.loudness

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.crossfade.ExoPlayerImplFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_20_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.effects.addPlayerMenuItem
import app.morphe.patches.shared.misc.audio.drc.VolumeNormalizationConfigFingerprint
import app.morphe.patches.shared.misc.audio.drc.VolumeNormalizationConfigLegacyFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION = "Lapp/morphe/extension/music/patches/SmartLoudnessPatch;"
private const val PLAYER_ACCESS = $$"Lapp/morphe/extension/music/patches/SmartLoudnessPatch$PlayerAccess;"
private const val RENDERER_ACCESS = $$"Lapp/morphe/extension/music/patches/SmartLoudnessPatch$RendererAccess;"
private const val SINK_DELEGATE = $$"Lapp/morphe/extension/music/patches/SmartLoudnessPatch$SinkDelegate;"
private const val OPUS_RENDERER = "Landroidx/media3/decoder/opus/LibopusAudioRenderer;"
private const val MENU = "Lapp/morphe/extension/music/patches/SmartLoudnessMenuPatch;"
private const val EXO_PLAYER = "Landroidx/media3/exoplayer/ExoPlayer;"
private const val AUDIO_TRACK = "Landroid/media/AudioTrack;"

private object VolumeStatsFields : Fingerprint(
    name = "toString",
    filters = listOf(
        string("VolumeStats(normalizationMode="),
        fieldAccess(type = "I", opcode = Opcode.IGET, location = MatchAfterWithin(4)),
        string(", loudnessForNormalization="),
        fieldAccess(type = "Ljava/lang/Float;", opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3)),
        string(", absoluteNormalizationGain="),
        fieldAccess(type = "Ljava/lang/Float;", opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3)),
        string(", finalVolume="),
        fieldAccess(type = "F", opcode = Opcode.IGET, location = MatchAfterWithin(3)),
    ),
)

// The float read is shared by the legacy inlined normalization and the newer method call.
// Match before the conditional setVolume, which the player skips when the normalized volume is unchanged.
private val nativeVolumeFilters = listOf(
    fieldAccess(reference = { VolumeStatsFields.instructionMatches[7].fieldReference }, opcode = Opcode.IGET),
    fieldAccess(type = EXO_PLAYER, opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(8)),
    methodCall(definingClass = EXO_PLAYER, parameters = listOf("F"), returnType = "V",
        location = MatchAfterImmediately()),
)

private object ApplyNativeVolume : Fingerprint(
    parameters = listOf("F"),
    returnType = "V",
    filters = listOf(
        methodCall(reference = { VolumeNormalizationConfigFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    ) + nativeVolumeFilters,
)

private object ApplyLegacyNativeVolume : Fingerprint(
    classFingerprint = VolumeNormalizationConfigLegacyFingerprint,
    parameters = listOf("F"),
    returnType = "V",
    filters = nativeVolumeFilters,
)

private object PrimaryRenderers : Fingerprint(
    classFingerprint = ExoPlayerImplFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(
            parameters = listOf("Landroid/os/Handler;", "L", "L", "L", "L"),
            returnType = "[L",
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
    ),
)

private object MediaCodecAudioRenderer : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(string("MediaCodecAudioRenderer"), opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())),
)

private object SmartLoudnessAudioSink : Fingerprint(
    parameters = listOf("Ljava/nio/ByteBuffer;", "J", "I"),
    returnType = "Z",
    filters = listOf(
        methodCall(smali = "$AUDIO_TRACK->getAudioSessionId()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    ),
)

private object RendererSink : Fingerprint(
    classFingerprint = MediaCodecAudioRenderer,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { SmartLoudnessAudioSink.originalClassDef.interfaces.single() },
            opcode = Opcode.IPUT_OBJECT,
        ),
    ),
)

private object OpusRenderer : Fingerprint(
    name = "<init>",
    parameters = listOf("Landroid/os/Handler;", "L", "L"),
    custom = { _, owner -> owner.type == OPUS_RENDERER },
)

private object DecoderAudioSink : Fingerprint(
    name = "<init>",
    custom = { _, owner -> owner.type == OpusRenderer.originalClassDef.superclass },
    filters = listOf(fieldAccess(
        definingClass = "this",
        type = { SmartLoudnessAudioSink.originalClassDef.interfaces.single() },
        opcode = Opcode.IPUT_OBJECT,
    )),
)

private object DelegatingAudioSink : Fingerprint(
    parameters = listOf("Ljava/nio/ByteBuffer;", "J", "I"),
    returnType = "Z",
    custom = { _, owner -> owner.interfaces.contains(SmartLoudnessAudioSink.originalClassDef.interfaces.single()) },
    filters = listOf(
        fieldAccess(definingClass = "this", type = { SmartLoudnessAudioSink.originalClassDef.interfaces.single() },
            opcode = Opcode.IGET_OBJECT),
        methodCall(parameters = listOf("Ljava/nio/ByteBuffer;", "J", "I"), returnType = "Z",
            opcode = Opcode.INVOKE_INTERFACE, location = MatchAfterImmediately()),
    ),
)

/** The actual AudioTrack write is the same native operation Sonos wraps. */
private object WriteAudioTrackVolume : Fingerprint(
    classFingerprint = SmartLoudnessAudioSink,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT),
        fieldAccess(definingClass = "this", type = "F", opcode = Opcode.IGET, location = MatchAfterImmediately()),
        fieldAccess(type = AUDIO_TRACK, opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3)),
        anyInstruction(
            methodCall(smali = "$AUDIO_TRACK->setVolume(F)I"),
            methodCall(smali = "Lapp/morphe/extension/music/patches/sonos/SonosCastPatch;->setVolume(${AUDIO_TRACK}F)I"),
            location = MatchAfterImmediately(),
        ),
    ),
)

private object StartAudioTrack : Fingerprint(
    classFingerprint = SmartLoudnessAudioSink,
    filters = listOf(methodCall(smali = "$AUDIO_TRACK->play()V")),
)

private object StopAudioTrack : Fingerprint(
    classFingerprint = SmartLoudnessAudioSink,
    filters = listOf(methodCall(smali = "$AUDIO_TRACK->stop()V")),
)

private object ReleaseAudioTrack : Fingerprint(
    filters = listOf(methodCall(smali = "$AUDIO_TRACK->release()V")),
)

@Suppress("unused")
val smartLoudnessPatch = patch(
    name = "Smart Loudness Control",
    description = "Adds a live loudness target and limited quiet-track gain, including during Crossfade.",
    default = false,
) {
    dependsOn(sharedExtensionPatch, settingsPatch, fixProtoLibraryPatch, versionCheckPatch)
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(SwitchPreference("morphe_music_smart_loudness", summary = true))
        addPlayerMenuItem(MENU, "SmartLoudness", "getMenuItem", "appendMenuItem")

        PrimaryRenderers.classDef.addPatchInterface(
            PLAYER_ACCESS, "patch_getLoudnessRenderers", PrimaryRenderers.instructionMatches[2].fieldReference,
        )
        RendererSink.classDef.addPatchInterface(
            RENDERER_ACCESS, "patch_getLoudnessSink", RendererSink.instructionMatches.first().fieldReference,
        )

        if (OpusRenderer.matchOrNull() != null) {
            DecoderAudioSink.classDef.addPatchInterface(
                RENDERER_ACCESS, "patch_getLoudnessSink", DecoderAudioSink.instructionMatches.first().fieldReference,
            )
        }
        DelegatingAudioSink.matchOrNull()?.let {
            DelegatingAudioSink.classDef.addPatchInterface(
                SINK_DELEGATE, "patch_getLoudnessDelegate", it.instructionMatches.first().fieldReference,
            )
        }

        val statsFields = VolumeStatsFields.instructionMatches
        val mode = statsFields[1].fieldReference
        val loudness = statsFields[3].fieldReference
        val gain = statsFields[5].fieldReference
        val report = VolumeStatsFields.classDef.addMethod(
            name = "patch_reportSmartLoudness",
            parameters = listOf("Ljava/lang/Object;"),
            smali = """
                iget-object v0, p0, $loudness
                iget-object v1, p0, $gain
                iget v2, p0, $mode
                invoke-static { p1, v0, v1, v2 }, $EXTENSION->onNormalization(Ljava/lang/Object;Ljava/lang/Float;Ljava/lang/Float;I)V
                return-void
            """,
        )

        val normalization = if (is_9_20_or_greater) ApplyNativeVolume else ApplyLegacyNativeVolume
        val volumeRead = normalization.instructionMatches[if (is_9_20_or_greater) 2 else 0]
        val playerRead = normalization.instructionMatches[if (is_9_20_or_greater) 3 else 1]
        val player = playerRead.fieldReference
        val statsType = VolumeStatsFields.originalClassDef.type
        val coordinatorReport = normalization.classDef.addMethod(
            name = "patch_reportSmartLoudness",
            parameters = listOf(statsType),
            smali = """
                iget-object v0, p0, $player
                invoke-virtual { p1, v0 }, $report
                return-void
            """,
        )
        val ownerRegister = playerRead.getInstruction<TwoRegisterInstruction>().registerB
        val statsRegister = volumeRead.getInstruction<TwoRegisterInstruction>().registerB
        normalization.method.addInstructionsAtControlFlowLabel(
            volumeRead.index,
            "invoke-virtual { v$ownerRegister, v$statsRegister }, $coordinatorReport",
        )

        val (holderMatch, volumeMatch, trackMatch) = WriteAudioTrackVolume.instructionMatches
        val holder = holderMatch.fieldReference
        val volume = volumeMatch.fieldReference
        val track = trackMatch.fieldReference
        val trackHolder = track.definingClass
        val apply = WriteAudioTrackVolume.classDef.addMethod(
            name = "patch_setSmartLoudnessVolume",
            returnType = "Z",
            smali = """
                iget-object v0, p0, $holder
                instance-of v1, v0, $trackHolder
                if-eqz v1, :stock
                check-cast v0, $trackHolder
                iget-object v0, v0, $track
                if-eqz v0, :stock
                iget v1, p0, $volume
                invoke-static { p0, v0, v1 }, $EXTENSION->setVolume(Ljava/lang/Object;${AUDIO_TRACK}F)Z
                move-result v0
                return v0
                :stock
                const/4 v0, 0x0
                return v0
            """,
        )
        val sink = holderMatch.getInstruction<TwoRegisterInstruction>().registerB
        val temp = holderMatch.getInstruction<TwoRegisterInstruction>().registerA
        WriteAudioTrackVolume.method.addInstructionsAtControlFlowLabel(
            holderMatch.index,
            """
                invoke-virtual { v$sink }, $apply
                move-result v$temp
                if-eqz v$temp, :stock
                return-void
                :stock
                nop
            """,
        )

        mapOf(
            StartAudioTrack to "startAudioTrack",
            StopAudioTrack to "stopAudioTrack",
            ReleaseAudioTrack to "releaseAudioTrack",
        ).forEach { (fingerprint, hook) ->
            fingerprint.matchAll().forEach { match ->
                val call = match.instructionMatches.single()
                val register = call.instruction.registersUsed.single()
                match.method.replaceInstruction(
                    call.index,
                    "invoke-static/range { v$register .. v$register }, $EXTENSION->$hook($AUDIO_TRACK)V",
                )
            }
        }
    }
}
