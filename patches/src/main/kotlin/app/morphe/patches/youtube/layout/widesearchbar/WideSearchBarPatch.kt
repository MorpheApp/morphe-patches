/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2221
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.widesearchbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.toolbar.hookToolBar
import app.morphe.patches.youtube.misc.toolbar.toolBarHookPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/WideSearchBarPatch;"

@Suppress("unused")
val wideSearchBarPatch = patch(
    name = "Wide search bar",
    description = "Adds a wide search bar to the top of the home, subscription, notifications and You tabs."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        navigationBarHookPatch,
        toolBarHookPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        if (!is_20_31_or_greater) {
            // Legacy targets use the app's own wide search bar, which always replaces the logo.
            PreferenceScreen.NAVIGATION.addPreferences(
                ListPreference(
                    key = "morphe_searchbar_type",
                    entriesKey = "morphe_searchbar_type_legacy_entries",
                    entryValuesKey = "morphe_searchbar_type_legacy_entry_values"
                )
            )

            applyLegacyWideSearchBar()
            return@execute
        }

        PreferenceScreen.NAVIGATION.addPreferences(
            ListPreference("morphe_searchbar_type")
        )

        hookToolBar("$EXTENSION_CLASS->setSearchButtonView")

        (if (is_21_42_or_greater) ActionbarRingoViewFingerprint
        else ActionbarRingoViewLegacyFingerprint).apply {
            // Each return of the view. 21.42+ has a single return.
            val returnMatches = if (is_21_42_or_greater) {
                arrayOf(instructionMatches[3])
            } else {
                arrayOf(
                    instructionMatches[5],
                    instructionMatches[3],
                    instructionMatches[1]
                )
            }

            returnMatches.forEach { match ->
                val index = match.index
                val register = match.getInstruction<OneRegisterInstruction>().registerA

                method.addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { v$register }, $EXTENSION_CLASS->" +
                            "initializeWideSearchbar(Landroid/view/View;)V"
                )
            }
        }

        // You tab, where the "Accounts" button replaces the header logo.
        ToolbarLeadingAccessoriesFingerprint.apply {
            val addViewMatch = instructionMatches.last()
            val containerRegister = addViewMatch.instruction.registersUsed[0]

            method.addInstruction(
                addViewMatch.index + 1,
                "invoke-static { v$containerRegister }, $EXTENSION_CLASS->" +
                        "addLeadingAccessoriesSearchbar(Landroid/view/ViewGroup;)V"
            )
        }
    }
}
