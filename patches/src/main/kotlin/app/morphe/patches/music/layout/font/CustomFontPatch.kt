/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3718
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.font

import app.morphe.patches.music.misc.extension.hooks.YouTubeMusicApplicationInitFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.layout.font.baseCustomFontPatch

@Suppress("unused")
val customFontPatch = baseCustomFontPatch(
    preferenceScreen = PreferenceScreen.APPEARANCE,
    applicationInitFingerprint = YouTubeMusicApplicationInitFingerprint,
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    }
)
