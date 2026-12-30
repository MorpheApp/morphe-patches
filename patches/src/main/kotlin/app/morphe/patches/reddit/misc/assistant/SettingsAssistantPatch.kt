/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.assistant

import app.morphe.patches.reddit.misc.extension.hooks.RedditActivityOnCreateFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.shared.misc.assistant.settingsAssistantPatch

@Suppress("unused")
val settingsAssistantPatch = settingsAssistantPatch(
    block = {
        dependsOn(settingsPatch)

        compatibleWith(COMPATIBILITY_REDDIT)
    },
    hostExtensionClass = "Lapp/morphe/extension/reddit/settings/assistant/RedditSettingsAssistantHost;",
    mainActivityOnCreateFingerprint = RedditActivityOnCreateFingerprint,
)
