/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5950
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.privacy

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/DisablePostHistoryPatch;"

@Suppress("unused")
val disablePostHistoryPatch = patch(
    name = "Disable post history",
    description = "Adds an option to stop community posts you open or scroll past " +
        "from being added to your YouTube history.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        buildRequestPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PRIVACY.addPreferences(
            SwitchPreference("morphe_disable_post_history", summary = true),
        )

        hookBuildRequest(
            "$EXTENSION_CLASS->removeAccountFromLogEvents",
            hookHeader = true
        )
    }
}
