/*
 * Copyright 2026 Morphe.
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
import app.morphe.patcher.extensions.InstructionExtensions.instructions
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
import app.morphe.patches.reddit.nsfw.PostUnitViewStateFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val LINK_TYPE = "Lcom/reddit/domain/model/Link;"
private const val PUBLISH_LINK = "$EXTENSION_CLASS->onPostLink(${LINK_TYPE})V"
private const val FEED_LINK_FETCH_CONTINUATION =
    $$"Lcom/reddit/feeds/impl/data/RedditFeedLinkRepository$fetchAndPersistLinks$1;"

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

/** The optional preview fragment containing the viewer's saved flag. */
private object PostPreviewActionInfoFingerprint : Fingerprint(
    name = "toString",
    strings = listOf("PostPreviewActionHandlerInfoFragment(__typename=", ", isSaved=")
)

/** Builds the feed action bar for a post already represented as a Link. */
private object LinkFeedActionBarFingerprint : Fingerprint(
    returnType = { feedActionBarType },
    parameters = listOf(LINK_TYPE, "L", "L"),
    filters = listOf(methodCall(definingClass = { feedActionBarType }, name = "<init>"))
)

/** Reads the full posts returned by Reddit's background feed request. */
private object FetchFeedLinksFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/impl/data/",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = FEED_LINK_FETCH_CONTINUATION,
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

/** Updates the repository's cached Link after the request and local mutation both succeed. */
private fun saveCompletionFingerprint(operation: String) = Fingerprint(
    definingClass = "Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$$operation\$2\$1;",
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

internal fun hookSavedPostState() {
    ActivateRedditSessionFingerprint.method.addInstructions(
        0,
        "invoke-static {}, $EXTENSION_CLASS->resetSavedPostSession()V"
    )

    hookFeedPreviewSaveState()

    LinkFeedActionBarFingerprint.method.apply {
        val link = if (AccessFlags.STATIC.isSet(accessFlags)) "p0" else "p1"
        addInstructions(0, "invoke-static/range { $link .. $link }, $PUBLISH_LINK")
    }

    hookFeedLinkFetch()

    listOf("save" to 1, "unSave" to 0).forEach { (operation, saved) ->
        val fingerprint = saveCompletionFingerprint(operation)
        val coroutineClass = fingerprint.classDef
        val linkId = fingerprint.instructionMatches.last()
        val session = addSavedPostSessionField(coroutineClass.type)
        val publishMutation = coroutineClass.addMethod(
            name = "patch_publishSaveMutation",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            parameters = listOf(coroutineClass.type, "Z"),
            smali = """
                iget-object v0, p0, $session
                iget-object v1, p0, ${linkId.fieldReference}
                invoke-static { v0, v1, p1 }, $EXTENSION_CLASS->onLinkSaveCompleted(Ljava/lang/Object;Ljava/lang/String;Z)V
                return-void
            """
        )
        fingerprint.method.apply {
            // The compiler may overwrite the receiver while loading the link ID.
            val coroutineRegister = linkId.getInstruction<TwoRegisterInstruction>().registerB
            addInstructions(
                linkId.index,
                """
                    move-object/from16 t0, v$coroutineRegister
                    const/16 t1, $saved
                    invoke-static/range { t0 .. t1 }, $publishMutation
                """
            )
        }
    }
}

private fun hookFeedPreviewSaveState() = GraphQlFeedPostLinkFingerprint.let {
    val (_, mapperCall, linkResult) = it.instructionMatches
    val mapper = mapperCall.getMethodCalled()
    val previewType = mapper.parameterTypes.last().toString()
    val actionInfoType = PostPreviewActionInfoFingerprint.originalClassDef.type
    val mapperFields = mapper.instructions.asSequence()
        .filter { instruction -> instruction.opcode == Opcode.IGET_OBJECT }
        .map { instruction -> (instruction as ReferenceInstruction).reference as FieldReference }
        .distinct()
        .toList()
    val actionInfoField = mapperFields.single { field -> field.type == actionInfoType }
    val postField = mapperFields.single { field ->
        field.definingClass == previewType && field.type == actionInfoField.definingClass
    }

    val previewRegister = mapperCall.instruction.registersUsed.last()
    val linkRegister = linkResult.getInstruction<OneRegisterInstruction>().registerA
    if (previewRegister == linkRegister) {
        throw PatchException("The preview mapper overwrites the post preview with its result")
    }

    // The mapper defaults Link.saved to false when the action info fragment is absent.
    val publish = it.classDef.addMethod(
        name = "patch_publishPreviewSaveState",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        parameters = listOf(previewType, LINK_TYPE),
        smali = """
            iget-object v0, p0, $postField
            iget-object v0, v0, $actionInfoField
            if-eqz v0, :done
            invoke-static { p1 }, $PUBLISH_LINK
            :done
            return-void
        """
    )
    it.method.addInstructions(
        linkResult.index + 1,
        """
            move-object/from16 t0, v$previewRegister
            move-object/from16 t1, v$linkRegister
            invoke-static/range { t0 .. t1 }, $publish
        """
    )
}

private fun hookFeedLinkFetch() {
    // Include previews in Reddit's existing batch request when they have Save buttons.
    PostsToLoadFingerprint.let {
        val flag = it.instructionMatches.last()
        val register = flag.getInstruction<OneRegisterInstruction>().registerA
        it.method.addInstructionsAtControlFlowLabel(
            flag.index,
            """
                invoke-static { v$register }, $EXTENSION_CLASS->skipFeedPostFetch(Z)Z
                move-result v$register
            """
        )
    }

    val session = addSavedPostSessionField(FEED_LINK_FETCH_CONTINUATION)
    val publish = mutableClassDefBy(FEED_LINK_FETCH_CONTINUATION).addMethod(
        name = "patch_publishFeedLinks",
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
        parameters = listOf(FEED_LINK_FETCH_CONTINUATION, "Ljava/util/List;"),
        smali = """
            iget-object v0, p0, $session
            invoke-static { v0, p1 }, $EXTENSION_CLASS->onFeedPostLinks(Ljava/lang/Object;Ljava/util/List;)V
            return-void
        """
    )
    FetchFeedLinksFingerprint.let {
        val continuation = it.instructionMatches.first()
        val posts = it.instructionMatches.last()
        val continuationRegister = continuation.getInstruction<TwoRegisterInstruction>().registerB
        val postsRegister = posts.getInstruction<OneRegisterInstruction>().registerA
        it.method.apply {
            // The incoming continuation parameter is no longer used once the coroutine is resolved.
            // Keep the resolved continuation there throughout this invocation.
            val implementation = implementation!!
            val incomingContinuation = implementation.registerCount - 1
            if (implementation.instructions.drop(continuation.index).any {
                    incomingContinuation in it.registersUsed
                }
            ) {
                throw PatchException("The feed fetch still uses its incoming continuation register")
            }
            val continuationParameter = "p${incomingContinuation - p0Register}"
            addInstructions(
                posts.index + 1,
                """
                    move-object/from16 t0, $continuationParameter
                    move-object/from16 t1, v$postsRegister
                    invoke-static/range { t0 .. t1 }, $publish
                """
            )
            // The resume paths all run through this read of the continuation's result.
            addInstructionsAtControlFlowLabel(
                continuation.index,
                "move-object/16 $continuationParameter, v$continuationRegister"
            )
        }
    }
}

/** Records the account session when Reddit creates a coroutine that can outlive it. */
private fun addSavedPostSessionField(coroutineType: String): FieldReference {
    val session = ImmutableField(
        coroutineType, "patch_savedPostSession", "Ljava/lang/Object;",
        AccessFlags.PRIVATE.value, null, null, null
    ).toMutable()
    mutableClassDefBy(coroutineType).fields.add(session)

    val constructor = Fingerprint(
        definingClass = coroutineType,
        name = "<init>",
        filters = listOf(opcode(Opcode.RETURN_VOID))
    )
    constructor.method.addInstructions(
        constructor.instructionMatches.single().index,
        """
            move-object/from16 t0, p0
            invoke-static {}, $EXTENSION_CLASS->getSavedPostSession()Ljava/lang/Object;
            move-result-object t1
            iput-object t1, t0, $session
        """
    )
    return session
}

/**
 * Passes the post ID to the action bar and publishes saved state from the same Link Reddit uses.
 */
internal fun hookPostDetailSaveState(): FieldReference {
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
