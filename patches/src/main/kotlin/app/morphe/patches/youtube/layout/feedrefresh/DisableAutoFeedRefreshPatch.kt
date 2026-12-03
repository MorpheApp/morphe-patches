/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedrefresh

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch;"

val disableAutoFeedRefreshPatch = patch(
    name = "Disable auto feed refresh",
    description = "Adds options to stop feeds from refreshing automatically after they become outdated, " +
            "and to stop the Home feed from refreshing when the Home button is tapped."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_disable_auto_feed_refresh", summary = true)
        )

        FeedExpirationFingerprint.let {
            it.method.apply {
                // Later field first, so the earlier match index stays valid.
                val refreshMatch = it.instructionMatches[5]
                val refreshRegister = refreshMatch.getInstruction<OneRegisterInstruction>().registerA

                addInstructions(
                    refreshMatch.index,
                    """
                        invoke-static/range { v$refreshRegister .. v${refreshRegister + 1} }, $EXTENSION_CLASS->getFeedRefreshTime(J)J
                        move-result-wide v$refreshRegister
                    """
                )

                val expirationMatch = it.instructionMatches[3]
                val expirationRegister = expirationMatch.getInstruction<OneRegisterInstruction>().registerA
                // The expiration time is the current time plus this delay.
                val delayRegister = it.instructionMatches[2].getInstruction<ThreeRegisterInstruction>().registerC

                addInstructions(
                    expirationMatch.index,
                    """
                        invoke-static { v$expirationRegister, v${expirationRegister + 1}, v$delayRegister, v${delayRegister + 1} }, $EXTENSION_CLASS->getFeedExpirationTime(JJ)J
                        move-result-wide v$expirationRegister
                    """
                )
            }
        }

        if (is_21_44_or_greater) {
            PreferenceScreen.FEED.addPreferences(
                SwitchPreference("morphe_disable_home_button_feed_refresh", summary = true)
            )

            HomeButtonRefreshFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->refreshFeedWithHomeButton(Z)Z"
                )
            }
        }
    }
}
