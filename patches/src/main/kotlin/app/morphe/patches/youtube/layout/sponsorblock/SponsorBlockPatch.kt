/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.sponsorblock

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patches.all.misc.resources.addAppResources
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.youtube.interaction.downloads.YouTubeOfflineVideoEndpointFingerprint
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.chapters.TimelineMarkerFingerprint
import app.morphe.patches.youtube.misc.chapters.chaptersHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addTopControl
import app.morphe.patches.youtube.misc.playercontrols.disableNewPlayerControlsFeatureFlag
import app.morphe.patches.youtube.misc.playercontrols.initializeTopControl
import app.morphe.patches.youtube.misc.playercontrols.legacyPlayerControlsPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_36_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.SeekbarOnDrawFingerprint
import app.morphe.patches.youtube.video.information.SeekFingerprint
import app.morphe.patches.youtube.video.information.onCreateHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.information.videoTimeHook
import app.morphe.patches.youtube.video.videoid.hookBackgroundPlayVideoId
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val SB_PREFERENCES_PACKAGE = "app.morphe.extension.youtube.sponsorblock.preferences"
private const val YOUTUBE_PREFERENCES_PACKAGE = "app.morphe.extension.youtube.settings.preference"
private const val SEGMENT_CATEGORY_PREFERENCE_TAG =
    "app.morphe.extension.shared.sponsorblock.objects.SegmentCategoryPreference"

fun categoryPreference(settingKey: String): BasePreference =
    object : BasePreference(settingKey, null, null, null, null, null, SEGMENT_CATEGORY_PREFERENCE_TAG) {}

private val sponsorBlockResourcePatch = patch {
    dependsOn(
        settingsPatch,
        legacyPlayerControlsPatch,
        addResourcesPatch
    )

    execute {
        addAppResources("sponsorblock")

        PreferenceScreen.SPONSORBLOCK.addPreferences(
            SwitchPreference("morphe_sb_enabled", summary = true),
            PreferenceCategory(
                key = "morphe_sb_appearance_category",
                titleKey = "morphe_appearance_title",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    ListPreference("morphe_sb_chapters"),
                    SwitchPreference("morphe_sb_voting_button", summary = true),
                    SwitchPreference("morphe_sb_compact_skip_button", summary = true),
                    SwitchPreference("morphe_sb_auto_hide_skip_button", summary = true),
                    ListPreference(key = "morphe_sb_auto_hide_skip_button_duration"),
                    SwitchPreference("morphe_sb_toast_on_skip", titleKey = "morphe_toast_on_skip_title", summary = true),
                    ListPreference(key = "morphe_sb_toast_on_skip_duration"),
                    SwitchPreference("morphe_sb_video_length_without_segments", summary = true),
                    SwitchPreference("morphe_sb_square_layout", summary = true)
                )
            ),
            PreferenceCategory(
                key = "morphe_sb_diff_segments",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    categoryPreference("morphe_sb_sponsor_color"),
                    categoryPreference("morphe_sb_selfpromo_color"),
                    categoryPreference("morphe_sb_interaction_color"),
                    categoryPreference("morphe_sb_highlight_color"),
                    categoryPreference("morphe_sb_intro_color"),
                    categoryPreference("morphe_sb_outro_color"),
                    categoryPreference("morphe_sb_preview_color"),
                    categoryPreference("morphe_sb_hook_color"),
                    categoryPreference("morphe_sb_filler_color"),
                    categoryPreference("morphe_sb_music_offtopic_color")
                )
            ),
            PreferenceCategory(
                key = "morphe_sb_create_segment_category",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference(
                        key = "morphe_sb_create_new_segment",
                        summary = true,
                        tag = "$SB_PREFERENCES_PACKAGE.SponsorBlockCreateSegmentSwitchPreference"
                    ),
                    TextPreference(
                        key = "morphe_sb_create_new_segment_step",
                        titleKey = "morphe_time_adjustment_step_title",
                        tag = "$SB_PREFERENCES_PACKAGE.SponsorBlockSegmentStepPreference",
                        inputType = InputType.NUMBER
                    ),
                    NonInteractivePreference(
                        key = "morphe_sb_guidelines",
                        tag = "$SB_PREFERENCES_PACKAGE.SponsorBlockGuidelinesPreference",
                        selectable = true
                    )
                )
            ),
            PreferenceCategory(
                key = "morphe_sb_general",
                titleKey = "morphe_general_title",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_sb_offline_segments", summary = true),
                    SwitchPreference("morphe_sb_toast_on_connection_error", titleKey = "morphe_toast_on_connection_error_title", summary = true),
                    SwitchPreference("morphe_sb_track_skip_count", summary = true),
                    TextPreference(
                        key = "morphe_sb_min_segment_duration",
                        inputType = InputType.NUMBER_DECIMAL
                    ),
                    TextPreference(
                        key = "morphe_sb_private_user_id_Do_Not_Share",
                        titleKey = "morphe_private_user_id_title",
                        tag = "$SB_PREFERENCES_PACKAGE.SponsorBlockPrivateUserIdPreference"
                    ),
                    NonInteractivePreference(
                        key = "morphe_sb_api_url",
                        tag = "$SB_PREFERENCES_PACKAGE.SponsorBlockApiUrlPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_sb_channel_whitelist",
                        tag = "$YOUTUBE_PREFERENCES_PACKAGE.ChannelWhitelistPreference",
                        selectable = true
                    ),
                    SwitchPreference("morphe_sb_toast_on_whitelisted_channel", summary = true),
                    TextPreference(
                        key = null,
                        titleKey = "morphe_sb_settings_ie_title",
                        summaryKey = "morphe_sb_settings_ie_summary",
                        tag = "$SB_PREFERENCES_PACKAGE.SponsorBlockImportExportPreference"
                    )
                )
            ),
            PreferenceCategory(
                key = "morphe_sb_stats",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = emptySet(), // Preferences are added by custom class at runtime.
                tag = "app.morphe.extension.youtube.sponsorblock.ui.SponsorBlockStatsPreferenceCategory"
            ),
            screenInfoPreferenceCategory(
                key = "morphe_sb_about",
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_sb_about_api",
                        titleKey = null,
                        tag = "app.morphe.extension.shared.sponsorblock.ui.SponsorBlockAboutPreference",
                        selectable = true
                    )
                )
            )
        )

        copyResources(
            "sponsorblock",
            ResourceGroup(
                "layout",
                "morphe_sb_inline_sponsor_overlay.xml",
                "morphe_sb_new_segment.xml",
                "morphe_sb_skip_sponsor_button.xml"
            )
        )

        copyPlayerButtonIcons(
            "sponsorblock",
            "morphe_sb_adjust",
            "morphe_sb_backward",
            "morphe_sb_compare",
            "morphe_sb_edit",
            "morphe_sb_forward",
            "morphe_sb_logo",
            "morphe_sb_publish",
            "morphe_sb_voting"
        )

        addTopControl(
            "sponsorblock",
            "@+id/morphe_sb_voting_button",
            "@+id/morphe_sb_create_segment_button"
        )
    }
}

internal const val EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS =
    "Lapp/morphe/extension/youtube/sponsorblock/YouTubeSponsorBlockConfig;"
private const val EXTENSION_CREATE_SEGMENT_BUTTON_CONTROLLER_CLASS =
    "Lapp/morphe/extension/youtube/sponsorblock/ui/CreateSegmentButton;"
private const val EXTENSION_VOTING_BUTTON_CONTROLLER_CLASS =
    "Lapp/morphe/extension/youtube/sponsorblock/ui/VotingButton;"
private const val EXTENSION_SPONSORBLOCK_UTILS_CLASS =
    "Lapp/morphe/extension/youtube/sponsorblock/SponsorBlockUtils;"
private const val EXTENSION_SPONSORBLOCK_VIEW_CONTROLLER_CLASS =
    "Lapp/morphe/extension/youtube/sponsorblock/ui/SponsorBlockViewController;"
private const val EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS =
    "Lapp/morphe/extension/youtube/sponsorblock/SponsorBlockChapters;"
private const val EXTENSION_TIMELINE_MARKER_STORE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/sponsorblock/SponsorBlockChapters$TimelineMarkerStore;"

val sponsorBlockPatch = patch(
    name = "SponsorBlock",
    description = "Adds options to enable and configure SponsorBlock, which can skip undesired video segments such as sponsored content."
) {
    dependsOn(
        sharedExtensionPatch,
        videoIdPatch,
        videoInformationPatch,
        playerTypeHookPatch,
        legacyPlayerControlsPatch,
        chaptersHookPatch,
        sponsorBlockResourcePatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // Hook the video time methods.
        videoTimeHook(
            EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS,
            "setVideoTime"
        )

        // A seek to the start of a video lands on its first frame, which some formats have after the start,
        // so the start of a new segment is found by the seeks to the start.
        SeekFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p2 }, $EXTENSION_SPONSORBLOCK_UTILS_CLASS->onVideoSeek(J)V"
        )

        hookBackgroundPlayVideoId(
            EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS +
                    "->setCurrentVideoId(Ljava/lang/String;)V"
        )
        // Some app versions do not reach the background play hook for regular playback.
        hookVideoId(
            EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS +
                    "->setCurrentVideoId(Ljava/lang/String;)V"
        )

        // Set seekbar draw rectangle.
        val rectangleFieldName = RectangleFieldInvalidatorFingerprint.instructionMatches.last()
            .fieldReference

        // Seekbar drawing.

        // Cannot match using original immutable class because
        // class may have been modified by other patches
        SeekbarOnDrawFingerprint.let {
            it.clearMatch() // Shared fingerprint and indexes may have changed.
            it.method.apply {
                // Draw the segment before the last drawCircle call. This is done before setting the
                // thickness, because adding the thickness instruction changes the drawCircle index.
                val drawCircleIndex = it.instructionMatches[2].index
                val drawCircleInstruction = getInstruction<FiveRegisterInstruction>(drawCircleIndex)
                val canvasInstanceRegister = drawCircleInstruction.registerC
                val centerYRegister = drawCircleInstruction.registerE

                addInstruction(
                    drawCircleIndex,
                    "invoke-static { v$canvasInstanceRegister, v$centerYRegister }, " +
                            "$EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->" +
                            "drawSegmentTimeBars(Landroid/graphics/Canvas;F)V"
                )

                // Set seekbar thickness.
                val thicknessIndex = it.instructionMatches[1].index
                val thicknessRegister = getInstruction<OneRegisterInstruction>(thicknessIndex).registerA
                addInstruction(
                    thicknessIndex + 1,
                    "invoke-static { v$thicknessRegister }, " +
                            "$EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->setSeekbarThickness(I)V"
                )

                // Set seekbar bounds.
                addInstructions(
                    0,
                    """
                        move-object/from16 v0, p0
                        iget-object v0, v0, $rectangleFieldName
                        invoke-static { v0 }, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->setSeekbarRectangle(Landroid/graphics/Rect;)V
                    """
                )
            }
        }

        // Change visibility of the buttons.
        initializeTopControl(EXTENSION_CREATE_SEGMENT_BUTTON_CONTROLLER_CLASS)
        initializeTopControl(EXTENSION_VOTING_BUTTON_CONTROLLER_CLASS)

        // Append the new time to the player layout.
        AppendTimeFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->appendTimeWithoutSegments(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$register
                    """
                )
            }
        }

        // Initialize the player controller.
        onCreateHook(EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS, "initialize")

        // Initialize the SponsorBlock view.
        ControlsOverlayFingerprint.let {
            it.clearMatch() // Parent fingerprint is shared and may have changed.
            it.method.apply {
                val checkCastIndex = it.instructionMatches.last().index
                val frameLayoutRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA
                addInstruction(
                    checkCastIndex + 1,
                    "invoke-static {v$frameLayoutRegister}, $EXTENSION_SPONSORBLOCK_VIEW_CONTROLLER_CLASS->initialize(Landroid/view/ViewGroup;)V"
                )
            }
        }

        AdProgressTextViewVisibilityFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = getInstruction<FiveRegisterInstruction>(index).registerD

                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { v$register }, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->setAdProgressTextVisibility(I)V"
                )
            }
        }

        // Save and remove the segments of downloaded videos.
        YouTubeOfflineVideoEndpointFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p3 .. p4 }, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->" +
                    "offlineVideoAction(Ljava/lang/String;Ljava/lang/Enum;)V"
        )

        // Show SponsorBlock chapters in the seekbar.
        val setTimelineMarkersMethod = SetTimelineMarkersFingerprint.method
        val timelineMarkerListType = setTimelineMarkersMethod.parameterTypes[2]

        setTimelineMarkersMethod.addInstructions(
            0,
            """
                invoke-static { p1, p2, p3 }, $EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS->setTimelineMarkers(Ljava/lang/String;Ljava/lang/Enum;Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object p3
                check-cast p3, $timelineMarkerListType
            """
        )

        TimelineMarkerStoreConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index,
                "invoke-static { p0 }, $EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS->setTimelineMarkerStore(Ljava/lang/Object;)V"
            )
        }

        ClearTimelineMarkersFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS->timelineMarkersCleared()V"
        )

        SetTimelineMarkersFingerprint.classDef.apply {
            val timelineMarkerType = TimelineMarkerFingerprint.originalClassDef.type
            val timelineMarkerConstructor = TimelineMarkerConstructorFingerprint.method
            val chapterMarkerType = TimelineMarkerTypeFingerprint.instructionMatches.last().fieldReference

            addPatchInterface(
                EXTENSION_TIMELINE_MARKER_STORE_INTERFACE,
                "patch_createChapterMarker",
                """
                    new-instance v0, $timelineMarkerType
                    move-wide/from16 v1, p1
                    move-wide/from16 v3, p3
                    move/from16 v5, p5
                    move-object/from16 v6, p6
                    const/4 v7, 0x0
                    invoke-direct/range { v0 .. v7 }, $timelineMarkerConstructor
                    return-object v0
                """
            )

            addPatchInterface(
                EXTENSION_TIMELINE_MARKER_STORE_INTERFACE,
                "patch_createMarkerList",
                """
                    new-instance v0, $timelineMarkerListType
                    invoke-direct { v0, p1 }, $timelineMarkerListType-><init>(Ljava/util/List;)V
                    return-object v0
                """
            )

            val timelineMarkersField = TimelineMarkerListConstructorFingerprint.instructionMatches.last().fieldReference
            addPatchInterface(
                EXTENSION_TIMELINE_MARKER_STORE_INTERFACE,
                "patch_getMarkers",
                """
                    check-cast p1, $timelineMarkerListType
                    iget-object v0, p1, $timelineMarkersField
                    return-object v0
                """
            )

            addPatchInterface(
                EXTENSION_TIMELINE_MARKER_STORE_INTERFACE,
                "patch_setChapterMarkers",
                """
                    check-cast p2, $timelineMarkerListType
                    sget-object v0, $chapterMarkerType
                    invoke-virtual { p0, p1, v0, p2 }, $setTimelineMarkersMethod
                    return-void
                """
            )

            addPatchInterface(
                EXTENSION_TIMELINE_MARKER_STORE_INTERFACE,
                "patch_setMarkersVisible",
                SetTimelineMarkersVisibleFingerprint.method
            )
        }

        // Show the chapter title of SponsorBlock chapters as a button, as the app does for chapters
        // that have a chapter list. The app runs the command of the chapter list when the chapter
        // title is tapped. SponsorBlock chapters get the empty command, and the extension shows
        // the chapters itself before the app gets the tap.
        ChapterTitleUpdateFingerprint.let {
            it.method.apply {
                val markerListRegister = it.instructionMatches.first()
                    .getInstruction<TwoRegisterInstruction>().registerB
                val moveResultIndex = it.instructionMatches[2].index
                val commandRegister = getInstruction<OneRegisterInstruction>(moveResultIndex).registerA
                val freeRegister = findFreeRegister(
                    moveResultIndex + 1, markerListRegister, commandRegister
                )

                val commandType = it.instructionMatches[4].fieldReference.type
                val emptyCommandField = classDefBy(commandType).staticFields.first { field ->
                    field.type == commandType
                }

                addInstructionsWithLabels(
                    moveResultIndex + 1,
                    """
                        invoke-static { v$markerListRegister }, $EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS->showChapterTitleAsButton(Ljava/lang/Object;)Z
                        move-result v$freeRegister
                        if-eqz v$freeRegister, :not_sponsorblock
                        sget-object v$commandRegister, $emptyCommandField
                        invoke-static { v$commandRegister }, Lj${'$'}/util/Optional;->of(Ljava/lang/Object;)Lj${'$'}/util/Optional;
                        move-result-object v$commandRegister
                        :not_sponsorblock
                        nop
                    """
                )
            }
        }

        // Keep the thumbnails of the original chapters, to show them in the chapter list of combined chapters.
        ChapterListConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0, p2 }, $EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS->setChapterThumbnails(Ljava/lang/Object;Ljava/util/List;)V"
            )
        }

        ChapterTitleControllerFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[1].index
                val register = getInstruction<FiveRegisterInstruction>(index).registerC
                addInstruction(
                    index,
                    "invoke-static { v$register }, $EXTENSION_SPONSORBLOCK_CHAPTERS_CLASS->setChapterTitleViews(Landroid/view/View;)V"
                )
            }
        }

        // FIXME: Skip buttons do not show in new player controls layout.
        //        Skip buttons may need to be added at runtime like other overlay buttons.
        if (is_21_36_or_greater) {
            disableNewPlayerControlsFeatureFlag()
        }
    }
}
