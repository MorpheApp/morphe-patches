/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.assistant

import app.morphe.patches.shared.misc.assistant.settingsAssistantPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint

@Suppress("unused")
val settingsAssistantPatch = settingsAssistantPatch(
    block = {
        dependsOn(settingsPatch)

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },
    hostExtensionClass = "Lapp/morphe/extension/youtube/settings/assistant/YouTubeSettingsAssistantHost;",
    mainActivityOnCreateFingerprint = YouTubeActivityOnCreateFingerprint,
    preferenceScreen = PreferenceScreen.MORPHE_SETTINGS,
)
