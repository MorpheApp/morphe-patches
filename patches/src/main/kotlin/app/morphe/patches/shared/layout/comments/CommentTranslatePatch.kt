/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.comments

import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/patches/CommentTranslatePatch;"

/**
 * Patch shared with YouTube and YT Music.
 *
 * @param hookCommentText Passes the Litho texts of the app to the extension class it is given.
 */
internal fun commentTranslatePatch(
    block: PatchDefinition.() -> Unit,
    preferenceScreen: BasePreferenceScreen.PreferenceContainer,
    hookCommentText: (String) -> Unit,
) = patch(
    name = "Translate comments",
    description = "Adds an option to automatically translate comments.",
) {
    block()

    dependsOn(
        addResourcesPatch,
        // Shows the translation in the comments that are already on screen.
        lithoRelayoutPatch,
    )

    execute {
        preferenceScreen.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_comment_translate", summary = true),
                ListPreference("morphe_comment_translate_style"),
            )
        )

        // Comment bodies are Litho texts, which are replaced when created and when reused.
        hookCommentText(EXTENSION_CLASS)
    }
}
