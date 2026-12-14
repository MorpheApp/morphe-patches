/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1842
 * https://github.com/MorpheApp/morphe-patches/pull/4768
 * https://github.com/MorpheApp/morphe-patches/pull/6377
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.layout.sponsorblock

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.all.misc.resources.addAppResources
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.music.interaction.downloads.MusicOfflineVideoEndpointFingerprint
import app.morphe.patches.music.interaction.downloads.MusicRemoveOfflineTrackActionFingerprint
import app.morphe.patches.music.interaction.downloads.MusicRemoveOfflineTrackFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.music.video.information.onMusicCreateHook
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.youtube.layout.sponsorblock.categoryPreference

private const val EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS =
    "Lapp/morphe/extension/music/sponsorblock/MusicSponsorBlockConfig;"

@Suppress("unused")
val musicSponsorBlockPatch = patch(
    name = "SponsorBlock",
    description = "Adds options to enable and configure SponsorBlock, which can skip non-music segments."
) {
    dependsOn(
        sharedExtensionPatch,
        musicVideoInformationPatch,
        settingsPatch,
        addResourcesPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        addAppResources("sponsorblock")

        // Configure the shared SponsorBlockApi and clear per-track state. Registered after the
        // VideoInformation initialize hook so player state is ready before SB initializes.
        onMusicCreateHook(EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS, "initialize")

        // Drives the skip-segment logic (~1 Hz).
        musicVideoTimeHook(EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS, "setVideoTime")

        // Triggers the SponsorBlock API fetch when a new track loads.
        musicVideoIdHook("$EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->setCurrentVideoId(Ljava/lang/String;)V")

        // Full player. Drawn above the played part, which otherwise hides the segments, and below the thumb.
        val rectField = MusicTimeBarOnMeasureFingerprint.instructionMatches.first()
            .fieldReference

        MusicTimeBarDrawFingerprint.let {
            // The app skips the played part if nothing was played yet, and continues here.
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index + 1,
                """
                    iget-object t0, p0, $rectField
                    invoke-static {t0}, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->setSeekbarRectangle(Landroid/graphics/Rect;)V
                    invoke-static {p1}, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->drawSegmentTimeBars(Landroid/graphics/Canvas;)V
                """
            )
        }

        // Miniplayer, which has its own bar. Drawn above the played part and below the thumb as well.
        MiniPlayerTimeBarDrawFingerprint.let {
            val boundsMatch = it.instructionMatches.first()
            val thumbMatch = it.instructionMatches.last()
            val boundsRegister = boundsMatch.instruction.registersUsed[0]
            val canvasRegister = thumbMatch.instruction.registersUsed[0]

            it.method.addInstruction(
                thumbMatch.index,
                "invoke-static { v$canvasRegister }, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->" +
                        "drawSegmentTimeBars(Landroid/graphics/Canvas;)V"
            )
            it.method.addInstruction(
                boundsMatch.index,
                "invoke-static { v$boundsRegister }, $EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->" +
                        "setSeekbarRectangle(Landroid/graphics/Rect;)V"
            )
        }

        // Save the segments of downloaded songs and videos.
        MusicOfflineVideoEndpointFingerprint.let {
            // The registers of the save call are the instance, then the video ID.
            val saveCall = it.instructionMatches.first()
            val videoIdRegister = saveCall.instruction.registersUsed[1]

            it.method.addInstructionsAtControlFlowLabel(
                saveCall.index,
                "invoke-static { v$videoIdRegister }, " +
                        "$EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->offlineVideoAdded(Ljava/lang/String;)V"
            )
        }

        // Remove the segments of songs and videos that are removed from the downloads.
        val offlineVideoRemovedHook = "invoke-static { p1 }, " +
                "$EXTENSION_SEGMENT_PLAYBACK_CONTROLLER_CLASS->offlineVideoRemoved(Ljava/lang/String;)V"

        MusicRemoveOfflineTrackFingerprint.method.addInstruction(0, offlineVideoRemovedHook)

        MusicRemoveOfflineTrackActionFingerprint.let {
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.first().index + 1,
                offlineVideoRemovedHook
            )
        }

        PreferenceScreen.SPONSORBLOCK.addPreferences(
            SwitchPreference("morphe_sb_enabled", summary = true),
            SwitchPreference("morphe_sb_toast_on_skip", titleKey = "morphe_toast_on_skip_title", summary = true),

            PreferenceCategory(
                key = "morphe_sb_diff_segments",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    categoryPreference("morphe_sb_sponsor_color"),
                    categoryPreference("morphe_sb_selfpromo_color"),
                    categoryPreference("morphe_sb_interaction_color"),
                    categoryPreference("morphe_sb_intro_color"),
                    categoryPreference("morphe_sb_outro_color"),
                    categoryPreference("morphe_sb_preview_color"),
                    categoryPreference("morphe_sb_hook_color"),
                    categoryPreference("morphe_sb_filler_color"),
                    categoryPreference("morphe_sb_music_offtopic_color")
                )
            ),

            PreferenceCategory(
                key = "morphe_sb_general",
                titleKey = "morphe_general_title",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_sb_offline_segments", summary = true),
                    SwitchPreference("morphe_sb_toast_on_connection_error", titleKey = "morphe_toast_on_connection_error_title", summary = true),
                    TextPreference("morphe_sb_api_url")
                )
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
    }
}
