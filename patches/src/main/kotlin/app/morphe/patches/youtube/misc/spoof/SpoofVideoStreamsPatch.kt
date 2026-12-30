/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.spoof

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.spoof.microGStreamSpoofingPreferences
import app.morphe.patches.shared.misc.spoof.spoofVideoStreamsPatch
import app.morphe.patches.youtube.misc.extension.hooks.YouTubeApplicationInitFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_39_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_11_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.request.mediaRequestPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.patches.youtube.video.codecs.ClientAbrStateMediaCapabilitiesFingerprint
import app.morphe.patches.youtube.video.codecs.MEDIA_CAPABILITIES_CLASS
import app.morphe.patches.youtube.video.codecs.SoftwareAv1ConditionsFingerprint
import app.morphe.patches.youtube.video.codecs.SoftwareAv1FrameRateFingerprint
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/spoof/SpoofVideoStreamsPatch;"

val spoofVideoStreamsPatch = spoofVideoStreamsPatch(
    extensionClass = EXTENSION_CLASS,
    mainActivityFingerprint = YouTubeActivityOnCreateFingerprint,
    mainActivityOnCreateFingerprints = listOf(
        YouTubeActivityOnCreateFingerprint,
        YouTubeApplicationInitFingerprint
    ),
    fixParsePlaybackResponseFeatureFlag = {
        true
    },
    fixMediaSessionFeatureFlag = {
        is_20_39_or_greater
    },
    fixReelItemWatchResponseFeatureFlag = {
        // Flag has existed since at least 20.05,
        // but only recently has been causing issues.
        is_20_31_or_greater
    },
    // 21.11 and 21.12 do not have the cuepoint list class, and pass the cuepoint list as bytes.
    restoreMissingCuepointMethod = { is_20_35_or_greater && !is_21_11_or_greater },

    block = {
        compatibleWith(COMPATIBILITY_YOUTUBE)

        dependsOn(
            sharedExtensionPatch,
            userAgentClientSpoofPatch,
            settingsPatch,
            versionCheckPatch,
            mediaRequestPatch,
            microGStreamSpoofingPatch
        )
    },

    executeBlock = {

        PreferenceScreen.MISC.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_spoof_video_streams_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOfNotNull(
                    noTitleUnsortedPreferenceCategory(microGStreamSpoofingPreferences),
                    SwitchPreference(
                        key = "morphe_spoof_video_streams",
                        titleKey = "morphe_spoof_video_streams_screen_title",
                        summary = true,
                        tag = "app.morphe.extension.shared.settings.preference.SpoofVideoStreamsSwitchPreference"
                    ),
                    ListPreference("morphe_spoof_video_streams_client_type"),
                    NonInteractivePreference(
                        // Requires a key and title but the actual text is chosen at runtime.
                        key = "morphe_spoof_video_streams_about",
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.SpoofVideoStreamsSideEffectsPreference"
                    ),
                    NonInteractivePreference(
                        key = "morphe_spoof_video_streams_sign_in_android_vr_about",
                        tag = "app.morphe.extension.youtube.settings.preference.SpoofVideoStreamsSignInPreference",
                        selectable = true,
                    ),
                    NonInteractivePreference(
                        key = "morphe_spoof_video_streams_sign_in_mweb_about",
                        tag = "app.morphe.extension.youtube.settings.preference.SpoofVideoStreamsWebsiteSignInPreference",
                        selectable = true,
                    ),
                    SwitchPreference("morphe_spoof_video_streams_av1", summary = true),
                    if (is_21_35_or_greater) {
                        SwitchPreference("morphe_allow_software_av1_decoding", summary = true)
                    } else null,
                    SwitchPreference("morphe_spoof_video_streams_player_js_quack", summary = true),
                    ListPreference("morphe_spoof_video_streams_player_js_variant"),
                    TextPreference(
                        "morphe_spoof_video_streams_player_js_scriptlets",
                        inputType = InputType.TEXT_MULTI_LINE,
                        hintKey = "morphe_spoof_video_streams_player_js_scriptlets_hint"
                    ),
                    TextPreference(
                        "morphe_spoof_video_streams_website_scriptlets",
                        inputType = InputType.TEXT_MULTI_LINE,
                        hintKey = "morphe_spoof_video_streams_website_scriptlets_hint"
                    ),
                    SwitchPreference("morphe_spoof_video_streams_stats_for_nerds"),
                )
            )
        )

        if (is_21_35_or_greater) {
            // The app has its own AV1 software decoder, which YouTube turns on for some users.
            val conditions = SoftwareAv1ConditionsFingerprint.instructionMatches

            listOf(
                conditions[1] to "useSoftwareAv1(Z)Z",
                conditions[2] to "getSoftwareAv1MaxSize(I)I",
                conditions[3] to "useSoftwareAv1(Z)Z"
            ).forEach { (match, extensionMethod) ->
                match.getMethodCalled().apply {
                    val index = indexOfFirstInstructionOrThrow(Opcode.RETURN)
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->$extensionMethod
                            move-result v$register
                        """
                    )
                }
            }

            // Only the config of the video is changed, which is the first field read.
            // The method also checks a second field.
            conditions.last().getMethodCalled().apply {
                val index = indexOfFirstInstructionOrThrow(Opcode.IGET_BOOLEAN)
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->useSoftwareAv1(Z)Z
                        move-result v$register
                    """
                )
            }

            SoftwareAv1FrameRateFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.last().index
                    val register = getInstruction<FiveRegisterInstruction>(index).registerC

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->getSoftwareAv1MaxFrameRate(I)I
                            move-result v$register
                        """
                    )
                }
            }

            val overrideMediaCapabilitiesMethod = mutableClassDefBy(MEDIA_CAPABILITIES_CLASS).addMethod(
                name = "patch_overrideMediaCapabilities",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                returnType = MEDIA_CAPABILITIES_CLASS,
                parameters = listOf(MEDIA_CAPABILITIES_CLASS),
                smali = """
                    invoke-static { p0 }, $EXTENSION_CLASS->overrideMediaCapabilities(Lcom/google/protobuf/MessageLite;)[B
                    move-result-object v0
                    if-eqz v0, :keep
                    invoke-static { }, $MEDIA_CAPABILITIES_CLASS->getDefaultInstance()$MEDIA_CAPABILITIES_CLASS
                    move-result-object v1
                    invoke-static { v1, v0 }, ${parseByteArrayMethodRef.get()!!}
                    move-result-object v0
                    check-cast v0, $MEDIA_CAPABILITIES_CLASS
                    return-object v0
                    :keep
                    return-object p0
                """
            )

            ClientAbrStateMediaCapabilitiesFingerprint.matchAll().forEach {
                it.method.apply {
                    // The video quality patch can also change this method.
                    val index = indexOfFirstInstructionOrThrow {
                        opcode == Opcode.IPUT_OBJECT
                                && getReference<FieldReference>()?.type == MEDIA_CAPABILITIES_CLASS
                    }
                    val register = getInstruction<TwoRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $overrideMediaCapabilitiesMethod
                            move-result-object v$register
                        """
                    )
                }
            }
        }
    }
)
