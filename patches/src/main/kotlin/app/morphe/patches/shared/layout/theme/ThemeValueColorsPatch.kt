/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.registersUsed

/**
 * Every call that hands over a color the app colors a text or an icon of its own with, and the
 * position the color has in the registers of the call. Such a color is a value and not a color
 * resource, so no resource variant of the theme can replace it.
 *
 * The class a call is declared with is left out where the method is inherited, because the same
 * method called with a subclass is a reference of its own that a declared class would not match.
 */
private val FOREGROUND_COLOR_CALLS = listOf(
    methodCall(
        definingClass = "Landroid/text/style/ForegroundColorSpan;",
        name = "<init>",
        parameters = listOf("I"),
        returnType = "V"
    ) to 1,
    methodCall(
        definingClass = "Landroid/graphics/PorterDuffColorFilter;",
        name = "<init>",
        parameters = listOf("I", $$"Landroid/graphics/PorterDuff$Mode;"),
        returnType = "V"
    ) to 1,
    methodCall(
        definingClass = "Landroid/graphics/BlendModeColorFilter;",
        name = "<init>",
        parameters = listOf("I", "Landroid/graphics/BlendMode;"),
        returnType = "V"
    ) to 1,
    // A tint list of a single color, which is how the app tints an icon of a Litho component.
    methodCall(
        definingClass = "Landroid/content/res/ColorStateList;",
        name = "valueOf",
        parameters = listOf("I"),
        returnType = "Landroid/content/res/ColorStateList;"
    ) to 0,
    methodCall(
        name = "setColorFilter",
        parameters = listOf("I", $$"Landroid/graphics/PorterDuff$Mode;"),
        returnType = "V"
    ) to 1,
    methodCall(
        name = "setColorFilter",
        parameters = listOf("I"),
        returnType = "V"
    ) to 1,
    methodCall(
        name = "setTint",
        parameters = listOf("I"),
        returnType = "V"
    ) to 1
)

/**
 * Hooks every place the app hands over a color of its own text, its icons or its red as a value, which the
 * extension replaces with the text color and the accent of the theme.
 */
internal fun hookValueColors() {
    // The app colors its own text and icons with a value, so every place that hands one
    // over is given the color of the selected theme instead.
    FOREGROUND_COLOR_CALLS.forEach { (filter, colorPosition) ->
        filter.matchAllMethodIndicesForEach { index ->
            val colorRegister = getInstruction(index).registersUsed[colorPosition]

            // A jump to the call must not skip the hook.
            addInstructionsAtControlFlowLabel(
                index,
                """
                    invoke-static { v$colorRegister }, $THEME_COLOR_EXTENSION_CLASS->getThemedColor(I)I
                    move-result v$colorRegister
                """
            )
        }
    }

    // A tint list the app builds hands its colors over as an array, so the array is rewritten
    // in place. Replacing the list itself would give the register of the list a type of its
    // own, which the verifier rejects where the register is reused.
    methodCall(
        definingClass = "Landroid/content/res/ColorStateList;",
        name = "<init>",
        parameters = listOf("[[I", "[I"),
        returnType = "V"
    ).matchAllMethodIndicesForEach { index ->
        val colorsRegister = getInstruction(index).registersUsed[2]

        addInstructionsAtControlFlowLabel(
            index,
            "invoke-static { v$colorsRegister }, " +
                    "$THEME_COLOR_EXTENSION_CLASS->replaceThemedColors([I)V"
        )
    }

    // The app colors an icon of a Litho component with a filter the drawable keeps on its
    // own paint, so the color never reaches a call that hands one over as a value. The
    // filter is replaced on the parameter of the call, which is a register the replacement
    // always fits. An app without such a drawable has nothing to replace.
    LithoImageColorFilterFingerprint.methodOrNull?.addInstructions(
        0,
        """
            invoke-static { p1 }, $THEME_COLOR_EXTENSION_CLASS->getThemedColorFilter(Landroid/graphics/ColorFilter;)Landroid/graphics/ColorFilter;
            move-result-object p1
        """
    )

    // The color of a Lottie layer is played from the animation itself, so it reaches no
    // call that hands a color over and no resource of the app either. It has a replacement
    // of its own, because the artwork of an animation is drawn with a plain white or black.
    LottieLayerColorFingerprint.matchAllMethodIndicesForEach { index ->
        val colorRegister = getInstruction(index).registersUsed[1]

        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static { v$colorRegister }, $THEME_COLOR_EXTENSION_CLASS->getThemedLottieColor(I)I
                move-result v$colorRegister
            """
        )
    }
}
