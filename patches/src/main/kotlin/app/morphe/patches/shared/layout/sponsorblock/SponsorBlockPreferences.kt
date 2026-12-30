/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.sponsorblock

import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory

private const val SEGMENT_CATEGORY_PREFERENCE_TAG =
    "app.morphe.extension.shared.sponsorblock.objects.SegmentCategoryPreference"

private fun segmentCategoryPreference(settingKey: String): BasePreference =
    object : BasePreference(settingKey, null, null, null, null, null, SEGMENT_CATEGORY_PREFERENCE_TAG) {}

/**
 * What to do with the segments of each category.
 *
 * @param includeHighlight If the app can skip to the highlight of a video.
 */
internal fun sponsorBlockSegmentsPreferenceCategory(includeHighlight: Boolean) = PreferenceCategory(
    key = "morphe_sb_diff_segments",
    sorting = Sorting.UNSORTED,
    preferences = setOfNotNull(
        segmentCategoryPreference("morphe_sb_sponsor_color"),
        segmentCategoryPreference("morphe_sb_selfpromo_color"),
        segmentCategoryPreference("morphe_sb_interaction_color"),
        if (includeHighlight) segmentCategoryPreference("morphe_sb_highlight_color") else null,
        segmentCategoryPreference("morphe_sb_intro_color"),
        segmentCategoryPreference("morphe_sb_outro_color"),
        segmentCategoryPreference("morphe_sb_preview_color"),
        segmentCategoryPreference("morphe_sb_hook_color"),
        segmentCategoryPreference("morphe_sb_filler_color"),
        segmentCategoryPreference("morphe_sb_music_offtopic_color")
    )
)

/**
 * @param appPreferences Preferences of the app, shown after the shared ones.
 */
internal fun sponsorBlockGeneralPreferenceCategory(vararg appPreferences: BasePreference) = PreferenceCategory(
    key = "morphe_sb_general",
    titleKey = "morphe_general_title",
    sorting = Sorting.UNSORTED,
    preferences = setOf(
        SwitchPreference("morphe_sb_offline_segments", summary = true),
        SwitchPreference(
            "morphe_sb_toast_on_connection_error",
            titleKey = "morphe_toast_on_connection_error_title",
            summary = true
        ),
        *appPreferences
    )
)

internal fun sponsorBlockAboutPreferenceCategory() = screenInfoPreferenceCategory(
    key = "morphe_sb_about",
    preferences = setOf(
        NonInteractivePreference(
            key = "morphe_sb_about_api",
            titleKey = null,
            tag = "app.morphe.extension.shared.sponsorblock.ui.SponsorBlockAboutPreference",
            selectable = true
        )
    )
)
