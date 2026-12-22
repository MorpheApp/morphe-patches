/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4324
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.playlist

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.interaction.feedactions.FeedComponentHostLayoutFingerprint
import app.morphe.patches.youtube.interaction.feedactions.FeedComponentHostTouchFingerprint
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.QueueSaveEditErrorFingerprint
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.parseProtoInstructions
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.queueSaveEditSuccessFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_05_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_25_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/PlaylistPatch;"
private const val PLAYLIST_EDIT_CALLBACK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/PlaylistPatch$PlaylistEditCallback;"

val playlistPatch = patch(
    name = "Playlist improvements",
    description = "Adds options to widen playlist drag handles, reorder videos by long press, " +
            "hide removal confirmations, keep the position of the playlist panel, " +
            "and restore the old button that opens the playlist below the player.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // Finds if a playlist page is shown.
        browseIdHookPatch,
        // Finds if the player covers the playlist.
        playerTypeHookPatch,
        versionCheckPatch,
        // Recognizes the hosts of the rows of the playlist.
        renderNextHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED_PLAYLISTS.addPreferences(
            SwitchPreference("morphe_playlist_wide_drag_handles", summary = true),
            SwitchPreference("morphe_playlist_hide_removal_snackbar", summary = true),
        )

        addBrowseIdHook("$EXTENSION_CLASS->setBrowseId(Ljava/lang/String;)V")
        addSearchResultsHook("$EXTENSION_CLASS->clearBrowseId()V")

        // region Wide drag handles.

        // Drag handles of regular views. The original code reuses the view register.
        DragHandleTouchListenerFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onDragHandleCreated(Landroid/view/View;)V"
        )

        // Litho sets the size of the drag handle of its rows, so instead
        // the row host forwards the touches of a wider area to the handle.
        // Before 21.05, ComponentHost does not override onInterceptTouchEvent().
        if (is_21_05_or_greater) {
            FeedComponentHostLayoutFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-static { p0 }, $EXTENSION_CLASS->onComponentHostLayout(Landroid/view/ViewGroup;)V"
                    )
                }
            }

            ComponentHostInterceptTouchFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->onComponentHostInterceptTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z
                    move-result v0
                    if-eqz v0, :original
                    return v0
                    :original
                    nop
                """
            )
        }

        // endregion

        // region Long press to reorder.

        if (is_21_05_or_greater) {
            PreferenceScreen.FEED_PLAYLISTS.addPreferences(
                SwitchPreference("morphe_playlist_long_press_drag", summary = true),
            )

            FeedComponentHostTouchFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->onComponentHostTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z
                    move-result v0
                    if-eqz v0, :original
                    return v0
                    :original
                    nop
                """
            )
        }

        // endregion

        // region Hide removal snackbar.

        val playlistEditCallback = QueueSaveEditErrorFingerprint.classDef
        val (playlistIdField, actionsField) = PlaylistEditCallbackConstructorFingerprint
            .instructionMatches.map { it.fieldReference }
        val responseMethod = queueSaveEditSuccessFingerprint(playlistEditCallback.type).method
        val responseType = responseMethod.parameterTypes.single().toString()

        playlistEditCallback.addPatchInterface(
            PLAYLIST_EDIT_CALLBACK_INTERFACE,
            "patch_parsePlaylistEditResponse",
            """
                ${parseProtoInstructions(responseType, bytes = "p1", result = "v0", registry = "v1")}
                return-object v0
            """
        )

        // The toasts are removed before the app runs the actions of the response.
        responseMethod.addInstructions(
            0,
            """
                iget-object v0, p0, $playlistIdField
                iget-object v1, p0, $actionsField
                invoke-static { p0, v0, v1, p1 }, $EXTENSION_CLASS->onPlaylistEditResponse(${PLAYLIST_EDIT_CALLBACK_INTERFACE}Ljava/lang/String;Ljava/util/List;Lcom/google/protobuf/MessageLite;)Lcom/google/protobuf/MessageLite;
                move-result-object p1
                check-cast p1, $responseType
            """
        )

        // endregion

        // region Keep playlist panel position.

        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_keep_playlist_panel_position", summary = true),
        )

        PlaylistPanelScrollFingerprint.let {
            val (adapterField, getPositionCall, _, listField, layoutManagerField) = it.instructionMatches
            val layoutManagerType = it.instructionMatches.last().methodReference.definingClass

            it.method.addInstructions(
                0,
                """
                    iget-object v0, p0, ${listField.fieldReference}
                    if-eqz v0, :scroll
                    iget-object v0, v0, ${layoutManagerField.fieldReference}
                    instance-of v1, v0, $layoutManagerType
                    if-eqz v1, :scroll

                    # The row of the video, or null if it is not on screen.
                    iget-object v1, p0, ${adapterField.fieldReference}
                    invoke-virtual { v1, p1 }, ${getPositionCall.methodReference}
                    move-result v1
                    check-cast v0, $layoutManagerType
                    invoke-virtual { v0, v1 }, ${LinearLayoutManagerFindViewFingerprint.method}
                    move-result-object v0

                    invoke-static { v0 }, $EXTENSION_CLASS->keepPlaylistPanelPosition(Landroid/view/View;)Z
                    move-result v0
                    if-eqz v0, :scroll
                    return-void
                    :scroll
                    nop
                """
            )
        }

        // endregion

        // region Restore old playlist button.

        if (is_21_25_or_greater) {
            PreferenceScreen.PLAYER.addPreferences(
                SwitchPreference("morphe_restore_old_playlist_button", summary = true),
            )

            // The flag is read by many classes, such as the button, the panel of the playlist and the snackbar.
            PlaylistRoundButtonFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->usePlaylistRoundButton(Z)Z"
                )
            }
        }

        // endregion
    }
}
