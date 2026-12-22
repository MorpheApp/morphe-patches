/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6855
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.marquee

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_50_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.insertLiteralOverride
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/RevertYouTubeMarqueePatch;"
private const val OVERRIDE_METHOD =
    "$EXTENSION_CLASS->revertYouTubeMarquee(Z)Z"

@Suppress("unused")
val revertYouTubeMarqueePatch = patch(
    name = "Revert YouTube Marquee",
    description = "Adds an option to revert the YouTube Marquee font to the previous typography. " +
            "This patch works with YouTube 21.50 and newer."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        if (!is_21_50_or_greater) {
            Logger.getLogger(this::class.java.name).warning(
                "Revert YouTube Marquee requires YouTube 21.50 or newer."
            )
            return@execute
        }

        PreferenceScreen.APPEARANCE.addPreferences(
            SwitchPreference("morphe_revert_youtube_marquee", summary = true)
        )

        listOf(
            YouTubeMarqueeProviderEnabledFingerprint,
            YouTubeMarqueePreloadFlagFingerprint,
            YouTubeMarqueePivotBarFlagFingerprint,
            YouTubeMarqueeHeadlineFlagFingerprint,
            YouTubeMarqueeDisplayFlagFingerprint,
            YouTubeMarqueeTypographyFlagFingerprint,
            YouTubeMarqueeTypographyResolverFlagFingerprint
        ).forEach { fingerprint ->
            fingerprint.method.insertLiteralOverride(
                fingerprint.instructionMatches.first().index,
                OVERRIDE_METHOD
            )
        }

        YouTubeMarqueeClientConfigFingerprint.let { fingerprint ->
            fingerprint.instructionMatches.asReversed().forEach { match ->
                fingerprint.method.insertLiteralOverride(
                    match.index,
                    OVERRIDE_METHOD
                )
            }
        }
    }
}
