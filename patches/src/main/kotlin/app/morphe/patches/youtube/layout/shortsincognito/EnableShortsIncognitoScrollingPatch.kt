/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5645
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsincognito

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.contexthook.Endpoint
import app.morphe.patches.youtube.misc.contexthook.addUserIncognitoHook
import app.morphe.patches.youtube.misc.contexthook.clientContextHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/EnableShortsIncognitoScrollingPatch;"

@Suppress("unused")
val enableShortsIncognitoScrollingPatch = patch(
    name = "Enable Shorts scrolling in incognito",
    description = "Adds an option to scroll through Shorts while in incognito mode.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        clientContextHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.SHORTS.addPreferences(
            SwitchPreference("morphe_enable_shorts_incognito_scrolling", summary = true),
        )

        addUserIncognitoHook(
            Endpoint.REEL,
            "$EXTENSION_CLASS->overrideIncognito(Z)Z",
        )

        // A soft refresh can replace the next Short while it is already shown.
        ReelSoftRefreshFingerprint.method.apply {
            addInstructionsWithLabels(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->disableSoftRefresh()Z
                    move-result v0
                    if-eqz v0, :soft_refresh
                    return-void
                """,
                ExternalLabel("soft_refresh", getInstruction(0))
            )
        }
    }
}
