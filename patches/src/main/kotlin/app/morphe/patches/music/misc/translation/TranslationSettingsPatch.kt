/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.translation

import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.shared.misc.translation.translationLanguageSettingsPatch
import app.morphe.patches.shared.misc.translation.translationProviderSettingsPatch

internal val translationLanguageSettingsPatch = translationLanguageSettingsPatch(
    block = {
        dependsOn(settingsPatch)
    },
    preferenceScreen = PreferenceScreen.TRANSLATION,
)

internal val translationProviderSettingsPatch = translationProviderSettingsPatch(
    block = {
        dependsOn(translationLanguageSettingsPatch)
    },
    preferenceScreen = PreferenceScreen.TRANSLATION,
)
