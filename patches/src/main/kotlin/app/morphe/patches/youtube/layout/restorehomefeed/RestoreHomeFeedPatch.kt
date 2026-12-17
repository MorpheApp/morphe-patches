/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5992
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.restorehomefeed

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.sectionlist.sectionListHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.toolbar.hookToolBar
import app.morphe.patches.youtube.misc.toolbar.toolBarHookPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/RestoreHomeFeedPatch;"
private const val FEED_LIST_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/RestoreHomeFeedPatch$FeedList;"
private const val FEED_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/RestoreHomeFeedPatch$Feed;"

@Suppress("unused")
val restoreHomeFeedPatch = patch(
    name = "Restore home feed",
    description = "Adds an option to show an undo button after the Home feed is refreshed, " +
            "which brings back the feed the refresh replaced.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        authHookPatch,
        playerTypeHookPatch,
        navigationBarHookPatch,
        browseIdHookPatch,
        toolBarHookPatch,
        sectionListHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_restore_home_feed", summary = true),
            SwitchPreference("morphe_restore_home_feed_redo", summary = true),
        )

        copyResources(
            "restorehomefeed",
            ResourceGroup("drawable", "morphe_restore_home_feed_button.xml")
        )

        hookToolBar("$EXTENSION_CLASS->onToolbarIcon")
        addBrowseIdHook("$EXTENSION_CLASS->setBrowseId(Ljava/lang/String;)V")
        addSearchResultsHook("$EXTENSION_CLASS->onSearchResultsShown()V")

        val messageField = SectionListPageNameFingerprint.instructionMatches[0].fieldReference
        val pageNameField = SectionListPageNameFingerprint.instructionMatches[1].fieldReference
        val feedClass = messageField.definingClass

        mutableClassDefBy(feedClass).apply {
            addPatchInterface(FEED_INTERFACE, "patch_getMessage", messageField)
            addPatchInterface(
                FEED_INTERFACE,
                "patch_getPageName",
                """
                    iget-object v0, p0, $messageField
                    iget-object v0, v0, $pageNameField
                    return-object v0
                """
            )
        }

        // The wrapper of a message keeps the state of the cells that were shown,
        // so a message is always restored with a new wrapper.
        val createFeed = """
            check-cast p1, ${messageField.type}
            new-instance v1, $feedClass
            invoke-direct { v1, p1 }, $feedClass-><init>(${messageField.type})V
        """

        if (is_21_02_or_greater) {
            SectionListShowFeedFingerprint.let {
                it.classDef.addPatchInterface(
                    FEED_LIST_INTERFACE,
                    "patch_showFeed",
                    """
                        $createFeed
                        move-object v0, p0
                        const/4 v2, 0x0
                        const/4 v3, 0x0
                        const/4 v4, 0x0
                        const/4 v5, 0x0
                        const/4 v6, 0x1
                        invoke-direct/range { v0 .. v6 }, ${it.method}
                        return-void
                    """
                )
                it.method.addInstruction(
                    0,
                    "invoke-static { p0, p1, p6 }, $EXTENSION_CLASS->" +
                            "onFeedShown($FEED_LIST_INTERFACE${FEED_INTERFACE}Z)V"
                )
            }
        } else {
            SectionListShowFeedLegacyFingerprint.let {
                val hasContentField = it.instructionMatches.last().fieldReference

                it.classDef.addPatchInterface(
                    FEED_LIST_INTERFACE,
                    "patch_showFeed",
                    """
                        $createFeed
                        const/4 v0, 0x0
                        invoke-virtual { p0, v1, v0, v0, v0 }, ${it.method}
                        return-void
                    """
                )
                it.method.addInstructions(
                    0,
                    """
                        iget-boolean t0, p0, $hasContentField
                        invoke-static { p0, p1, t0 }, $EXTENSION_CLASS->onFeedShown($FEED_LIST_INTERFACE${FEED_INTERFACE}Z)V
                    """
                )
            }
        }

        SectionListAddPageFingerprint.let {
            val reasonType = it.method.parameterTypes.last()

            it.classDef.addPatchInterface(
                FEED_LIST_INTERFACE,
                "patch_addPage",
                """
                    $createFeed
                    check-cast p3, $reasonType
                    invoke-virtual { p0, v1, p2, p3 }, ${it.method}
                    return-void
                """
            )
            it.method.addInstruction(
                0,
                "invoke-static { p0, p1, p2, p3 }, $EXTENSION_CLASS->" +
                        "onPageLoaded($FEED_LIST_INTERFACE${FEED_INTERFACE}ILjava/lang/Object;)V"
            )
        }
    }
}
