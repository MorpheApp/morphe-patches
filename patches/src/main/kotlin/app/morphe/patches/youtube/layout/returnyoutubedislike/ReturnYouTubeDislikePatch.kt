/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3862
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.returnyoutubedislike

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.layout.returnyoutubedislike.hookLikeDislikeButtons
import app.morphe.patches.shared.layout.returnyoutubedislike.hookVoteRequests
import app.morphe.patches.shared.layout.returnyoutubedislike.returnYouTubeDislikePreferences
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.feedcards.feedVideoCardsHookPatch
import app.morphe.patches.youtube.misc.fix.videoactionbar.restoreOldVideoActionBarPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextBackgroundColor
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextImageDraw
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextLayout
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextTouch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_31_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.proto.entityPayloadHookPatch
import app.morphe.patches.youtube.misc.proto.hookEntityPayload
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.videoid.hookPlayerResponseVideoId
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/ReturnYouTubeDislikePatch;"

private const val EXTENSION_ROLLING_NUMBER_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$RollingNumberPaintUnitInterface;"

private const val VIDEO_DETAILS_EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/ReturnYouTubeDislikeVideoDetailsPatch;"

val returnYouTubeDislikePatch = patch(
    name = "Return YouTube Dislike",
    description = "Adds an option to show the dislike count of videos with Return YouTube Dislike, " +
            "and the like count and like ratio on the thumbnails of feed videos."
) {
    dependsOn(
        settingsPatch,
        sharedExtensionPatch,
        textComponentPatch,
        lithoSpannableStringPatch,
        videoIdPatch,
        playerTypeHookPatch,
        restoreOldVideoActionBarPatch,
        // Finds the feed video cards for the like counts on their thumbnails.
        feedVideoCardsHookPatch,
        elementProtoParserHookPatch,
        entityPayloadHookPatch,
        // Finds the like and dislike buttons drawn by RenderNext.
        renderNextHookPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.RETURN_YOUTUBE_DISLIKE.addPreferences(
            *returnYouTubeDislikePreferences(
                SwitchPreference("morphe_ryd_hide_action_bar_counts", summary = true),
                ListPreference("morphe_ryd_feed_likes"),
                ListPreference("morphe_ryd_feed_counts_position")
            )
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // region Inject newVideoLoaded event handler to update dislikes when a new video is loaded.

        hookVideoId("$EXTENSION_CLASS->newVideoLoaded(Ljava/lang/String;)V")

        // Hook the player response video ID, to start loading RYD sooner in the background.
        hookPlayerResponseVideoId("$EXTENSION_CLASS->preloadVideoId(Ljava/lang/String;Z)V")

        // endregion

        // Send the votes of the like, dislike and remove like button clicks to the API.
        hookVoteRequests(EXTENSION_CLASS)

        hookLithoSpannableString(EXTENSION_CLASS)

        hookLikeDislikeButtons(EXTENSION_CLASS)

        // The buttons drawn by RenderNext are found by the element keys of their views.
        if (is_21_23_or_greater) {
            hookRenderNextLayout("$EXTENSION_CLASS->onRenderNextLayout(Landroid/view/ViewGroup;)V")
        }

        // Shows the dislikes after the icon of the dislike button that RenderNext draws. RenderNext measures
        // the like count with room for the dislikes, and the icon is drawn before the room.
        if (is_21_31_or_greater) {
            RenderNextRollingNumberMeasureFingerprint.let {
                it.method.apply {
                    val measureIndex = it.instructionMatches[3].index
                    val measureInstruction = getInstruction<FiveRegisterInstruction>(measureIndex)
                    val textStyleClass = measureInstruction.getReference<MethodReference>()!!.definingClass
                    val paintField = classDefBy(textStyleClass).fields.single { field ->
                        field.type == "Landroid/text/TextPaint;"
                    }
                    val widthRegister = getInstruction<OneRegisterInstruction>(measureIndex + 1).registerA

                    addInstructions(
                        measureIndex + 2,
                        """
                            invoke-static { v$widthRegister }, $EXTENSION_CLASS->getNumberWidth(F)F
                            move-result v$widthRegister
                        """
                    )
                    addInstructionsAtControlFlowLabel(
                        measureIndex,
                        """
                            iget-object t0, v${measureInstruction.registerC}, $paintField
                            invoke-static { t0, v${measureInstruction.registerD} }, $EXTENSION_CLASS->onNumberMeasured(Landroid/text/TextPaint;Ljava/lang/String;)V
                        """
                    )
                }
            }

            RenderNextRollingNumberDrawFingerprint.let {
                it.classDef.interfaces.add(EXTENSION_ROLLING_NUMBER_INTERFACE)
                it.method.apply {
                    val index = it.instructionMatches[2].index
                    val offsetRegister = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index + 1,
                        """
                            invoke-static { p0, v$offsetRegister }, $EXTENSION_CLASS->getNumberOffset(Ljava/lang/Object;F)F
                            move-result v$offsetRegister
                        """
                    )
                }
            }

            hookRenderNextImageDraw("$EXTENSION_CLASS->isRenderNextImageHidden(Ljava/lang/Object;Landroid/graphics/Canvas;)Z")
            hookRenderNextBackgroundColor("$EXTENSION_CLASS->getRenderNextColor(Ljava/lang/Object;I)I")
            hookRenderNextTouch("$EXTENSION_CLASS->onRenderNextTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z")
        }

        // Finds the like counts of the player, and replaces the text shown for hidden likes
        // when Force RenderNext draws the button with RenderNext. Empties them with 'Hide like count'.
        hookEntityPayload("$EXTENSION_CLASS->onLikeCountLoaded")

        // Adds a dislikes row to the 'Video details' section of the description.
        hookElement("$VIDEO_DETAILS_EXTENSION_CLASS->addDislikesRow")
    }
}
