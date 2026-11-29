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
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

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
private const val VIDEO_TOGGLE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$VideoToggleAccess;"
private const val PLAYBACK_MODE_STATE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$PlaybackModeStateAccess;"
private const val STATE_BROADCAST_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/CrossfadePatch$StateBroadcastAccess;"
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
    description = "Adds a true dual-player crossfade between consecutive tracks.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_crossfade_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference(
                        key = "morphe_music_crossfade_enabled",
                        tag = "app.morphe.extension.music.settings.preference.CrossfadeEnabledPreference"
                    ),
                    ListPreference("morphe_music_crossfade_curve"),
                    NonInteractivePreference(
                        key = "morphe_music_crossfade_curve_preview",
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.CrossfadeCurvePreference",
                    ),
                    ListPreference("morphe_music_crossfade_duration"),
                    SwitchPreference("morphe_music_crossfade_on_skip", summary = true),
                    SwitchPreference("morphe_music_crossfade_on_auto_advance", summary = true),
                    SwitchPreference("morphe_music_crossfade_session_control", summary = true),
                    screenInfoPreferenceCategory(
                        key = "morphe_music_crossfade_about",
                        preferences = setOf(
                            NonInteractivePreference("morphe_music_crossfade_about_how"),
                            NonInteractivePreference("morphe_music_crossfade_about_quirks"),
                            NonInteractivePreference("morphe_music_crossfade_about_unsupported"),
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

        // Runs before the dismissal's stopVideo(5), so that stop is let through instead of
        // starting a crossfade (#1671).
        HandleDismissWatchEventFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_CLASS->onQueueDismissed()V"
        )

        PlayNextInQueueFingerprint.method.addReturnEarlyHook(
            "p0",
            "onBeforePlayNext(Ljava/lang/Object;)Z"
        )

        AudioVideoToggleFingerprint.method.addReturnEarlyHook(
            "p0",
            "shouldBlockVideoToggle(Ljava/lang/Object;)Z"
        )

        PauseVideoFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $EXTENSION_CLASS->onPauseVideo()V"
        )

        PlayVideoFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onPlayVideo(Ljava/lang/Object;)V"
        )

        // Range form because loadVideo has enough locals to push p0 past v15.
        // The descriptor is cached so repeat-one can reload the same track.
        LoadVideoFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->" +
                    "onBeforeLoadVideo(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        // Detects repeat-one.
        LoopStateAdapterFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->onLoopStateChanged(Ljava/lang/Object;)V"
        )

        // The end of song sleep timer waits for the track to end naturally, which a crossfade
        // never lets happen (#2017).
        SleepTimerStateSetterFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->onSleepTimerStateChanged(Ljava/lang/Object;)V"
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
        val coordinatorAnalyticsListenerField = coordinatorClass.fields.first { field ->
            !field.isStatic()
                    && field.type != coordinatorExoPlayerField.type
                    && field.type != analyticsCollectorType
                    && classDefByOrNull(field.type)?.interfaces?.contains(analyticsListenerType) == true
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
            // AnalyticsCollector. 9.46 and newer have no AnalyticsCollector interface.
            val addListenerOpcode =
                if (AccessFlags.INTERFACE.isSet(classDefBy(analyticsCollectorType).accessFlags)) {
                    "invoke-interface"
                } else {
                    "invoke-virtual"
                }
            addPatchInterface(
                COORDINATOR_INTERFACE,
                "patch_setPlayerWithBindings",
                """
                    check-cast p1, ${exoPlayerImplClass.type}
                    iget-object v0, p1, $exoPlayerAnalyticsField
                    iget-object v1, p0, $coordinatorAnalyticsListenerField
                    $addListenerOpcode { v0, v1 }, $analyticsCollectorType->${analyticsAddListenerMethod.name}($analyticsListenerType)V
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
        addExoPlayerBridge("patch_release", ExoPlayerReleaseFingerprint.originalMethod)
        addExoPlayerBridge("patch_setVideoSurface", PlayerSetVideoSurfaceFingerprint.originalMethod)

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
        //
        // 9.30 and older call the collector's release method, and 9.46 and newer inline it. The
        // app version in between that changed this is not known, so the release method is checked.
        val releaseCallsAnalytics = ExoPlayerImplReleaseFingerprint.originalMethod.implementation!!
            .instructions.any { instruction ->
                (instruction as? ReferenceInstruction)?.reference.let { reference ->
                    reference is MethodReference
                            && reference.definingClass == analyticsCollectorType
                            && reference.returnType == "V"
                            && reference.parameterTypes.isEmpty()
                }
            }
        if (releaseCallsAnalytics) {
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
        } else {
            ExoPlayerReleasePostsAnalyticsFingerprint.let {
                val postMatch = it.instructionMatches.last()
                val runnableRegister = postMatch.instruction.registersUsed[1]
                it.method.addInstructions(
                    postMatch.index,
                    """
                        invoke-static/range { v$runnableRegister .. v$runnableRegister }, $EXTENSION_CLASS->filterAnalyticsRelease(Ljava/lang/Runnable;)Ljava/lang/Runnable;
                        move-result-object v$runnableRegister
                    """
                )
            }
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
        }

        // Every decorator in the player chain needs DelegateAccess, or the runtime walk to the
        // coordinator stops at the first one without it (9.23+ has several decorators).
        val playerChainType = playerChainField.type
        PlayerChainDelegateFingerprint.matchAll().map { it.classDef.type }.distinct().forEach { type ->
            val delegateClass = mutableClassDefBy(type)
            delegateClass.addPatchInterface(
                DELEGATE_INTERFACE,
                "patch_getDelegate",
                delegateClass.fields.first { it.type == playerChainType }
            )
        }

        // endregion

        // region Audio/video mode

        val videoToggleClass = AudioVideoToggleFingerprint.classDef
        val stateProviderClass = mutableClassDefBy(playbackModeStateProviderField.type)
        val getStateMethod = stateProviderClass.findPlaybackModeStateGetter()!!
        val stateType = getStateMethod.returnType
        // The audio check compares 3 states and the video check 2, so the longer one is audio.
        val isAudioModeMethod = stateProviderClass.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags)
                    && method.returnType == "Z"
                    && method.parameterTypes.map { it.toString() } == listOf(stateType)
        }.maxBy { it.implementation?.instructions?.count() ?: 0 }

        videoToggleClass.addPatchInterface(
            VIDEO_TOGGLE_INTERFACE,
            "patch_isAudioMode",
            """
                iget-object v0, p0, $playbackModeStateProviderField
                invoke-virtual { v0 }, $getStateMethod
                move-result-object v0
                invoke-static { v0 }, $isAudioModeMethod
                move-result v0
                return v0
            """
        )

        // ATV_PREFERRED (audio) is the first constant and OMV_PREFERRED (video) the second.
        val (audioPreferredField, videoPreferredField) = classDefBy(stateType).fields.filter { field ->
            field.type == stateType
                    && AccessFlags.STATIC.isSet(field.accessFlags)
                    && AccessFlags.FINAL.isSet(field.accessFlags)
        }

        // setState notifies a subscriber that fires stopVideo(5) and breaks loading on repeated
        // video to audio crossfades, so the broadcast's internal setter is used to skip notifying.
        val stateBroadcastField = SetPlaybackModeStateFingerprint.instructionMatches.first().fieldReference
        StateBroadcastFingerprint.classDef.addPatchInterface(
            STATE_BROADCAST_INTERFACE,
            "patch_silentSet",
            StateBroadcastFingerprint.instructionMatches.first().methodReference
        )
        // 9.28+ types the broadcast field as Object.
        stateProviderClass.addPatchInterface(
            PLAYBACK_MODE_STATE_INTERFACE,
            "patch_silentSetState",
            """
                iget-object v0, p0, $stateBroadcastField
                check-cast v0, $STATE_BROADCAST_INTERFACE
                invoke-interface { v0, p1 }, $STATE_BROADCAST_INTERFACE->patch_silentSet(Ljava/lang/Object;)V
                return-void
            """
        )

        fun addSetStateBridge(bridgeName: String, stateField: Field, invokeSetter: String) {
            videoToggleClass.addPatchInterface(
                VIDEO_TOGGLE_INTERFACE,
                bridgeName,
                """
                    iget-object v0, p0, $playbackModeStateProviderField
                    sget-object v1, $stateField
                    $invokeSetter
                    return-void
                """
            )
        }

        val invokeSilentSet = "invoke-interface { v0, v1 }, " +
                "$PLAYBACK_MODE_STATE_INTERFACE->patch_silentSetState(Ljava/lang/Object;)V"
        addSetStateBridge("patch_forceAudioModeSilent", audioPreferredField, invokeSilentSet)
        addSetStateBridge("patch_restoreVideoModeSilent", videoPreferredField, invokeSilentSet)
        // Broadcasting variant, so subscribers left stale by silent changes resync. Otherwise, the
        // next video toggle is skipped as a no-op and shows a black screen.
        addSetStateBridge(
            "patch_restoreVideoMode",
            videoPreferredField,
            "invoke-virtual { v0, v1 }, ${SetPlaybackModeStateFingerprint.method}"
        )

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
    }
}
