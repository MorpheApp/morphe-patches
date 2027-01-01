/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.postbuttonstyle

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.collapseall.ActionBarActionConstructorFingerprint
import app.morphe.patches.reddit.layout.cornerstyle.RoundedCornerShapeFourCornersFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

@Suppress("unused")
val postButtonStylePatch = patch(
    name = "Post button style",
    description = "Adds an option to group the buttons below posts with small gaps and optional tonal fills. " +
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Post button style' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        // Shape factory for the joined button corners.
        NewShapeFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1, p2, p3 }, ${RoundedCornerShapeFourCornersFingerprint.originalMethod}
                move-result-object t0
                return-object t0
            """
        )

        // Expose the action click handler so Collapse all comments can be detected for a post row.
        ActionBarActionConstructorFingerprint.let { match ->
            match.classDef.addPatchInterface(
                ACTION_INTERFACE,
                "patch_getActionClick",
                match.instructionMatches.first().getFieldAccessed()
            )
        }

        // Resolve the design system draw methods before modifying the action bar composables.
        val buttonDrawMatch = ButtonDrawFingerprint.instructionMatches
        val buttonDrawMethod = ButtonDrawFingerprint.method
        val voteDrawMatch = VoteDrawFingerprint.instructionMatches
        val voteDrawMethod = VoteDrawFingerprint.method

        // Hook the action bar row spacing (keep call 2 between the two groups unchanged).
        PostActionBarSpacingFingerprint.let { row ->
            val matches = row.instructionMatches
            row.method.apply {
                for (matchIndex in listOf(4, 3, 1)) {
                    val callMatch = matches[matchIndex]
                    val floatReg = callMatch.instruction.registersUsed[1]
                    addInstructionsAtControlFlowLabel(
                        callMatch.index,
                        """
                            invoke-static/range { v$floatReg .. v$floatReg }, $EXTENSION_CLASS->getButtonSpacing(F)F
                            move-result v$floatReg
                        """
                    )
                }
                addInstructions(
                    0,
                    "invoke-static/range { p0 .. p5 }, $EXTENSION_CLASS->setButtonRow(" +
                        "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;" +
                        "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V"
                )
            }
        }

        // Track the button state being composed and bind its modifier before calling the draw method.
        ActionBarButtonDrawCallFingerprint.let { button ->
            val callMatch = button.instructionMatches.first()
            val modReg = callMatch.instruction.registersUsed[1]
            button.method.apply {
                addInstructionsAtControlFlowLabel(
                    callMatch.index,
                    "invoke-static/range { v$modReg .. v$modReg }, $EXTENSION_CLASS->setButtonModifier(Ljava/lang/Object;)V"
                )
                addInstructions(
                    0,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->beginButton(Ljava/lang/Object;)V"
                )
            }
        }

        ActionBarVoteButtonsDrawCallFingerprint.let { vote ->
            val callMatch = vote.instructionMatches.first()
            val modReg = callMatch.instruction.registersUsed[2]
            vote.method.apply {
                addInstructionsAtControlFlowLabel(
                    callMatch.index,
                    "invoke-static/range { v$modReg .. v$modReg }, $EXTENSION_CLASS->setButtonModifier(Ljava/lang/Object;)V"
                )
                addInstructions(
                    0,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->beginButton(Ljava/lang/Object;)V"
                )
            }
        }

        // Override shape, fill and border in the button draw method (highest index first).
        buttonDrawMethod.apply {
            val shapeMatch = buttonDrawMatch[0]
            val shapeReg = shapeMatch.instruction.registersUsed[0]
            val shapeType = shapeMatch.fieldReference.type
            val surfaceMatch = buttonDrawMatch[1]
            val surfaceRegs = surfaceMatch.instruction.registersUsed
            val fillReg = surfaceRegs[3]
            val borderReg = surfaceRegs[5]
            val borderType = surfaceMatch.methodReference.parameterTypes[4].toString()

            addInstructionsAtControlFlowLabel(
                surfaceMatch.index,
                """
                    invoke-static/range { v$fillReg .. v${fillReg + 1} }, $EXTENSION_CLASS->getFillColor(J)J
                    move-result-wide v$fillReg
                    invoke-static/range { v$borderReg .. v$borderReg }, $EXTENSION_CLASS->getBorder(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$borderReg
                    check-cast v$borderReg, $borderType
                """
            )
            addInstructions(
                shapeMatch.index + 1,
                """
                    invoke-static/range { v$shapeReg .. v$shapeReg }, $EXTENSION_CLASS->getShape(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$shapeReg
                    check-cast v$shapeReg, $shapeType
                """
            )
            addInstructions(
                0,
                "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->beginDraw(Ljava/lang/Object;)V"
            )
        }

        // Override shape, fill and outline in the vote buttons draw method (highest index first).
        voteDrawMethod.apply {
            val shapeMatch = voteDrawMatch[0]
            val shapeReg = shapeMatch.instruction.registersUsed[0]
            val shapeType = shapeMatch.fieldReference.type
            val fillMatch = voteDrawMatch[1]
            val fillReg = fillMatch.instruction.registersUsed[1]
            val outlineMatch = voteDrawMatch[2]
            val outlineReg = outlineMatch.instruction.registersUsed[2]

            addInstructionsAtControlFlowLabel(
                outlineMatch.index,
                """
                    invoke-static/range { v$outlineReg .. v${outlineReg + 1} }, $EXTENSION_CLASS->getOutlineColor(J)J
                    move-result-wide v$outlineReg
                """
            )
            addInstructionsAtControlFlowLabel(
                fillMatch.index,
                """
                    invoke-static/range { v$fillReg .. v${fillReg + 1} }, $EXTENSION_CLASS->getFillColor(J)J
                    move-result-wide v$fillReg
                """
            )
            addInstructions(
                shapeMatch.index + 1,
                """
                    invoke-static/range { v$shapeReg .. v$shapeReg }, $EXTENSION_CLASS->getShape(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$shapeReg
                    check-cast v$shapeReg, $shapeType
                """
            )
            addInstructions(
                0,
                "invoke-static/range { p2 .. p2 }, $EXTENSION_CLASS->beginDraw(Ljava/lang/Object;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
