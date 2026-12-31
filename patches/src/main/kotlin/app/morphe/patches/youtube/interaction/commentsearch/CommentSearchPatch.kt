/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3942
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.commentsearch

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.cloneParameters
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.navigation.EXTENSION_BROWSE_PAGE_INTERFACE
import app.morphe.patches.youtube.misc.navigation.addBrowsePageHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.proto.entityPayloadHookPatch
import app.morphe.patches.youtube.misc.proto.hookEntityPayload
import app.morphe.patches.youtube.misc.sectionlist.sectionListHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.toolbar.actionBarMenuHookPatch
import app.morphe.patches.youtube.misc.toolbar.addActionBarMenuHook
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/CommentsSearchFilter;"

@Suppress("unused")
val commentSearchPatch = patch(
    name = "Comment search",
    description = "Adds a button to the comments to show only the loaded comments that contain the searched words."
) {
    dependsOn(
        sharedExtensionPatch,
        sectionListHookPatch,
        settingsPatch,
        addResourcesPatch,
        lithoFilterPatch,
        engagementPanelHookPatch,
        browseIdHookPatch,
        actionBarMenuHookPatch,
        playerTypeHookPatch,
        videoInformationPatch,
        elementProtoParserHookPatch,
        entityPayloadHookPatch,
        patch {
            execute {
                copyResources(
                    "commentsearch",
                    ResourceGroup(
                        "drawable",
                        "morphe_comment_search_button.xml",
                        "morphe_comment_search_button_active.xml",
                        "morphe_comment_search_button_idle.xml"
                    )
                )
            }
        }
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.COMMENTS.addPreferences(
            SwitchPreference("morphe_comment_search", summary = true)
        )

        addLithoFilter(EXTENSION_FILTER)

        // The comments that do not contain the searched words are removed before they are laid out,
        // from the texts of the entities that their elements refer to.
        hookEntityPayload("$EXTENSION_FILTER->onEntityLoaded")
        hookElement("$EXTENSION_FILTER->onElementLoaded")

        // The search button is added next to the close button of the panel header. The header
        // of a panel with no subheader, such as the comments of Shorts, is set up without
        // reaching the end of the method, so every return is hooked. Panels reuse their header,
        // so the button is shown or hidden for every panel.
        PanelSubheaderFingerprint.method.cloneParameters().apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { p0 }, $EXTENSION_FILTER->onPanelHeaderSetUp(Landroid/view/View;)V"
                )
            }
        }

        // A page with comments has an action bar of its own, which gets the search button.
        addBrowsePageHook(
            "$EXTENSION_FILTER->setBrowsePage(${EXTENSION_BROWSE_PAGE_INTERFACE}Ljava/lang/String;)V"
        )
        addSearchResultsHook("$EXTENSION_FILTER->clearBrowsePage()V")
        addActionBarMenuHook("$EXTENSION_FILTER->addSearchMenuItem(Landroid/view/Menu;)V")
    }
}
