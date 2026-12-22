/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.languagelearning

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.layout.captions.CaptionRowLayoutFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/languagelearning/TapToDefine;"

private const val EXTENSION_SUBTITLE_LINE_INTERFACE =
    "Lapp/morphe/extension/youtube/patches/languagelearning/SubtitleLineView;"

/**
 * Opens a card for a word tapped in the subtitles.
 *
 * A subtitle line is a plain view that draws its own text through a `StaticLayout`, not a text
 * view, so there is no clickable span to attach anything to and no movement method to install.
 * Handing the extension that layout and the text is enough for it to turn a touch back into the
 * word drawn under it.
 */
internal val tapToDefinePatch = bytecodePatch(
    description = "Adds an option to look a subtitle word up by tapping it.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
    )

    execute {
        if (!is_21_15_or_greater) return@execute

        SubtitleLineSetTextFingerprint.let {
            val textField = it.instructionMatches.first().fieldReference

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_SUBTITLE_LINE_INTERFACE,
                    "patch_getSubtitleText",
                    """
                        iget-object v0, p0, $textField
                        return-object v0
                    """
                )
                addPatchInterface(
                    EXTENSION_SUBTITLE_LINE_INTERFACE,
                    "patch_getSubtitleLayout",
                    CaptionRowLayoutFingerprint.method
                )
                // Seeking while paused does not ask YouTube to redraw its subtitle views. The
                // timeline uses the setter YouTube uses to put the destination cue on screen.
                addPatchInterface(
                    EXTENSION_SUBTITLE_LINE_INTERFACE,
                    "patch_setSubtitleText",
                    it.method
                )
            }

            // Setting the text is the one thing that happens to every line that is shown, and it
            // happens on the main thread with the view already built.
            it.method.addInstruction(
                0,
                "invoke-static { p0 }, $EXTENSION_CLASS->onSubtitleLine(Landroid/view/View;)V"
            )
        }
    }
}
