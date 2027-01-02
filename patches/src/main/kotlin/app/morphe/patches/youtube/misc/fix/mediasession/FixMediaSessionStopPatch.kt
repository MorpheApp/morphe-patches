/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.mediasession

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findAllRegisterSourcesOrNull
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/FixMediaSessionStopPatch;"

private const val EXTENSION_BACKGROUND_PLAYBACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/FixMediaSessionStopPatch$BackgroundPlayback;"

private const val EXTENSION_MEDIA_SESSION_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/FixMediaSessionStopPatch$MediaSession;"

/**
 * Fixes https://github.com/MorpheApp/morphe-patches/issues/4762.
 *
 * All players share one media session and one background playback. A player that did not start
 * the session can stop them, for example the player of the comment replies panel when the panel is closed.
 * The media notification goes away, and the background player service is stopped. When the app goes
 * to the background, the service is started again from the background, and Android mutes the audio
 * of a service started from the background (seen on Android 17), while the video keeps playing.
 *
 * The player that starts the session is its owner, and a session stop or a background playback stop
 * from another player is ignored. 21.42+ has an A/B flag that does the same for the session stop only.
 *
 * Also fixes https://github.com/MorpheApp/morphe-patches/issues/5761: the background playback is prepared
 * again while the main activity pauses, before the app goes to the background.
 * It is not prepared for a video that plays inline in a feed, that has no active media session
 * (https://github.com/MorpheApp/morphe-patches/issues/6396).
 *
 * The app does not start the media session when the watch player takes over the playback of a feed video
 * that played inline (seen with a Mix): the playback keeps the inline parameters, that disable the session.
 * The session is started while the main activity pauses, if the watch player is playing a video.
 */
internal val fixMediaSessionStopPatch = patch {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        playerTypeHookPatch,
    )

    execute {
        val sessionClass = MediaSessionStartFingerprint.originalClassDef.type
        val startMethodName = MediaSessionStartFingerprint.originalMethod.name
        val playerClass = PlayerMediaSessionStartFingerprint.originalClassDef.type

        /**
         * Calls the extension method with the player that calls the method,
         * right before the player reads the object of the method from its field (the register
         * of the player can be reused for the object). Calls that are not made by a player are not changed.
         */
        fun hookPlayerCalls(
            definingClass: String,
            methodName: String,
            parameters: List<String>,
            extensionMethod: String
        ) {
            val call = methodCall(
                definingClass = definingClass,
                name = methodName,
                parameters = parameters,
                returnType = "V"
            )
            val playerField = fieldAccess(
                opcode = Opcode.IGET_OBJECT,
                definingClass = playerClass,
                type = definingClass
            )

            methodCallFingerprint(definingClass, methodName, parameters).matchAll().forEach { match ->
                match.method.apply {
                    // Several calls can use the object read once.
                    findInstructionIndicesReversedOrThrow(call).flatMap { callIndex ->
                        findAllRegisterSourcesOrNull(
                            callIndex, getInstruction(callIndex).registersUsed[0], playerField
                        ).orEmpty()
                    }.map { it.index }.distinct().sortedDescending().forEach { fieldIndex ->
                        val playerRegister = getInstruction<TwoRegisterInstruction>(fieldIndex).registerB

                        // The field read can be a jump target.
                        addInstructionsAtControlFlowLabel(
                            fieldIndex,
                            "invoke-static { v$playerRegister }, " +
                                "$EXTENSION_CLASS->$extensionMethod(Ljava/lang/Object;)V"
                        )
                    }
                }
            }
        }

        hookPlayerCalls(sessionClass, startMethodName, listOf(), "setMediaSessionOwner")

        MediaSessionStartFingerprint.let {
            // 21.42+ also keeps the owner in the session. The owner can be a player that played an earlier video,
            // and then the app ignores the session stop of the current player.
            val clearOwner = if (is_21_42_or_greater) {
                val ownerField = MediaSessionOwnerChangedFingerprint.instructionMatches.last().getFieldAccessed()
                """
                    const/4 v0, 0x0
                    iput-object v0, p0, $ownerField
                """
            } else {
                ""
            }
            val sessionField = it.instructionMatches[0].getFieldAccessed()
            val isActiveMethod = it.instructionMatches[1].getMethodCalled()

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_MEDIA_SESSION_INTERFACE,
                    "patch_start",
                    """
                        $clearOwner
                        invoke-virtual { p0 }, ${it.method}
                        return-void
                    """
                )
                addPatchInterface(
                    EXTENSION_MEDIA_SESSION_INTERFACE,
                    "patch_isActive",
                    """
                        iget-object v0, p0, $sessionField
                        if-eqz v0, :inactive
                        invoke-virtual { v0 }, $isActiveMethod
                        move-result v0
                        return v0
                        :inactive
                        const/4 v0, 0x0
                        return v0
                    """
                )
            }
        }

        MediaSessionConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0 }, $EXTENSION_CLASS->" +
                        "setMediaSession($EXTENSION_MEDIA_SESSION_INTERFACE)V"
            )
        }

        // Android 17 mutes the audio of an app in the background, unless a foreground service of the app
        // was moved to the foreground while the app was visible. The app moves the background player service
        // to the foreground after the main activity stops, so the audio of a video that keeps playing
        // in the background is muted after a few seconds (https://github.com/MorpheApp/morphe-patches/issues/5761).
        // When the video starts playing, the app prepares the background playback: it binds the service and moves it
        // to the foreground with the media notification, but only if the video can play in the background
        // at that moment. When the main activity pauses, the background playback is now prepared again,
        // and the service is moved to the foreground as when the app goes to the background,
        // while the activity is still visible.
        // If the app then goes to the background without continuing the video in the background,
        // the background playback is stopped.
        val transitionStateField = BackgroundPlaybackStopFingerprint.instructionMatches.first().getFieldAccessed()
        val transitionIdleState = backgroundPlaybackConstructorFingerprint(transitionStateField).let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0 }, $EXTENSION_CLASS->" +
                        "setBackgroundPlayback($EXTENSION_BACKGROUND_PLAYBACK_INTERFACE)V"
            )

            it.instructionMatches[1].getInstruction<NarrowLiteralInstruction>().narrowLiteral
        }

        BackgroundPlaybackStopFingerprint.classDef.apply {
            addPatchInterface(
                EXTENSION_BACKGROUND_PLAYBACK_INTERFACE,
                "patch_stop",
                BackgroundPlaybackStopFingerprint.method
            )
            addPatchInterface(
                EXTENSION_BACKGROUND_PLAYBACK_INTERFACE,
                "patch_prepare",
                BackgroundPlaybackPrepareFingerprint.method
            )
            addPatchInterface(
                EXTENSION_BACKGROUND_PLAYBACK_INTERFACE,
                "patch_moveToForeground",
                BackgroundPlaybackToForegroundFingerprint.method
            )
            addPatchInterface(
                EXTENSION_BACKGROUND_PLAYBACK_INTERFACE,
                "patch_isPlaying",
                BackgroundPlaybackToForegroundFingerprint.instructionMatches[1].getFieldAccessed()
            )
            addPatchInterface(
                EXTENSION_BACKGROUND_PLAYBACK_INTERFACE,
                "patch_setPlaying",
                """
                    iput-boolean p1, p0, ${BackgroundPlaybackToForegroundFingerprint.instructionMatches[1].getFieldAccessed()}
                    return-void
                """
            )
            addPatchInterface(
                EXTENSION_BACKGROUND_PLAYBACK_INTERFACE,
                "patch_isIdle",
                """
                    iget v0, p0, $transitionStateField
                    const/4 v1, $transitionIdleState
                    if-ne v0, v1, :not_idle
                    const/4 v0, 0x1
                    return v0
                    :not_idle
                    const/4 v0, 0x0
                    return v0
                """
            )
        }

        BackgroundPlaybackToForegroundFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[4].index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->isAppInBackground(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        MainActivityOnPauseFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityPaused(Landroid/app/Activity;)V"
        )

        MainActivityOnResumeFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_CLASS->onMainActivityResumed()V"
        )

        BackgroundPlaybackPrepareFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->isBackgroundPlaybackPrepareAllowed()Z
                move-result v0
                if-nez v0, :prepare
                return-void
                :prepare
                nop
            """
        )

        MainActivityOnStopFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { }, $EXTENSION_CLASS->onMainActivityStopped()V"
                )
            }
        }

        BackgroundPlaybackStopFingerprint.let {
            hookPlayerCalls(
                it.originalClassDef.type,
                it.originalMethod.name,
                listOf(),
                "setBackgroundPlaybackStoppingPlayer"
            )

            it.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->isBackgroundPlaybackStopAllowed()Z
                    move-result v0
                    if-nez v0, :stop
                    return-void
                    :stop
                    nop
                """
            )
        }

        if (is_21_42_or_greater) {
            MediaSessionOwnerFeatureFlagFingerprint.method.insertLiteralOverride(
                MEDIA_SESSION_OWNER_FEATURE_FLAG,
                true
            )
            return@execute
        }

        hookPlayerCalls(
            sessionClass,
            MediaSessionStopFingerprint.originalMethod.name,
            listOf("Z"),
            "setMediaSessionStoppingPlayer"
        )

        MediaSessionStopFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->isMediaSessionStopAllowed(Z)Z
                move-result v0
                if-nez v0, :stop
                return-void
                :stop
                nop
            """
        )
    }
}
