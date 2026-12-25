/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.buttons.overlay

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.hosts.lithoHostsPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.layout.buttons.action.addQuickActionsContainerHook
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/GlassPlayerControlsPatch;"

@Suppress("unused")
val glassPlayerControlButtonsPatch = patch(
    name = "Glass player control buttons",
    description = "Adds an option to draw the background of the player control buttons, of the video time, " +
            "of the fullscreen quick actions, of the SponsorBlock skip buttons and of the swipe controls overlay " +
            "as frosted glass.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        playerOverlayButtonsSettingsPatch,
        // Styles the backgrounds of the control buttons. The glass is drawn by the extension.
        hidePlayerOverlayButtonsPatch,
        // Finds the pills of the quick actions that Litho draws.
        lithoHostsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        addPlayerOverlayPreferences(
            PreferenceCategory(
                key = "morphe_glass_player_control_buttons_category",
                titleKey = "morphe_glass_category_title",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_glass_player_control_buttons", summary = true),
                    SwitchPreference("morphe_glass_player_control_buttons_edge", summary = true),
                    ListPreference(
                        key = "morphe_glass_player_control_buttons_tint",
                        tag = "app.morphe.extension.youtube.settings.preference.GlassTintPreference",
                    ),
                    seekBarPreference("morphe_glass_player_control_buttons_tint_intensity"),
                )
            )
        )

        addQuickActionsContainerHook("$EXTENSION_CLASS->onQuickActionsContainer(Landroid/view/ViewGroup;)V")

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
