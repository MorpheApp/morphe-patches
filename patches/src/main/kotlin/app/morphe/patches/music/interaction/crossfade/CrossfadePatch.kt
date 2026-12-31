/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1065
 * https://github.com/MorpheApp/morphe-patches/pull/3635
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.casting.audioSinkVolumeHookPatch
import app.morphe.patches.music.interaction.jam.queueAccessPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_32_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.MdxMediaRouteButtonPerformClickFingerprint
import app.morphe.patches.music.shared.MedialibPlayerSeekToFingerprint
import app.morphe.patches.music.video.mode.AudioVideoToggleFingerprint
import app.morphe.patches.music.video.mode.audioVideoModePatch
import app.morphe.patches.music.video.playerresponse.Hook
import app.morphe.patches.music.video.playerresponse.addPlayerResponseMethodHook
import app.morphe.patches.music.video.playerresponse.musicPlayerResponseMethodHookPatch
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.switchesDialogPreference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val PREFERENCE_PACKAGE = "app.morphe.extension.music.settings.preference"

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/CrossfadePatch;"

private const val COORDINATOR_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$PlayerCoordinatorAccess;"
private const val EXO_PLAYER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$ExoPlayerAccess;"
private const val SESSION_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$SessionAccess;"
private const val FACTORY_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$PlayerFactoryAccess;"
private const val SHARED_STATE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$SharedStateAccess;"
private const val SHARED_CALLBACK_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$SharedCallbackAccess;"
private const val VIDEO_SURFACE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$VideoSurfaceAccess;"
private const val MEDIALIB_PLAYER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$MedialibPlayerAccess;"
private const val DELEGATE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$DelegateAccess;"

// 9.28+ keeps many fields private, and the added methods read them from other
// classes, which throws IllegalAccessError at runtime (#2106).
private fun makeFieldPublic(fieldRef: FieldReference) {
    val field = mutableClassDefBy(fieldRef.definingClass).fields.first {
        it.name == fieldRef.name && it.type == fieldRef.type
    }
    val hiddenFlags = AccessFlags.PRIVATE.value or AccessFlags.PROTECTED.value
    field.setAccessFlags((field.accessFlags and hiddenFlags.inv()) or AccessFlags.PUBLIC.value)
}

/**
 * Returns early when the extension method returns true.
 */
private fun MutableMethod.addReturnEarlyHook(registers: String, extensionMethod: String) =
    addInstructions(
        0,
        """
            invoke-static { $registers }, $EXTENSION_CLASS->$extensionMethod
            move-result v0
            if-eqz v0, :continue
            return-void
            :continue
            nop
        """
    )

val crossfadePatch = patch(
    name = "Crossfade",
    description = "Adds options to crossfade between songs, with smart transitions that follow their beats, phrases and vocals.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        audioVideoModePatch,
        mediaSessionHookPatch,
        musicPlayerResponseMethodHookPatch,
        queueAccessPatch,
        musicVideoInformationPatch,
        audioSinkVolumeHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.AUDIO.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_crossfade_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_crossfade_enabled"),
                    SwitchPreference("morphe_music_crossfade_adapt", summary = true),
                    SwitchPreference(
                        key = "morphe_music_crossfade_skip_intros",
                        tag = "$PREFERENCE_PACKAGE.CrossfadeOptionPreference",
                    ),
                    SwitchPreference(
                        key = "morphe_music_crossfade_beat_match",
                        tag = "$PREFERENCE_PACKAGE.CrossfadeOptionPreference",
                    ),
                    PreferenceCategory(
                        key = "morphe_music_crossfade_simple_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            ListPreference("morphe_music_crossfade_duration"),
                            ListPreference(
                                key = "morphe_music_crossfade_curve",
                                tag = "$PREFERENCE_PACKAGE.CrossfadeCurveListPreference",
                            ),
                            NonInteractivePreference(
                                key = "morphe_music_crossfade_curve_preview",
                                titleKey = null,
                                summaryKey = null,
                                tag = "$PREFERENCE_PACKAGE.CrossfadeCurvePreference",
                            ),
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_music_crossfade_behavior_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            switchesDialogPreference(
                                key = "morphe_music_crossfade_when",
                                preferences = setOf(
                                    SwitchPreference("morphe_music_crossfade_on_skip"),
                                    SwitchPreference("morphe_music_crossfade_on_auto_advance"),
                                    SwitchPreference("morphe_music_crossfade_on_seek"),
                                )
                            ),
                            ListPreference("morphe_music_crossfade_seek_duration"),
                            SwitchPreference("morphe_music_crossfade_session_control", summary = true),
                            // pause and resume fades work with the crossfade off too
                            switchesDialogPreference(
                                key = "morphe_music_crossfade_pause_resume",
                                preferences = setOf(
                                    SwitchPreference("morphe_music_crossfade_pause_fade"),
                                    SwitchPreference("morphe_music_crossfade_resume_fade"),
                                )
                            ),
                            ListPreference("morphe_music_crossfade_pause_fade_duration"),
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_music_crossfade_maintenance_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            NonInteractivePreference(
                                key = "morphe_music_crossfade_cache",
                                summaryKey = null,
                                tag = "$PREFERENCE_PACKAGE.CrossfadeCachePreference",
                                selectable = true,
                            ),
                            SwitchPreference(
                                key = "morphe_music_crossfade_debug_log",
                                summary = true,
                                tag = "$PREFERENCE_PACKAGE.CrossfadeLogPreference",
                            ),
                            NonInteractivePreference(
                                key = "morphe_music_crossfade_debug_log_share",
                                tag = "$PREFERENCE_PACKAGE.CrossfadeLogSharePreference",
                                selectable = true,
                            ),
                        )
                    ),
                    screenInfoPreferenceCategory(
                        key = "morphe_music_crossfade_about",
                        preferences = setOf(
                            NonInteractivePreference("morphe_music_crossfade_about_none"),
                            NonInteractivePreference("morphe_music_crossfade_about_video"),
                            NonInteractivePreference("morphe_music_crossfade_about_problem"),
                            NonInteractivePreference("morphe_music_crossfade_about_credit")
                        )
                    )
                )
            )
        )

        // region Hooks

        StopVideoFingerprint.method.addReturnEarlyHook(
            "p0, p1",
            "onBeforeStopVideo(Ljava/lang/Object;I)Z"
        )

        // Returns early for the playback of an outgoing player, the extension closes it later.
        CloseSabrPlaybackFingerprint.method.addReturnEarlyHook(
            "p0",
            "onBeforeClosePlayback(Ljava/lang/Object;)Z"
        )

        addPlayerResponseMethodHook(
            Hook.VideoId("$EXTENSION_CLASS->onPlayerRequest(Ljava/lang/String;)V")
        )

        // Runs before the dismissal's stopVideo(5), so that stop is let through instead of
        // starting a crossfade (#1671).
        HandleDismissWatchEventFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_CLASS->onQueueDismissed()V"
        )

        // Range forms, so the hooks stay encodable however many registers the methods have.
        // The seek is not held back: the native seek moves the shadow player loaded here, so the
        // app updates its own state as usual.
        MedialibPlayerSeekToFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->onBeforeSeekTo(Ljava/lang/Object;J)V"
        )
        TimeBarTouchFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->" +
                    "onTimeBarTouch(Landroid/view/View;Landroid/view/MotionEvent;)V"
        )

        // Shows the casting disclaimer before the device picker. Returns true, the click is handled.
        MdxMediaRouteButtonPerformClickFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->onCastButtonClick(Landroid/view/View;)Z
                move-result v0
                if-eqz v0, :continue
                return v0
                :continue
                nop
            """
        )

        PlayNextInQueueFingerprint.method.addReturnEarlyHook(
            "p0",
            "onBeforePlayNext(Ljava/lang/Object;)Z"
        )

        AudioVideoToggleFingerprint.method.addReturnEarlyHook(
            "p0",
            "shouldBlockVideoToggle(Ljava/lang/Object;)Z"
        )

        // Returns early while the volume fades out, the extension then calls the original pause.
        PauseVideoFingerprint.method.addReturnEarlyHook(
            "p0, p1",
            "onBeforePauseVideo(Ljava/lang/Object;I)Z"
        )

        PlayVideoFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onPlayVideo(Ljava/lang/Object;)V"
        )

        // The descriptor is cached so repeat-one can reload the same track.
        LoadVideoFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->" +
                    "onBeforeLoadVideo(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        // Detects repeat-one.
        LoopStateAdapterFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onLoopStateChanged(Ljava/lang/Object;)V"
        )

        // The end of song sleep timer waits for the track to end naturally, which a crossfade
        // never lets happen (#2017).
        SleepTimerStateSetterFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onSleepTimerStateChanged(Ljava/lang/Object;)V"
        )

        CloseAudioEffectSessionFingerprint.let {
            val sendBroadcastMatch = it.instructionMatches.last()
            val (contextRegister, intentRegister) = sendBroadcastMatch.instruction.registersUsed
            it.method.replaceInstruction(
                sendBroadcastMatch.index,
                "invoke-static { v$contextRegister, v$intentRegister }, $EXTENSION_CLASS->" +
                        "closeAudioEffectSession(Landroid/content/Context;Landroid/content/Intent;)V"
            )
        }

        // The process can outlive the activity through the foreground service,
        // so static player references must not leak into the next activity.
        mapOf(
            MusicActivityOnStopFingerprint to "onActivityStop",
            MusicActivityOnStartFingerprint to "onActivityStart",
            MusicActivityOnDestroyFingerprint to "onActivityDestroy",
        ).forEach { (fingerprint, extensionMethod) ->
            fingerprint.method.addInstruction(0, "invoke-static {}, $EXTENSION_CLASS->$extensionMethod()V")
        }

        // endregion

        // region Player coordinator, session and player factory

        val coordinatorClass = PlayNextInQueueFingerprint.classDef
        val exoPlayerImplClass = ExoPlayerImplFingerprint.classDef
        val factoryMethod = PlayerFactoryFingerprint.method
        val factoryClass = PlayerFactoryFingerprint.classDef

        val sessionClass = mutableClassDefBy(coordinatorSessionField.type)
        val sessionFactoryField = sessionClass.fields.single { it.type == factoryClass.type }

        val loadControlType = factoryMethod.parameterTypes[1].toString()
        val sharedStateClass = mutableClassDefBy(sharedStateClassType)
        val analyticsCollectorType = coordinatorAnalyticsCollectorField.type
        val analyticsCollectorClass = mutableClassDefBy(analyticsCollectorClassType)

        // The ExoPlayer constructor refuses to attach while this TrackSelector listener is set,
        // so it is cleared before a second player is created.
        val guardClass = classHierarchy(sharedStateClass.type).drop(1).first { classDef ->
            AccessFlags.ABSTRACT.isSet(classDef.accessFlags) && classDef.fields.any { !it.isStatic() }
        }
        val guardField = guardClass.fields.first { !it.isStatic() }

        // The class that holds the video surface and its player.
        val videoSurfaceField = coordinatorClass.fields.first { field ->
            field.type != coordinatorSessionField.type
                    && field.type != coordinatorExoPlayerField.type
                    && field.type != coordinatorLoadControlField.type
                    && field.type != coordinatorSharedStateField.type
                    && field.type != analyticsCollectorType
                    && classDefByOrNull(field.type)?.let { classDef ->
                !AccessFlags.INTERFACE.isSet(classDef.accessFlags)
                        && classDef.fields.any { it.type == EXO_PLAYER_TYPE }
            } == true
        }
        val videoSurfaceClass = mutableClassDefBy(videoSurfaceField.type)
        val videoSurfaceExoPlayerField = videoSurfaceClass.fields.first { it.type == EXO_PLAYER_TYPE }

        // endregion

        // region ExoPlayer listeners

        val listenerSetType = ListenerSetConstructorFingerprint.originalClassDef.type
        val listenerSetField = exoPlayerImplClass.fields.first { !it.isStatic() && it.type == listenerSetType }

        // The last field read before the listener holder is allocated, the earlier one is the lock.
        val listenerSetInWrapper = ListenerSetAddFingerprint.method.instructions
            .take(ListenerSetAddFingerprint.instructionMatches.first().index)
            .filter { it.opcode == Opcode.IGET_OBJECT }
            .map { (it as ReferenceInstruction).getReference<FieldReference>()!! }
            .last { it.definingClass == listenerSetType }

        // Each player dispatches events to its own AnalyticsCollector, so the MediaSession
        // listener has to be registered on the new player's collector, or the session stays PAUSED.
        val exoPlayerAnalyticsField = exoPlayerImplClass.fields.first { field ->
            !field.isStatic() && field.type == analyticsCollectorType
        }
        val analyticsAddListenerMethod = AnalyticsCollectorAddListenerFingerprint.method
        val analyticsListenerType = analyticsAddListenerMethod.parameterTypes.first().toString()
        // 9.51 and newer also have an optional display listener, which is null when disabled.
        val coordinatorAnalyticsListenerFields = coordinatorClass.fields.filter { field ->
            !field.isStatic()
                    && field.type != coordinatorExoPlayerField.type
                    && field.type != analyticsCollectorType
                    && classDefByOrNull(field.type)?.interfaces?.contains(analyticsListenerType) == true
        }
        if (validate) {
            check(coordinatorAnalyticsListenerFields.isNotEmpty()) { "No coordinator analytics listener field" }
        }

        // The audio offload listener of the coordinator, which moves to the new player on a swap.
        val audioOffloadListenerType = AudioOffloadListenerAddFingerprint.method.parameterTypes.first().toString()
        val coordinatorAudioOffloadListenerField = coordinatorClass.fields.first { field ->
            !field.isStatic() && field.type == audioOffloadListenerType
        }

        // endregion

        // region AnalyticsCollector fields

        // The player field of the AnalyticsCollector. The ExoPlayer constructor throws unless it
        // is null, so it is cleared around player creation and restored afterward.
        val analyticsFields = classHierarchy(analyticsCollectorClass.type).flatMap { it.fields }.toList()
        val analyticsPlayerField = analyticsFields.first { field ->
            field.type.startsWith("L") && field.type != OBJECT_TYPE &&
                    classDefByOrNull(field.type)?.let { classDef ->
                        AccessFlags.INTERFACE.isSet(classDef.accessFlags)
                                && classDef.methods.none { it.name == "<clinit>" }
                    } == true
        }

        // The Clock of the AnalyticsCollector, which a release also clears and has to be restored.
        val analyticsClockField = analyticsFields.first { field ->
            field != analyticsPlayerField
                    && field.type.startsWith("L")
                    && field.type != OBJECT_TYPE
                    && field.type != "Ljava/util/List;"
                    && field.type != coordinatorSessionField.type
                    && isInterfaceOrAbstract(field.type)
        }
        val exoPlayerClockField = exoPlayerImplClass.fields.first { it.type == analyticsClockField.type }

        // endregion

        // region Shared state timeline

        // The shared state's timeline field, saved and restored around player creation.
        // Its type is the non-Looper parameter of a (X, Looper) method, and 9.x without one
        // falls back to the first non-library instance field.
        val sharedStateHierarchy = classHierarchy(sharedStateClass.type).toList()
        val sharedStateMethods = buildList {
            sharedStateHierarchy.forEach { addAll(it.methods) }
            if (coordinatorSharedStateField.type != sharedStateClass.type) {
                classDefByOrNull(coordinatorSharedStateField.type)?.let { addAll(it.methods) }
            }
            sharedStateHierarchy.flatMap { it.interfaces }.forEach { type ->
                classDefByOrNull(type)?.let { addAll(it.methods) }
            }
        }
        val libraryTypes = setOf(
            OBJECT_TYPE, "Ljava/lang/String;",
            "Ljava/util/List;", "Ljava/util/Map;", "Ljava/util/Set;",
            "Ljava/util/ArrayList;", "Ljava/util/HashMap;",
            "Landroid/util/SparseArray;", "Landroid/os/Handler;",
            "Landroid/os/Looper;", COPY_ON_WRITE_SET_TYPE,
        )
        val timelineType = sharedStateMethods.firstNotNullOfOrNull { method ->
            val types = method.parameterTypes.map { it.toString() }
            when {
                types.size != 2 -> null
                types[1] == "Landroid/os/Looper;" -> types[0]
                types[0] == "Landroid/os/Looper;" -> types[1]
                else -> null
            }
        } ?: sharedStateClass.fields.first { field ->
            field.type.startsWith("L") && field.type !in libraryTypes && !field.isStatic()
        }.type
        val timelineField = sharedStateClass.fields.first { it.type == timelineType }

        // endregion

        // These fields are accessed from other classes or through a subclass.
        listOf(
            guardField,
            coordinatorSharedStateField,
            listenerSetInWrapper,
            exoPlayerAnalyticsField,
            analyticsPlayerField,
            analyticsClockField,
        ).forEach(::makeFieldPublic)

        // region Coordinator interface

        coordinatorClass.apply {
            addPatchInterface(COORDINATOR_INTERFACE, "patch_getExoPlayer", coordinatorExoPlayerField)
            addPatchInterface(COORDINATOR_INTERFACE, "patch_setExoPlayer", coordinatorExoPlayerField)
            addPatchInterface(COORDINATOR_INTERFACE, "patch_getSession", coordinatorSessionField)
            addPatchInterface(COORDINATOR_INTERFACE, "patch_getLoadControl", coordinatorLoadControlField)
            addPatchInterface(COORDINATOR_INTERFACE, "patch_getSharedState", coordinatorSharedStateField)
            addPatchInterface(COORDINATOR_INTERFACE, "patch_getSharedCallback", coordinatorAnalyticsCollectorField)
            addPatchInterface(COORDINATOR_INTERFACE, "patch_getVideoSurface", videoSurfaceField)
            addPatchInterface(
                COORDINATOR_INTERFACE,
                "patch_getVolume",
                PlayerVolumeFingerprint.instructionMatches.last().fieldReference
            )

            // Registers the coordinator's MediaSession listener on the new player's
            // AnalyticsCollector. 9.32 and newer have no AnalyticsCollector interface.
            val addListenerOpcode =
                if (AccessFlags.INTERFACE.isSet(classDefBy(analyticsCollectorType).accessFlags)) {
                    "invoke-interface"
                } else {
                    "invoke-virtual"
                }
            val addListeners = coordinatorAnalyticsListenerFields.withIndex().joinToString("\n") { (i, field) ->
                """
                    iget-object v1, p0, $field
                    if-eqz v1, :skip_listener_$i
                    $addListenerOpcode { v0, v1 }, $analyticsCollectorType->${analyticsAddListenerMethod.name}($analyticsListenerType)V
                    :skip_listener_$i
                """
            }
            addPatchInterface(
                COORDINATOR_INTERFACE,
                "patch_setPlayerWithBindings",
                """
                    check-cast p1, ${exoPlayerImplClass.type}
                    iget-object v0, p1, $exoPlayerAnalyticsField
                    $addListeners
                    iput-object p1, p0, $coordinatorExoPlayerField
                    return-void
                """
            )

            addPatchInterface(
                COORDINATOR_INTERFACE,
                "patch_getCoordinatorListener",
                coordinatorAudioOffloadListenerField
            )
        }

        // endregion

        // region ExoPlayer interface

        val exoPlayerImplMethods = classHierarchy(exoPlayerImplClass.type).flatMap { it.methods }.toList()

        // The interface methods are found by name in the impl hierarchy.
        fun addExoPlayerBridge(bridgeName: String, target: MethodReference) {
            val implementation = exoPlayerImplMethods.first { method ->
                method.name == target.name && method.returnType == target.returnType
                        && method.parameterTypes.map { it.toString() } == target.parameterTypes.map { it.toString() }
            }
            exoPlayerImplClass.addPatchInterface(EXO_PLAYER_INTERFACE, bridgeName, implementation)
        }

        addExoPlayerBridge("patch_getPlaybackState", ExoPlayerGetPlaybackStateFingerprint.originalMethod)
        addExoPlayerBridge("patch_getCurrentPosition", ExoPlayerGetCurrentPositionFingerprint.originalMethod)
        addExoPlayerBridge("patch_getDuration", ExoPlayerGetDurationFingerprint.originalMethod)
        addExoPlayerBridge("patch_setVolume", PlayerSetVolumeFingerprint.originalMethod)
        addExoPlayerBridge("patch_setPlayWhenReady", PlayerSetPlayWhenReadyFingerprint.originalMethod)
        addExoPlayerBridge(
            "patch_getAudioSessionId",
            AnnounceAudioSessionFingerprint.instructionMatches.first().methodReference
        )
        addExoPlayerBridge("patch_release", ExoPlayerReleaseFingerprint.originalMethod)
        addExoPlayerBridge("patch_setVideoSurface", PlayerSetVideoSurfaceFingerprint.originalMethod)
        // Repeat-one reloads the cached load request, which can carry a resume position.
        addExoPlayerBridge("patch_seekTo", PlayerSeekToFingerprint.originalMethod)

        exoPlayerImplClass.apply {
            addPatchInterface(
                EXO_PLAYER_INTERFACE,
                "patch_getListenerSet",
                """
                    iget-object v0, p0, $listenerSetField
                    iget-object v0, v0, $listenerSetInWrapper
                    return-object v0
                """
            )
            addPatchInterface(EXO_PLAYER_INTERFACE, "patch_setDltCallback", exoPlayerClockField)

            for ((bridgeName, setMethod) in listOf(
                "patch_addDirectListener" to "add",
                "patch_removeDirectListener" to "remove"
            )) {
                addPatchInterface(
                    EXO_PLAYER_INTERFACE,
                    bridgeName,
                    """
                        iget-object v0, p0, $audioOffloadListenerSetField
                        invoke-virtual { v0, p1 }, $COPY_ON_WRITE_SET_TYPE->$setMethod(Ljava/lang/Object;)Z
                        return-void
                    """
                )
            }

            // The AnalyticsCollector is removed from the outgoing player's ListenerSet before
            // release, so the release's isPlayingChanged(false) does not reach the MediaSession.
            addPatchInterface(
                EXO_PLAYER_INTERFACE,
                "patch_detachCwhFromEventDispatch",
                """
                    iget-object v0, p0, $listenerSetField
                    iget-object v1, p0, $exoPlayerAnalyticsField
                    invoke-virtual { v0, v1 }, ${ListenerSetRemoveFingerprint.originalMethod}
                    return-void
                """
            )
        }

        // Releasing a player also releases its AnalyticsCollector listener set, which the incoming
        // player shares, and the MediaSession would stop getting events. Skipped while releasing
        // an outgoing player.
        if (is_9_32_or_greater) {
            // The collector release is inlined and posted to its handler as a Runnable.
            ExoPlayerReleasePostsAnalyticsFingerprint.let {
                val postMatch = it.instructionMatches.last()
                val runnableRegister = postMatch.instruction.registersUsed[1]
                it.method.addInstructions(
                    postMatch.index,
                    """
                        invoke-static { v$runnableRegister }, $EXTENSION_CLASS->filterAnalyticsRelease(Ljava/lang/Runnable;)Ljava/lang/Runnable;
                        move-result-object v$runnableRegister
                    """
                )
            }
        } else {
            // The call is made on the AnalyticsCollector interface, so the implementation is
            // looked up by name.
            val analyticsReleaseName =
                ExoPlayerReleaseCallsAnalyticsFingerprint.instructionMatches.first().methodReference.name
            analyticsCollectorClass.methods.first {
                it.name == analyticsReleaseName && it.returnType == "V" && it.parameterTypes.isEmpty()
            }.addInstructions(
                0,
                """
                    sget-boolean v0, $EXTENSION_CLASS->suppressCwhU:Z
                    if-eqz v0, :continue
                    return-void
                    :continue
                    nop
                """
            )
        }

        // endregion

        // region Session, factory, shared state, AnalyticsCollector and video surface interfaces

        sessionClass.addPatchInterface(SESSION_INTERFACE, "patch_getFactory", sessionFactoryField)

        factoryClass.addPatchInterface(
            FACTORY_INTERFACE,
            "patch_createPlayer",
            """
                check-cast p1, ${coordinatorClass.type}
                check-cast p2, $loadControlType
                iget-object v0, p1, $coordinatorSharedStateField
                check-cast v0, ${guardClass.type}
                const/4 v1, 0x0
                iput-object v1, v0, $guardField
                invoke-virtual { p0, p1, p2, p3 }, $factoryMethod
                move-result-object v0
                return-object v0
            """
        )

        sharedStateClass.addPatchInterface(SHARED_STATE_INTERFACE, "patch_getTimeline", timelineField)
        sharedStateClass.addPatchInterface(SHARED_STATE_INTERFACE, "patch_setTimeline", timelineField)

        analyticsCollectorClass.apply {
            addPatchInterface(SHARED_CALLBACK_INTERFACE, "patch_getCqb", analyticsPlayerField)
            addPatchInterface(SHARED_CALLBACK_INTERFACE, "patch_setCqb", analyticsPlayerField)
            addPatchInterface(SHARED_CALLBACK_INTERFACE, "patch_getDlt", analyticsClockField)
            addPatchInterface(SHARED_CALLBACK_INTERFACE, "patch_setDlt", analyticsClockField)
        }

        videoSurfaceClass.addPatchInterface(
            VIDEO_SURFACE_INTERFACE,
            "patch_setPlayerReference",
            videoSurfaceExoPlayerField
        )

        // endregion

        // region Medialib player interface

        StopVideoFingerprint.classDef.apply {
            addPatchInterface(MEDIALIB_PLAYER_INTERFACE, "patch_getPlayerChain", playerChainField)
            addPatchInterface(
                MEDIALIB_PLAYER_INTERFACE,
                "patch_playNextInQueue",
                MedialibPlayNextInQueueFingerprint.method
            )
            // Repeat-one reloads the cached descriptor instead of advancing the queue.
            addPatchInterface(MEDIALIB_PLAYER_INTERFACE, "patch_loadVideoWith", LoadVideoFingerprint.method)
            // The pause that was held back while the volume faded out.
            addPatchInterface(MEDIALIB_PLAYER_INTERFACE, "patch_pauseVideo", PauseVideoFingerprint.method)
        }

        // Every decorator in the player chain needs DelegateAccess, or the runtime walk to the
        // coordinator stops at the first one without it (9.23+ has several decorators).
        val playerChainType = playerChainField.type
        PlayerChainDelegateFingerprint.matchAllClasses().forEach { delegateClass ->
            delegateClass.addPatchInterface(
                DELEGATE_INTERFACE,
                "patch_getDelegate",
                delegateClass.fields.first { it.type == playerChainType }
            )
        }

        // endregion

        // region Audio/video mode

        val videoToggleClass = AudioVideoToggleFingerprint.classDef

        // The toggle hook only runs when the user taps the toggle, so without this the
        // toggle instance is never captured for tracks started from the feed.
        videoToggleClass.methods
            .filter { it.name == "<init>" }
            .maxBy { it.implementation?.instructions?.count() ?: 0 }
            .addInstruction(
                // After the super constructor call.
                1,
                "invoke-static { p0 }, $EXTENSION_CLASS->onNbaCreated(Ljava/lang/Object;)V",
            )

        // endregion

        hookAdaptiveEngine()
    }

    finalize {
        // after the package name changes, so the authority fits the patched app
        resourceXml("AndroidManifest.xml").use { manifest ->
            val packageName = manifest.root.attribute("package")
                ?: "com.google.android.apps.youtube.music"
            val providerName = "app.morphe.extension.music.patches.crossfade.CrossfadeLogProvider"
            val application = manifest.elements("application").first()
            val provider = application.elements("provider").firstOrNull {
                it.attribute("android:name") == providerName
            }
            if (provider != null) {
                provider.setAttribute("android:authorities", "$packageName.morphe.crossfadelog")
            } else {
                application.appendChild("provider") {
                    setAttribute("android:name", providerName)
                    setAttribute("android:authorities", "$packageName.morphe.crossfadelog")
                    setAttribute("android:exported", "false")
                    setAttribute("android:grantUriPermissions", "true")
                }
            }
        }
    }
}
