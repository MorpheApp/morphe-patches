/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.collapsedheaders

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CollapsedHeadersPatch;"

@Suppress("unused")
val collapsedHeadersPatch = patch(
    name = "Collapsed page headers",
    description = "Adds an option to open communities, custom feeds and profiles with the header collapsed into the top bar. " +
        "Collapsing community headers works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        // Profiles and custom feeds.
        TopAppBarStateConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->initialHeaderExpanded(Z)Z
                move-result p1
            """
        )

        // Communities. Reddit collapses the header for subscribers who are not moderators.
        if (is_2026_24_0_or_greater) {
            SubredditHeaderCollapseFingerprint.let {
                it.method.apply {
                    val subscriberRegister = getInstruction<OneRegisterInstruction>(
                        it.instructionMatches[2].index
                    ).registerA
                    val moderatorIndex = it.instructionMatches.last().index
                    val moderatorRegister = getInstruction<OneRegisterInstruction>(moderatorIndex).registerA

                    addInstructions(
                        moderatorIndex + 1,
                        """
                            invoke-static { v$subscriberRegister, v$moderatorRegister }, $EXTENSION_CLASS->collapseSubredditHeader(ZZ)Z
                            move-result v$subscriberRegister
                            const/4 v$moderatorRegister, 0x0
                        """
                    )
                }
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
