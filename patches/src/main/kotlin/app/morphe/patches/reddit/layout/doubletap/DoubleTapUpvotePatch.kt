/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.doubletap

import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.autoscroll.MainActivityOnPauseFingerprint
import app.morphe.patches.reddit.layout.autoscroll.MainActivityOnResumeFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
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
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Double-tap to upvote' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        val voteMatches = VoteButtonLambdaFingerprint.instructionMatches
        val sinkType = voteMatches[0].fieldReference.definingClass

        hookScoreBar(voteMatches)
        hookFeedSink(sinkType)
        hookClickEvents()
        hookTransitionParams()
        hookMainActivityLifecycle()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookScoreBar(matches: List<Match.InstructionMatch>) {
    val linkIdField = matches[1].fieldReference
    val voteField = matches[2].fieldReference
    val promotedField = matches[3].fieldReference
    val uniqueIdField = matches[4].fieldReference
    val identifierField = matches[5].fieldReference
    val onVoteClickedInit = matches[7].methodReference

    val scoreBarType = linkIdField.definingClass
    if ((2..5).any { matches[it].fieldReference.definingClass != scoreBarType }) {
        throw PatchException("Score bar fields do not share defining class: $scoreBarType")
    }

    mutableClassDefBy(scoreBarType).apply {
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
                invoke-direct/range { v0 .. v6 }, $onVoteClickedInit
                return-object v0
            """
        )

        ScoreBarConstructorFingerprint.match(this).let {
            it.method.addInstruction(
                it.instructionMatches[0].index + 1,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->registerScoreBar($SCORE_BAR_INTERFACE)V"
            )
        }
    }
}

private fun hookFeedSink(sinkType: String) {
    SinkConstructorFingerprint.match(mutableClassDefBy(sinkType)).method.addInstructions(
        0,
        """
            invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->wrapFeedSink(Lkotlin/jvm/functions/Function1;)Lkotlin/jvm/functions/Function1;
            move-result-object p1
        """
    )
}

private fun hookClickEvents() {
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
    ).forEach { fingerprint ->
        fingerprint.let {
            it.classDef.apply {
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getLinkId", it.instructionMatches[0].fieldReference)
                addPatchInterface(CLICK_EVENT_INTERFACE, "patch_getTransitionParams", it.instructionMatches[1].fieldReference)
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
    }
}

private fun hookTransitionParams() {
    TransitionParamsToStringFingerprint.let {
        it.classDef.apply {
            addPatchInterface(
                TRANSITION_PARAMS_INTERFACE,
                "patch_getPostBounds",
                it.instructionMatches[1].fieldReference
            )
            addPatchInterface(
                TRANSITION_PARAMS_INTERFACE,
                "patch_getPostMediaBounds",
                it.instructionMatches[3].fieldReference
            )
        }
    }
}

private fun hookMainActivityLifecycle() {
    MainActivityOnResumeFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityResumed(Landroid/app/Activity;)V"
    )

    MainActivityOnPauseFingerprint.method.addInstruction(
        0,
        "invoke-static { }, $EXTENSION_CLASS->onMainActivityPaused()V"
    )
}
