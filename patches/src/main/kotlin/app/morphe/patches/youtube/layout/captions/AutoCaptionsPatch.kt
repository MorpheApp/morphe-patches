/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.p0Register
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.information.onCreateHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch;"
private const val EXTENSION_KNOWN_LANGUAGES_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages;"
private const val EXTENSION_SUBTITLE_MANAGER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$SubtitleManagerInterface;"
private const val EXTENSION_CAPTION_TRACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$CaptionTrackInterface;"

internal val autoCaptionsPatch = patch(
    description = "Adds an option to disable captions from being automatically enabled.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        startVideoInformerPatch,
        videoInformationPatch,
        // Adds the subtitle manager and caption track interfaces.
        preferredCaptionLanguagePatch
    )

    execute {
        settingsMenuCaptionGroup.add(
            ListPreference(
                "morphe_auto_captions_style",
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionVisibilityPreference",
            )
        )
        settingsMenuCaptionGroup.add(
            NonInteractivePreference(
                "morphe_caption_reset_cc",
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionVisibilityResetPreference",
                selectable = true,
                // The summary is set by the preference class.
                summaryKey = null,
            )
        )
        settingsMenuCaptionGroup.add(
            NonInteractivePreference(
                "morphe_caption_known_audio_languages",
                tag = "app.morphe.extension.youtube.settings.preference.captions.KnownCaptionLanguagesPreference",
                selectable = true,
                // The summary is set by the preference class.
                summaryKey = null,
            )
        )

        val trackType = DefaultCaptionTrackFingerprint.method.returnType

        // The audio track change matches the selected track field of the subtitle manager.
        val audioTrackChange = CaptionTracksManagerTranslationSourceFingerprint.let {
            CaptionAudioTrackChangeFingerprint(
                it.instructionMatches[0].fieldReference,
                it.instructionMatches[1].fieldReference,
                trackType
            )
        }
        val isForcedTrackMethod = audioTrackChange.instructionMatches[8].methodReference

        SubtitleManagerFingerprint.let {
            it.classDef.addMethod(
                name = "patch_disableAutoCaptions",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = "Z",
                parameters = listOf(trackType, "Z"),
                smali = """
                    invoke-static { p1 }, $isForcedTrackMethod
                    move-result v0
                    invoke-static { p0, p1, p2, v0 }, $EXTENSION_CLASS->disableAutoCaptions($EXTENSION_SUBTITLE_MANAGER_INTERFACE${EXTENSION_CAPTION_TRACK_INTERFACE}ZZ)Z
                    move-result v0
                    return v0
                """
            )

            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                val trackRegister = it.instructionMatches[2].getInstruction<FiveRegisterInstruction>().registerC
                check(trackRegister != register && p0Register < 16) { "Unexpected registers" }

                addInstructions(
                    index,
                    """
                        invoke-virtual { p0, v$trackRegister, v$register }, ${it.classDef.type}->patch_disableAutoCaptions(${trackType}Z)Z
                        move-result v$register
                    """
                )

                // Read at the start of the method, before the hook above, so its index is not moved by it.
                val reasonIndex = it.instructionMatches.first().index
                val reasonRegister = getInstruction<TwoRegisterInstruction>(reasonIndex).registerA

                addInstruction(
                    reasonIndex + 1,
                    "invoke-static { v$reasonRegister }, $EXTENSION_CLASS->setCaptionSelectionReason(I)V"
                )
            }
        }

        // When the audio track changes, YouTube selects the track of the new audio track that matches
        // the selected track. If the track was hidden because the audio is in a known language,
        // the hidden track is used so the captions of the new audio track are shown.
        audioTrackChange.let {
            val selectedTrack = it.instructionMatches.last()
            val trackRegister = selectedTrack.getInstruction<TwoRegisterInstruction>().registerA
            val subtitleManagerRegister = selectedTrack.getInstruction<TwoRegisterInstruction>().registerB

            check(trackRegister < 16 && subtitleManagerRegister < 16) { "Unexpected registers" }
            it.method.addInstructions(
                selectedTrack.index + 1,
                """
                    invoke-static { v$subtitleManagerRegister, v$trackRegister }, $EXTENSION_KNOWN_LANGUAGES_CLASS->restoreHiddenTrack(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$trackRegister
                    check-cast v$trackRegister, $trackType
                """
            )
        }

        // Same method as the hook above, so it is matched again after it changed the method.
        SubtitleManagerForcedTrackFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->showForcedCaptions(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        onCreateHook(EXTENSION_CLASS, "newVideoStarted")

        hookVideoStarted("$EXTENSION_CLASS->videoInformationLoaded()V")

        NoVolumeCaptionsFeatureFlagFingerprint.matchAll().forEach {
            // 21.30+ inlines the flag lookup and must patch ~4 places.
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$EXTENSION_CLASS->disableMuteAutoCaptions(Z)Z"
            )
        }
    }
}
