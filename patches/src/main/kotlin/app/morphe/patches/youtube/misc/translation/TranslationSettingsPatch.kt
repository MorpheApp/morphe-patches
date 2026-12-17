/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.translation

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch

/**
 * The translation language, shared by every patch that translates text.
 */
internal val translationLanguageSettingsPatch = patch {
    dependsOn(
        settingsPatch,
        addResourcesPatch,
    )

    execute {
        PreferenceScreen.TRANSLATION.addPreferences(
            ListPreference(
                "morphe_translate_language",
                titleKey = "morphe_translation_language_title",
                entriesKey = "morphe_post_translate_language_entries",
                entryValuesKey = "morphe_post_translate_language_entry_values",
            ),
        )
    }
}

/**
 * The provider and excluded languages of the chats that are translated as they play.
 */
internal val translationProviderSettingsPatch = patch {
    dependsOn(translationLanguageSettingsPatch)

    execute {
        PreferenceScreen.TRANSLATION.addPreferences(
            NonInteractivePreference(
                "morphe_translate_exclude",
                titleKey = "morphe_live_chat_translate_exclude_title",
                summaryKey = null,
                tag = "app.morphe.extension.youtube.settings.preference.TranslateExcludedLanguagesPreference",
                selectable = true,
            ),
            ListPreference(
                "morphe_translate_provider",
                titleKey = "morphe_vot_translation_service_title",
                entriesKey = "morphe_live_chat_translate_provider_entries",
                entryValuesKey = "morphe_live_chat_translate_provider_entry_values",
            ),
            TextPreference(
                "morphe_translate_deepl_api_key",
                titleKey = "morphe_live_chat_translate_deepl_api_key_title",
                summaryKey = "morphe_live_chat_translate_deepl_api_key_summary",
            ),
        )
    }
}
