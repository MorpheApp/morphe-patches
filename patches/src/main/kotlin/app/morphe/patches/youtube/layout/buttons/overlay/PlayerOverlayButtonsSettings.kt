/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.buttons.overlay

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch

// Use initially null field so an exception is thrown if this patch was not included.
private var playerOverlayPreferences : MutableSet<BasePreference>? = null

private val playerOverlayAppearancePreferences = mutableSetOf<BasePreference>()

internal fun addPlayerOverlayPreferences(vararg preference: BasePreference) {
    playerOverlayPreferences!!.addAll(preference)
}

/**
 * Preferences of the backgrounds, shown in their own category below the buttons.
 */
internal fun addPlayerOverlayAppearancePreferences(vararg preference: BasePreference) {
    playerOverlayAppearancePreferences.addAll(preference)
}

internal val playerOverlayButtonsSettingsPatch = patch {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    execute {
        playerOverlayPreferences = mutableSetOf()
        playerOverlayAppearancePreferences.clear()
    }

    finalize {
        if (playerOverlayAppearancePreferences.isNotEmpty()) {
            addPlayerOverlayPreferences(
                PreferenceCategory(
                    key = "morphe_player_overlay_appearance_category",
                    titleKey = "morphe_appearance_title",
                    sorting = Sorting.UNSORTED,
                    preferences = playerOverlayAppearancePreferences.toSet()
                )
            )
        }

        if (playerOverlayPreferences!!.isNotEmpty()) {
            addPlayerOverlayPreferences(
                NonInteractivePreference(
                    "morphe_player_buttons_layout",
                    tag = "app.morphe.extension.youtube.settings.preference.PlayerButtonsLayoutPreference"
                )
            )

            PreferenceScreen.PLAYER.addPreferences(
                PreferenceScreenPreference(
                    key = "morphe_overlay_buttons_screen",
                    preferences = playerOverlayPreferences!!
                )
            )
        }

        playerOverlayPreferences = null
    }
}
