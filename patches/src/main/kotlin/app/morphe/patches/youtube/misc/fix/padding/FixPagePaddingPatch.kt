/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.fix.padding

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_07_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/FixPagePaddingPatch;"

internal val fixPagePaddingPatch = patch(
    description = "Fixes layout padding glitches in incognito search, watch history and the subscriptions feed."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch
    )
    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        if (is_21_07_or_greater) {
            buildList {
                // The incognito search flag is gone in 21.46.
                if (!is_21_46_or_greater)
                    add(IncognitoSearchPaddingFeatureFlagFingerprint)
                add(KeyboardHidesNavigationBarFeatureFlagFingerprint)
            }.forEach { fingerprint ->
                fingerprint.matchAllMethodIndicesForEach { index ->
                    insertLiteralOverride(index, false)
                }
            }
        }

        // With the edge-to-edge/translucent navigation bar, the keyboard shrinks the layout that holds
        // the page and the navigation bar to the top of the keyboard, so the navigation bar is moved above
        // the keyboard. The keyboard height is replaced with no margin (0), so the navigation bar stays
        // at the bottom behind the keyboard, except while the legacy miniplayer is shown.
        if (is_21_46_or_greater) {
            PageBottomMarginFingerprint.let {
                it.method.apply {
                    val heightIndex = it.instructionMatches.last().index
                    val heightRegister = getInstruction<OneRegisterInstruction>(heightIndex).registerA

                    addInstructions(
                        heightIndex + 1,
                        """
                            invoke-static { v$heightRegister }, $EXTENSION_CLASS->getKeyboardMargin(I)I
                            move-result v$heightRegister
                        """
                    )
                }
            }
        } else {
            PageBottomMarginLegacyFingerprint.let {
                it.method.apply {
                    val insetIndex = it.instructionMatches.last().index
                    val marginRegister = getInstruction<TwoRegisterInstruction>(insetIndex).registerA
                    val keyboardBranchIndex = indexOfFirstInstructionReversedOrThrow(insetIndex) {
                        opcode == Opcode.IF_EQZ &&
                                (this as BuilderInstruction21t).target.location.index == insetIndex
                    }
                    val keyboardRegister = getInstruction<OneRegisterInstruction>(keyboardBranchIndex).registerA

                    addInstructionsAtControlFlowLabel(
                        insetIndex + 1,
                        """
                            if-eqz v$keyboardRegister, :keyboard_hidden
                            invoke-static { v$marginRegister }, $EXTENSION_CLASS->getKeyboardMargin(I)I
                            move-result v$marginRegister
                            :keyboard_hidden
                            nop
                        """
                    )
                }
            }
        }

        // The top padding of a feed list can be set after the list was laid out, such as the height
        // of the filter bar of the subscriptions feed, and then the first row stays under the padding.
        FeedListPaddingFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val paddingInstruction = getInstruction<FiveRegisterInstruction>(index)

                replaceInstruction(
                    index,
                    "invoke-static { v${paddingInstruction.registerC}, v${paddingInstruction.registerD}, " +
                            "v${paddingInstruction.registerE}, v${paddingInstruction.registerF}, " +
                            "v${paddingInstruction.registerG} }, " +
                            "$EXTENSION_CLASS->setFeedListPadding(Landroid/view/View;IIII)V"
                )
            }
        }

        // The lists that the app may leave no room for the glass navigation bar in.
        if (is_21_30_or_greater) {
            PageListCreationFingerprint.let {
                val (flag, withoutRoomCheck, listCall) = it.instructionMatches
                val withoutRoomRegister = withoutRoomCheck.getInstruction<OneRegisterInstruction>().registerA
                val listRegister = listCall.getInstruction<FiveRegisterInstruction>().registerC

                it.method.addInstructions(
                    flag.index,
                    """
                        move/from16 t0, v$withoutRoomRegister
                        invoke-static { v$listRegister, t0 }, $EXTENSION_CLASS->onPageListCreated(Landroid/view/View;Z)V
                    """
                )
            }
        }

        listOf(
            FeedListPaddingFingerprint,
            searchResultsListBottomPaddingFingerprint()
        ).forEach {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val paddingInstruction = getInstruction<FiveRegisterInstruction>(index)
                val listRegister = paddingInstruction.registerC
                val bottomPaddingRegister = paddingInstruction.registerG

                addInstructions(
                    index,
                    """
                        invoke-static { v$listRegister, v$bottomPaddingRegister }, $EXTENSION_CLASS->getAdjustedFeedListBottomPadding(Landroid/view/View;I)I
                        move-result v$bottomPaddingRegister
                    """
                )
            }
        }
    }
}
