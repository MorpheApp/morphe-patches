package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patches.shared.misc.audio.tracks.VideoFormatsMaxFrameRateFlagFingerprint
import app.morphe.patches.shared.misc.audio.tracks.forceOriginalAudioPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_26_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/ForceOriginalAudioPatch;"

val forceOriginalAudioPatch = forceOriginalAudioPatch(
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            versionCheckPatch,
            // The playback speed.
            videoInformationPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },
    // Localized audio track flag was removed in 21.26+
    fixUseLocalizedAudioTrackFlag = { !is_21_26_or_greater },
    executeBlock = {
        // Disable the feature flag that sets the decoder operating rate for the frame rate of the video
        // (30 fps without it), up to 1x playback speed. The frame rate can be overridden when the app
        // returns from the background, and that limits the available video qualities to 480p.
        // Faster playback of 60 fps videos needs the frame rate, otherwise the decoder drops most frames.
        // The flag is overridden where the getter of the frame rate reads it, which the player calls
        // again when the playback speed changes.
        // Removed in 21.45+, where the frame rate is always used.
        if (!is_21_45_or_greater) {
            val override = "$EXTENSION_CLASS->disableVideoFormatsMaxFrameRate(Z)Z"

            if (is_20_51_or_greater) {
                VideoFormatsMaxFrameRateGetterFingerprint.let {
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
            } else {
                // The getter reads the flag itself.
                VideoFormatsMaxFrameRateFlagFingerprint.let {
                    it.method.insertLiteralOverride(it.instructionMatches.first().index, override)
                }
            }
        }
    },
    forcedServerAdaptiveStreaming = { is_21_26_or_greater },
    shortsQualityMenuController = true,
    mainActivityOnCreateFingerprint = YouTubeActivityOnCreateFingerprint,
    subclassExtensionClassDescriptor = EXTENSION_CLASS,
    preferenceScreen = PreferenceScreen.VIDEO_AUDIO,
)
