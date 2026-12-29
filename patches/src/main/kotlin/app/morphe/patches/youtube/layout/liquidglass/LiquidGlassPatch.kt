/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.liquidglass

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patches.shared.layout.liquidglass.baseLiquidGlassPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarPatch
import app.morphe.patches.youtube.layout.buttons.overlay.glassPlayerControlButtonsPatch
import app.morphe.patches.youtube.layout.theme.MainActivityOnCreateFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_MENUS_CLASS =
    "Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassMenus;"

@Suppress("unused")
val liquidGlassPatch = baseLiquidGlassPatch(
    description = "Adds an option to draw the glass navigation bar, glass miniplayer, " +
            "glass hidden miniplayer tab, glass menus, glass thumbnail badges, glass snackbar, " +
            "glass refresh indicator, glass top bar and glass player controls as liquid glass, " +
            "or to turn off the glass everywhere.",
    glassScreen = PreferenceScreen.GLASS,
    previewTag = "app.morphe.extension.youtube.settings.preference.YouTubeLiquidGlassPreviewPreference",
    tintTitleKey = "morphe_liquid_glass_studio_tint_title",
    tintSummaryKey = "morphe_liquid_glass_studio_tint_summary",
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            // Draws the glass navigation bar.
            navigationBarPatch,
            // Draws the glass of the player buttons.
            glassPlayerControlButtonsPatch,
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },
    executeBlock = {
        PreferenceScreen.GLASS_NAVIGATION_BAR.addPreferences(
            SwitchPreference(
                key = "morphe_liquid_glass_detached_search",
                titleKey = "morphe_liquid_glass_studio_detached_search_title",
                summaryKey = "morphe_liquid_glass_studio_detached_search_summary"
            ),
            SwitchPreference(
                key = "morphe_liquid_glass_hold_drag_tabs",
                titleKey = "morphe_liquid_glass_studio_hold_drag_title",
                summaryKey = "morphe_liquid_glass_studio_hold_drag_summary"
            )
        )

        // The glass menus are drawn with liquid glass once the renderer is set.
        MainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_MENUS_CLASS->initialize()V"
        )
    }
)
