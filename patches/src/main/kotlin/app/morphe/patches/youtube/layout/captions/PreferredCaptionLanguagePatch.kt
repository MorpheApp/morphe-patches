/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_10_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.information.onCreateHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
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
        videoInformationPatch
    )

    execute {
        settingsMenuCaptionGroup.add(
            NonInteractivePreference(
                "morphe_caption_language_order",
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionLanguageOrderPreference",
                selectable = true,
                // The summary is set by the preference class.
                summaryKey = null,
            )
        )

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
        val trackType = DefaultCaptionTrackFingerprint.method.returnType
        val defaultSourceMethod = CaptionTracksManagerDefaultSourceFingerprint.method
        val translationSourceMethod = CaptionTracksManagerTranslationSourceFingerprint.let {
            val metadataField = it.instructionMatches[0].fieldReference
            val audioTrackField = it.instructionMatches[1].fieldReference
            val sourceIndicesField = it.instructionMatches[5].fieldReference
            val audioCaptionIndicesField = it.instructionMatches[8].fieldReference
            val captionTracksField = it.instructionMatches[10].fieldReference
            val getMethod = it.instructionMatches[11].methodReference
            val convertMethod = it.instructionMatches[12].methodReference

            val audioTrackChange = CaptionAudioTrackChangeFingerprint(metadataField, audioTrackField, trackType)
            val audioTracksField = audioTrackChange.instructionMatches[1].fieldReference
            val audioTrackIdField = audioTrackChange.instructionMatches[4].fieldReference

            it.classDef.addMethod(
                name = "patch_getCaptionAudioTrackIds",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = "Ljava/util/List;",
                smali = """
                    iget-object v0, p0, $metadataField
                    if-eqz v0, :done
                    iget-object v1, v0, $audioTracksField
                    new-instance v0, Ljava/util/ArrayList;
                    invoke-direct { v0 }, Ljava/util/ArrayList;-><init>()V
                    invoke-interface { v1 }, Ljava/util/List;->iterator()Ljava/util/Iterator;
                    move-result-object v1
                    :next
                    invoke-interface { v1 }, Ljava/util/Iterator;->hasNext()Z
                    move-result v2
                    if-eqz v2, :done
                    invoke-interface { v1 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                    move-result-object v2
                    check-cast v2, ${audioTrackField.type}
                    iget-object v2, v2, $audioTrackIdField
                    invoke-virtual { v0, v2 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                    goto :next
                    :done
                    return-object v0
                """
            )

            it.classDef.addMethod(
                name = "patch_getCurrentCaptionAudioTrackId",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = "Ljava/lang/String;",
                smali = """
                    iget-object v0, p0, $audioTrackField
                    if-eqz v0, :null
                    iget-object v0, v0, $audioTrackIdField
                    return-object v0
                    :null
                    const/4 v0, 0x0
                    return-object v0
                """
            )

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
            addTracksGetter(
                "patch_getCaptionAudioTrackIds",
                "$tracksManagerType->patch_getCaptionAudioTrackIds()Ljava/util/List;"
            )
            addTracksGetter(
                "patch_getCurrentCaptionAudioTrackId",
                "$tracksManagerType->patch_getCurrentCaptionAudioTrackId()Ljava/lang/String;"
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

            // The tracks manager is replaced for each video, so it identifies the current track list.
            addPatchInterface(
                EXTENSION_SUBTITLE_MANAGER_INTERFACE,
                "patch_getCaptionCatalogIdentity",
                """
                    iget-object v0, p0, $tracksManagerField
                    return-object v0
                """
            )
        }

        // Override the default caption track.

        // Hook the call site and not the default track method itself,
        // so the subtitle manager instance is available.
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

        SetSubtitleTrackFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->onSetSubtitleTrack($EXTENSION_SUBTITLE_MANAGER_INTERFACE${EXTENSION_CAPTION_TRACK_INTERFACE}Ljava/lang/Enum;)$EXTENSION_CAPTION_TRACK_INTERFACE
                move-result-object p1
                check-cast p1, $trackType
            """
        )

        onCreateHook(EXTENSION_CLASS, "newVideoStarted")

        hookVideoStarted("$EXTENSION_CLASS->videoInformationLoaded()V")
    }

    finalize {
        // Other caption patches match the selected track field next to the instructions before it,
        // so the track is changed after all of them are applied.
        SubtitleManagerSelectedTrackFingerprint(DefaultCaptionTrackFingerprint.method.returnType).let {
            val trackStore = it.instructionMatches.last()
            val trackRegister = trackStore.getInstruction<TwoRegisterInstruction>().registerA
            val subtitleManagerRegister = trackStore.getInstruction<TwoRegisterInstruction>().registerB

            it.method.addInstructions(
                trackStore.index,
                """
                    invoke-static { v$subtitleManagerRegister, v$trackRegister }, $EXTENSION_CLASS->restoreRememberedTrack($EXTENSION_SUBTITLE_MANAGER_INTERFACE$EXTENSION_CAPTION_TRACK_INTERFACE)$EXTENSION_CAPTION_TRACK_INTERFACE
                    move-result-object v$trackRegister
                    check-cast v$trackRegister, ${DefaultCaptionTrackFingerprint.method.returnType}
                """
            )
        }
    }
}
