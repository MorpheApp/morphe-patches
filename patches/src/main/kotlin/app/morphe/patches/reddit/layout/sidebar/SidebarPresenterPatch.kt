/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.extension.sharedExtensionPatch

internal const val EXTENSION_SIDEBAR_PRESENTER_INTERFACE =
    "Lapp/morphe/extension/reddit/patches/SidebarPresenter;"

/**
 * Lets extension code close the sidebar and get its activity.
 */
internal val sidebarPresenterPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        CommunityDrawerItemClickFingerprint.let {
            val screenField = it.instructionMatches[0].fieldReference
            val closeSidebarMethod = it.instructionMatches[2].methodReference

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_SIDEBAR_PRESENTER_INTERFACE,
                    "patch_closeSidebar",
                    """
                        iget-object v0, p0, $screenField
                        invoke-virtual { v0 }, $closeSidebarMethod
                        return-void
                    """
                )
                addPatchInterface(
                    EXTENSION_SIDEBAR_PRESENTER_INTERFACE,
                    "patch_getActivity",
                    """
                        iget-object v0, p0, $screenField
                        invoke-virtual { v0 }, ${ScreenGetActivityFingerprint.originalMethod}
                        move-result-object v0
                        return-object v0
                    """
                )
            }
        }
    }
}
