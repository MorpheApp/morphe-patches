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
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarGlassPreferences
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarPatch
import app.morphe.patches.youtube.layout.buttons.overlay.glassPlayerControlButtonsPatch
import app.morphe.patches.youtube.layout.theme.MainActivityOnCreateFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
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
        "glass thumbnail badges, glass snackbar, glass top bar and glass player controls as liquid glass. Before Android 13 a simpler glass is drawn."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // The settings are shown with the glass settings of the navigation bar.
        navigationBarPatch,
        // Draws the glass of the player buttons.
        glassPlayerControlButtonsPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_SETTINGS_CLASS)

        navigationBarGlassPreferences += PreferenceScreenPreference(
            key = "morphe_liquid_glass_screen",
            titleKey = "morphe_liquid_glass_settings_title",
            summaryKey = "morphe_liquid_glass_settings_summary",
            sorting = Sorting.UNSORTED,
            preferences = setOf(
                NonInteractivePreference(
                    key = "morphe_liquid_glass_preview",
                    titleKey = null,
                    summaryKey = null,
                    tag = "app.morphe.extension.youtube.settings.preference.LiquidGlassPreviewPreference"
                ),
                SwitchPreference(
                    key = "morphe_liquid_glass",
                    titleKey = "morphe_liquid_glass_settings_title",
                    summaryKey = "morphe_liquid_glass_studio_enabled_summary"
                ),
                seekBarPreference(
                    key = "morphe_liquid_glass_tint_opacity",
                    titleKey = "morphe_liquid_glass_studio_tint_title",
                    summaryKey = "morphe_liquid_glass_studio_tint_summary"
                ),
                PreferenceCategory(
                    key = "morphe_liquid_glass_where_category",
                    titleKey = "morphe_liquid_glass_studio_section_where",
                    sorting = Sorting.UNSORTED,
                    preferences = setOfNotNull(
                        SwitchPreference(
                            key = "morphe_liquid_glass_navigation_bar",
                            titleKey = "morphe_navigation_bar_screen_title",
                            summaryKey = "morphe_liquid_glass_navigation_bar_summary"
                        ),
                        // The 'Glass top bar' patch requires the same version.
                        if (is_21_49_or_greater) {
                            SwitchPreference(
                                key = "morphe_liquid_glass_top_bar",
                                titleKey = "morphe_top_bar_glass_title",
                                summaryKey = "morphe_liquid_glass_top_bar_summary"
                            )
                        } else {
                            null
                        },
                        SwitchPreference(
                            key = "morphe_liquid_glass_miniplayer",
                            titleKey = "morphe_miniplayer_screen_title",
                            summaryKey = "morphe_liquid_glass_miniplayer_summary"
                        ),
                        SwitchPreference("morphe_liquid_glass_menus", summary = true),
                        SwitchPreference("morphe_liquid_glass_badges", summary = true),
                        SwitchPreference(
                            key = "morphe_liquid_glass_player_buttons",
                            titleKey = "morphe_glass_player_controls_player_buttons_title",
                            summaryKey = "morphe_liquid_glass_player_buttons_summary"
                        ),
                        SwitchPreference(
                            key = "morphe_liquid_glass_miniplayer_buttons",
                            titleKey = "morphe_glass_player_controls_miniplayer_buttons_title",
                            summaryKey = "morphe_liquid_glass_miniplayer_buttons_summary"
                        ),
                        SwitchPreference(
                            key = "morphe_liquid_glass_quick_actions",
                            titleKey = "morphe_glass_player_controls_quick_actions_title",
                            summaryKey = "morphe_liquid_glass_quick_actions_summary"
                        ),
                        SwitchPreference(
                            key = "morphe_liquid_glass_skip_buttons",
                            titleKey = "morphe_glass_player_controls_skip_buttons_title",
                            summaryKey = "morphe_liquid_glass_skip_buttons_summary"
                        ),
                        SwitchPreference(
                            key = "morphe_liquid_glass_swipe_overlay",
                            titleKey = "morphe_glass_player_controls_swipe_overlay_title",
                            summaryKey = "morphe_liquid_glass_swipe_overlay_summary"
                        ),
                        SwitchPreference(
                            key = "morphe_liquid_glass_heatmap",
                            titleKey = "morphe_glass_player_controls_heatmap_title",
                            summaryKey = "morphe_liquid_glass_heatmap_summary"
                        ),
                        SwitchPreference(
                            key = "morphe_liquid_glass_snackbar",
                            titleKey = "morphe_snackbar_screen_title",
                            summaryKey = "morphe_liquid_glass_snackbar_summary"
                        )
                    )
                ),
                PreferenceCategory(
                    key = "morphe_liquid_glass_navigation_bar_category",
                    titleKey = "morphe_navigation_bar_screen_title",
                    sorting = Sorting.UNSORTED,
                    preferences = setOf(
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
                )
            )
        )

        // The glass menus are drawn with liquid glass once the renderer is set.
        MainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_MENUS_CLASS->initialize()V"
        )
    }
}
