/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5242
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.bottombar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.autoscroll.ScreenAttachFingerprint
import app.morphe.patches.reddit.layout.autoscroll.ScreenAttachLegacyFingerprint
import app.morphe.patches.reddit.layout.glassnav.NavScreenContentStateConstructorFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.reddit.shared.NavBarStateChangeFingerprint
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/DisableBottomBarAutoHidePatch;"
private const val BOTTOM_NAV_SCREEN_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/DisableBottomBarAutoHidePatch$BottomNavScreenAccess;"

@Suppress("unused")
val disableBottomBarAutoHidePatch = patch(
    name = "Disable bottom bar auto-hide",
    description = "Adds options to keep the bottom navigation bar visible while scrolling, " +
        "and to turn this on or off by swiping up or down on the bar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        NavBarStateChangeFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->getNavBarShownFraction(F)F
                move-result p1
            """
        )

        // region Swipe on the bar.

        mutableClassDefBy(NavBarStateChangeFingerprint.method.definingClass).addPatchInterface(
            BOTTOM_NAV_SCREEN_INTERFACE,
            "patch_setNavBarShownFraction",
            NavBarStateChangeFingerprint.method
        )

        if (is_2026_47_0_or_greater) {
            NavScreenContentStateConstructorFingerprint.method.addInstruction(
                0,
                "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->setShowBottomNav(Z)V"
            )
        }

        val screenAttachFingerprint = if (is_2026_37_0_or_greater) {
            ScreenAttachFingerprint
        } else {
            ScreenAttachLegacyFingerprint
        }

        screenAttachFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->onScreenAttached(Ljava/lang/Object;Landroid/view/View;)V"
        )

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
