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
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.string
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.postbuttons.PostActionBarSectionToStringFingerprint
import app.morphe.patches.reddit.nsfw.PostUnitViewStateFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val LINK_TYPE = "Lcom/reddit/domain/model/Link;"
private const val PUBLISH_LINK = "$EXTENSION_CLASS->onPostLink(${LINK_TYPE})V"

private val feedActionBarType
    get() = FeedRepostClickFingerprint.instructionMatches[1].fieldReference.definingClass

/** Builds the action bar and maps the same GraphQL post to a Link with its saved flag. */
private object GraphQlFeedPostLinkFingerprint : Fingerprint(
    filters = listOf(
        methodCall(definingClass = { feedActionBarType }, name = "<init>"),
        methodCall(parameters = listOf("Ljava/lang/String;", "L", "L"), returnType = LINK_TYPE),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/** Builds the feed action bar for a post already represented as a Link. */
private object LinkFeedActionBarFingerprint : Fingerprint(
    returnType = { feedActionBarType },
    parameters = listOf(LINK_TYPE, "L", "L"),
    filters = listOf(methodCall(definingClass = { feedActionBarType }, name = "<init>"))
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

    GraphQlFeedPostLinkFingerprint.let {
        val link = it.instructionMatches.last()
        val register = link.getInstruction<OneRegisterInstruction>().registerA
        it.method.addInstructions(link.index + 1, "invoke-static/range { v$register .. v$register }, $PUBLISH_LINK")
    }

    LinkFeedActionBarFingerprint.method.apply {
        val link = if (AccessFlags.STATIC.isSet(accessFlags)) "p0" else "p1"
        addInstructions(0, "invoke-static/range { $link .. $link }, $PUBLISH_LINK")
    }

    listOf("save" to 1, "unSave" to 0).forEach { (operation, saved) ->
        val fingerprint = saveCompletionFingerprint(operation)
        val coroutineClass = fingerprint.classDef
        val linkId = fingerprint.instructionMatches.last()
        val session = ImmutableField(
            coroutineClass.type, "patch_savedPostSession", "Ljava/lang/Object;",
            AccessFlags.PRIVATE.value, null, null, null
        ).toMutable()
        coroutineClass.fields.add(session)

        // The coroutine can complete after Reddit switches to another account.
        val constructor = Fingerprint(
            definingClass = coroutineClass.type,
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
