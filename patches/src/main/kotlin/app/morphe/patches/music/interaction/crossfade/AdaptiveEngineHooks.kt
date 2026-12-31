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
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.MdxMediaRouteButtonPerformClickFingerprint
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

internal const val EXTENSION_PACKAGE = "Lapp/morphe/extension/music/patches/crossfade"
internal const val ADAPTIVE_CLASS = "Lapp/morphe/extension/music/patches/AdaptiveCrossfadePatch;"
private const val ADAPTIVE_PLAYER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/AdaptiveCrossfadePatch$ExoPlayerAccess;"
private const val PLAYER_PAUSE_CLASS = "Lapp/morphe/extension/music/patches/PlayerPause;"

// engine behind adapt to each song, hooks the same places as the two player engine with its own class
// the one not chosen returns right away, runs after that engine's hooks and uses its player access
internal fun hookAdaptiveEngine() {

    StopVideoFingerprint.method.addInstruction(
        0,
        "invoke-static { p0, p1 }, $ADAPTIVE_CLASS->onBeforeStopVideo(Ljava/lang/Object;I)V"
    )

    // before the dismissal's stopVideo(5) so that stop isnt taken for a skip (#1671)
    HandleDismissWatchEventFingerprint.method.addInstruction(
        0,
        "invoke-static { }, $ADAPTIVE_CLASS->onQueueDismissed()V"
    )

    listOf(SignInEventFingerprint, SignOutEventFingerprint)
        .flatMap { it.matchAll() }
        .map { it.originalMethod.parameterTypes.single().toString() }
        .distinct()
        .flatMap { Fingerprint(definingClass = it, name = "<init>").matchAll() }
        .forEach {
            it.method.addInstructionsBeforeReturns("invoke-static { }, $ADAPTIVE_CLASS->onAccountChange()V")
        }

    PlayNextInQueueFingerprint.method.addInstruction(
        0,
        "invoke-static { }, $ADAPTIVE_CLASS->onBeforePlayNext()V"
    )

    PauseVideoFingerprint.method.addInstruction(
        0,
        "invoke-static { p0, p1 }, $ADAPTIVE_CLASS->onBeforePauseVideo(Ljava/lang/Object;I)V"
    )

    // player's own pause waits for the fade to end on its way to the playback thread
    SendPlayWhenReadyFingerprint.let {
        val send = it.instructionMatches.last()
        val message = send.getInstruction<FiveRegisterInstruction>().registerC
        it.method.replaceInstruction(
            send.index,
            "invoke-static { p0, v$message }, $PLAYER_PAUSE_CLASS->sendPlayWhenReady(Ljava/lang/Object;Ljava/lang/Object;)V"
        )
        it.method.addInstruction(send.index, "iget-object v$message, v$message, $systemMessageField")
    }

    PlayVideoFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, $ADAPTIVE_CLASS->onPlayVideo(Ljava/lang/Object;)V"
    )

    LoadVideoFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, $ADAPTIVE_CLASS->onBeforeLoadVideo(Ljava/lang/Object;)V"
    )

    PlaybackServicePauseFingerprint.let {
        val check = it.instructionMatches[1]
        it.method.addInstruction(
            check.index + 1,
            "invoke-static { v${check.instruction.registersUsed.single()}, p2 }, $ADAPTIVE_CLASS->onServicePause(ZI)V"
        )
    }
    PlaybackServicePlayFingerprint.let {
        val check = it.instructionMatches[1]
        it.method.addInstruction(
            check.index + 1,
            "invoke-static { v${check.instruction.registersUsed.single()} }, $ADAPTIVE_CLASS->onServicePlay(Z)V"
        )
    }

    LoopStateAdapterFingerprint.method.addInstruction(
        0,
        "invoke-static { p1 }, $ADAPTIVE_CLASS->onLoopStateChanged(Ljava/lang/Object;)V"
    )

    // end of song sleep timer waits for the song to end naturally, which a crossfade never lets happen (#2017)
    SleepTimerStateSetterFingerprint.method.addInstruction(
        0,
        "invoke-static { p1 }, $ADAPTIVE_CLASS->onSleepTimerStateChanged(Ljava/lang/Object;)V"
    )

    MdxMediaRouteButtonPerformClickFingerprint.method.addInstructions(
        0,
        """
            invoke-static { p0 }, $ADAPTIVE_CLASS->onCastButtonClick(Landroid/view/View;)Z
            move-result v0
            if-eqz v0, :continue
            return v0
            :continue
            nop
        """
    )

    mapOf(
        MusicActivityOnStopFingerprint to "onActivityStop",
        MusicActivityOnStartFingerprint to "onActivityStart",
    ).forEach { (fingerprint, extensionMethod) ->
        fingerprint.method.addInstruction(0, "invoke-static { }, $ADAPTIVE_CLASS->$extensionMethod()V")
    }

    val parametersType = playbackParametersType
    val getPlaybackParameters = Fingerprint(
        classFingerprint = ExoPlayerImplFingerprint,
        returnType = parametersType,
        parameters = listOf()
    ).originalMethod
    mapOf(
        "patch_getPlaybackSpeed" to playbackSpeedField,
        "patch_getPlaybackPitch" to playbackPitchField
    ).forEach { (bridgeName, field) ->
        ExoPlayerImplFingerprint.classDef.addPatchInterface(
            ADAPTIVE_PLAYER_INTERFACE,
            bridgeName,
            """
                invoke-virtual { p0 }, $getPlaybackParameters
                move-result-object v0
                iget v0, v0, $field
                return v0
            """
        )
    }

    hookAudioOutput()
    hookAppSonic()
    hookMediaCache()
    hookSongEnds()
    hookTransitionControls()
    hookPlayerOverlay()
    hookSeekBarMarks()
}
