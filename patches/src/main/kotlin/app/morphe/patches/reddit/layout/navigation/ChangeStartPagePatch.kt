/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6744
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.extension.hooks.RedditActivityOnCreateFingerprint
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ChangeStartPagePatch;"

private const val NAVIGATION_SCREEN =
    "Lapp/morphe/extension/reddit/patches/ChangeStartPagePatch\$NavigationScreen;"

private const val FEED_HOST =
    "Lapp/morphe/extension/reddit/patches/ChangeStartPagePatch\$FeedHost;"

@Suppress("unused")
val changeStartPagePatch = patch(
    name = "Change start page",
    description = "Adds an option to open a navigation bar tab, shortcut, Latest feed or custom feed when launching Reddit from the app icon."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(hideNavigationButtonsPatch)

    execute {
        RedditActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onMainActivityCreated(Landroid/app/Activity;Landroid/os/Bundle;)V"
        )
        MainActivityOnNewIntentFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $EXTENSION_CLASS->cancelPendingNavigation()V"
        )

        // Open the feed over Home using the handler for a link received while Reddit is open.
        HandleNavigationDeepLinkFingerprint.let {
            // Older versions do not return whether the link was handled.
            val result = when (it.method.returnType) {
                "Z" -> "move-result v0"
                "V" -> "const/4 v0, 0x1"
                else -> error("Unexpected deep link handler return type: ${it.method.returnType}")
            }
            it.classDef.addPatchInterface(
                FEED_HOST,
                "patch_openStartFeed",
                """
                    const/4 v0, 0x1
                    invoke-virtual { p0, p1, v0 }, ${it.method}
                    $result
                    return v0
                """
            )
        }

        // Let the presenter select the button and open its content together.
        BottomNavPresenterFingerprint.let {
            it.classDef.addPatchInterface(
                NAVIGATION_SCREEN,
                "patch_openStartPage",
                """
                    invoke-virtual { p0 }, ${it.method}
                    move-result-object v0
                    check-cast p1, $BOTTOM_NAV_TAB
                    const/4 v1, 0x0
                    invoke-virtual { v0, p1, v1 }, ${SelectBottomNavTabFingerprint.method}
                    return-void
                """
            )
        }

        CreateBottomNavScreenFingerprint.let {
            val constructor = it.instructionMatches.last()
            val screen = constructor.instruction.registersUsed[0]
            val args = constructor.instruction.registersUsed[1]
            it.method.addInstruction(
                constructor.index + 1,
                "invoke-static { v$screen, v$args, p1 }, $EXTENSION_CLASS->onNavigationScreenCreated($NAVIGATION_SCREEN" +
                    "Landroid/os/Bundle;Ljava/lang/Object;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
