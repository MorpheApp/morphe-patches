/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5575
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.emojireply

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.extension.hooks.redditApplicationOnCreateHook
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_49_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch;"

private const val COMMENT_ACTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$CommentAction;"

private const val COMMENT_REPOSITORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$CommentRepository;"

private const val SUCCESS_RESULT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$SuccessResult;"

private const val REPLY_COMPLETION_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$ReplyCompletion;"

private const val CREATE_COMMENT_PARENT_TYPE =
    "Lcom/reddit/domain/model/comment/CreateCommentParentType;"

private const val GET_COMMENT_ID_METHOD =
    "Lcom/reddit/domain/model/RedditIdentifierExtensionsKt;->" +
            "getCommentId(Lcom/reddit/domain/model/Comment;)Ljava/lang/String;"

@Suppress("unused")
val commentEmojiReplyPatch = patch(
    name = "Comment emoji reply",
    description = "Adds an option to reply to a comment with an emoji by pressing and holding it. " +
            "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch,
        versionCheckPatch
    )

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Comment emoji reply' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        // The shared extension prepends its context hook during finalization.
        redditApplicationOnCreateHook.fingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->initialize(Landroid/app/Application;)V"
        )

        if (is_2026_49_0_or_greater) {
            CommentGestureHandlerFingerprint.let {
                val handlerMatch = it.instructionMatches.first()
                val longPressRegister = handlerMatch.instruction.registersUsed[3]

                it.method.addInstructions(
                    handlerMatch.index,
                    """
                        invoke-static/range { v$longPressRegister .. v$longPressRegister }, $EXTENSION_CLASS->wrapLongPress(Lkotlin/jvm/functions/Function0;)Lkotlin/jvm/functions/Function0;
                        move-result-object v$longPressRegister
                    """
                )
            }
        } else {
            CommentGestureConstructorFingerprint.method.addInstructions(
                0,
                """
                    invoke-static/range { p3 .. p3 }, $EXTENSION_CLASS->wrapLongPress(Lkotlin/jvm/functions/Function0;)Lkotlin/jvm/functions/Function0;
                    move-result-object p3
                """
            )
        }

        hookReplyPosting()
        hookCommentAction()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookReplyPosting() {
    RepositoryConstructorFingerprint.let {
        it.method.addInstruction(
            it.instructionMatches.first().index + 1,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                    $$"setCommentRepository(Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$CommentRepository;)V"
        )
    }

    CreateMarkdownFingerprint.let {
        val createMarkdown = it.method
        val matches = it.instructionMatches
        val continuationConstructor = matches[1].methodReference
        val continuationInterface = continuationConstructor.parameterTypes[1].toString()
        val suspendedField = matches[2].fieldReference
        val labelField = matches[3].fieldReference
        val successValueField = matches[4].fieldReference

        // Reddit renames the Kotlin Continuation interface.
        mutableClassDefBy(REPLY_COMPLETION_CLASS).interfaces.add(continuationInterface)

        // v0 is the repository, v1 to v(n - 1) the parameters before the continuation,
        // and vn the continuation. The parameters after the reply text are optional.
        val continuationRegister = createMarkdown.parameterTypes.size
        val nullParameters = (4 until continuationRegister).joinToString("\n") {
            "const/4 v$it, 0x0"
        }

        it.classDef.addPatchInterface(
            COMMENT_REPOSITORY_INTERFACE,
            "patch_createReply",
            """
                check-cast p3, $continuationInterface
                new-instance v$continuationRegister, ${continuationConstructor.definingClass}
                invoke-direct { v$continuationRegister, p0, p3 }, $continuationConstructor
                # Marked as resumed, so createMarkdown runs with this continuation as its own state,
                # and passes the result to the completion if it finishes after suspending.
                const/high16 v0, -0x80000000
                iput v0, v$continuationRegister, $labelField
                move-object v0, p0
                sget-object v1, $CREATE_COMMENT_PARENT_TYPE->COMMENT:$CREATE_COMMENT_PARENT_TYPE
                move-object v2, p1
                move-object v3, p2
                $nullParameters
                invoke-virtual/range { v0 .. v$continuationRegister }, $createMarkdown
                move-result-object v0
                sget-object v1, $suspendedField
                if-ne v0, v1, :done
                const/4 v0, 0x0
                :done
                return-object v0
            """
        )

        mutableClassDefBy(successValueField.definingClass).addPatchInterface(
            SUCCESS_RESULT_INTERFACE,
            "patch_getValue",
            successValueField
        )
    }
}

private fun hookCommentAction() {
    val eventConstructor = ReceiveCommentReplyEventConstructorFingerprint.method

    CommentActionLambdaFingerprint.let {
        val matches = it.instructionMatches
        val eventSinkField = matches[3].fieldReference
        val onEventMethod = matches[4].methodReference

        it.classDef.addPatchInterface(
            COMMENT_ACTION_INTERFACE,
            "patch_getCommentId",
            matches[1].fieldReference
        )

        // Same event Reddit sends after a reply is posted with the composer,
        // without the composer session and analytics.
        it.classDef.addPatchInterface(
            COMMENT_ACTION_INTERFACE,
            "patch_addReplyToThread",
            """
                new-instance v0, ${eventConstructor.definingClass}
                move-object v1, p1
                const/4 v2, -0x1
                const/4 v3, 0x0
                const/4 v4, 0x0
                invoke-static { p1 }, $GET_COMMENT_ID_METHOD
                move-result-object v5
                const/4 v6, 0x0
                const/4 v7, 0x0
                invoke-direct/range { v0 .. v7 }, $eventConstructor
                iget-object v1, p0, $eventSinkField
                invoke-interface { v1, v0 }, $onEventMethod
                return-void
            """
        )
    }
}
