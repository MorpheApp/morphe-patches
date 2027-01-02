/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.ask

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.flag.featureFlagHookPatch
import app.morphe.patches.reddit.misc.flag.hookFeatureFlag
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideAskButtonPatch;"

@Suppress("unused")
val hideAskButtonPatch = patch(
    name = "Hide Ask button",
    description = "Adds an option to hide the Ask button in the search bar and the Ask tab in search results."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch,
        featureFlagHookPatch,
        versionCheckPatch
    )

    execute {
        hookFeatureFlag("$EXTENSION_CLASS->hideAskButton")

        AskButtonComposableFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->shouldHideAskButton()Z
                move-result v0
                if-eqz v0, :ignore
                return-void
                :ignore
                nop
            """
        )

        // The tabs of older versions have no icon.
        if (is_2026_40_0_or_greater) {
            SearchTabsFingerprint.let {
                // Only the Ask tab uses the AI icon. Skip adding it to the search results tabs.
                val (constructor, add) = it.instructionMatches
                val iconRegister = constructor.instruction.registersUsed[1]
                it.method.addInstructions(
                    constructor.index + 1,
                    """
                        invoke-static { }, $EXTENSION_CLASS->shouldHideAskButton()Z
                        move-result t0
                        if-eqz t0, :show
                        sget-object t0, $SEARCH_TAB_ICON_CLASS->AI:$SEARCH_TAB_ICON_CLASS
                        if-eq v$iconRegister, t0, :skip
                        :show
                        nop
                    """,
                    ExternalLabel("skip", it.method.getInstruction(add.index + 1))
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
