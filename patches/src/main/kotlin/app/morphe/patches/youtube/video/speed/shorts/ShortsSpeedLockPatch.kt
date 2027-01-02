/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6811
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.speed.shorts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.literal
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_13_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.speed.custom.customPlaybackSpeedPatch
import app.morphe.patches.youtube.video.speed.settingsMenuShortsSpeedGroup
import app.morphe.util.insertLiteralOverride

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/playback/speed/ShortsSpeedLockPatch;"

/**
 * Speed lock of the app, which only some accounts have. 21.13+
 */
internal object ShortsSpeedmasterLockFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45769270L)
    )
)

internal val shortsSpeedLockPatch = patch(
    description = "Adds an option to hold the side of a Short to play faster, and slide down to keep that speed.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
        customPlaybackSpeedPatch,
        engagementPanelHookPatch,
        versionCheckPatch,
    )

    execute {
        settingsMenuShortsSpeedGroup.add(
            SwitchPreference("morphe_shorts_speed_lock", summary = true)
        )

        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->initialize(Landroid/app/Activity;)V"
        )

        // The lock of the app keeps the faster speed if the finger moves down by only 50 pixels
        // while a Short is held, and holding and releasing the Short again does not end it.
        // The setting of this patch adds a lock with a longer slide that a swipe down ends.
        if (is_21_13_or_greater) {
            ShortsSpeedmasterLockFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(it.instructionMatches.first().index, false)
            }
        }
    }
}
