/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.languagelearning

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patches.youtube.layout.captions.CaptionTrackBuilderBuildFingerprint
import app.morphe.patches.youtube.layout.captions.DefaultCaptionTrackFingerprint
import app.morphe.patches.youtube.layout.captions.SubtitleManagerDirectTracksFingerprint
import app.morphe.patches.youtube.layout.captions.preferredCaptionLanguagePatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/languagelearning/CaptionLanguagePatch;"

/**
 * Starts captions on the track matching the language the video is spoken in.
 *
 * Nothing in a caption track says what the video is spoken in, but speech recognition only runs on
 * the spoken audio, so the automatic track names it. The language code and the track identifier
 * are read through the interface the preferred caption language patch adds to the track class.
 */
internal val captionLanguagePatch = bytecodePatch(
    description = "Adds an option to start captions in the language the video is spoken in.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        preferredCaptionLanguagePatch,
    )

    execute {
        if (!is_21_15_or_greater) return@execute

        val captionTrackType = CaptionTrackBuilderBuildFingerprint.originalMethod.returnType

        // Every change of the showing track, including turning captions off, is announced by
        // building one of these. Hooking the event rather than the methods that set a track
        // catches the automatic choice made when a video loads as well as a choice made by hand,
        // which take different routes to get here.
        captionTrackChangedEventFingerprint(captionTrackType).method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onCaptionTrackChanged(Ljava/lang/Object;)V"
        )

        // Returning null leaves the track the player would have started on alone, which is what
        // happens for a video with no automatic track to name its language.
        DefaultCaptionTrackFingerprint.method.addInstructionsWithLabels(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->matchAudioLanguage()Z
                move-result t0
                if-eqz t0, :unchanged
                invoke-virtual { p0 }, ${SubtitleManagerDirectTracksFingerprint.method}
                move-result-object t0
                invoke-static { t0 }, $EXTENSION_CLASS->forcedCaptionTrack(Ljava/util/List;)Ljava/lang/Object;
                move-result-object t0
                if-eqz t0, :unchanged
                check-cast t0, $captionTrackType
                return-object t0
                :unchanged
                nop
            """
        )
    }
}
