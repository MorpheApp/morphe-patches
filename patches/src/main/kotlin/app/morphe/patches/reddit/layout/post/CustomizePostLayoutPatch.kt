/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.post

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.flag.featureFlagHookPatch
import app.morphe.patches.reddit.misc.flag.hookFeatureFlag
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_39_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger

private const val EXTENSION_VIEW_COUNT_CLASS =
    "Lapp/morphe/extension/reddit/patches/ShowViewCountPatch;"

private const val EXTENSION_FLIP_ACTION_BAR_CLASS =
    "Lapp/morphe/extension/reddit/patches/FlipPostActionBarPatch;"

private const val EXTENSION_ROW_ARRANGEMENT_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/FlipPostActionBarPatch$RowArrangement;"

@Suppress("unused")
val customizePostLayoutPatch = patch(
    name = "Customize post layout",
    description = "Adds options to show or hide the view count of posts, to move the vote and comment buttons " +
            "of posts to the right side, to swap the vote and comment buttons, to hide the username, " +
            "user avatar, subreddit icon and mod badges in the header of posts in the feeds, to hide " +
            "the whole header of posts that show the author, and to hide the menu button of posts in the feeds. " +
            "Moving and swapping the buttons works with Reddit 2026.39.0 and newer, " +
            "and the header options work with Reddit 2026.24.0 and newer. " +
            "While a header option is on, Reddit 2026.47.0 and newer show the header layout of the " +
            "home feed in feeds that would use the newer credit bar layout. " +
            "Hiding the menu button works with all versions and does not change the header layout."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch,
        featureFlagHookPatch,
        versionCheckPatch
    )

    execute {
        hookFeatureFlag("$EXTENSION_VIEW_COUNT_CLASS->showViewCount")

        setExtensionIsPatchIncluded(EXTENSION_VIEW_COUNT_CLASS)

        hideProfileViewCounts()

        hidePostMenuButton()

        if (is_2026_39_0_or_greater) {
            flipPostActionBar()
        } else {
            Logger.getLogger(this::class.java.name).info(
                "'Customize post layout' action bar options require Reddit 2026.39.0+"
            )
        }

        if (is_2026_24_0_or_greater) {
            hidePostHeaderElements()
        } else {
            Logger.getLogger(this::class.java.name).info(
                "'Customize post layout' header options require Reddit 2026.24.0+"
            )
        }
    }
}

private fun hideProfileViewCounts() {
    PostStatsCellDataMapperFingerprint.let {
        val moveResultMatch = it.instructionMatches[1]
        val resultRegister = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA

        it.method.addInstructions(
            moveResultMatch.index + 1,
            """
                invoke-static { v$resultRegister }, $EXTENSION_VIEW_COUNT_CLASS->hidePostStats(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v$resultRegister
                check-cast v$resultRegister, ${it.method.returnType}
            """
        )
    }

    SubmittedCommentsFeedCommentStatsFingerprint.let {
        val fieldMatch = it.instructionMatches[0]
        val viewCountRegister = fieldMatch.getInstruction<TwoRegisterInstruction>().registerA

        it.method.addInstructions(
            fieldMatch.index + 1,
            """
                invoke-static { v$viewCountRegister }, $EXTENSION_VIEW_COUNT_CLASS->hideCommentStats(Ljava/lang/Integer;)Ljava/lang/Integer;
                move-result-object v$viewCountRegister
            """
        )
    }
}

private fun flipPostActionBar() {
    // Implement the Compose horizontal arrangement interface with the extension class.
    ArrangementHorizontalArrangeFingerprint.let {
        // Parameters: density, totalSize, sizes, layoutDirection, outPositions.
        mutableClassDefBy(EXTENSION_ROW_ARRANGEMENT_CLASS).addPatchInterface(
            it.classDef.type,
            it.method.name,
            """
                invoke-virtual { p0, p2, p3, p4, p5 }, $EXTENSION_ROW_ARRANGEMENT_CLASS->arrange(I[ILandroidx/compose/ui/unit/LayoutDirection;[I)V
                return-void
            """,
            it.method.parameterTypes.map { type -> type.toString() },
        )
    }

    PostActionBarRowFingerprint.let {
        it.method.apply {
            val appearanceIndex = it.instructionMatches[0].index
            val voteIndex = it.instructionMatches[1].index
            val buttonsRowIndex = it.instructionMatches[3].index
            val commentRowIndex = it.instructionMatches[6].index
            val commentIndex = it.instructionMatches.last().index

            val appearanceMethod = getInstruction(appearanceIndex).getReference<MethodReference>()
            val voteMethod = getInstruction(voteIndex).getReference<MethodReference>()
            // invoke-static/range { comment, ..., composer, flags }
            val commentComposerRegister = getInstruction(commentIndex).registersUsed[6]

            // From the last change to the first, so the indexes stay valid.

            // Show the vote buttons in the comment row, before the comment button.
            addInstructions(
                commentIndex,
                """
                    invoke-static {}, $EXTENSION_FLIP_ACTION_BAR_CLASS->moveVoteButtons()Z
                    move-result t0
                    if-eqz t0, :comment
                    move-object/from16 t0, p0
                    invoke-static { p1 }, $appearanceMethod
                    move-result-object t1
                    const/4 t2, 0x0
                    move-object/from16 t3, v$commentComposerRegister
                    const/4 t4, 0x0
                    invoke-static { t0, t1, t2, t3, t4 }, $voteMethod
                    :comment
                    nop
                """
            )

            // Place the vote and comment buttons in the comment row, at its end when flipped,
            // and the other buttons before the comment row when flipped.
            fun changeArrangement(index: Int, extensionMethod: String) {
                val instruction = getInstruction(index)
                val arrangementRegister = instruction.registersUsed[0]
                val arrangementType = instruction.getReference<MethodReference>()!!.parameterTypes[0]

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$arrangementRegister }, $EXTENSION_FLIP_ACTION_BAR_CLASS->$extensionMethod(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$arrangementRegister
                        check-cast v$arrangementRegister, $arrangementType
                    """
                )
            }

            changeArrangement(commentRowIndex, "getCommentRowArrangement")
            changeArrangement(buttonsRowIndex, "getButtonsRowArrangement")

            // Don't show the vote buttons before the buttons row.
            addInstructions(
                voteIndex,
                """
                    invoke-static {}, $EXTENSION_FLIP_ACTION_BAR_CLASS->moveVoteButtons()Z
                    move-result t0
                    if-nez t0, :skip
                """,
                ExternalLabel("skip", getInstruction(voteIndex + 1))
            )
        }
    }

    setExtensionIsPatchIncluded(EXTENSION_FLIP_ACTION_BAR_CLASS)
}
