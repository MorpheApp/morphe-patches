/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5578
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.reddit.layout.bottombar.BottomNavButtonColorFingerprint
import app.morphe.patches.reddit.layout.bottombar.BottomNavButtonLabelFingerprint
import app.morphe.patches.reddit.layout.bottombar.TopTabContentColorFingerprint
import app.morphe.patches.reddit.misc.extension.hooks.redditApplicationOnCreateHook
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_44_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import java.util.logging.Logger

internal const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/ThemePatch;"

@Suppress("unused")
val themePatch = patch(
    name = "Theme",
    description = "Adds options to change the background, secondary background and accent colors of the light and " +
            "dark themes, and to color the Reddit logo. This patch works with Reddit 2026.37.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_37_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Theme' requires Reddit 2026.37.0+"
            )
        }

        /**
         * Passes the register of the result of a matched instruction to an extension method
         * that takes a view or drawable and returns nothing.
         */
        fun Fingerprint.hookResult(matchIndex: Int, descriptor: String) {
            val index = instructionMatches[matchIndex].index
            val register = method.getInstruction<OneRegisterInstruction>(index).registerA
            method.addInstruction(
                index + 1,
                "invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->$descriptor"
            )
        }

        /**
         * Replaces the int in the register of a matched instruction with the result of an extension method.
         */
        fun Fingerprint.replaceIntResult(matchIndex: Int, methodName: String) {
            val index = instructionMatches[matchIndex].index
            val register = method.getInstruction<OneRegisterInstruction>(index).registerA
            method.addInstructions(
                index + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->$methodName(I)I
                    move-result v$register
                """
            )
        }

        /**
         * Replaces the Compose color in the wide register of a matched instruction.
         */
        fun Fingerprint.replaceColorResult(matchIndex: Int, methodName: String) {
            val index = instructionMatches[matchIndex].index
            val register = method.getInstruction<OneRegisterInstruction>(index).registerA
            method.addInstructions(
                index + 1,
                """
                    invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->$methodName(J)J
                    move-result-wide v$register
                """
            )
        }

        // The shared extension prepends its context hook during finalization.
        redditApplicationOnCreateHook.fingerprint.method.addInstruction(
            0,
            "invoke-static {}, $EXTENSION_CLASS->initialize()V"
        )

        // region Compose palettes.

        // Colors 1, 2, 5, 11, 14 and 16 are the background, canvas, strong container,
        // hovered, strong and weak backgrounds. The canvas is replaced first,
        // while the original background still tells which palette it is.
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

        ProfileHeaderColorsConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p15 .. p16 }, $EXTENSION_CLASS->getProfileBannerBackgroundColor(J)J
                move-result-wide p15
            """
        )

        // The banner fade is drawn separately, and its black end would leave a seam above the header.
        // Last stop first, so the index of the first stays valid.
        ProfileBannerGradientFingerprint.replaceColorResult(5, "getProfileBannerBackgroundColor")
        ProfileBannerGradientFingerprint.replaceColorResult(2, "getProfileBannerBackgroundColor")

        // The gilded color of highlighted Mod Tools rows is used for golden backgrounds elsewhere,
        // so only this use gets the color of the sort bars.
        ModToolHighlightBackgroundFingerprint.replaceColorResult(4, "getHoveredBackgroundColor")

        // endregion

        // region XML layouts.

        CommunityDrawerOnCreateViewFingerprint.hookResult(1, "setLegacyBackground(Landroid/view/View;)V")

        ProfileAboutInflateFingerprint.hookResult(2, "setProfileAboutBackground(Landroid/view/View;)V")

        CommunityAboutWidgetInflateFingerprint.let {
            val inflateMethod = it.instructionMatches[2].methodReference
            it.method.apply {
                findInstructionIndicesReversedOrThrow(methodCall(inflateMethod)).forEach { index ->
                    val resultIndex = index + 1
                    val register = getInstruction<OneRegisterInstruction>(resultIndex).registerA
                    addInstruction(
                        resultIndex + 1,
                        "invoke-static/range { v$register .. v$register }, " +
                                "$EXTENSION_CLASS->setLegacyBackground(Landroid/view/View;)V"
                    )
                }
            }
        }

        CommunityAboutDividerFingerprint.hookResult(
            2,
            "setCommunityAboutDivider(Landroid/graphics/drawable/Drawable;)V"
        )

        LegacyOptionSheetFrameFingerprint.hookResult(3, "setLegacyOptionSheetBackground(Landroid/view/View;)V")

        SheetBackgroundFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, " +
                    "$EXTENSION_CLASS->setSheetBackground(Landroid/graphics/drawable/Drawable;)V"
        )

        SheetIndicatorConstructorFingerprint.replaceIntResult(1, "getSheetIndicatorColor")

        // Older screens use the colors of the XML theme Reddit sets when an activity is created.
        // Called after setTheme, so branches to the instruction after it skip the call like they skip setTheme.
        ThemeDelegateOnCreateFingerprint.let {
            val setThemeMatch = it.instructionMatches.last()
            val contextRegister = setThemeMatch.instruction.registersUsed[0]
            it.method.addInstruction(
                setThemeMatch.index + 1,
                "invoke-static/range { v$contextRegister .. v$contextRegister }, " +
                        "$EXTENSION_CLASS->setLegacyThemeColors(Landroid/content/Context;)V"
            )
        }

        addLegacyThemeStyles()

        // endregion

        // region Accent.

        if (is_2026_40_0_or_greater) {
            // Every palette constant is created with the same Color(long) call.
            // Its wide argument always uses a register pair, so the range form fits any register.
            ColorPaletteFingerprint.let {
                val colorMethod = it.instructionMatches[1].methodReference
                it.method.apply {
                    findInstructionIndicesReversedOrThrow(methodCall(colorMethod)).forEach { index ->
                        val register = getInstruction(index).registersUsed.first()
                        replaceInstruction(
                            index,
                            "invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->color(J)J"
                        )
                    }
                }
            }

            BrandColorGetterFingerprint.matchAll().forEach { match ->
                match.method.hookReturnWide(match.instructionMatches.last().index, "brandColor")
            }

            PrimaryColorsToStringFingerprint.instructionMatches.first().getMethodCalled().apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_WIDE).forEach { index ->
                    hookReturnWide(index, "primaryColor")
                }
            }

            // Last branch first, so the index of the first stays valid.
            TabIndicatorFingerprint.let {
                it.method.hookMoveResultWide(it.instructionMatches[1].index + 1)
                it.method.hookMoveResultWide(it.instructionMatches[0].index + 1)
            }

            BottomNavButtonColorFingerprint.clearMatch()
            val labelClasses = BottomNavButtonColorFingerprint.matchAll().map { match ->
                val labelClass = match.instructionMatches[5].methodReference.definingClass
                // The instruction after move-result-wide is labelled for the unselected branch,
                // so inserting after move-result-wide runs only on the selected path.
                match.method.hookMoveResultWide(match.instructionMatches[2].index)
                labelClass
            }
            BottomNavButtonColorFingerprint.clearMatch()

            // A label lambda class can be shared by both buttons, with the color chosen in a case of each.
            labelClasses.distinct().forEach { labelClass ->
                BottomNavButtonLabelFingerprint(labelClass).let {
                    val selectedColorMethod = it.instructionMatches[0].methodReference

                    it.method.apply {
                        findInstructionIndicesReversedOrThrow(
                            methodCall(reference = selectedColorMethod)
                        ).forEach { index ->
                            hookMoveResultWide(index + 1)
                        }
                    }
                }
            }

            TopTabContentColorFingerprint.let {
                it.clearMatch()
                it.method.hookMoveResultWide(it.instructionMatches[3].index)
                it.clearMatch()
            }

            TopAppBarNavigationIconFingerprint.let {
                val iconMatch = it.instructionMatches.last()
                val startRegister = iconMatch.getInstruction<RegisterRangeInstruction>().startRegister
                val tintRegister = startRegister + 3
                val defaultsRegister = startRegister + 8
                it.method.addInstructionsAtControlFlowLabel(
                    iconMatch.index,
                    """
                        invoke-static/range { v$tintRegister .. v${tintRegister + 1} }, $EXTENSION_CLASS->getMenuIconTint(J)J
                        move-result-wide v$tintRegister
                        invoke-static/range { v$defaultsRegister .. v$defaultsRegister }, $EXTENSION_CLASS->getMenuIconDefaults(I)I
                        move-result v$defaultsRegister
                    """
                )
            }

            NavigationAvatarRingFingerprint.let { it.method.hookMoveResultWide(it.instructionMatches[3].index) }

            IsAccentSupportedFingerprint.method.returnEarly(true)
        }

        // endregion

        // region Reddit logo.

        val logoFingerprints = buildList {
            add(BrandFullColorLogoFingerprint)
            add(SnooLogoFingerprint)
            // Older versions do not have the search bar logo.
            if (is_2026_44_0_or_greater) add(SearchSnooLogoFingerprint)
        }
        logoFingerprints.forEach { it.replaceIntResult(0, "getLogoResource") }
        addAccentLogos(logoFingerprints.map { it.drawableName })

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Replaces the Compose color returned at the given index.
 */
private fun MutableMethod.hookReturnWide(returnIndex: Int, extensionMethod: String) =
    hookWideColor(returnIndex, returnIndex, extensionMethod)

private fun MutableMethod.hookMoveResultWide(moveResultIndex: Int) =
    hookWideColor(moveResultIndex, moveResultIndex + 1, "primaryColor")

private fun MutableMethod.hookWideColor(
    registerIndex: Int,
    insertIndex: Int,
    extensionMethod: String
) {
    val register = getInstruction<OneRegisterInstruction>(registerIndex).registerA
    addInstructions(
        insertIndex,
        """
            invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->$extensionMethod(J)J
            move-result-wide v$register
        """
    )
}
