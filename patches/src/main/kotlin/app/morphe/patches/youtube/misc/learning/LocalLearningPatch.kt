/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.learning

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.information.videoTimeHook

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/learning/LocalLearning;"
private const val PREFERENCES_PACKAGE = "app.morphe.extension.youtube.settings.preference"
private const val LOCAL_LEARNING_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/LocalLearningFilter;"

@Suppress("unused")
val localLearningPatch = patch(
    name = "Local learning",
    description = "Learns from the videos you watch or skip, on this device only, and can hide " +
            "Home videos that closely match what you repeatedly skip. Nothing is sent anywhere."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        lithoFilterPatch,
        navigationBarHookPatch,
        playerTypeHookPatch,
        elementProtoParserHookPatch,
        fixProtoLibraryPatch,
        videoInformationPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_local_learning_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_local_learning"),
                    SwitchPreference("morphe_local_learning_hide_home"),
                    TextPreference("morphe_local_learning_strictness", inputType = InputType.NUMBER),
                    TextPreference("morphe_local_learning_min_videos", inputType = InputType.NUMBER),
                    NonInteractivePreference(
                        key = "morphe_local_learning_taste",
                        tag = "$PREFERENCES_PACKAGE.LocalLearningTastePreference",
                        selectable = true,
                        dependency = "morphe_local_learning"
                    ),
                    NonInteractivePreference(
                        key = "morphe_local_learning_learned",
                        tag = "$PREFERENCES_PACKAGE.LocalLearningPreference",
                        selectable = true,
                        dependency = "morphe_local_learning"
                    ),
                    TextPreference(
                        key = null,
                        titleKey = "morphe_local_learning_ie_title",
                        summaryKey = "morphe_local_learning_ie_summary",
                        inputType = InputType.TEXT_MULTI_LINE,
                        tag = "$PREFERENCES_PACKAGE.LocalLearningImportExportPreference"
                    ),
                    NonInteractivePreference(
                        key = "morphe_local_learning_erase",
                        tag = "$PREFERENCES_PACKAGE.LocalLearningErasePreference",
                        selectable = true
                    ),
                    screenInfoPreferenceCategory(
                        key = "morphe_local_learning_about_category",
                        preferences = setOf(
                            NonInteractivePreference(
                                key = "morphe_local_learning_about",
                                titleKey = null,
                                tag = "app.morphe.extension.shared.settings.preference.BulletPointPreference"
                            ),
                            NonInteractivePreference(
                                key = "morphe_local_learning_about_limits",
                                titleKey = null,
                                tag = "app.morphe.extension.shared.settings.preference.BulletPointPreference"
                            )
                        )
                    )
                )
            )
        )

        // Playback time, used to learn how much of each video is watched.
        videoTimeHook(EXTENSION_CLASS, "videoTimeChanged")

        addLithoFilter(LOCAL_LEARNING_FILTER)
    }
}
