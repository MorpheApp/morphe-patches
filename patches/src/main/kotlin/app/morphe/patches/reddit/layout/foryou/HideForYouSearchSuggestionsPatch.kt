/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7395
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.foryou

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideForYouSearchSuggestionsPatch;"

@Suppress("unused")
val hideForYouSearchSuggestionsPatch = patch(
    name = "Hide For You search suggestions",
    description = "Adds an option to hide the 'For You' section from search suggestions."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        SearchTypeaheadListFingerprint(hasCtaText = is_2026_24_0_or_greater).let {
            val children = it.instructionMatches[1].instruction.registersUsed[0]
            val presentation = it.instructionMatches[3]
            val title = presentation.instruction.registersUsed[1]

            // Reddit skips the entire section, including its header, when the list is empty.
            it.method.addInstruction(
                presentation.index + 1,
                "invoke-static { v$title, v$children }, $EXTENSION_CLASS->filterSuggestions(Ljava/lang/String;Ljava/util/List;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
