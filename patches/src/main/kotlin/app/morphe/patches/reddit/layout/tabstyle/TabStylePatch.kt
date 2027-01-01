/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.tabstyle

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.glassnav.HomeTabBarHeightFingerprint
import app.morphe.patches.reddit.layout.glassnav.HomeTabItemFingerprint
import app.morphe.patches.reddit.misc.compose.MODIFIER_INTERFACE
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.compose.modifierType
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

@Suppress("unused")
val tabStylePatch = patch(
    name = "Tab style",
    description = "Adds an option to put the selected tab in a solid pill and the other tabs in soft boxes. " +
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, composePatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Tab style' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        TabIndicatorFingerprint.let { indicator ->
            val bgMatch = indicator.instructionMatches[5]
            val bgRegs = bgMatch.instruction.registersUsed
            val heightMatch = indicator.instructionMatches[3]
            val heightRegister = heightMatch.instruction.registersUsed[1]

            indicator.method.apply {
                addInstructionsAtControlFlowLabel(
                    bgMatch.index,
                    """
                        invoke-static { v${bgRegs[0]}, v${bgRegs[1]}, v${bgRegs[2]} }, $EXTENSION_CLASS->getIndicatorModifier(${MODIFIER_INTERFACE}J)Ljava/lang/Object;
                        move-result-object v${bgRegs[0]}
                        check-cast v${bgRegs[0]}, $modifierType
                    """
                )
                addInstructionsAtControlFlowLabel(
                    heightMatch.index,
                    """
                        invoke-static { v$heightRegister }, $EXTENSION_CLASS->getIndicatorHeight(F)F
                        move-result v$heightRegister
                    """
                )
            }
        }

        TabBoundsConstructorFingerprint.method.addInstructions(
            1,
            """
                invoke-static { p4, p1 }, $EXTENSION_CLASS->getIndicatorEdge(FF)F
                move-result p4
                invoke-static { p5, p2 }, $EXTENSION_CLASS->getIndicatorEdge(FF)F
                move-result p5
            """
        )

        TabFingerprint.let { tab ->
            val colorMatch = tab.instructionMatches[0]
            val colorRegs = colorMatch.instruction.registersUsed
            val ctorMatch = tab.instructionMatches[1]
            val ctorRegs = ctorMatch.instruction.registersUsed
            val modifierRegister = ctorRegs[2]
            val selectedRegister = ctorRegs[3]

            tab.method.apply {
                addInstructionsAtControlFlowLabel(
                    ctorMatch.index,
                    """
                        invoke-static/range { v$modifierRegister .. v$selectedRegister }, $EXTENSION_CLASS->getTabModifier(${MODIFIER_INTERFACE}Z)Ljava/lang/Object;
                        move-result-object v$modifierRegister
                        check-cast v$modifierRegister, $modifierType
                    """
                )
                addInstructions(
                    colorMatch.index,
                    """
                        move/from16 t0, v$selectedRegister
                        invoke-static { v${colorRegs[0]}, v${colorRegs[1]}, t0 }, $EXTENSION_CLASS->getLabelColor(JZ)J
                        move-result-wide v${colorRegs[0]}
                    """
                )
            }
        }

        if (is_2026_45_0_or_greater) {
            HomeTabBarHeightFingerprint.clearMatch()
            val returnMatch = HomeTabBarHeightFingerprint.instructionMatches.first()
            val heightRegister = returnMatch.instruction.registersUsed[0]

            HomeTabBarHeightFingerprint.method.addInstructionsAtControlFlowLabel(
                returnMatch.index,
                """
                    invoke-static { v$heightRegister }, $EXTENSION_CLASS->getHomeRowHeight(F)F
                    move-result v$heightRegister
                """
            )
            HomeTabBarHeightFingerprint.clearMatch()
        }

        if (is_2026_47_0_or_greater) {
            HomeTabItemFingerprint.clearMatch()
            val paddingMatch = HomeTabItemFingerprint.instructionMatches[0]
            val topRegister = paddingMatch.instruction.registersUsed[2]

            HomeTabItemFingerprint.method.addInstructionsAtControlFlowLabel(
                paddingMatch.index,
                """
                    invoke-static { v$topRegister }, $EXTENSION_CLASS->getHomeTabTopPadding(F)F
                    move-result v$topRegister
                """
            )
            HomeTabItemFingerprint.clearMatch()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
