/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.translation

import app.morphe.patches.shared.misc.translation.translationLanguageSettingsPatch
import app.morphe.patches.shared.misc.translation.translationProviderSettingsPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch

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
