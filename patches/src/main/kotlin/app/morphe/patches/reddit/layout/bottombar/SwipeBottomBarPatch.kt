/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5702
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.bottombar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.autoscroll.ScreenAttachFingerprint
import app.morphe.patches.reddit.layout.glassnav.BottomNavBarHeightFingerprint
import app.morphe.patches.reddit.layout.glassnav.NavScreenContentStateConstructorFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.reddit.shared.NavBarStateChangeFingerprint
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/SwipeBottomBarPatch;"
private const val BOTTOM_NAV_SCREEN_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SwipeBottomBarPatch$BottomNavScreenAccess;"

@Suppress("unused")
val swipeBottomBarPatch = patch(
    name = "Swipe on bottom bar to hide or pin",
    description = "Adds an option to swipe down on the bottom navigation bar to hide it, or swipe up to keep it visible while scrolling. " +
        "This patch works with Reddit 2026.46.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, disableBottomBarAutoHidePatch)

    execute {
        if (!is_2026_46_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Swipe on bottom bar to hide or pin' requires Reddit 2026.46.0+"
            )
        }

        mutableClassDefBy(NavBarStateChangeFingerprint.method.definingClass).addPatchInterface(
            BOTTOM_NAV_SCREEN_INTERFACE,
            "patch_setNavBarShownFraction",
            NavBarStateChangeFingerprint.method
        )

        // Runs before DisableBottomBarAutoHidePatch's index-0 hook so onNavBarStateChange sees the raw value.
        NavBarStateChangeFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onNavBarStateChange(F)V"
        )

        BottomNavBarHeightFingerprint.let {
            // GlassNavigationBarPatch may insert instructions after 50f, so scan forward for add-float/2addr.
            val startIndex = it.instructionMatches[1].index + 1
            it.method.apply {
                val addIndex = indexOfFirstInstructionOrThrow(startIndex, Opcode.ADD_FLOAT_2ADDR)
                val register = getInstruction<TwoRegisterInstruction>(addIndex).registerA

                addInstruction(
                    addIndex + 1,
                    "invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->setBarHeight(F)V"
                )
            }
        }

        if (is_2026_47_0_or_greater) {
            NavScreenContentStateConstructorFingerprint.method.addInstruction(
                0,
                "invoke-static { p1 }, $EXTENSION_CLASS->setShowBottomNav(Z)V"
            )
        }

        ScreenAttachFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->onScreenAttached(Ljava/lang/Object;Landroid/view/View;)V"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
