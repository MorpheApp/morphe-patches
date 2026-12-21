/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6811
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.speed.shorts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.speed.custom.customPlaybackSpeedPatch
import app.morphe.patches.youtube.video.speed.settingsMenuShortsSpeedGroup
import com.android.tools.smali.dexlib2.AccessFlags

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/playback/speed/ShortsSpeedLockPatch;"

private object ShortsPlayerStateSetOpenFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/youtube/shared/ShortsPlayerState;",
    name = "setOpen",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf("Z")
)

internal val shortsSpeedLockPatch = patch(
    description = "Adds Instagram Reels-style hold and slide down to lock 2x speed in Shorts.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
        customPlaybackSpeedPatch,
    )

    execute {
        settingsMenuShortsSpeedGroup.add(
            SwitchPreference("morphe_shorts_speed_lock", summary = true)
        )

        ShortsPlayerStateSetOpenFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onShortsStateChanged(Z)V"
        )
    }
}
