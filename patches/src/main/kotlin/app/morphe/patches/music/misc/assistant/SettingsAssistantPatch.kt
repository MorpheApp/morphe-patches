/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.assistant

import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.patches.shared.misc.assistant.settingsAssistantPatch

@Suppress("unused")
val settingsAssistantPatch = settingsAssistantPatch(
    block = {
        dependsOn(settingsPatch)

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    },
    hostExtensionClass = "Lapp/morphe/extension/music/settings/assistant/MusicSettingsAssistantHost;",
    mainActivityOnCreateFingerprint = MusicActivityOnCreateFingerprint,
    preferenceScreen = PreferenceScreen.MORPHE_SETTINGS,
)
