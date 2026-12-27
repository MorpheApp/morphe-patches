/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7239
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.topbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.containsLiteralInstruction
import app.morphe.util.insertLiteralOverride
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/GlassTopBarPatch;"

@Suppress("unused")
val glassTopBarPatch = patch(
    name = "Glass top bar",
    description = "Adds options to show the top bar of the Home feed as glass, with the feed blurred behind it. " +
            "Requires YouTube 21.49 or later."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // Older targets do not always draw the top bar behind the status bar, which the blur also covers.
        if (!is_21_49_or_greater) return@execute

        PreferenceScreen.APPEARANCE.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_top_bar_glass", summary = true),
                seekBarPreference("morphe_top_bar_glass_opacity", titleKey = "morphe_glass_opacity_title"),
                SwitchPreference("morphe_top_bar_glass_fade", summary = true)
            )
        )

        // YouTube has the frosted top bar for the Home feed, but turns it on only for some accounts.
        // Other pages keep the top bar they have, so the extension follows if the backdrop is shown.
        TopBarUpdateFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { }, $EXTENSION_CLASS->onTopBarChanged()V"
            )
        }
        FrostedTopBarShowFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_CLASS->onFrostedTopBarShown()V"
        )

        // The Theme patch also overrides the flag of the frosted top bar, for the pages it breaks. The Home feed
        // asks for the frosted top bar before it is shown, so it is given the answer without that flag.
        val isTranslucentMethod = BrowsePageTranslucentTopBarFingerprint.method
        BrowsePageFrostedTopBarFingerprint.method.addInstructionsWithLabels(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->isEnabled()Z
                move-result v0
                if-eqz v0, :disabled
                invoke-virtual { p0 }, $isTranslucentMethod
                move-result v0
                return v0
                :disabled
                nop
            """
        )

        TopBarFeatureFlagsFingerprint.matchAll().forEach { match ->
            match.method.apply {
                TOP_BAR_FEATURE_FLAGS.forEach { flag ->
                    if (containsLiteralInstruction(flag)) {
                        val override = when (flag) {
                            FROSTED_TOP_BAR_FLAG -> "useFrostedTopBar"
                            in TOP_BAR_STYLE_FLAGS -> "useTopBarStyle"
                            else -> "useTranslucentTopBar"
                        }
                        // Overrides every read of the flag in the method.
                        insertLiteralOverride(flag, "$EXTENSION_CLASS->$override(Z)Z")
                    }
                }
            }
        }

        // The blur is drawn in the window of the app and does not need the window blur of Android.
        TopBarBlurSupportedFingerprint.method.addInstructionsWithLabels(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->isEnabled()Z
                move-result v0
                if-eqz v0, :disabled
                return v0
                :disabled
                nop
            """
        )

        FrostedTopBarBackdropFingerprint.method.apply {
            val viewType = "Landroid/view/View;"
            val backdropIndex = parameterTypes.indexOfFirst { it.toString() == viewType }
            if (backdropIndex < 0 || parameterTypes[backdropIndex + 1].toString() != viewType) {
                throw PatchException("Unexpected parameters of the frosted backdrop: $parameterTypes")
            }

            // p0 is the instance.
            addInstruction(
                0,
                "invoke-static/range { p${backdropIndex + 1} .. p${backdropIndex + 2} }, " +
                        "$EXTENSION_CLASS->setGlassSource(Landroid/view/View;Landroid/view/View;)V"
            )
        }

        FrostedTopBarBoundsFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val bottomRegister = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$bottomRegister }, $EXTENSION_CLASS->getGlassBottom(I)I
                        move-result v$bottomRegister
                    """
                )
            }
        }

        FrostedTopBarBackgroundFingerprint.matchAllMethodIndicesForEach { index ->
            val instruction = getInstruction<FiveRegisterInstruction>(index)

            replaceInstruction(
                index,
                "invoke-static { v${instruction.registerC}, v${instruction.registerD} }, " +
                        "$EXTENSION_CLASS->setGlassBackground(Landroid/view/View;Landroid/graphics/drawable/Drawable;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
