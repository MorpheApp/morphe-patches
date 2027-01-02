/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7395
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.searchsections.foryou

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideForYouSearchSuggestionsPatch;"

internal val hideForYouSearchSuggestionsPatch = patch(
    description = "Adds an option to hide the 'For You' section from search suggestions."
) {
    dependsOn(settingsPatch)

    execute {
        SearchTypeaheadListMapperFingerprint.let {
            val suggestionsRegister = it.instructionMatches[1].instruction.registersUsed[0]
            val presentationMatch = it.instructionMatches.last()
            // The first register is the presentation object.
            val titleRegister = presentationMatch.instruction.registersUsed[1]

            it.method.addInstruction(
                presentationMatch.index + 1,
                "invoke-static { v$titleRegister, v$suggestionsRegister }, " +
                        "$EXTENSION_CLASS->hideForYouSuggestions(Ljava/lang/String;Ljava/util/List;)V"
            )
        }
    }
}
