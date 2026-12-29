/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.liquidglass

import app.morphe.patches.music.layout.buttons.navigation.navigationBarPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.layout.liquidglass.baseLiquidGlassPatch

@Suppress("unused")
val liquidGlassPatch = baseLiquidGlassPatch(
    description = "Adds an option to draw the glass navigation bar and the glass miniplayer as liquid glass, " +
            "or to turn off the glass everywhere.",
    glassScreen = PreferenceScreen.GLASS,
    previewTag = "app.morphe.extension.music.settings.preference.MusicLiquidGlassPreviewPreference",
    tintTitleKey = "morphe_music_liquid_glass_tint_title",
    tintSummaryKey = "morphe_music_liquid_glass_tint_summary",
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            // Draws the glass navigation bar and the glass miniplayer.
            navigationBarPatch,
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    }
)
