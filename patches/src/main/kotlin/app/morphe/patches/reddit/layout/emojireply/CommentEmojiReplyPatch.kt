/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5575
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.emojireply

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.p0Register
import app.morphe.patches.reddit.layout.autoscroll.MainActivityOnResumeFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger

private const val COMMENT_ACTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$CommentAction;"

private const val REPLY_COMPLETION_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch$ReplyCompletion;"

private const val CREATE_COMMENT_PARENT_TYPE =
    "Lcom/reddit/domain/model/comment/CreateCommentParentType;"

private const val COMMENT_TYPE = "Lcom/reddit/domain/model/Comment;"

private const val GET_COMMENT_ID_METHOD =
    "Lcom/reddit/domain/model/RedditIdentifierExtensionsKt;->" +
        "getCommentId($COMMENT_TYPE)Ljava/lang/String;"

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

        val onEventMethod = hookLongPressGesture()
        hookReplySending()
        patchDispatchReplyEvent(onEventMethod)

        MainActivityOnResumeFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onActivityResumed(Landroid/app/Activity;)V"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookLongPressGesture(): MethodReference {
    CommentGestureConstructorFingerprint.method.apply {
        val invoke = if (p0Register + 3 > 15) {
            "invoke-static/range { p3 .. p3 }, "
        } else {
            "invoke-static { p3 }, "
        }
        addInstructions(
            0,
            """
                $invoke$EXTENSION_CLASS->wrapLongPress(Lkotlin/jvm/functions/Function0;)Lkotlin/jvm/functions/Function0;
                move-result-object p3
            """
        )
    }

    val collapseEventType = OnClickCommentEventToStringFingerprint.classDef.type
    val matches = commentActionLambdaFingerprint(collapseEventType).matchAll()
    matches.distinctBy { it.classDef.type }.forEach { match ->
        match.classDef.apply {
            addPatchInterface(
                COMMENT_ACTION_INTERFACE,
                "patch_getCommentId",
                match.instructionMatches[1].fieldReference
            )
            addPatchInterface(
                COMMENT_ACTION_INTERFACE,
                "patch_getEventSink",
                match.instructionMatches[3].fieldReference
            )
        }
    }

    return matches.first().instructionMatches[4].methodReference
}

private fun hookReplySending() {
    RepositoryConstructorFingerprint.let {
        it.method.addInstruction(
            it.instructionMatches.first().index + 1,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setCommentRepository(Ljava/lang/Object;)V"
        )
    }

    CreateMarkdownFingerprint.let {
        val matches = it.instructionMatches
        val contInit = matches[1].methodReference
        val continuationInterface = contInit.parameterTypes[1].toString()

        mutableClassDefBy(REPLY_COMPLETION_CLASS).interfaces.add(continuationInterface)

        patchStartReply(
            createMarkdownMethod = it.method,
            contInit = contInit,
            continuationInterface = continuationInterface,
            labelField = matches[3].fieldReference
        )
        patchIsSuspended(matches[2].fieldReference)
        patchGetCreatedComment(matches[4].fieldReference)
    }
}

private fun patchStartReply(
    createMarkdownMethod: MethodReference,
    contInit: MethodReference,
    continuationInterface: String,
    labelField: FieldReference
) {
    val paramCount = createMarkdownMethod.parameterTypes.size
    val contReg = paramCount
    val nullFill = (3 until paramCount - 1).joinToString("\n") { index ->
        "const/4 v${index + 1}, 0x0"
    }

    StartReplyStubFingerprint.method.addFreeRegisters(contReg + 1).first.addInstructions(
        0,
        """
            move-object/from16 v0, p0
            check-cast v0, ${createMarkdownMethod.definingClass}
            move-object/from16 v1, p3
            check-cast v1, $continuationInterface
            new-instance v$contReg, ${contInit.definingClass}
            invoke-direct { v$contReg, v0, v1 }, $contInit
            # Start in state 1 so resume returns the result instead of restarting with null args.
            const/4 v1, 0x1
            iput v1, v$contReg, $labelField
            sget-object v1, $CREATE_COMMENT_PARENT_TYPE->COMMENT:$CREATE_COMMENT_PARENT_TYPE
            move-object/from16 v2, p1
            move-object/from16 v3, p2
            $nullFill
            invoke-virtual/range { v0 .. v$contReg }, $createMarkdownMethod
            move-result-object v0
            return-object v0
        """
    )
}

private fun patchIsSuspended(suspendedField: FieldReference) {
    IsSuspendedStubFingerprint.method.addFreeRegisters(1).first.addInstructionsWithLabels(
        0,
        """
            sget-object v0, $suspendedField
            if-ne p0, v0, :not_suspended
            const/4 v0, 0x1
            return v0
            :not_suspended
            const/4 v0, 0x0
            return v0
        """
    )
}

private fun patchGetCreatedComment(successValueField: FieldReference) {
    val successType = successValueField.definingClass
    GetCreatedCommentStubFingerprint.method.addFreeRegisters(1).first.addInstructionsWithLabels(
        0,
        """
            instance-of v0, p0, $successType
            if-eqz v0, :null
            check-cast p0, $successType
            iget-object p0, p0, $successValueField
            instance-of v0, p0, $COMMENT_TYPE
            if-eqz v0, :null
            return-object p0
            :null
            const/4 v0, 0x0
            return-object v0
        """
    )
}

private fun patchDispatchReplyEvent(onEventMethod: MethodReference) {
    val eventCtor = ReceiveCommentReplyEventConstructorFingerprint.method
    DispatchReplyEventStubFingerprint.method.addFreeRegisters(8).first.addInstructions(
        0,
        """
            new-instance v0, ${eventCtor.definingClass}
            move-object/from16 v1, p1
            check-cast v1, $COMMENT_TYPE
            const/4 v2, -0x1
            const/4 v3, 0x0
            move-object/from16 v4, p2
            invoke-static { v1 }, $GET_COMMENT_ID_METHOD
            move-result-object v5
            const/4 v6, 0x0
            const/4 v7, 0x1
            invoke-direct/range { v0 .. v7 }, $eventCtor
            move-object/from16 v1, p0
            check-cast v1, ${onEventMethod.definingClass}
            invoke-interface { v1, v0 }, $onEventMethod
            return-void
        """
    )
}
