/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6855
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.font

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_32_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.insertLiteralOverride
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/RestoreOldYouTubeFontPatch;"

@Suppress("unused")
val restoreOldYouTubeFontPatch = patch(
    name = "Restore old YouTube font",
    description = "Adds an option to use the previous YouTube font instead of the new YouTube Marquee font. " +
            "This patch works with YouTube 21.32 and newer."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // Older versions do not have the new font.
        if (!is_21_32_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Restore old YouTube font' requires YouTube 21.32+"
            )
        }

        PreferenceScreen.APPEARANCE.addPreferences(
            SwitchPreference("morphe_restore_old_youtube_font", summary = true)
        )

        YouTubeMarqueeFeatureFlagFingerprint.matchAllMethodIndicesForEach { index ->
            insertLiteralOverride(index, "$EXTENSION_CLASS->useNewFont(Z)Z")
        }
    }
}
