/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.youtube.misc.fix.imagegradient.fixImageGradientEdgesPatch
import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_47_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

/**
 * RenderNext (ElementsView) is a Google UI library alternative to Litho, enabled by some A/B tests.
 * Items rendered with it are not seen by the Litho filters and hooks, so it's always disabled.
 */
val disableRenderNextPatch = patch(
    description = "Disables RenderNext, so the app is always rendered with Litho.",
) {
    dependsOn(
        versionCheckPatch,
        // Litho does not draw some images as RenderNext does.
        fixImageGradientEdgesPatch
    )

    execute {
        // Do not provide ElementsServices to the section list, required to convert Litho components.
        // The flag is inlined in 21.30+, so it's overridden only where the section list uses it.
        (if (is_21_30_or_greater) {
            RenderNextPresentContextFeatureFlagFingerprint
        } else {
            RenderNextFeatureFlagFingerprint
        }).let {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                false
            )
        }

        // Do not present elements with RenderNext, even if the server enables it.
        // An element is RenderNext if the enablement check of its proto
        // or the RenderNext field of its config is true.
        val enablementCheckMethod = RenderNextEnablementCheckFingerprint.method
        enablementCheckMethod.returnEarly(false)

        // Every read of the config field decides if an element is RenderNext.
        RenderNextConfigFieldReadFingerprint.matchAll().forEach {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "const/4 v$register, 0x0"
                )
            }
        }

        if (is_20_29_or_greater) {
            // Do not convert Litho components to RenderNext.
            RenderNextTemplateCheckFingerprint.method.returnEarly(false)
        }

        if (is_21_35_or_greater) {
            // Do not open the Home with the page fragment, which renders the whole page with RenderNext
            // if the server sends it as an element. The Home is opened with the browse fragment instead.
            PageFragmentRouteFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches[1].index,
                    false
                )
            }
        }

        if (is_20_47_or_greater) {
            // Safeguard: always present elements with Litho, even if they are RenderNext elements.
            HybridElementPresenterFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.first().index
                    val register = getInstruction<TwoRegisterInstruction>(index).registerA

                    addInstruction(
                        index + 1,
                        "const/4 v$register, 0x0"
                    )
                }
            }
        }
    }
}
