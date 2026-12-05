/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_10_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.misc.playertype.ReelWatchPagerFingerprint
import app.morphe.patches.youtube.shared.PlayerTypeFingerprint
import app.morphe.patches.youtube.video.information.PlayerInitFingerprint
import app.morphe.patches.youtube.video.information.onCreateHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.reference.Reference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch;"
private const val EXTENSION_SUBTITLE_MANAGER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$SubtitleManagerInterface;"
private const val EXTENSION_CAPTION_TRACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$CaptionTrackInterface;"

internal val preferredCaptionLanguagePatch = patch(
    description = "Adds an option to automatically select captions in your preferred language " +
            "(provider subtitles first, then auto-translated).",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        startVideoInformerPatch,
        versionCheckPatch,
        videoInformationPatch,
        captionOriginalLanguagePatch,
    )

    execute {
        // Add interfaces and helper methods to allow extension code to call obfuscated code.

        val isDisableOptionFingerprint: Fingerprint
        val isAutoTranslatedFingerprint: Fingerprint
        if (is_21_02_or_greater) {
            isDisableOptionFingerprint = CaptionTrackIsDisableOptionFingerprint
            isAutoTranslatedFingerprint = CaptionTrackIsAutoTranslatedFingerprint
        } else {
            isDisableOptionFingerprint = CaptionTrackIsDisableOptionLegacyFingerprint
            isAutoTranslatedFingerprint = CaptionTrackIsAutoTranslatedLegacyFingerprint
        }

        isDisableOptionFingerprint.classDef.apply {
            /**
             * Field access or getter call of the matched instruction.
             */
            fun getterSmali(fingerprint: Fingerprint, matchIndex: Int): String {
                val reference = fingerprint.instructionMatches[matchIndex].instruction.getReference<Reference>()
                return if (is_21_02_or_greater) {
                    "iget-object v0, p0, $reference"
                } else {
                    """
                        invoke-virtual { p0 }, $reference
                        move-result-object v0
                    """
                }
            }

            addPatchInterface(
                EXTENSION_CAPTION_TRACK_INTERFACE,
                "patch_getLanguageCode",
                """
                    ${getterSmali(isDisableOptionFingerprint, 1)}
                    return-object v0
                """
            )

            addPatchInterface(
                EXTENSION_CAPTION_TRACK_INTERFACE,
                "patch_getVssId",
                """
                    ${getterSmali(isAutoTranslatedFingerprint, 0)}
                    return-object v0
                """
            )
        }

        // Source YouTube uses to translate captions of the current audio track,
        // or the default caption track of the current audio track.
        val captionTrackType = CaptionTrackBuilderBuildFingerprint.method.returnType
        val defaultSourceMethod = CaptionTracksManagerDefaultSourceFingerprint.method
        val translationSourceMethod = CaptionTracksManagerTranslationSourceFingerprint.let {
            val metadataField = it.instructionMatches[0].fieldReference
            val audioTrackField = it.instructionMatches[1].fieldReference
            val sourceIndicesField = it.instructionMatches[5].fieldReference
            val audioCaptionIndicesField = it.instructionMatches[8].fieldReference
            val captionTracksField = it.instructionMatches[10].fieldReference
            val getMethod = it.instructionMatches[11].methodReference
            val convertMethod = it.instructionMatches[12].methodReference

            if (is_21_23_or_greater) {
                val audioCatalog = CaptionAudioCatalogFingerprint(metadataField, captionTracksField, audioTrackField)
                    .match(it.classDef).instructionMatches[5].fieldReference
                val audioId = mutableClassDefBy(audioTrackField.type).fields
                    .single { field -> field.type == "Ljava/lang/String;" }

                it.classDef.addMethod(
                    name = "patch_hasSingleUnlabelledCaptionAudio",
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                    returnType = "Z",
                    smali = """
                        const/4 v0, 0x0
                        iget-object v1, p0, $metadataField
                        if-eqz v1, :done
                        iget-object v1, v1, $audioCatalog
                        invoke-interface { v1 }, Ljava/util/List;->size()I
                        move-result v2
                        const/4 v0, 0x1
                        if-ne v0, v2, :reject
                        const/4 v0, 0x0
                        invoke-interface { v1, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                        move-result-object v1
                        iget-object v2, p0, $audioTrackField
                        if-eqz v2, :done
                        if-ne v1, v2, :done
                        iget-object v1, v2, $audioId
                        invoke-static { v1 }, Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z
                        move-result v0
                        goto :done
                        :reject
                        const/4 v0, 0x0
                        :done
                        return v0
                    """
                )
            }

            // All caption tracks of the video, including the tracks of other audio tracks.
            // An uploaded track of an output language can belong to another audio track.
            it.classDef.addMethod(
                name = "patch_getAllCaptionTracks",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = "Ljava/util/List;",
                smali = """
                    new-instance v0, Ljava/util/ArrayList;
                    invoke-direct { v0 }, Ljava/util/ArrayList;-><init>()V
                    iget-object v1, p0, $metadataField
                    if-eqz v1, :done
                    iget-object v1, v1, $captionTracksField
                    invoke-interface { v1 }, Ljava/util/List;->iterator()Ljava/util/Iterator;
                    move-result-object v1
                    :next
                    invoke-interface { v1 }, Ljava/util/Iterator;->hasNext()Z
                    move-result v2
                    if-eqz v2, :done
                    invoke-interface { v1 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                    move-result-object v2
                    check-cast v2, ${convertMethod.parameterTypes.single()}
                    invoke-direct { p0, v2 }, $convertMethod
                    move-result-object v2
                    invoke-virtual { v0, v2 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                    goto :next
                    :done
                    return-object v0
                """
            )

            it.classDef.addMethod(
                name = "patch_getTranslationSource",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = captionTrackType,
                smali = """
                    iget-object v0, p0, $metadataField
                    iget-object v1, p0, $audioTrackField
                    if-eqz v1, :default
                    iget-object v2, v0, $sourceIndicesField
                    invoke-interface { v2 }, Ljava/util/List;->iterator()Ljava/util/Iterator;
                    move-result-object v2
                    :next
                    invoke-interface { v2 }, Ljava/util/Iterator;->hasNext()Z
                    move-result v3
                    if-eqz v3, :default
                    invoke-interface { v2 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                    move-result-object v3
                    iget-object v4, v1, $audioCaptionIndicesField
                    invoke-interface { v4, v3 }, Ljava/util/List;->contains(Ljava/lang/Object;)Z
                    move-result v4
                    if-eqz v4, :next
                    check-cast v3, Ljava/lang/Integer;
                    invoke-virtual { v3 }, Ljava/lang/Integer;->intValue()I
                    move-result v3
                    iget-object v4, v0, $captionTracksField
                    invoke-interface { v4, v3 }, $getMethod
                    move-result-object v4
                    check-cast v4, ${convertMethod.parameterTypes.single()}
                    invoke-direct { p0, v4 }, $convertMethod
                    move-result-object v0
                    return-object v0
                    :default
                    invoke-virtual { p0 }, $defaultSourceMethod
                    move-result-object v0
                    return-object v0
                """
            )

            "${it.classDef.type}->patch_getTranslationSource()$captionTrackType"
        }

        DefaultCaptionTrackFingerprint.classDef.apply {
            val tracksManagerField = SubtitleManagerDirectTracksFingerprint.instructionMatches[0].fieldReference
            addPatchInterface(EXTENSION_SUBTITLE_MANAGER_INTERFACE, "patch_getCaptionCatalogIdentity", """
                iget-object v0, p0, $tracksManagerField
                return-object v0
            """)

            fun addTracksGetter(name: String, tracksMethod: String) {
                addPatchInterface(
                    EXTENSION_SUBTITLE_MANAGER_INTERFACE,
                    name,
                    """
                        iget-object v0, p0, $tracksManagerField
                        if-eqz v0, :null
                        invoke-virtual { v0 }, $tracksMethod
                        move-result-object v0
                        return-object v0
                        :null
                        const/4 v0, 0x0
                        return-object v0
                    """
                )
            }

            val tracksManagerType = CaptionTracksManagerDirectTracksFingerprint.classDef.type
            if (is_21_23_or_greater) {
                addPatchInterface(
                    EXTENSION_SUBTITLE_MANAGER_INTERFACE,
                    "patch_hasSingleUnlabelledCaptionAudio",
                    """
                        iget-object v0, p0, $tracksManagerField
                        if-eqz v0, :missing
                        invoke-virtual { v0 }, $tracksManagerType->patch_hasSingleUnlabelledCaptionAudio()Z
                        move-result v0
                        return v0
                        :missing
                        const/4 v0, 0x0
                        return v0
                    """
                )
            }
            addTracksGetter(
                "patch_getDirectCaptionTracks",
                CaptionTracksManagerDirectTracksFingerprint.method.toString()
            )
            addTracksGetter(
                "patch_getAllCaptionTracks",
                "$tracksManagerType->patch_getAllCaptionTracks()Ljava/util/List;"
            )
            addTracksGetter(
                "patch_getAutoTranslateCaptionTracks",
                CaptionTracksManagerAutoTranslateTracksFingerprint.method.toString()
            )

            fun addSourceGetter(name: String, method: String) {
                addPatchInterface(
                    EXTENSION_SUBTITLE_MANAGER_INTERFACE,
                    name,
                    """
                        iget-object v0, p0, $tracksManagerField
                        if-eqz v0, :null
                        invoke-virtual { v0 }, $method
                        move-result-object v0
                        return-object v0
                        :null
                        const/4 v0, 0x0
                        return-object v0
                    """
                )
            }

            addSourceGetter("patch_getCaptionTranslationSource", translationSourceMethod)
            addSourceGetter("patch_getCurrentAudioCaptionSource", defaultSourceMethod.toString())
        }

        // Override the default caption track.

        // Hook the call site and not the default track method itself,
        // so the subtitle manager instance is available.
        val trackType = DefaultCaptionTrackFingerprint.method.returnType

        PreferredCaptionsTrackFingerprint.let {
            val subtitleManagerRegister = it.instructionMatches[0]
                .getInstruction<FiveRegisterInstruction>().registerC
            val moveResultIndex = it.instructionMatches[1].index
            val trackRegister = it.instructionMatches[1].getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstructions(
                moveResultIndex + 1,
                """
                    invoke-static { v$subtitleManagerRegister, v$trackRegister }, $EXTENSION_CLASS->getPreferredCaptionTrack($EXTENSION_SUBTITLE_MANAGER_INTERFACE$EXTENSION_CAPTION_TRACK_INTERFACE)$EXTENSION_CAPTION_TRACK_INTERFACE
                    move-result-object v$trackRegister
                    check-cast v$trackRegister, $trackType
                """
            )
        }

        // Native selection of a track, used to apply a change of the bilingual captions toggle.
        if (is_21_10_or_greater) {
            val selector = CaptionSelectionFingerprint.method
            val defaultReason = CaptionDefaultSelectionFingerprint.instructionMatches.last().fieldReference

            SetSubtitleTrackFingerprint.classDef.addPatchInterface(
                EXTENSION_SUBTITLE_MANAGER_INTERFACE,
                "patch_selectCaptionTrack",
                """
                    sget-object v0, $defaultReason
                    check-cast p1, $trackType
                    invoke-virtual { p0, p1, v0 }, $selector
                    return-void
                """
            )
        }

        val normalizeReason = if (SetSubtitleTrackFingerprint.method.parameterTypes.getOrNull(2)?.toString() == "I") """
            invoke-static { p3 }, $EXTENSION_CLASS->normalizeSelectionReason(I)I
            move-result p3
        """ else ""
        SetSubtitleTrackFingerprint.method.addInstructions(
            0,
            """
                $normalizeReason
                invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->onSetSubtitleTrack($EXTENSION_SUBTITLE_MANAGER_INTERFACE${EXTENSION_CAPTION_TRACK_INTERFACE}Ljava/lang/Enum;)$EXTENSION_CAPTION_TRACK_INTERFACE
                move-result-object p1
                check-cast p1, $trackType
            """
        )

        onCreateHook(EXTENSION_CLASS, "newVideoStarted")

        hookVideoStarted("$EXTENSION_CLASS->videoInformationLoaded()V")
    }

    finalize {
        // Other Captions patches use the original adjacent field accesses to resolve the selected track.
        val trackType = DefaultCaptionTrackFingerprint.method.returnType
        SubtitleManagerSelectedTrackFingerprint(trackType).let {
            val selected = it.instructionMatches.last()
            val store = selected.getInstruction<TwoRegisterInstruction>()
            val track = store.registerA
            val manager = store.registerB
            val parameters = "$EXTENSION_SUBTITLE_MANAGER_INTERFACE$EXTENSION_CAPTION_TRACK_INTERFACE"
            val restore = if (is_21_30_or_greater) {
                val event = $$"Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages$Event;"
                "invoke-static { v$manager, v$track, p1 }, " +
                        "$EXTENSION_CLASS->restoreRememberedTrackForEvent($parameters$event)$EXTENSION_CAPTION_TRACK_INTERFACE"
            } else {
                "invoke-static { v$manager, v$track }, " +
                        "$EXTENSION_CLASS->restoreRememberedTrack($parameters)$EXTENSION_CAPTION_TRACK_INTERFACE"
            }
            it.method.addInstructions(
                selected.index,
                """
                    $restore
                    move-result-object v$track
                    check-cast v$track, $trackType
                """
            )
        }

        // Resolve host identities before modifying either native readiness path.
        val managerClass = DefaultCaptionTrackFingerprint.classDef
        if (managerClass.interfaces.any { it.endsWith("KnownCaptionLanguages\$Dispatcher;") }) {
            installCaptionPlayerScope()
        }
        // Apply the automatic default first; an existing saved-session OFF must still win.
        val gates = listOf(SubtitleManagerDefaultTrackGateFingerprint, SubtitleManagerManifestTrackGateFingerprint)
        val callback = gates.first().method
        check(gates.all { it.method == callback } && !AccessFlags.STATIC.isSet(callback.accessFlags))
        val playback = mutableClassDefBy(callback.definingClass).fields.single {
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.type.startsWith("L") &&
                    it.type != "Ljava/lang/String;" && it.type in callback.parameterTypes
        }
        val argument = 1 + callback.parameterTypes.takeWhile { it.toString() != playback.type }
            .sumOf { if (it.toString() in setOf("J", "D")) 2 else 1 }
        val code = callback.implementation!!.instructions.toList()
        val sites = gates.map { gate ->
            val consumer = gate.instructionMatches.last().instruction.getReference<MethodReference>()
            val index = code.indices.single {
                it >= 2 && code[it].getReference<MethodReference>() == consumer &&
                        code[it - 1].opcode == Opcode.NEW_INSTANCE && code[it - 2].opcode == Opcode.IF_EQZ
            } - 2
            val enabled = code[index] as OneRegisterInstruction
            check(code[index - 1].opcode == Opcode.MOVE_RESULT &&
                    (code[index - 1] as OneRegisterInstruction).registerA == enabled.registerA)
            val policy = code.getOrNull(index - 2)?.getReference<MethodReference>()
            val insertion = if (policy?.definingClass ==
                "Lapp/morphe/extension/youtube/patches/playback/PlaybackSessionPatch;" &&
                policy.name == "restoreCaptionPreference") index - 2 else index
            insertion to enabled.registerA
        }
        // The helper copies parameters into the original register slots. Reserving their full
        // width keeps the real pX arguments intact when native code reuses those original slots.
        val (ownedCallback, prologue) = callback.addFreeRegisters(callback.numberOfParameterRegisters)
        for ((index, enabled) in sites.sortedByDescending { it.first }) {
            ownedCallback.addInstructionsAtControlFlowLabel(index + prologue, """
                move-object/from16 t0, p0
                iget-object t1, t0, $playback
                if-eqz t1, :unchanged
                move-object/from16 t2, p$argument
                if-ne t1, t2, :unchanged
                move/from16 t3, v$enabled
                invoke-static { t3, t0 }, Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch;->enableRememberedCaptions(ZLjava/lang/Object;)Z
                move-result v$enabled
                :unchanged
                nop
            """)
        }
    }
}

/** Read-only bridges from a native caption session to its owning player surface. */
private fun installCaptionPlayerScope() {
    val controller = PlayerInitFingerprint.classDef
    val manager = DefaultCaptionTrackFingerprint.classDef
    val nonceBridge = manager.methods.single { it.name == "patch_captionPlaybackNonce" }
    val nonceCall = nonceBridge.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }.single()
    val nonceGetter = manager.methods.single {
        it.name == nonceCall.name && it.parameterTypes.isEmpty() && it.returnType == nonceCall.returnType
    }
    val session = nonceGetter.implementation!!.instructions.mapNotNull { it.getReference<FieldReference>() }.single()
    val ownerGetter = controller.methods.single {
        AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) &&
                !it.name.startsWith("patch_") &&
                it.parameterTypes.isEmpty() && it.returnType == session.type
    }
    // Both concrete app views inherit the same native PlayerView/surface contract.
    val watch = PlayerTypeFingerprint.classDef
    var playerView = watch
    fun surfaceField(type: String) = mutableClassDefBy(type).fields.filter { field ->
        field.type.startsWith("L") && !field.type.startsWith("Landroid/") &&
                mutableClassDefBy(field.type).methods.let { methods ->
                    methods.any { it.returnType == "Landroid/view/Surface;" } &&
                            methods.any { it.returnType == "Landroid/view/ViewGroup;" }
                }
    }.also { check(it.size <= 1) { "Ambiguous native player surface: $type" } }.singleOrNull()
    while (surfaceField(playerView.type) == null) {
        val parent = playerView.superclass!!
        check(!parent.startsWith("Landroid/")) { "Missing native player surface" }
        playerView = mutableClassDefBy(parent)
    }
    val surface = surfaceField(playerView.type)!!
    fun isPlayerView(type: String): Boolean {
        var current = type
        while (current.startsWith("L") && !current.startsWith("Landroid/") && !current.startsWith("Ljava/")) {
            if (current == playerView.type) return true
            current = mutableClassDefBy(current).superclass ?: return false
        }
        return false
    }
    val reelType = ReelWatchPagerFingerprint.classDef.fields.map { it.type }.filter(::isPlayerView).distinct().single()
    check(reelType != watch.type)
    val surfaceClass = mutableClassDefBy(surface.type)
    check(AccessFlags.INTERFACE.isSet(surfaceClass.accessFlags))
    val viewGetter = surfaceClass.methods.single {
        AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) &&
                it.parameterTypes.isEmpty() && it.returnType == "Landroid/view/ViewGroup;"
    }
    val modalities = controller.fields.filter { field ->
        field.type.startsWith("L") && !field.type.startsWith("Ljava/") &&
                mutableClassDefBy(field.type).fields.any { it.type == surface.type }
    }
    val modality = modalities.single()
    val peer = mutableClassDefBy(modality.type).fields.single { it.type == surface.type }
    for (field in listOf(session, modality, peer)) {
        check(mutableClassDefBy(field.definingClass).fields.single { it.name == field.name }
            .let { AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) })
    }

    val sessionClasses = Fingerprint(name = "<init>", interfaces = listOf(session.type)).matchAll()
        .map { it.classDef }.distinctBy { it.type }
    check(sessionClasses.isNotEmpty())
    val ownerFields = sessionClasses.associateWith { type ->
        type.fields.filter { it.type in controller.interfaces && AccessFlags.PUBLIC.isSet(it.accessFlags)
                && !AccessFlags.STATIC.isSet(it.accessFlags) }
    }
    val wrappers = ownerFields.filterValues { it.isEmpty() }.keys
    // Newer native sessions have immutable wrappers. Reuse their own canonicalizer.
    val canonicalizer = if (wrappers.isEmpty()) null else {
        val candidates = wrappers.map { wrapper ->
            wrapper.methods.single { it.name == "<init>" && it.parameterTypes == listOf(session.type) }
                .implementation!!.instructions.filter { it.opcode == Opcode.INVOKE_STATIC }
                .mapNotNull { it.getReference<MethodReference>() }
                .filter { it.parameterTypes == listOf(session.type) && it.returnType == session.type }.distinct().single()
        }.distinct()
        val canonical = candidates.single()
        val method = mutableClassDefBy(canonical.definingClass).methods.single {
            it.name == canonical.name && it.parameterTypes == canonical.parameterTypes && it.returnType == canonical.returnType
        }
        check(AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
        val types = method.implementation!!.instructions.mapNotNull { it.getReference<TypeReference>()?.type }.toSet()
        check(wrappers.all { it.type in types }) { "Native canonicalizer does not cover all session wrappers" }
        canonical
    }
    val canonicalize = canonicalizer?.let { """
        if-eqz v0, :empty
        invoke-static { v0 }, $it
        move-result-object v0
        :empty
        nop
    """ } ?: ""
    check(ownerFields.values.any { it.isNotEmpty() }) { "Native sessions have no controller back-reference" }

    val playerInterface = $$"Lapp/morphe/extension/youtube/patches/VideoInformation$PlaybackController;"
    val hostInterface = $$"Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch$CaptionHost;"
    // All contracts above are validated before adding any scope bridge.
    manager.addPatchInterface(EXTENSION_SUBTITLE_MANAGER_INTERFACE, "patch_getCaptionNativeSession", """
        iget-object v0, p0, $session
        $canonicalize
        return-object v0
    """)
    controller.addPatchInterface(playerInterface, "patch_getCaptionSession", """
        invoke-virtual { p0 }, $ownerGetter
        move-result-object v0
        $canonicalize
        return-object v0
    """)
    val sessionInterface = $$"Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch$CaptionSession;"
    for ((type, fields) in ownerFields.filterValues { it.isNotEmpty() }) {
        // Callback interfaces may alias the same controller. Reject conflicting concrete owners.
        val aliases = fields.mapIndexed { index, field -> """
            iget-object v1, p0, $field
            instance-of v2, v1, ${controller.type}
            if-eqz v2, :next_$index
            if-eqz v0, :owner_$index
            if-ne v0, v1, :empty
            :owner_$index
            move-object v0, v1
            :next_$index
            nop
        """ }.joinToString("\n")
        type.addPatchInterface(sessionInterface, "patch_getCaptionPlayer", """
            const/4 v0, 0x0
            $aliases
            if-eqz v0, :empty
            check-cast v0, ${controller.type}
            return-object v0
            :empty
            const/4 v0, 0x0
            return-object v0
        """)
    }
    controller.addPatchInterface(playerInterface, "patch_getCaptionHostView", """
        iget-object v0, p0, $modality
        if-eqz v0, :empty
        iget-object v0, v0, $peer
        if-eqz v0, :empty
        invoke-interface { v0 }, $viewGetter
        move-result-object v0
        return-object v0
        :empty
        const/4 v0, 0x0
        return-object v0
    """)
    watch.addPatchInterface(hostInterface, "patch_isShortsCaptionHost", "const/4 v0, 0x0\nreturn v0")
    mutableClassDefBy(reelType).addPatchInterface(hostInterface, "patch_isShortsCaptionHost", "const/4 v0, 0x1\nreturn v0")
}
