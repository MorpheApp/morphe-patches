/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.comments

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.translation.translationProviderSettingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/CommentTranslatePatch;"

@Suppress("unused")
val commentTranslatePatch = patch(
    name = "Translate comments",
    description = "Adds an option to automatically translate comments.",
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        lithoSpannableStringPatch,
        // Shows the translation in the comments that are already on screen.
        lithoRelayoutPatch,
        translationProviderSettingsPatch,
    )

    execute {
        PreferenceScreen.COMMENTS.addPreferences(
            SwitchPreference("morphe_comment_translate", summary = true),
            ListPreference(
                "morphe_comment_translate_style",
                entriesKey = "morphe_comment_translate_style_entries",
                entryValuesKey = "morphe_comment_translate_style_entry_values",
            ),
        )

        // Comment bodies are Litho texts, which are replaced when created and when reused.
        hookLithoSpannableString(EXTENSION_CLASS)
    }
}
