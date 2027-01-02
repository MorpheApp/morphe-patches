/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsseekbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/shortsseekbar/ShortsSeekbarPositionPatch;"

@Suppress("unused")
val shortsSeekbarPositionPatch = patch(
    name = "Shorts seekbar position",
    description = "Adds options to move the seekbar of the Shorts player up and change its side margins.",
    default = false
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        PreferenceScreen.SHORTS_PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_shorts_seekbar_screen",
                titleKey = "morphe_shorts_seekbar_position_title",
                summaryKey = "morphe_shorts_seekbar_position_summary",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_shorts_seekbar_preview",
                        titleKey = null,
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.ShortsSeekbarPreviewPreference"
                    ),
                    seekBarPreference(
                        key = "morphe_shorts_seekbar_position_percent",
                        titleKey = "morphe_shorts_seekbar_studio_height_title",
                        summaryKey = "morphe_shorts_seekbar_studio_height_summary"
                    ),
                    seekBarPreference(
                        key = "morphe_shorts_seekbar_side_margin",
                        titleKey = "morphe_shorts_seekbar_studio_side_margin_title",
                        summaryKey = "morphe_shorts_seekbar_studio_side_margin_summary"
                    )
                )
            )
        )

        InlineTimeBarWrapperOnLayoutFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onInlineTimeBarWrapperLayout(Landroid/view/ViewGroup;)V"
        )
    }
}
