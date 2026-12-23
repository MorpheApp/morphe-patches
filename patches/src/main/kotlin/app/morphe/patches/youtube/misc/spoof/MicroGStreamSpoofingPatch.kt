/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.spoof

import app.morphe.patches.shared.misc.spoof.microGStreamSpoofingPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

internal val microGStreamSpoofingPatch = microGStreamSpoofingPatch(
    originalAppPackageName = COMPATIBILITY_YOUTUBE.packageName!!,
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch
        )
    }
)
