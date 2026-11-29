/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.doubletap

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.copytext.ComposeDispatchTouchEventFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findFieldFromToString
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/DoubleTapUpvotePatch;"
private const val SCORE_BAR_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/DoubleTapUpvotePatch$ScoreBar;"
private const val CLICK_EVENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/DoubleTapUpvotePatch$ClickEvent;"
private const val TRANSITION_PARAMS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/DoubleTapUpvotePatch$TransitionParams;"

@Suppress("unused")
val doubleTapUpvotePatch = patch(
    name = "Double-tap to upvote",
    description = "Adds an option to upvote a post in the feed by double-tapping it. " +
        "This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Double-tap to upvote' requires Reddit 2026.24.0+"
            )
        }

        // region Score bar of feed posts.

        VoteButtonClickFingerprint.instructionMatches.let { matches ->
            val linkIdField = matches[1].fieldReference
            val voteField = matches[2].fieldReference
            val promotedField = matches[3].fieldReference
            val uniqueIdField = matches[4].fieldReference
            val identifierField = matches[5].fieldReference
            val onVoteClickedConstructor = matches[7].methodReference

            mutableClassDefBy(linkIdField.definingClass).apply {
                addPatchInterface(SCORE_BAR_INTERFACE, "patch_getLinkId", linkIdField)
                addPatchInterface(
                    SCORE_BAR_INTERFACE,
                    "patch_isUpvoted",
                    """
                        iget-object v0, p0, $voteField
                        sget-object v1, Lcom/reddit/domain/model/vote/VoteDirection;->UP:Lcom/reddit/domain/model/vote/VoteDirection;
                        if-ne v0, v1, :not_upvoted
                        const/4 v0, 0x1
                        return v0
                        :not_upvoted
                        const/4 v0, 0x0
                        return v0
                    """
                )
                addPatchInterface(
                    SCORE_BAR_INTERFACE,
                    "patch_newUpvoteEvent",
                    """
                        new-instance v0, Lcom/reddit/feeds/ui/events/OnVoteClicked;
                        iget-object v1, p0, $linkIdField
                        iget-object v2, p0, $identifierField
                        iget-object v3, p0, $uniqueIdField
                        iget-boolean v4, p0, $promotedField
                        sget-object v5, Lcom/reddit/ui/compose/ds/VoteButtonDirection;->Up:Lcom/reddit/ui/compose/ds/VoteButtonDirection;
                        iget-object v6, p0, $voteField
                        if-nez v6, :has_vote
                        sget-object v6, Lcom/reddit/domain/model/vote/VoteDirection;->NONE:Lcom/reddit/domain/model/vote/VoteDirection;
                        :has_vote
                        invoke-direct/range { v0 .. v6 }, $onVoteClickedConstructor
                        return-object v0
                    """
                )

                ScoreBarConstructorFingerprint.match(this).let {
                    it.method.addInstructionsAtControlFlowLabel(
                        it.instructionMatches[1].index,
                        "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onScoreBarCreated($SCORE_BAR_INTERFACE)V"
                    )
                }
            }
        }

        // endregion

        // region Feed events.

        FeedContextConstructorFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[0].index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index,
                    """
                        invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->wrapOnEvent(Lkotlin/jvm/functions/Function1;)Lkotlin/jvm/functions/Function1;
                        move-result-object v$register
                    """
                )
            }
        }

        PostTransitionParamsToStringFingerprint.let {
            it.classDef.apply {
                addPatchInterface(
                    TRANSITION_PARAMS_INTERFACE,
                    "patch_getPostBounds",
                    it.method.findFieldFromToString("PostTransitionParams(postBounds=")
                )
                addPatchInterface(
                    TRANSITION_PARAMS_INTERFACE,
                    "patch_getPostMediaBounds",
                    it.method.findFieldFromToString(", postMediaBounds=")
                )
            }
        }

        OnClickLinkConstructorFingerprint.let {
            it.classDef.apply {
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getLinkId", it.instructionMatches[0].fieldReference)
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getClickLocation", it.instructionMatches[1].fieldReference)
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getTransitionParams", it.instructionMatches[2].fieldReference)
            }
        }

        listOf(
            OnClickImageConstructorFingerprint,
            OnClickGalleryImageConstructorFingerprint
        ).forEach {
            it.classDef.apply {
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getLinkId", it.instructionMatches[0].fieldReference)
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getTransitionParams", it.instructionMatches[1].fieldReference)
                // Image clicks have no click location.
                addPatchInterface(
                    CLICK_EVENT_INTERFACE,
                    "patch_getClickLocation",
                    """
                        const/4 v0, 0x0
                        return-object v0
                    """
                )
            }
        }

        // endregion

        // The second tap of a gallery or image post sends no click event,
        // so the second tap is found from the touch events.
        ComposeDispatchTouchEventFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->onComposeTouchEvent(Landroid/view/View;Landroid/view/MotionEvent;)V"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
