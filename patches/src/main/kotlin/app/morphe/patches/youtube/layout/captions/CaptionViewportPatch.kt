/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.videoformat.hookAdaptiveFormat
import app.morphe.patches.youtube.layout.player.fullscreen.hookWatchPlayerViewLayout
import app.morphe.patches.youtube.layout.player.fullscreen.playerVideoViewPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_10_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.video.format.videoFormatPatch
import app.morphe.patches.youtube.video.videoid.hookBackgroundPlayVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionViewportPatch;"

internal val captionViewportPatch = patch(
    description = "Measures and places captions relative to the visible video in the watch player.",
) {
    dependsOn(versionCheckPatch, videoFormatPatch, videoIdPatch, playerTypeHookPatch, playerVideoViewPatch)

    execute {
        if (!is_21_10_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "Caption viewport requires YouTube 21.10+"
            )
        }

        hookBackgroundPlayVideoId("$EXTENSION_CLASS->onVideoId(Ljava/lang/String;)V")
        hookAdaptiveFormat("$EXTENSION_CLASS->onFormats")

        settingsMenuCaptionGroup.add(
            NonInteractivePreference(
                "morphe_caption_appearance_editor",
                summaryKey = null,
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionAppearancePreference",
                selectable = true,
            )
        )
        if (is_21_15_or_greater) {
            hookWatchPlayerViewLayout(EXTENSION_CLASS)
            setExtensionIsPatchIncluded("Lapp/morphe/extension/youtube/patches/captions/NekoCapPlayback;")
            setExtensionIsPatchIncluded(
                "Lapp/morphe/extension/youtube/settings/preference/captions/CaptionAppearancePreference;"
            )
        }

        // Font size is calculated from the overlay size. Use the height of the fitted video instead.
        CaptionFontSizeFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p2, p3 }, $EXTENSION_CLASS->normalizeHeight(Landroid/view/View;II)I
                move-result p3
            """
        )

        // All native font paths end at this setter, including overrides of the base formula.
        CaptionWindowFontSizeFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->scaleFontSize(Landroid/view/View;F)F
                move-result p1
            """
        )
    }
}
