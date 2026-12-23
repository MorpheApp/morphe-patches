/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.liquidglass

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarGlassPreferences
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarPatch
import app.morphe.patches.youtube.layout.buttons.overlay.glassPlayerControlButtonsPatch
import app.morphe.patches.youtube.layout.theme.MainActivityOnCreateFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_SETTINGS_CLASS =
    "Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassSettings;"
private const val EXTENSION_MENUS_CLASS =
    "Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassMenus;"

@Suppress("unused")
val liquidGlassPatch = patch(
    name = "Liquid glass",
    description = "Adds an option to draw the glass navigation bar, glass miniplayer, glass menus, " +
        "glass thumbnail badges and the player and miniplayer buttons as liquid glass. Before Android 13 a simpler glass is drawn.",
    default = false
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // The settings are shown with the glass settings of the navigation bar.
        navigationBarPatch,
        // Draws the glass of the player buttons.
        glassPlayerControlButtonsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_SETTINGS_CLASS)

        navigationBarGlassPreferences += NonInteractivePreference(
            key = "morphe_liquid_glass_settings",
            tag = "app.morphe.extension.youtube.settings.preference.LiquidGlassPreference",
            selectable = true
        )

        // The glass menus are drawn with liquid glass once the renderer is set.
        MainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_MENUS_CLASS->initialize()V"
        )
    }
}
