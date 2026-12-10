/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5776
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.imagegradient

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/FixImageGradientEdgesPatch;"

/**
 * Litho draws an image with a gradient over it as two drawings with the shape of the image, each with its own
 * anti-aliased edge, and the image shows through the edge of the gradient as a light arc at the rounded corners.
 * RenderNext, which the app is not rendered with, draws the gradient with the image. An example is the blurred
 * avatar background at the bottom of the feed cards of a newer A/B test.
 */
val fixImageGradientEdgesPatch = patch(
    description = "Fixes the light edges at the rounded corners of the images with a gradient, such as the feed cards."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        BorderImageProcessorDrawShapesFingerprint.let {
            it.method.apply {
                // The gradient is drawn with the image, so each shape skips its own drawing of the gradient.
                // The instructions are added from the last match, so the indexes of the matches above stay valid.
                it.instructionMatches.drop(4).reversed().forEach { gradientRead ->
                    val gradientRegister = getInstruction<TwoRegisterInstruction>(gradientRead.index).registerA

                    addInstruction(
                        gradientRead.index + 1,
                        "const/4 v$gradientRegister, 0x0"
                    )
                }

                val setImageShader = it.instructionMatches[1]
                val imageShaderRegister = setImageShader.instruction.registersUsed[1]
                val gradientHolderField = it.instructionMatches[2].fieldReference
                val gradientField = it.instructionMatches[4].fieldReference

                addInstructions(
                    setImageShader.index,
                    """
                        iget-object t0, p0, $gradientHolderField
                        if-eqz t0, :image
                        iget-object t0, t0, $gradientField
                        if-eqz t0, :image
                        invoke-static { v$imageShaderRegister, t0 }, $EXTENSION_CLASS->getImageShader(Landroid/graphics/Shader;Landroid/graphics/Shader;)Landroid/graphics/Shader;
                        move-result-object v$imageShaderRegister
                        :image
                        nop
                    """
                )
            }
        }
    }
}
