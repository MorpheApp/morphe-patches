/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/1650
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.reddit.misc.extension.hooks.redditApplicationOnCreateHook
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/RedditThemePatch;"

@Suppress("unused")
val redditThemePatch = patch(
    name = "Custom theme",
    description = "Adds presets, Material You, and custom light and dark backgrounds in Morphe settings. " +
            "This patch works with Reddit 2026.40.0 and newer.",
    default = false
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning("'Custom theme' requires Reddit 2026.40.0+")
        }

        // The shared extension prepends its context hook during finalization.
        redditApplicationOnCreateHook.fingerprint.method.addInstruction(
            0,
            "invoke-static {}, $EXTENSION_CLASS->initialize()V"
        )

        // The palette starts with the main background and page canvas.
        // The 5th, 11th, 14th and 16th colors are the raised container, hovered, strong and weak backgrounds.
        // Select the canvas while the original background still identifies the palette.
        NeutralPaletteConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p4 }, $EXTENSION_CLASS->getCanvasColor(JJ)J
                move-result-wide p3
                invoke-static/range { p1 .. p2 }, $EXTENSION_CLASS->getBackgroundColor(J)J
                move-result-wide p1
                invoke-static/range { p9 .. p10 }, $EXTENSION_CLASS->getStrongContainerBackgroundColor(J)J
                move-result-wide p9
                invoke-static/range { p21 .. p22 }, $EXTENSION_CLASS->getHoveredBackgroundColor(J)J
                move-result-wide p21
                invoke-static/range { p27 .. p28 }, $EXTENSION_CLASS->getStrongBackgroundColor(J)J
                move-result-wide p27
                invoke-static/range { p31 .. p32 }, $EXTENSION_CLASS->getWeakBackgroundColor(J)J
                move-result-wide p31
            """
        )

        // The secondary palette starts with the normal, hovered and selected fills.
        SecondaryPaletteConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p2 }, $EXTENSION_CLASS->getSecondaryBackgroundColor(J)J
                move-result-wide p1
                invoke-static/range { p3 .. p4 }, $EXTENSION_CLASS->getSecondaryBackgroundColor(J)J
                move-result-wide p3
                invoke-static/range { p5 .. p6 }, $EXTENSION_CLASS->getSecondaryBackgroundColor(J)J
                move-result-wide p5
            """
        )

        // Mod Tools uses the gilded neutral fill for highlighted rows such as Mod Guide.
        // Match the sort bar tint here and preserve gilded backgrounds elsewhere.
        ModToolHighlightBackgroundFingerprint.let {
            val index = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
            it.method.addInstructions(
                index + 1,
                """
                    invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->getHoveredBackgroundColor(J)J
                    move-result-wide v$register
                """
            )
        }

        CommunityDrawerInflateFingerprint.let {
            val index = it.instructionMatches[1].index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
            it.method.addInstruction(
                index + 1,
                "invoke-static/range { v$register .. v$register }, " +
                        "$EXTENSION_CLASS->applyLegacyBodyBackground(Landroid/view/View;)V"
            )
        }

        // The 8th profile header color is the banner background.
        ProfileHeaderColorsConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p15 .. p16 }, $EXTENSION_CLASS->getProfileBannerBackgroundColor(J)J
                move-result-wide p15
            """
        )

        // Reddit draws the cover fade separately. Its black endpoint otherwise leaves a seam above the themed stats.
        ProfileBannerGradientFingerprint.let {
            for (match in listOf(it.instructionMatches[7], it.instructionMatches[3])) {
                val index = match.index
                val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
                it.method.addInstructions(
                    index + 1,
                    """
                        invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->getProfileBannerBackgroundColor(J)J
                        move-result-wide v$register
                    """
                )
            }
        }

        ProfileAboutInflateFingerprint.let {
            val index = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
            it.method.addInstruction(
                index + 1,
                "invoke-static/range { v$register .. v$register }, " +
                        "$EXTENSION_CLASS->setProfileAboutBackground(Landroid/view/View;)V"
            )
        }

        // About widgets inflate legacy body fills. Its separate drawable supplies the section spacing.
        SubredditAboutWidgetInflateFingerprint.let {
            val method = it.method
            val inflateMethod = method.getInstruction(it.instructionMatches[2].index).getReference<MethodReference>()
            val instructions = method.implementation!!.instructions
            for (index in instructions.indices.reversed()) {
                if (instructions[index].getReference<MethodReference>() != inflateMethod) continue

                val resultIndex = index + 1
                val register = method.getInstruction<OneRegisterInstruction>(resultIndex).registerA
                method.addInstruction(
                    resultIndex + 1,
                    "invoke-static/range { v$register .. v$register }, " +
                            "$EXTENSION_CLASS->applyLegacyBodyBackground(Landroid/view/View;)V"
                )
            }
        }

        SubredditAboutDividerFingerprint.let {
            val index = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
            it.method.addInstruction(
                index + 1,
                "invoke-static/range { v$register .. v$register }, " +
                        "$EXTENSION_CLASS->applySubredditAboutDivider(Landroid/graphics/drawable/Drawable;)V"
            )
        }

        LegacyOptionSheetFrameFingerprint.let {
            val index = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
            it.method.addInstruction(
                index + 1,
                "invoke-static/range { v$register .. v$register }, " +
                        "$EXTENSION_CLASS->applyLegacyOptionSheetBackground(Landroid/view/View;)V"
            )
        }

        NativeSheetBackgroundFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, " +
                    "$EXTENSION_CLASS->applyNativeSheetBackground(Landroid/graphics/drawable/Drawable;)V"
        )

        NativeSheetIndicatorFingerprint.let {
            val index = it.instructionMatches[1].index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA
            it.method.addInstructions(
                index + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getNativeSheetIndicatorColor(I)I
                    move-result v$register
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
