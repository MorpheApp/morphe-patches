/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.uploaddate

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.interaction.jam.QueueVideoIdFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.playerResponseVideoIdMethod
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.textcomponent.hookSpannableStringResult
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/uploaddate/ShowUploadDatePatch;"
private const val UPLOAD_DATE_VIEW_TAG =
    "app.morphe.extension.music.patches.uploaddate.UploadDateView"
private const val MENU_FILTER =
    "Lapp/morphe/extension/music/patches/components/UploadDateMenuFilter;"

@Suppress("unused")
val showUploadDatePatch = patch(
    name = "Show upload date",
    description = "Adds an option to show the upload date of songs and videos under the artist, " +
        "in the player and in the song menu.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        musicVideoInformationPatch,
        textComponentPatch,
        lithoFilterPatch,
        lithoRelayoutPatch,
        fixProtoLibraryPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            ListPreference(
                "morphe_music_upload_date",
                titleKey = "morphe_music_show_upload_date_title",
                tag = EXPLAINED_LIST_PREFERENCE
            ),
        )

        // region Player.

        val playerLayouts = mutableListOf("res/layout/watch_while_layout.xml")
        if (is_9_39_or_greater) {
            // Inflated instead of the layout above when a server flag defers the player.
            playerLayouts += "res/layout/watch_while_layout_player.xml"
        }

        playerLayouts.forEach { playerLayout ->
            resourceXml(playerLayout).use { layout ->
                // On < 9.39 layouts current_song_view can be horizontal around title_and_artist_container.
                val container = layout.elementByAttributeOrNull(
                    "android:id",
                    "@id/title_and_artist_container"
                ) ?: layout.elementByAttribute("android:id", "@id/current_song_view")

                // The artist can be inside a row with the badges of the song.
                var artistRow = layout.elementByAttribute("android:id", "@id/artist")
                while (artistRow.parent != container) artistRow = artistRow.parent!!

                container.insertChild(artistRow.index + 1, UPLOAD_DATE_VIEW_TAG) {
                    setAttribute("android:layout_width", "wrap_content")
                    setAttribute("android:layout_height", "wrap_content")
                    setAttribute("android:visibility", "gone")
                }
            }
        }

        // The video ID of the player changes after the title and the artist, when the song is loaded.
        // Use the queue item instead, so the date changes together with the title and the artist.
        val queueVideoId = QueueVideoIdFingerprint.originalMethod

        PlayerSongBindFingerprint.let {
            it.method.apply {
                // A song that replaces the queue is shown before its queue is loaded.
                val titleCall = it.instructionMatches.last()
                val responseRegister = titleCall.instruction.registersUsed.first()

                addInstructions(
                    titleCall.index,
                    """
                        invoke-interface { v$responseRegister }, $playerResponseVideoIdMethod
                        move-result-object t0
                        invoke-static { t0 }, $EXTENSION_CLASS->onPlayerSongBound(Ljava/lang/String;)V
                    """
                )

                val queueItemIndex = it.instructionMatches[1].index
                val queueItemRegister = getInstruction<OneRegisterInstruction>(queueItemIndex).registerA

                addInstructions(
                    queueItemIndex + 1,
                    """
                        move-object/from16 t0, v$queueItemRegister
                        check-cast t0, ${queueVideoId.definingClass}
                        invoke-interface { t0 }, $queueVideoId
                        move-result-object t0
                        invoke-static { t0 }, $EXTENSION_CLASS->onPlayerSongBound(Ljava/lang/String;)V
                    """
                )
            }
        }

        // endregion

        // region Litho menu header.

        addLithoFilter(MENU_FILTER)

        // Marks the artist text of the header.
        hookSpannableStringResult(EXTENSION_CLASS)

        // Litho reuses the text it cached, so the date is added when the text is bound.
        TextComponentMaxLinesFingerprint.let {
            it.method.apply {
                val textMatch = it.instructionMatches.first()
                val textField = textMatch.fieldReference
                val textRegister = getInstruction<TwoRegisterInstruction>(textMatch.index).registerA

                val maxLinesIndex = it.instructionMatches.last().index
                val maxLinesInstruction = getInstruction<TwoRegisterInstruction>(maxLinesIndex)
                val maxLinesRegister = maxLinesInstruction.registerA
                val lithoTextRegister = maxLinesInstruction.registerB

                addInstructions(
                    maxLinesIndex,
                    """
                        iget-object t0, v$lithoTextRegister, $textField
                        invoke-static { t0, v$maxLinesRegister }, $EXTENSION_CLASS->getLithoTextMaxLines(Ljava/lang/CharSequence;I)I
                        move-result v$maxLinesRegister
                    """
                )

                addInstructionsAtControlFlowLabel(
                    textMatch.index,
                    """
                        invoke-static/range { v$textRegister .. v$textRegister }, $EXTENSION_CLASS->onLithoTextBound(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                        move-result-object v$textRegister
                    """
                )
            }
        }

        // endregion

        // region Native menu header.

        MusicMenuBottomSheetItemsFingerprint.let {
            // Other patches add their items to the menu.
            it.clearMatch()
            val menuField = it.instructionMatches.first().fieldReference

            it.method.addInstructions(
                0,
                """
                    move-object/from16 t0, p0
                    iget-object t0, t0, $menuField
                    invoke-static { t0 }, $EXTENSION_CLASS->onNativeMenuCreated(Ljava/lang/Object;)V
                """
            )
        }

        MenuHeaderBindFingerprint.let {
            val setSelected = it.instructionMatches.first()
            val artistRegister = setSelected.instruction.registersUsed.first()

            it.method.addInstruction(
                setSelected.index + 1,
                "invoke-static/range { v$artistRegister .. v$artistRegister }, " +
                    "$EXTENSION_CLASS->onNativeMenuHeaderBound(Landroid/widget/TextView;)V"
            )
        }

        // endregion
    }
}
