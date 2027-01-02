/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.backgroundplayback

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.fix.bitmap.fixRecycledBitmapPatch
import app.morphe.patches.youtube.misc.fix.mediasession.MainActivityOnPauseFingerprint
import app.morphe.patches.youtube.misc.fix.mediasession.MainActivityOnResumeFingerprint
import app.morphe.patches.youtube.misc.fix.mediasession.MainActivityOnStartFingerprint
import app.morphe.patches.youtube.misc.fix.mediasession.MainActivityOnStopFingerprint
import app.morphe.patches.youtube.misc.fix.mediasession.fixMediaSessionStopPatch
import app.morphe.patches.youtube.misc.playercontrols.disableNewPlayerControlsFeatureFlag
import app.morphe.patches.youtube.misc.playertype.ReelWatchFragmentOnResumeFingerprint
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_49_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_21_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_36_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.BackgroundPlaybackManagerShortsFingerprint
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.onCreateHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/BackgroundPlaybackPatch;"

private const val EXTENSION_BACKGROUND_PLAYBACK_SETTING_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/BackgroundPlaybackPatch$BackgroundPlaybackSetting;"

private const val EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/BackgroundPlaybackPatch$ReelWatchFragment;"

val backgroundPlaybackPatch = patch(
    name = "Remove background playback restrictions",
    description = "Removes restrictions on background playback, including playing kids videos in the background.",
) {
    dependsOn(
        sharedExtensionPatch,
        playerTypeHookPatch,
        videoInformationPatch,
        settingsPatch,
        versionCheckPatch,
        fixMediaSessionStopPatch,
        fixRecycledBitmapPatch,
        mediaSessionHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.SHORTS.addPreferences(
            SwitchPreference("morphe_shorts_disable_background_playback")
        )

        PreferenceScreen.PLAYER_BACKGROUND.addPreferences(
            SwitchPreference("morphe_remove_background_playback_restrictions"),
            SwitchPreference("morphe_media_notification_only_in_background", summary = true),
            ListPreference("morphe_auto_pause_on_screen_lock")
        )

        onCreateHook(EXTENSION_CLASS, "initialize")

        fun MutableMethod.addIsPatchEnabledHook() {
            val returnInstruction = if (returnType == "Z") "return v0" else "return-void"

            addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->isPatchEnabled()Z
                    move-result v0
                    if-eqz v0, :disabled
                    $returnInstruction
                    :disabled
                    nop
                """
            )
        }

        fun Fingerprint.addFeatureFlagOverride(extensionMethodName: String) {
            matchAll().forEach { match ->
                match.method.insertLiteralOverride(
                    match.instructionMatches.first().index,
                    "$EXTENSION_CLASS->$extensionMethodName(Z)Z"
                )
            }
        }

        arrayOf(
            BackgroundPlaybackManagerFingerprint to "isBackgroundPlaybackAllowed",
            BackgroundPlaybackManagerShortsFingerprint to "isBackgroundShortsPlaybackAllowed",
        ).forEach { (fingerprint, extensionMethodName) ->
            fingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->$extensionMethodName(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // Enable background playback option in YouTube settings.
        val backgroundPlaybackAllowedMatch = if (is_21_23_or_greater) {
            BackgroundPlaybackSettingsFingerprint.instructionMatches.first()
        } else {
            BackgroundPlaybackSettingsLegacyFingerprint.instructionMatches[1]
        }
        backgroundPlaybackAllowedMatch.getMethodCalled().addIsPatchEnabledHook()

        // Prevents playback from resuming if it was interrupted from the notification
        // and the app was subsequently brought to the foreground.
        if (is_21_15_or_greater) {
            // The same flag resumes the video when a Short opened over it is closed, so it is only
            // overridden where the main activity goes to the background and returns to the foreground
            // (https://github.com/MorpheApp/morphe-patches/issues/2506).
            //
            // If the background playback setting of YouTube does not allow background playback,
            // the app pauses the video when it goes to the background, and the flag keeps the value
            // of the account so the video resumes when the app returns to the foreground
            // (https://github.com/MorpheApp/morphe-patches/issues/4639).
            // The extension reads the setting with a method added to the setting class.
            BackgroundPlaybackSettingConstructorFingerprint.let {
                // After the super constructor call, before the register of 'this' can be reused.
                it.method.addInstruction(
                    it.instructionMatches.first().index + 1,
                    "invoke-static { p0 }, $EXTENSION_CLASS->" +
                            "setBackgroundPlaybackSetting($EXTENSION_BACKGROUND_PLAYBACK_SETTING_INTERFACE)V"
                )
            }

            BackgroundPlaybackSettingFingerprint.classDef.apply {
                addPatchInterface(
                    EXTENSION_BACKGROUND_PLAYBACK_SETTING_INTERFACE,
                    "patch_isBackgroundPlaybackAllowed",
                    BackgroundPlaybackSettingFingerprint.method
                )
            }

            val override = "$EXTENSION_CLASS->isAutomaticForegroundPlaybackAllowed(Z)Z"

            if (is_21_51_or_greater) {
                // The flag is gone and its code always runs. The same places are overridden
                // where the code uses if the video was playing, or if a video is loaded.
                SavePlayingWhenBackgroundedFingerprint.let {
                    it.method.apply {
                        val index = it.instructionMatches.first().index
                        val register = getInstruction<TwoRegisterInstruction>(index).registerA

                        addInstructions(
                            index + 1,
                            """
                                invoke-static { v$register }, $override
                                move-result v$register
                            """
                        )
                    }
                }

                KeepPlayingWhenBackgroundedFingerprint.let {
                    it.method.apply {
                        val index = it.instructionMatches.first().index

                        addInstructions(
                            index,
                            """
                                const/4 t0, 0x1
                                invoke-static { t0 }, $override
                                move-result t0
                                if-eqz t0, :ignore_playing
                            """,
                            ExternalLabel("ignore_playing", getInstruction(index + 1))
                        )
                    }
                }

                ResumePlayingWhenForegroundedFingerprint.let {
                    it.method.apply {
                        val index = it.instructionMatches[2].index
                        val register = getInstruction<OneRegisterInstruction>(index).registerA

                        addInstructionsAtControlFlowLabel(
                            index,
                            """
                                invoke-static { v$register }, $override
                                move-result v$register
                            """
                        )
                    }
                }

                RestorePlayingWhenBackgroundedFingerprint.let {
                    it.method.apply {
                        val index = it.instructionMatches[2].index
                        val register = getInstruction<OneRegisterInstruction>(index).registerA

                        addInstructions(
                            index + 1,
                            """
                                invoke-static { v$register }, $override
                                move-result v$register
                            """
                        )
                    }
                }
            } else if (is_21_30_or_greater) {
                PlayingWhenBackgroundedFingerprint.matchAllClasses().forEach { classDef ->
                    AutomaticForegroundPlaybackResumeFeatureFlagFingerprint.matchAll(classDef).forEach { match ->
                        match.method.insertLiteralOverride(match.instructionMatches.first().index, override)
                    }
                }
            } else {
                // 21.29 and older read the flag with a single accessor method.
                PlayingWhenBackgroundedFingerprint.matchAllClasses().forEach { classDef ->
                    automaticForegroundPlaybackResumeFlagAccessorCallFingerprint(classDef.type)
                        .matchAllMethodIndicesForEach { index ->
                            val register = getInstruction<OneRegisterInstruction>(index + 1).registerA

                            addInstructions(
                                index + 2,
                                """
                                    invoke-static { v$register }, $override
                                    move-result v$register
                                """
                            )
                        }
                }
            }

            // The media library reloads the video to recover from a playback error, such as the decoder
            // that fails to start again after the screen is unlocked, and the reload always starts playback,
            // even if the video was paused (https://github.com/MorpheApp/morphe-patches/issues/6154).
            // The extension keeps the video paused under the same condition as the flag above.
            val loadMethod = PlayerLoadVideoFingerprint.originalMethod
            val recoveryMethod = PlaybackRecoveryFingerprint.originalMethod

            PlaybackRecoveryReloadFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow {
                    getReference<MethodReference>() == recoveryMethod
                }.forEach { recoveryIndex ->
                    // The reload, with the same method as the player.
                    val reloadIndex = indexOfFirstInstructionOrThrow(recoveryIndex) {
                        opcode == Opcode.INVOKE_INTERFACE && getReference<MethodReference>()?.let {
                            MethodUtil.methodSignaturesMatch(it, loadMethod)
                        } == true
                    }
                    val requestRegister = getInstruction<FiveRegisterInstruction>(reloadIndex).registerD

                    addInstructionsAtControlFlowLabel(
                        reloadIndex,
                        "invoke-static { v$requestRegister }, $EXTENSION_CLASS->" +
                                "setPlaybackRecoveryRequest(Ljava/lang/Object;)V"
                    )
                }
            }

            PlayerLoadVideoFingerprint.let {
                it.method.apply {
                    val playWhenReadyField = PlayerSetPlayWhenReadyFingerprint.instructionMatches.first().fieldReference
                    val resumeAfterSeekField = PlayerSetPlayWhenReadyFingerprint.instructionMatches[4].fieldReference
                    val index = it.instructionMatches[1].index
                    val playWhenReadyInstruction = getInstruction<TwoRegisterInstruction>(index)
                    val playWhenReadyRegister = playWhenReadyInstruction.registerA
                    val stateRegister = playWhenReadyInstruction.registerB
                    val playerRegister = getInstruction<FiveRegisterInstruction>(index + 1).registerC

                    // Before the load request overwrites the state of the previous load.
                    addInstructions(
                        index,
                        """
                            if-eqz v$playWhenReadyRegister, :no_playback_start
                            iget-boolean v$playWhenReadyRegister, v$stateRegister, $playWhenReadyField
                            if-nez v$playWhenReadyRegister, :was_playing
                            iget-boolean v$playWhenReadyRegister, v$stateRegister, $resumeAfterSeekField
                            :was_playing
                            invoke-static { v$playerRegister, v$playWhenReadyRegister }, $EXTENSION_CLASS->isPlaybackStartAllowed(Ljava/lang/Object;Z)Z
                            move-result v$playWhenReadyRegister
                            :no_playback_start
                            nop
                        """
                    )

                    addInstructions(
                        0,
                        "invoke-static { p0, p1 }, $EXTENSION_CLASS->" +
                                "setPlayerLoadRequest(Ljava/lang/Object;Ljava/lang/Object;)V"
                    )
                }
            }
        }

        // Prevents playback from pausing when the overlay video settings is invoked.
        if (is_20_49_or_greater) {
            AutomaticPlaybackPausedInFlyoutFeatureFlagFingerprint.addFeatureFlagOverride(
                "isAutomaticPlaybackPauseInFlyout"
            )
        }

        // Force allowing background play for videos labeled for kids.
        if (is_21_46_or_greater) {
            KidsBackgroundPlaybackPolicyControllerFingerprint
        } else {
            KidsBackgroundPlaybackPolicyControllerLegacyFingerprint
        }.method.addIsPatchEnabledHook()

        // Force allowing background play for Shorts.
        ShortsBackgroundPlaybackFeatureFlagFingerprint.addFeatureFlagOverride("enableFeatureFlag")

        // Keep playing Shorts when the app goes to the background and the screen is turned off.
        // The watch player asks to continue in the background when the app is closed, but the Shorts player
        // always pauses. The Short now goes to the background the same way as the video of the watch player.
        if (is_21_51_or_greater) {
            MainActivityOnStartFingerprint.method.addInstruction(
                0,
                "invoke-static { }, $EXTENSION_CLASS->onMainActivityStarted()V"
            )

            MainActivityOnResumeFingerprint.method.addInstruction(
                0,
                "invoke-static { }, $EXTENSION_CLASS->onMainActivityResumed()V"
            )

            MainActivityOnPauseFingerprint.method.addInstruction(
                0,
                "invoke-static { }, $EXTENSION_CLASS->onMainActivityPaused()V"
            )

            // Before the fragments of the activity stop. The fragment of the watch player uses the same player,
            // and also pauses it if the video cannot play in the background.
            MainActivityOnStopFingerprint.method.addInstruction(
                0,
                "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityStopped(Landroid/app/Activity;)V"
            )

            val (updaterSetImagesMethod, setImagesMethod) =
                MediaSessionImagesLoadedFingerprint.instructionMatches.map { it.methodReference }

            // Component of each player, that creates its objects when they are first used.
            fun interfaceHierarchy(type: String): List<ClassDef> = classDefByOrNull(type)?.let { classDef ->
                listOf(classDef) + classDef.interfaces.flatMap(::interfaceHierarchy)
            } ?: emptyList()

            fun Method.isGetterOf(type: String) = returnType == type && parameterTypes.isEmpty()

            val (playerComponentField, playerComponentMethods) =
                ReelWatchFragmentOnStopFingerprint.originalClassDef.fields.firstNotNullOf { field ->
                    if (!field.type.startsWith("L")) return@firstNotNullOf null
                    val classDef = classDefByOrNull(field.type)
                    if (classDef == null || !AccessFlags.INTERFACE.isSet(classDef.accessFlags)) {
                        return@firstNotNullOf null
                    }
                    val methods = interfaceHierarchy(field.type).flatMap { it.methods }
                    if (methods.any { it.isGetterOf(updaterSetImagesMethod.definingClass) }) field to methods else null
                }
            val getUpdaterMethod =
                playerComponentMethods.first { it.isGetterOf(updaterSetImagesMethod.definingClass) }
            val getInformationMethod =
                playerComponentMethods.first { it.isGetterOf(setImagesMethod.definingClass) }

            MediaSessionImagesLoadedFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->isMediaSessionImageOfShort()Z
                    move-result v0
                    if-eqz v0, :watch_player
                    return-void
                    :watch_player
                    nop
                """
            )

            fun hookFragment(fingerprint: Fingerprint, extensionMethodName: String) {
                fingerprint.method.addInstruction(
                    0,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                            "$extensionMethodName($EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE)V"
                )
            }

            ReelWatchFragmentOnStopFingerprint.let {
                val removeListenersMethod = it.instructionMatches[1].methodReference
                val pauseIndex = it.instructionMatches[2].index
                val playerType = it.instructionMatches[2].methodReference.definingClass
                val backgroundTransitionField =
                    PlayerMoveToBackgroundFingerprint.instructionMatches.first().getFieldAccessed()
                val isInBackgroundMethod = it.instructionMatches.last().getMethodCalled().run {
                    // The player is not detached from the activity if it is in the background.
                    getInstruction(
                        indexOfFirstInstructionOrThrow(
                            methodCall(definingClass = playerType, parameters = listOf(), returnType = "Z")
                        )
                    ).getReference<MethodReference>()
                }

                it.method.apply {
                    val playerField = getInstruction(
                        indexOfFirstInstructionReversedOrThrow(
                            pauseIndex,
                            fieldAccess(opcode = Opcode.IGET_OBJECT, type = playerType)
                        )
                    ).getReference<FieldReference>()

                    it.classDef.apply {
                        addPatchInterface(
                            EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                            "patch_moveToBackground",
                            """
                                iget-object v0, p0, $playerField
                                invoke-virtual { v0 }, ${PlayerMoveToBackgroundFingerprint.method}
                                invoke-virtual { v0 }, $isInBackgroundMethod
                                move-result v0
                                return v0
                            """
                        )
                        addPatchInterface(
                            EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                            "patch_createMediaSessionUpdater",
                            """
                                iget-object v0, p0, $playerComponentField
                                invoke-interface { v0 }, $getUpdaterMethod
                                return-void
                            """
                        )
                        addPatchInterface(
                            EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                            "patch_setMediaSessionTitle",
                            """
                                iget-object v0, p0, $playerComponentField
                                invoke-interface { v0 }, $getInformationMethod
                                move-result-object v0
                                invoke-virtual { v0, p1, p2 }, ${MediaSessionInformationSetTitleFingerprint.originalMethod}
                                return-void
                            """
                        )
                        addPatchInterface(
                            EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                            "patch_getBackgroundPlayback",
                            """
                                iget-object v0, p0, $playerField
                                iget-object v0, v0, $backgroundTransitionField
                                return-object v0
                            """
                        )
                        addPatchInterface(
                            EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                            "patch_removeListeners",
                            """
                                invoke-direct { p0 }, $removeListenersMethod
                                return-void
                            """
                        )
                        addPatchInterface(
                            EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                            "patch_updateRepeat",
                            ReelWatchFragmentUpdateRepeatFingerprint.method
                        )
                    }

                    addInstructions(
                        pauseIndex,
                        """
                            invoke-static { }, $EXTENSION_CLASS->isShortPlayingInBackground()Z
                            move-result t0
                            if-nez t0, :playing_in_background
                        """,
                        ExternalLabel("playing_in_background", getInstruction(pauseIndex + 1))
                    )

                    insertLiteralOverride(
                        it.instructionMatches.first().index,
                        "$EXTENSION_CLASS->isShortsListenersRemovalAllowed(Z)Z"
                    )
                }

                hookFragment(it, "onShortsPlayerStopped")
            }

            // The listeners that play the next Short are removed when the activity pauses, before it is known
            // if the Short continues in the background. They are now removed when the fragment stops or resumes.
            ReelWatchFragmentOnPauseFingerprint.let {
                it.method.apply {
                    fun overrideRegister(index: Int, insertIndex: Int, extensionMethodName: String) {
                        val register = getInstruction<TwoRegisterInstruction>(index).registerA

                        addInstructionsAtControlFlowLabel(
                            insertIndex,
                            """
                                invoke-static { v$register }, $EXTENSION_CLASS->$extensionMethodName(Z)Z
                                move-result v$register
                            """
                        )
                    }

                    val listenersRemovedIndex = it.instructionMatches.last().index
                    val pictureInPictureIndex = it.instructionMatches[1].index

                    overrideRegister(
                        listenersRemovedIndex,
                        listenersRemovedIndex,
                        "isShortsListenersRemoved"
                    )
                    overrideRegister(
                        pictureInPictureIndex,
                        pictureInPictureIndex + 1,
                        "isShortsListenersKept"
                    )
                    insertLiteralOverride(
                        it.instructionMatches.first().index,
                        "$EXTENSION_CLASS->isShortsListenersKept(Z)Z"
                    )
                }

                hookFragment(it, "onShortsPlayerPaused")
            }

            hookFragment(ReelWatchFragmentOnResumeFingerprint, "onShortsPlayerResumed")

            MediaSessionUpdaterPlayerEventsFeatureFlagFingerprint.addFeatureFlagOverride(
                "isMediaSessionUpdaterUsingPlayerEvents"
            )
            ShortsMediaSessionControlsFeatureFlagFingerprint.addFeatureFlagOverride(
                "isShortsMediaSessionControlsAllowed"
            )
            // Both flags must be off, otherwise the media session does not get any update.
            arrayOf(
                MediaSessionUpdateBatchingFeatureFlagFingerprint,
                MediaSessionUpdateBatchingListenerFeatureFlagFingerprint
            ).forEach {
                it.addFeatureFlagOverride("isMediaSessionUpdateBatchingAllowed")
            }

            // The Shorts player has its own transition to the background, which the app rejects
            // if the background player service is turned off for Shorts, as it is for some accounts.
            ShortsBackgroundServiceFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->isShortsBackgroundServiceAllowed(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // Fix PiP buttons not working after locking/unlocking device screen.
        if (!is_21_21_or_greater) {
            PipInputConsumerFeatureFlagFingerprint.addFeatureFlagOverride("disableFeatureFlag")
        }

        if (is_20_29_or_greater && !is_21_36_or_greater) {
            // Client flag that interferes with background playback of some video types.
            // Exact purpose is not clear and it's used in ~ 100 locations.
            // Flag cannot be forced off with 21.36+ or the player seekbar is missing.
            //
            // Edit: This override may not be needed and only 45752335L override might be needed.
            NewPlayerTypeEnumFeatureFlagFingerprint.addFeatureFlagOverride("disableFeatureFlag")
        }

        // The playback media session publishes its state, and the playback notification is shown, once the state
        // has its artwork, or after a short wait without other changes, which a playing video can keep from ending.
        // Without a thumbnail, such as when it fails to load, the missing artwork is not a change of the state,
        // so the notification can be missing and the service is not kept in the foreground, which stops the audio
        // in the background after a while. The artwork is now always a change of the state, also when it is missing.
        if (is_20_51_or_greater) {
            MediaSessionArtworkStateFingerprint.let {
                it.method.apply {
                    val noChangeIndex = indexOfFirstInstructionOrThrow(Opcode.CONST_4)
                    val register = getInstruction<OneRegisterInstruction>(noChangeIndex).registerA
                    val change = it.instructionMatches.last().getInstruction<NarrowLiteralInstruction>().narrowLiteral

                    replaceInstruction(noChangeIndex, "const v$register, $change")
                }
            }
        }

        // If NewPlayerTypeEnumFeatureFlagFingerprint is overridden then must also
        // force off new player control flags otherwise player has no buttons visible.
        disableNewPlayerControlsFeatureFlag()
    }
}
