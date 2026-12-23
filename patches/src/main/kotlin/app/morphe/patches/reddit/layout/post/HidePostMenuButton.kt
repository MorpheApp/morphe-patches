/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6900
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.post

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HidePostMenuButtonPatch;"

/**
 * Width of the space that the card view shows instead of a hidden menu button, in dp.
 */
private const val HIDDEN_MENU_BUTTON_SPACE = 10.0f

/**
 * Hides the menu button of posts in the feeds. The post detail screen shows its menu button
 * with other data, which is not changed.
 */
internal fun hidePostMenuButton() {
    // The data of a post in the feeds tells if its menu button is hidden. The card view
    // (with the credit bar layout of 2026.47.0+ too) and the compact view use it.
    overrideHideMenuButton(MetadataHeaderElementHideMenuButtonFingerprint, 0)
    overrideHideMenuButton(ClassicPostElementHideMenuButtonFingerprint, 3)

    hideRecommendationMenuButton()
    addCompactMenuButtonSpace()
    if (is_2026_47_0_or_greater) {
        changeCreditBarEndPadding()
    }

    setExtensionIsPatchIncluded(EXTENSION_CLASS)
}

/**
 * Overrides the field that tells if the menu button is hidden, which the constructor
 * [fingerprint] sets at [matchIndex].
 */
private fun overrideHideMenuButton(fingerprint: Fingerprint, matchIndex: Int) {
    val fieldMatch = fingerprint.instructionMatches[matchIndex]
    val register = fieldMatch.getInstruction<TwoRegisterInstruction>().registerA

    fingerprint.method.addInstructions(
        fieldMatch.index,
        """
            invoke-static { v$register }, $EXTENSION_CLASS->hideMenuButton(Z)Z
            move-result v$register
        """
    )
}

/**
 * Recommended posts can show the menu button in a row above the header, next to the reason
 * for the recommendation.
 */
private fun hideRecommendationMenuButton() = RecommendationContextMenuButtonFingerprint.let {
    val menuButtonIndex = it.instructionMatches.last().index

    it.method.apply {
        addInstructionsAtControlFlowLabel(
            menuButtonIndex,
            """
                invoke-static { }, $EXTENSION_CLASS->hideRecommendationMenuButton()Z
                move-result t0
                if-nez t0, :hide_menu_button
            """,
            ExternalLabel("hide_menu_button", getInstruction(menuButtonIndex + 1))
        )
    }
}

/**
 * Shows an empty space instead of the hidden menu button in the compact view, as the card view
 * does. Without it, the icon of a pinned post touches the thumbnail.
 */
private fun addCompactMenuButtonSpace() {
    val cardMatches = CardPostMenuButtonFingerprint.instructionMatches
    val widthMethod = cardMatches[2].methodReference
    val spacerMethod = cardMatches[3].methodReference

    CompactPostMenuButtonFingerprint.let {
        val modifierField = it.instructionMatches[1].fieldReference
        val isShownMatch = it.instructionMatches[3]
        val isShownRegister = isShownMatch.getInstruction<OneRegisterInstruction>().registerA
        val composerRegister = it.instructionMatches[4].instruction.registersUsed[0]

        it.method.addInstructionsAtControlFlowLabel(
            isShownMatch.index,
            """
                invoke-static { v$isShownRegister }, $EXTENSION_CLASS->showMenuButtonSpace(Z)Z
                move-result t0
                if-eqz t0, :hide_space
                sget-object t0, $modifierField
                const/high16 t1, ${HIDDEN_MENU_BUTTON_SPACE}f
                invoke-static { t0, t1 }, $widthMethod
                move-result-object t0
                invoke-static { v$composerRegister, t0 }, $spacerMethod
                :hide_space
                nop
            """
        )
    }
}

/**
 * Aligns the end of the credit bar with the content of the post, which the menu button does
 * with its own padding.
 */
private fun changeCreditBarEndPadding() = CreditBarHeaderPaddingFingerprint.let {
    val paddingMatch = it.instructionMatches.last()
    // Parameters: modifier, start, top, end, and more.
    val registers = paddingMatch.instruction.registersUsed
    val startRegister = registers[1]
    val endRegister = registers[3]

    it.method.addInstructions(
        paddingMatch.index,
        """
            invoke-static { v$startRegister, v$endRegister }, $EXTENSION_CLASS->getCreditBarEndPadding(FF)F
            move-result v$endRegister
        """
    )
}
