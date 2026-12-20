/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5712
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.automaticmix

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/NoAutomaticMixPatch;"
private const val EXTENSION_PLAYBACK_START = $$"Lapp/morphe/extension/music/patches/NoAutomaticMixPatch$PlaybackStart;"
private const val EXTENSION_PARSED_SONGS = $$"Lapp/morphe/extension/music/patches/NoAutomaticMixPatch$ParsedSongs;"
private const val EXTENSION_QUEUE = $$"Lapp/morphe/extension/music/patches/NoAutomaticMixPatch$Queue;"

@Suppress("unused")
val noAutomaticMixPatch = patch(
    name = "No automatic mix",
    description = "Adds an option to play a single song without filling the queue with a mix. " +
            "The mix becomes autoplay songs instead, so the autoplay setting decides whether it plays.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER_PLAYBACK.addPreferences(
            SwitchPreference("morphe_music_no_automatic_mix", summary = true)
        )

        // region The playback start that each watch reply answers.

        PlaybackStartDescriptorToStringFingerprint.let {
            val videoIdMethod = it.instructionMatches[1].methodReference
            val playlistIdMethod = it.instructionMatches[2].methodReference

            it.classDef.apply {
                addPatchInterface(EXTENSION_PLAYBACK_START, "patch_getVideoId", videoIdMethod)
                addPatchInterface(EXTENSION_PLAYBACK_START, "patch_getPlaylistId", playlistIdMethod)
            }
        }

        WatchReplyEventConstructorFingerprint.method.addInstructions(
            0,
            "invoke-static { p1, p2 }, $EXTENSION_CLASS->onWatchReply(${EXTENSION_PLAYBACK_START}Ljava/lang/Object;)V"
        )

        // endregion

        // region The queue.

        val loadMatches = QueueLoadFingerprint.instructionMatches
        val songsField = loadMatches[0].fieldReference

        mutableClassDefBy(songsField.definingClass).apply {
            addPatchInterface(EXTENSION_PARSED_SONGS, "patch_getSongs", songsField)
            addPatchInterface(EXTENSION_PARSED_SONGS, "patch_getCurrentIndex", loadMatches[2].fieldReference)
        }

        val replyMatches = QueueWatchReplyFingerprint.instructionMatches

        QueueLoadFingerprint.classDef.apply {
            addPatchInterface(EXTENSION_QUEUE, "patch_getLaneSize", loadMatches[4].methodReference)
            addPatchInterface(EXTENSION_QUEUE, "patch_removeFromLane", loadMatches[5].methodReference)
            addPatchInterface(EXTENSION_QUEUE, "patch_addToLane", loadMatches[6].methodReference)
            addPatchInterface(
                EXTENSION_QUEUE,
                "patch_setAutoplayLaneHasMix",
                QueueRestoreFingerprint.instructionMatches[0].fieldReference
            )
            addPatchInterface(
                EXTENSION_QUEUE,
                "patch_setEndless",
                """
                    iget-object v0, p0, ${replyMatches[1].fieldReference}
                    invoke-static { p1 }, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;
                    move-result-object v1
                    invoke-virtual { v0, v1 }, ${replyMatches[2].methodReference}
                    return-void
                """
            )
        }

        QueueWatchReplyFingerprint.method.apply {
            val loadMatch = replyMatches[5]
            val (_, songListRegister, parsedSongsRegister) = loadMatch.instruction.registersUsed

            // Loading the reply clears the autoplay lane flag, so it is set again after loading.
            addInstructions(
                loadMatch.index + 1,
                "invoke-static { p0 }, $EXTENSION_CLASS->onWatchReplyLoaded($EXTENSION_QUEUE)V"
            )

            addInstructions(
                loadMatch.index,
                "invoke-static { p0, v$songListRegister, v$parsedSongsRegister }, $EXTENSION_CLASS->" +
                        "moveMixToAutoplay(${EXTENSION_QUEUE}Lcom/google/protobuf/MessageLite;$EXTENSION_PARSED_SONGS)V"
            )

            // The reply register is reused before the songs are loaded.
            addInstructions(
                0,
                "invoke-static { p1 }, $EXTENSION_CLASS->onWatchReplyLoading(Ljava/lang/Object;)V"
            )
        }

        // endregion
    }
}
