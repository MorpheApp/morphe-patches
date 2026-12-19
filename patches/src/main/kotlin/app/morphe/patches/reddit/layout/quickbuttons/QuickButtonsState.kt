/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6124
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.string
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.flair.PostsToLoadFingerprint
import app.morphe.patches.reddit.layout.postbuttons.PostActionBarSectionToStringFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_51_0_or_greater
import app.morphe.patches.reddit.nsfw.PostUnitViewStateFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val LINK_TYPE = "Lcom/reddit/domain/model/Link;"
private const val PUBLISH_LINK = "$EXTENSION_CLASS->onPostLink(${LINK_TYPE})V"

private val feedActionBarType
    get() = FeedRepostClickFingerprint.instructionMatches[1].fieldReference.definingClass

/** Builds the action bar and maps the same GraphQL post preview to a Link. */
private object GraphQlFeedPostLinkFingerprint : Fingerprint(
    filters = listOf(
        methodCall(definingClass = { feedActionBarType }, name = "<init>"),
        methodCall(parameters = listOf("Ljava/lang/String;", "L", "L"), returnType = LINK_TYPE),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/** Builds the action bar and creates the Link of the same GraphQL post preview in place. */
private object GraphQlFeedPostLinkInitFingerprint : Fingerprint(
    filters = listOf(
        methodCall(definingClass = { feedActionBarType }, name = "<init>"),
        methodCall(definingClass = LINK_TYPE, name = "<init>")
    )
)

/** The post of a GraphQL post preview. */
private object PostPreviewComponentToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("PostPreviewComponentFragment(id="),
        string(", post="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/** The optional fragment of a GraphQL post preview with the viewer's Save and Follow states. */
private object PostPreviewPostToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string(", postPreviewActionHandlerInfoFragment="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/** The followed status in the action states of a GraphQL post preview. */
private object PostPreviewFollowedStatusFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("PostPreviewActionHandlerInfoFragment(__typename="),
        string(", followedForNotificationsStatus="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/type/PostFollowedStatus;",
            location = MatchAfterWithin(7)
        )
    )
)

/** Builds the feed action bar for a post already represented as a Link. */
private object LinkFeedActionBarFingerprint : Fingerprint(
    returnType = { feedActionBarType },
    parameters = listOf(LINK_TYPE, "L", "L"),
    filters = listOf(methodCall(definingClass = { feedActionBarType }, name = "<init>"))
)

/** Reads the full posts returned by the secondary fetch of a feed page. */
private object FetchFeedLinksFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/impl/data/",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = $$"Lcom/reddit/feeds/impl/data/RedditFeedLinkRepository$fetchAndPersistLinks$1;",
            name = "result"
        ),
        methodCall(smali = "Lcom/reddit/domain/model/listing/Listing;->getChildren()Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/** Identifies the link ID with its kind prefix in the post detail metadata. */
private object PostDetailMetadataLinkIdFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("PostUnitMetadata(author="),
        string(", linkIdWithKind="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(7)
        )
    )
)

/**
 * Builds the post detail action bar section from the post view state.
 * Its section constructor takes the action bar data.
 */
private object BuildPostDetailActionBarSectionFingerprint : Fingerprint(
    returnType = { PostActionBarSectionToStringFingerprint.originalClassDef.type },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { PostDetailMetadataLinkIdFingerprint.originalClassDef.type }
        ),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = { PostActionBarSectionToStringFingerprint.originalClassDef.type },
            name = "<init>",
            parameters = listOf("L")
        )
    )
)

/** Updates the cached Link of the repository after a save or unsave succeeds. */
private fun saveCompletionFingerprint(operation: String): Fingerprint {
    val lambda = if (is_2026_51_0_or_greater) "3" else "2"
    return Fingerprint(
        definingClass = "Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$$operation\$$lambda\$1;",
        name = "invokeSuspend",
        filters = listOf(
            methodCall(
                opcode = Opcode.INVOKE_STATIC,
                parameters = listOf("L", "Ljava/lang/String;", "Lkotlin/jvm/functions/Function1;"),
                returnType = "V"
            ),
            fieldAccess(
                opcode = Opcode.IGET_OBJECT,
                definingClass = "this",
                name = $$"$linkId",
                type = "Ljava/lang/String;",
                location = MatchBeforeWithin(8)
            )
        )
    )
}

/** Reads the remote follow result before the repository updates the local post. */
private fun followCompletionFingerprint(operation: String) = Fingerprint(
    definingClass = "Lcom/reddit/link/impl/data/repository/",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$$operation\$1;",
            name = "result"
        ),
        methodCall(smali = "Ljava/lang/Boolean;->booleanValue()Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(
            parameters = listOf(LINK_TYPE, "Z", "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"),
            returnType = "Ljava/lang/Object;",
            location = MatchAfterWithin(10)
        )
    )
)

/** Activates a Reddit session and persists the new session name and mode. */
private object ActivateRedditSessionFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/session/",
    returnType = "V",
    parameters = listOf(
        "Lcom/reddit/session/Session;", "Z", "Z", "Z",
        "Lcom/reddit/session/manager/storage/ExplicitLogoutStateChange;"
    ),
    filters = listOf(string("active_session_mode"), string("active_session_name"))
)

internal fun hookPostActionState() {
    ActivateRedditSessionFingerprint.method.addInstructions(
        0,
        "invoke-static {}, $EXTENSION_CLASS->clearPostActionStates()V"
    )

    hookFeedPreviewState()

    LinkFeedActionBarFingerprint.method.apply {
        val link = if (AccessFlags.STATIC.isSet(accessFlags)) "p0" else "p1"
        addInstructions(0, "invoke-static/range { $link .. $link }, $PUBLISH_LINK")
    }

    hookFeedLinkFetch()

    listOf("save" to 1, "unSave" to 0).forEach { (operation, saved) ->
        saveCompletionFingerprint(operation).let {
            val linkId = it.instructionMatches.last()
            val linkIdRegister = linkId.getInstruction<TwoRegisterInstruction>().registerA
            it.method.addInstructions(
                linkId.index + 1,
                """
                    move-object/from16 t0, v$linkIdRegister
                    const/16 t1, $saved
                    invoke-static/range { t0 .. t1 }, $EXTENSION_CLASS->onLinkSaveCompleted(Ljava/lang/String;Z)V
                """
            )
        }
    }

    listOf("subscribeToPost" to 1, "unsubscribeFromPost" to 0).forEach { (operation, followed) ->
        followCompletionFingerprint(operation).let {
            val (_, _, result, updateLink) = it.instructionMatches
            val resultRegister = result.getInstruction<OneRegisterInstruction>().registerA
            val linkRegister = updateLink.instruction.registersUsed[1]
            it.method.addInstructions(
                result.index + 1,
                """
                    move-object/from16 t0, v$linkRegister
                    move/from16 t1, v$resultRegister
                    const/16 t2, $followed
                    invoke-static/range { t0 .. t2 }, $EXTENSION_CLASS->onLinkFollowCompleted(${LINK_TYPE}ZZ)V
                """
            )
        }
    }
}

private class FeedPreviewHook(
    val fingerprint: Fingerprint,
    val previewType: String,
    val previewRegister: Int,
    val linkRegister: Int,
    val insertIndex: Int
)

private fun inlinedFeedPreviewHook(): FeedPreviewHook {
    val fingerprint = GraphQlFeedPostLinkInitFingerprint
    val linkInit = fingerprint.instructionMatches.last()
    val previewType = PostPreviewComponentToStringFingerprint.classDef.type
    val method = fingerprint.method
    val types = method.parameterTypes.map { it.toString() }
    val index = types.indexOf(previewType)
    if (index < 0) throw PatchException("Parameter of type $previewType not found in $method")
    val previewRegister = method.p0Register + 1 + types.take(index).sumOf { if (it == "J" || it == "D") 2 else 1 }
    val linkRegister = linkInit.getInstruction<RegisterRangeInstruction>().startRegister
    return FeedPreviewHook(fingerprint, previewType, previewRegister, linkRegister, linkInit.index + 1)
}

private fun legacyFeedPreviewHook(): FeedPreviewHook {
    val fingerprint = GraphQlFeedPostLinkFingerprint
    val (_, mapperCall, linkResult) = fingerprint.instructionMatches
    val previewType = mapperCall.methodReference.parameterTypes.last().toString()
    val previewRegister = mapperCall.instruction.registersUsed.last()
    val linkRegister = linkResult.getInstruction<OneRegisterInstruction>().registerA
    if (previewRegister == linkRegister) {
        throw PatchException("The preview mapper overwrites the post preview with its result")
    }
    return FeedPreviewHook(fingerprint, previewType, previewRegister, linkRegister, linkResult.index + 1)
}

private fun hookFeedPreviewState() {
    val hook = if (is_2026_51_0_or_greater) inlinedFeedPreviewHook() else legacyFeedPreviewHook()

    val postField = PostPreviewComponentToStringFingerprint.instructionMatches.last().fieldReference
    val actionInfoField = PostPreviewPostToStringFingerprint.instructionMatches.last().fieldReference
    val followedStatusField = PostPreviewFollowedStatusFingerprint.instructionMatches.last().fieldReference

    // The mapper defaults missing saved and subscription states to false.
    val publish = hook.fingerprint.classDef.addMethod(
        name = "patch_publishPreviewState",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        parameters = listOf(hook.previewType, LINK_TYPE),
        smali = """
            iget-object v0, p0, $postField
            iget-object v0, v0, $actionInfoField
            if-eqz v0, :done
            iget-object v0, v0, $followedStatusField
            invoke-static { p1, v0 }, $EXTENSION_CLASS->onPostPreviewLink(${LINK_TYPE}Ljava/lang/Object;)V
            :done
            return-void
        """
    )
    hook.fingerprint.method.addInstructions(
        hook.insertIndex,
        """
            move-object/16 t0, v${hook.previewRegister}
            move-object/16 t1, v${hook.linkRegister}
            invoke-static/range { t0 .. t1 }, $publish
        """
    )
}

private fun hookFeedLinkFetch() {
    // The secondary fetch supplies saved and followed states that post previews can omit.
    // Other patches also change this flag, and then the fingerprint no longer matches again.
    PostsToLoadFingerprint.let {
        val flag = it.instructionMatches.last()
        val register = flag.getInstruction<OneRegisterInstruction>().registerA
        it.method.addInstructionsAtControlFlowLabel(
            flag.index,
            """
                invoke-static { v$register }, $EXTENSION_CLASS->isPostPreviewSecondaryFetchRemoved(Z)Z
                move-result v$register
            """
        )
    }

    FetchFeedLinksFingerprint.let {
        val postsRegister = it.instructionMatches.last().getInstruction<OneRegisterInstruction>().registerA
        it.method.addInstructions(
            it.instructionMatches.last().index + 1,
            "invoke-static/range { v$postsRegister .. v$postsRegister }, " +
                    "$EXTENSION_CLASS->onFeedPostLinks(Ljava/util/List;)V"
        )
    }
}

/**
 * Passes the post ID to the action bar and publishes Save and Follow states from its Link.
 */
internal fun hookPostDetailActionState(): FieldReference {
    PostUnitViewStateFingerprint.let {
        it.clearMatch()
        val link = it.instructionMatches[1]
        val linkRegister = link.getInstruction<TwoRegisterInstruction>().registerA
        it.method.addInstructions(
            link.index + 1,
            "invoke-static/range { v$linkRegister .. v$linkRegister }, $PUBLISH_LINK"
        )
        it.clearMatch()
    }

    val linkIdField = PostDetailMetadataLinkIdFingerprint.instructionMatches.last().fieldReference
    val (metadata, constructor) = BuildPostDetailActionBarSectionFingerprint.instructionMatches
    val metadataField = metadata.fieldReference
    val dataType = constructor.methodReference.parameterTypes[0].toString()
    val idField = ImmutableField(
        dataType, "patch_linkIdWithKind", linkIdField.type, AccessFlags.PUBLIC.value, null, null, null
    ).toMutable()
    mutableClassDefBy(dataType).fields.add(idField)

    BuildPostDetailActionBarSectionFingerprint.method.apply {
        val dataRegister = getInstruction(constructor.index).registersUsed[1]
        addInstructions(
            constructor.index + 1,
            """
                move-object/from16 t0, p1
                iget-object t0, t0, $metadataField
                iget-object t0, t0, $linkIdField
                move-object/from16 t1, v$dataRegister
                iput-object t0, t1, $idField
            """
        )
    }
    return idField
}
