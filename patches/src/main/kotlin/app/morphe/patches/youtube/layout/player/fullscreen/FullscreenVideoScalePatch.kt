/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2616
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.player.fullscreen

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.videoformat.hookAdaptiveFormat
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.initializeLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.legacyPlayerControlsPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.format.videoFormatPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS_VIDEO_SCALE =
    "Lapp/morphe/extension/youtube/patches/FullscreenVideoScalePatch;"
private const val EXTENSION_PLAYER_VIEW_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/FullscreenVideoScalePatch$PlayerViewInterface;"
private const val EXTENSION_SCALE_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/FullscreenVideoScaleButton;"
private const val EXTENSION_ALIGNMENT_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/FullscreenVideoAlignmentButton;"

private val fullscreenVideoScaleResourcePatch = patch {
    dependsOn(
        settingsPatch,
        legacyPlayerControlsPatch
    )

    execute {
        copyPlayerButtonIcons(
            "fullscreenvideoscalebutton",
            "morphe_fullscreen_video_scale_fit",
            "morphe_fullscreen_video_scale_stretch",
            "morphe_fullscreen_video_scale_zoom",
            "morphe_fullscreen_video_alignment_top",
            "morphe_fullscreen_video_alignment_center",
            "morphe_fullscreen_video_alignment_bottom"
        )

        addLegacyBottomControl("fullscreenvideoscalebutton")
    }
}

internal val playerVideoViewPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        PlayerViewConstructorFingerprint.let {
            val videoViewField = it.instructionMatches.last().fieldReference

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_PLAYER_VIEW_INTERFACE,
                    "patch_getVideoView",
                    videoViewField
                )
            }
        }
    }
}

/** Calls onPlayerViewLayout(View) of the extension class after the watch player view is laid out. */
internal fun hookWatchPlayerViewLayout(extensionClass: String) {
    YouTubePlayerViewOnLayoutFingerprint.method.apply {
        findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
            addInstructionsAtControlFlowLabel(
                index,
                "invoke-static/range { p0 .. p0 }, $extensionClass->onPlayerViewLayout(Landroid/view/View;)V"
            )
        }
    }
}

@Suppress("unused")
val fullscreenVideoScalePatch = patch(
    name = "Fullscreen video scale",
    description = "Adds options to stretch or zoom videos to fill the screen in fullscreen mode, " +
            "or to align videos to the top or bottom of the screen.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTypeHookPatch,
        playerOverlayButtonsSettingsPatch,
        playerOverlayButtonsHookPatch,
        legacyPlayerControlsPatch,
        videoFormatPatch,
        playerVideoViewPatch,
        fullscreenVideoScaleResourcePatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.VIDEO.addPreferences(
            ListPreference("morphe_fullscreen_video_scale"),
            ListPreference("morphe_fullscreen_video_alignment")
        )

        addPlayerOverlayPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_fullscreen_video_scale_button", summary = true),
                SwitchPreference("morphe_fullscreen_video_scale_button_fullscreen_only", summary = true),
                SwitchPreference("morphe_fullscreen_video_alignment_button", summary = true)
            )
        )

        listOf(EXTENSION_SCALE_BUTTON, EXTENSION_ALIGNMENT_BUTTON).forEach { button ->
            addPlayerBottomButton(button)
            initializeLegacyBottomControl(button)
        }

        hookAdaptiveFormat("$EXTENSION_CLASS_VIDEO_SCALE->setVideoAspectRatio")

        YouTubePlayerOverlaysLayoutConstructorFingerprint.matchAll().forEach {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { p0 }, $EXTENSION_CLASS_VIDEO_SCALE->" +
                        "attachPlayerOverlay(Landroid/view/View;)V"
            )
        }

        hookWatchPlayerViewLayout(EXTENSION_CLASS_VIDEO_SCALE)
    }
}
