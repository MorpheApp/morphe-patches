/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1963
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.remember.shufflestate

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/RememberShuffleStatePatch;"
private const val EXTENSION_SHUFFLE_CONTROLLER =
    $$"Lapp/morphe/extension/music/patches/RememberShuffleStatePatch$ShuffleController;"

val rememberShuffleStatePatch = patch(
    name = "Remember shuffle state",
    description = "Adds an option to remember the shuffle state when playing a new track or playlist."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        musicVideoInformationPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_remember_shuffle_state")
        )

        ShuffleOnClickFingerprint.let {
            val stateMatch = it.instructionMatches[1]
            val stateRegister = stateMatch.getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstruction(
                stateMatch.index + 1,
                "invoke-static { v$stateRegister }, $EXTENSION_CLASS->saveShuffleState(Ljava/lang/Enum;)V"
            )
        }

        ShuffleControllerSetStateFingerprint.let {
            val queueManagerField = it.instructionMatches[0].fieldReference
            val queueTracksMethod = it.instructionMatches[1].methodReference
            val shuffleAllField = ShuffleEnumFingerprint.instructionMatches[2].fieldReference
            val getShuffleStateMethod = ShuffleOnClickFingerprint.instructionMatches.first().methodReference

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_SHUFFLE_CONTROLLER,
                    "patch_getShuffleOrdinal",
                    """
                        invoke-virtual { p0 }, $getShuffleStateMethod
                        move-result-object v0
                        if-eqz v0, :unavailable
                        invoke-virtual { v0 }, Ljava/lang/Enum;->ordinal()I
                        move-result v0
                        return v0
                        :unavailable
                        const/4 v0, -0x1
                        return v0
                    """
                )

                addPatchInterface(
                    EXTENSION_SHUFFLE_CONTROLLER,
                    "patch_getQueueSize",
                    """
                        iget-object v0, p0, $queueManagerField
                        check-cast v0, ${queueTracksMethod.definingClass}
                        const/4 v1, 0x0
                        invoke-virtual { v0, v1 }, $queueTracksMethod
                        move-result-object v0
                        invoke-interface { v0 }, ${queueTracksMethod.returnType}->size()I
                        move-result v0
                        return v0
                    """
                )

                // Sets the state even if it is already on, as the state can be on while the
                // tracks are not shuffled.
                addPatchInterface(
                    EXTENSION_SHUFFLE_CONTROLLER,
                    "patch_shuffleTracks",
                    """
                        sget-object v0, $shuffleAllField
                        invoke-virtual { p0, v0 }, ${it.originalMethod}
                        return-void
                    """
                )
            }
        }

        ShuffleControllerConstructorFingerprint.let {
            // The constructor reuses the p0 register, so the controller is taken from the field write.
            val fieldMatch = it.instructionMatches.first()
            val controllerRegister = fieldMatch.getInstruction<TwoRegisterInstruction>().registerB

            it.method.addInstruction(
                fieldMatch.index + 1,
                "invoke-static { v$controllerRegister }, $EXTENSION_CLASS->setShuffleController($EXTENSION_SHUFFLE_CONTROLLER)V"
            )
        }

        // Adding to or removing from a shuffled queue makes the app turn shuffle off and keep
        // the current order. Shuffle is applied again only once the app holds another queue:
        // a new playback replaces or clears the contents of the queue, or it swaps in a
        // different queue.
        SetQueueFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index + 1,
                "invoke-static { }, $EXTENSION_CLASS->onQueueReplaced()V"
            )
        }

        ReplaceQueueContentsFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index,
                "invoke-static { }, $EXTENSION_CLASS->onQueueReplaced()V"
            )
        }

        ClearQueueFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index,
                "invoke-static { }, $EXTENSION_CLASS->onQueueCleared()V"
            )
        }

        musicVideoIdHook("$EXTENSION_CLASS->applySavedShuffleState(Ljava/lang/String;)V")
    }
}
