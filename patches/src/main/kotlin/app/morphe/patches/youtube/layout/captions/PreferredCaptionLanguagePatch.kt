/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_10_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.Reference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch;"
private const val AUTO_CAPTIONS_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch;"
private const val EXTENSION_SUBTITLE_MANAGER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$SubtitleManagerInterface;"
private const val EXTENSION_CAPTION_TRACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$CaptionTrackInterface;"
private const val EXTENSION_SELECTION_CONTROLLER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$SelectionController;"

internal val preferredCaptionLanguagePatch = patch(
    description = "Adds an option to automatically select captions in your preferred language " +
            "(provider subtitles first, then auto-translated).",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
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

            fun addNullableGetter(name: String, method: String) {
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
            addNullableGetter(
                "patch_getDirectCaptionTracks",
                CaptionTracksManagerDirectTracksFingerprint.method.toString()
            )
            addNullableGetter(
                "patch_getAllCaptionTracks",
                "$tracksManagerType->patch_getAllCaptionTracks()Ljava/util/List;"
            )
            addNullableGetter(
                "patch_getAutoTranslateCaptionTracks",
                CaptionTracksManagerAutoTranslateTracksFingerprint.method.toString()
            )

            addNullableGetter("patch_getCaptionTranslationSource", translationSourceMethod)
            addNullableGetter("patch_getCurrentAudioCaptionSource", defaultSourceMethod.toString())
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

        installViewerCaptionCommands(trackType)

        // 20.51+ passes the reason of the selection.
        val setterArgs = if (is_20_51_or_greater) "p0 .. p3" else "p0 .. p2"
        val reasonType = if (is_20_51_or_greater) "I" else ""
        val normalizeReason = if (is_20_51_or_greater) {
            """
                invoke-static { p3 }, $EXTENSION_CLASS->normalizeSelectionReason(I)I
                move-result p3
            """
        } else {
            ""
        }
        SetSubtitleTrackFingerprint.method.addInstructions(
            0,
            """
                $normalizeReason
                invoke-static/range { $setterArgs }, $EXTENSION_CLASS->onSetSubtitleTrack($EXTENSION_SUBTITLE_MANAGER_INTERFACE${EXTENSION_CAPTION_TRACK_INTERFACE}Ljava/lang/Enum;$reasonType)$EXTENSION_CAPTION_TRACK_INTERFACE
                move-result-object p1
                check-cast p1, $trackType
            """
        )
    }

    finalize {
        // Other Captions patches use the original adjacent field accesses to resolve the selected track.
        val trackType = DefaultCaptionTrackFingerprint.method.returnType
        SubtitleManagerSelectedTrackFingerprint(trackType).let {
            val selected = it.instructionMatches.last()
            it.classDef.addPatchInterface(
                EXTENSION_SUBTITLE_MANAGER_INTERFACE,
                "patch_getSelectedCaptionTrack",
                """
                    iget-object v0, p0, ${selected.fieldReference}
                    return-object v0
                """
            )
            val store = selected.getInstruction<TwoRegisterInstruction>()
            val track = store.registerA
            val manager = store.registerB
            val parameters = "$EXTENSION_SUBTITLE_MANAGER_INTERFACE$EXTENSION_CAPTION_TRACK_INTERFACE"
            val event = $$"Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages$Event;"
            if (!is_21_30_or_greater) {
                val reason = SubtitleManagerFingerprint.instructionMatches.first().fieldReference
                require(reason.type == "I" && reason.definingClass == it.method.parameterTypes.single())
                mutableClassDefBy(reason.definingClass).addPatchInterface(event, "patch_captionSelectionReason", reason)
            }
            val restore = "invoke-static { v$manager, v$track, p1 }, " +
                    "$EXTENSION_CLASS->restoreRememberedTrackForEvent($parameters$event)$EXTENSION_CAPTION_TRACK_INTERFACE"
            it.method.addInstructions(
                selected.index,
                """
                    $restore
                    move-result-object v$track
                    check-cast v$track, $trackType
                """
            )
        }

        // Restore the remembered caption visibility when a video loads.
        // Both gates are in the same method. Miniplayer can have hooked them already,
        // so they are matched again in the method with cloned parameters.
        // Native code reuses the original parameter registers, and the cloned ones keep the arguments.
        val gates = listOf(SubtitleManagerDefaultTrackGateFingerprint, SubtitleManagerManifestTrackGateFingerprint)
        val gateMethod = gates.first().method
        val playbackType = gateMethod.parameterTypes.first().toString()
        val playback = gates.first().classDef.fields.single { it.type == playbackType }
        gateMethod.cloneParameters()
        gates.forEach { it.clearMatch() }
        gates.sortedByDescending { it.instructionMatches[1].index }.forEach {
            val enabled = it.instructionMatches[1]
            val enabledRegister = enabled.getInstruction<OneRegisterInstruction>().registerA

            // Before the Miniplayer hook, so the playback session it restores still wins.
            it.method.addInstructionsAtControlFlowLabel(
                enabled.index + 1,
                """
                    move-object/from16 t0, p0
                    iget-object t1, t0, $playback
                    if-eqz t1, :unchanged
                    move-object/from16 t2, p1
                    if-ne t1, t2, :unchanged
                    invoke-static { v$enabledRegister, t0 }, $AUTO_CAPTIONS_CLASS->enableRememberedCaptions(Z$EXTENSION_SUBTITLE_MANAGER_INTERFACE)Z
                    move-result v$enabledRegister
                    :unchanged
                    nop
                """
            )
        }
    }
}

/** Resolve both viewer entry points before injecting either. A partial pair can forget explicit CC OFF. */
private fun installViewerCaptionCommands(track: String) {
    val setter = SetSubtitleTrackFingerprint.originalMethod
    val selector = if (is_20_51_or_greater) CaptionSelectionFingerprint.originalMethod else setter
    val selectionType = setter.parameterTypes[1].toString()
    val forward = Fingerprint(
        returnType = "V",
        parameters = listOf(track, selectionType),
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = selector.definingClass),
            methodCall(reference = { selector }, location = MatchAfterImmediately()),
            opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
        )
    ).matchAll(1..1).single()
    val facade = forward.originalMethod

    fun enumField(name: String) = Fingerprint(
        definingClass = selectionType,
        name = "<clinit>",
        filters = listOf(
            string(name),
            methodCall(name = "<init>"),
            fieldAccess(opcode = Opcode.SPUT_OBJECT, type = selectionType, location = MatchAfterImmediately()),
        )
    ).matchAll(1..1).single().instructionMatches.last().fieldReference

    val preferred = enumField("PREFERRED_TRACK")
    val default = enumField("DEFAULT")
    fun facadeCall() = methodCall(reference = { facade }, location = MatchAfterImmediately())

    val menu = Fingerprint(
        definingClass = facade.definingClass,
        returnType = "V",
        parameters = listOf(track),
        filters = listOf(
            fieldAccess(reference = { preferred }),
            facadeCall(),
            opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
        )
    ).matchAll(1..1).single()

    // Toggle callback accepts the native catalog and selects either its OFF row or a displayable row.
    val button = Fingerprint(
        returnType = "V",
        parameters = listOf("Ljava/util/List;"),
        filters = listOf(
            methodCall(definingClass = "Ljava/util/List;", name = "size"),
            methodCall(definingClass = "Ljava/util/List;", name = "get"),
            fieldAccess(reference = { default }),
            facadeCall(),
            fieldAccess(reference = { default }),
            facadeCall(),
        )
    ).matchAll(1..1).single()

    forward.classDef.addPatchInterface(
        EXTENSION_SELECTION_CONTROLLER_INTERFACE,
        "patch_getSelectionManager",
        forward.instructionMatches.first().fieldReference
    )

    fun hook(site: Match, matchIndex: Int, extensionMethod: String) {
        val call = site.instructionMatches[matchIndex]
        val (controllerRegister, trackRegister) = call.instruction.registersUsed
        site.method.addInstructionsAtControlFlowLabel(
            call.index,
            "invoke-static { v$controllerRegister, v$trackRegister }, $EXTENSION_CLASS->$extensionMethod(" +
                    "$EXTENSION_SELECTION_CONTROLLER_INTERFACE$EXTENSION_CAPTION_TRACK_INTERFACE)V"
        )
    }

    hook(menu, 1, "onPreferredTrack")
    // Last index first, so the earlier index stays valid.
    hook(button, 5, "onCaptionButton")
    hook(button, 3, "onCaptionButton")
}
