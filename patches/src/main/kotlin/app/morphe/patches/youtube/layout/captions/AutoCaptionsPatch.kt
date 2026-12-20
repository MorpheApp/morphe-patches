/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5739
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.information.onCreateHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch;"

internal val autoCaptionsPatch = patch(
    description = "Adds an option to disable captions from being automatically enabled.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        startVideoInformerPatch,
        videoInformationPatch,
        versionCheckPatch,
    )

    execute {
        settingsMenuCaptionGroup.add(ListPreference(
            "morphe_auto_captions_style",
            tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionVisibilityPreference",
        ))
        settingsMenuCaptionGroup.addAll(listOf(
            SwitchPreference("morphe_caption_channel_memory", summary = true),
            captionChannelMemoryResetPreference("morphe_caption_channel_memory_reset"),
        ))

        // Known languages use the audio accepted for playback, which is hooked in 21.30+.
        if (is_21_30_or_greater) {
            installKnownCaptionAudioHooks()
            settingsMenuCaptionGroup.add(NonInteractivePreference(
                "morphe_caption_known_audio_languages",
                tag = "app.morphe.extension.youtube.settings.preference.captions.KnownCaptionLanguagesPreference",
                selectable = true,
                summaryKey = "morphe_caption_known_audio_languages_summary",
            ))
        }

        SubtitleManagerFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                val call = if (is_21_30_or_greater) {
                    installKnownCaptionDispatch(index, register)
                } else {
                    val read = it.instructionMatches.first()
                    val reason = read.getInstruction<TwoRegisterInstruction>().registerA
                    if (validate) {
                        // Native dispatch keeps the event reason live from its first field read to this gate.
                        val prefix = implementation!!.instructions.toList().subList(read.index + 1, index)
                        check(prefix.none { op -> op.opcode.setsRegister() && (op as OneRegisterInstruction).let { dest ->
                            dest.registerA == reason || op.opcode.setsWideRegister() && dest.registerA + 1 == reason
                        } }) { "Legacy caption reason overwritten before visibility gate" }
                    }
                    "invoke-static { p0, v$reason, v$register }, $EXTENSION_CLASS->disableAutoCaptions(${EXTENSION_SUBTITLE_MANAGER_INTERFACE}IZ)Z"
                }
                addInstructions(
                    index,
                    """
                        $call
                        move-result v$register
                    """
                )
            }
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
                        invoke-static { p0, v$register }, $EXTENSION_CLASS->showForcedCaptions(${EXTENSION_SUBTITLE_MANAGER_INTERFACE}Z)Z
                        move-result v$register
                    """
                )
            }
        }

        if (!is_21_30_or_greater) {
            // These dispatchers expose no controller. Retain the original startup window.
            onCreateHook(EXTENSION_CLASS, "newVideoStarted")
            hookVideoStarted("$EXTENSION_CLASS->videoInformationLoaded()V")
        }

        // Modern hosts also read the switch while constructing listeners, before a player
        // is known. Apply manual CC choices only when the owning manager selects a track.
        val muteHook = if (is_21_30_or_greater) "enableMuteListener" else "disableMuteAutoCaptions"
        NoVolumeCaptionsFeatureFlagFingerprint.matchAll().forEach {
            // 21.30+ inlines the flag lookup and must patch ~4 places.
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$EXTENSION_CLASS->$muteHook(Z)Z"
            )
        }
    }
}

/**
 * Forgets saved caption choices of channels. The key selects the choice.
 */
internal fun captionChannelMemoryResetPreference(key: String) = NonInteractivePreference(
    key = key,
    tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionChannelMemoryResetPreference",
    selectable = true,
)
