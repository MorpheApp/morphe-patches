/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3592
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.copytext

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.PaintUnitOwnerTouchFingerprint
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/CopyTextPatch;"

val copyTextPatch = patch(
    name = "Copy text",
    description = "Adds options to copy the video title and comments, and to select text of video descriptions " +
            "and posts, by tapping and holding them."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        lithoSpannableStringPatch,
        // Reads the texts drawn by the touched views.
        renderNextHookPatch,
        videoInformationPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            SwitchPreference("morphe_copy_video_title", summary = true),
            SwitchPreference("morphe_copy_select_text", summary = true)
        )

        PreferenceScreen.COMMENTS.addPreferences(
            SwitchPreference("morphe_copy_comments", summary = true)
        )

        // The shown texts are recognized by the path of their component,
        // and the title can be auto-translated, so it is taken from the text that is drawn.
        hookLithoSpannableString(EXTENSION_CLASS)

        // The texts are drawn by Litho and have no view of their own,
        // so the host that draws them is found by its text when touched.
        ComponentHostDispatchTouchEventFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->" +
                    "onComponentHostTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)V"
        )

        // RenderNext draws the texts as paint units of its view groups, which dispatch their touches
        // themselves since 20.51 and handle a long press without a long click listener,
        // so the extension detects the long press, and then takes the rest of the touch.
        if (is_20_51_or_greater) {
            PaintUnitOwnerTouchFingerprint.matchAll().forEach {
                it.method.addInstructions(
                    0,
                    """
                        invoke-static { p0, p1 }, $EXTENSION_CLASS->onRenderNextTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z
                        move-result t0
                        if-eqz t0, :original
                        return t0
                        :original
                        nop
                    """
                )
            }
        }
    }
}
