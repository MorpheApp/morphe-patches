/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5200
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.playlistsearch

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.litho.relayout.LithoViewOnMeasureFingerprint
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.flyout.FeedBottomSheetFlyoutFingerprint
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

/**
 * Calls the extension method with the menu of the action bar of a page, which a playlist page has of its own,
 * after the menu is created. Every patch that adds an item hooks the same return, so the match is redone
 * after the instructions of the patches before it.
 *
 * @param descriptor Static method that takes the menu, such as "Lfoo;->addMenuItem(Landroid/view/Menu;)V".
 */
internal fun addActionBarMenuHook(descriptor: String) {
    ActionBarCreateMenuFingerprint.let {
        it.clearMatch()
        it.method.addInstructionsAtControlFlowLabel(
            it.instructionMatches.last().index,
            "invoke-static { p0 }, $descriptor"
        )
    }
}

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/PlaylistSearchPatch;"
private const val SAVE_TO_PLAYLIST_EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/SaveToPlaylistSearchPatch;"
private const val SAVE_TO_PLAYLIST_FILTER_CLASS =
    "Lapp/morphe/extension/youtube/patches/components/SaveToPlaylistFilter;"

@Suppress("unused")
val playlistSearchPatch = patch(
    name = "Playlist search",
    description = "Adds a button to playlist pages to search the videos of that playlist, " +
            "and a search field to the Save to playlist menu to find a playlist by its name.",
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        addResourcesPatch,
        settingsPatch,
        browseIdHookPatch,
        // The playlists of the Save to playlist menu are found in its Litho elements.
        lithoFilterPatch,
        patch {
            execute {
                copyResources(
                    "playlistsearch",
                    ResourceGroup("drawable", "morphe_playlist_search_button.xml")
                )
            }
        }
    )

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            SwitchPreference("morphe_playlist_search", summary = true),
            SwitchPreference("morphe_save_to_playlist_search", summary = true)
        )

        // A playlist page browses by the playlist id, which is what the search is scoped to.
        addBrowseIdHook("$EXTENSION_CLASS->setBrowseId(Ljava/lang/String;)V")

        // Leaving a playlist for the search feed shows no browse page, so nothing would
        // otherwise replace the browse id of the playlist.
        addSearchResultsHook("$EXTENSION_CLASS->clearBrowseId()V")

        // A playlist page shows its search in an action bar of its own, not in the toolbar of the app.
        addActionBarMenuHook("$EXTENSION_CLASS->addSearchMenuItem(Landroid/view/Menu;)V")

        // region Save to playlist search.

        // The Save to playlist menu is a bottom sheet, and the search field is added above its list.
        FeedBottomSheetFlyoutFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                addInstruction(
                    index,
                    "invoke-static { v$register }, $SAVE_TO_PLAYLIST_EXTENSION_CLASS->" +
                            "onBottomSheetCreated(Landroid/app/Dialog;)V"
                )
            }
        }

        // The names of the playlists are found in the Litho elements of their rows.
        addLithoFilter(SAVE_TO_PLAYLIST_FILTER_CLASS)

        // The rows of the list measure themselves with the size of their elements, so the rows
        // that the search filters out are measured with no height here.
        LithoViewOnMeasureFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $SAVE_TO_PLAYLIST_EXTENSION_CLASS->isRowHidden(Landroid/view/View;)Z
                move-result t0
                if-eqz t0, :measure_row
                invoke-static { p1 }, Landroid/view/View${'$'}MeasureSpec;->getSize(I)I
                move-result t0
                const/4 t1, 0x0
                invoke-virtual { p0, t0, t1 }, Landroid/view/View;->setMeasuredDimension(II)V
                return-void
                :measure_row
                nop
            """
        )

        // endregion
    }
}
