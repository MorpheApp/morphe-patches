/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.comments

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.textcomponent.hookSpannableStringResult
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/CommentTranslatePatch;"

@Suppress("unused")
val commentTranslatePatch = patch(
    name = "Translate comments",
    description = "Adds an option to automatically translate comments.",
) {
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        textComponentPatch,
        // Shows the translation in the comments that are already on screen.
        lithoRelayoutPatch,
    )

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference(
                "morphe_music_comment_translate",
                titleKey = "morphe_comment_translate_title",
                summaryKey = "morphe_comment_translate_summary",
            ),
            ListPreference(
                "morphe_music_comment_translate_style",
                titleKey = "morphe_comment_translate_style_title",
                entriesKey = "morphe_comment_translate_style_entries",
                entryValuesKey = "morphe_comment_translate_style_entry_values",
            ),
            ListPreference(
                "morphe_music_comment_translate_language",
                titleKey = "morphe_translation_language_title",
                entriesKey = "morphe_post_translate_language_entries",
                entryValuesKey = "morphe_post_translate_language_entry_values",
            ),
        )

        // Comment bodies are Litho texts, which are replaced when created and when reused.
        hookSpannableStringResult(EXTENSION_CLASS)
    }
}
