/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2695
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.refreshrate

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.refreshrate.baseAppRefreshRatePatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/AppRefreshRatePatch;"
private const val BASE_EXTENSION_CLASS = "Lapp/morphe/extension/shared/patches/BaseAppRefreshRatePatch;"

/**
 * Requests the frame rate of the video for the surface of the player.
 */
private object SurfaceFrameRateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/view/Surface;", "F"),
    filters = listOf(
        string("Failed to call Surface.setFrameRate")
    )
)

@Suppress("unused")
val appRefreshRatePatch = baseAppRefreshRatePatch(
    preferenceScreen = PreferenceScreen.APPEARANCE,
    useRefreshRateType = true,
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },
    executeBlock = {
        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->" +
                    "initialize(Landroid/app/Activity;)V",
        )

        SurfaceFrameRateFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $BASE_EXTENSION_CLASS->getVideoFrameRate(F)F
                move-result p1
            """
        )
    }
)
