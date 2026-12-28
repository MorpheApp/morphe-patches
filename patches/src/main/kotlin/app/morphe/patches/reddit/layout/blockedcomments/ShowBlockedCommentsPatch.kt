/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.blockedcomments

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.collapsedcomments.COMMENT_CLASS
import app.morphe.patches.reddit.misc.collapsedcomments.commentCollapsedSetterPatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_52_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.removeFlags
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ShowBlockedCommentsPatch;"
private const val HIDDEN_COMMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowBlockedCommentsPatch$HiddenComment;"
private const val LINK_CLICK_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowBlockedCommentsPatch$LinkClick;"

@Suppress("unused")
val showBlockedCommentsPatch = bytecodePatch(
    name = "Show comments from users who blocked you",
    description = "Adds an option to show the comments of users who blocked you, by looking them up " +
        "while logged out. This patch works with Reddit 2026.52.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, commentCollapsedSetterPatch)

    execute {
        if (!is_2026_52_0_or_greater) {
            Logger.getLogger(this::class.java.name)
                .info("Show comments from users who blocked you requires Reddit 2026.52.0 or newer")
            return@execute
        }

        addCommentInterface()
        hookLinkClicks()

        listOf(CommentListMapperFingerprint, CommentListWithPostInfoMapperFingerprint).forEach {
            it.method.hookReturns("showBlockedComments(Ljava/util/List;)V")
        }
        DeletedCommentMapperFingerprint.method.hookReturns("addPlaceholder(Ljava/lang/Object;)V")

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/** Passes each returned value to the extension. */
private fun app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.hookReturns(extensionMethod: String) {
    findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
        val register = getInstruction<OneRegisterInstruction>(index).registerA

        addInstructionsAtControlFlowLabel(
            index,
            "invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->$extensionMethod"
        )
    }
}

/** Lets the extension fill in a comment. The model fields are final. */
private fun BytecodePatchContext.addCommentInterface() {
    val commentClass = mutableClassDefBy(COMMENT_CLASS)

    fun field(name: String) = commentClass.fields.single { it.name == name }.apply {
        removeFlags(AccessFlags.FINAL)
    }

    val body = field("body")
    val bodyPreview = field("bodyPreview")
    val richText = field("rtjson")
    val tombstone = field("commentTombstone")
    val annotations = field("richEntityAnnotations")
    val removedBy = field("removedByCategory")
    val deletedByAuthor = field("isDeletedByRedditor")

    commentClass.addPatchInterface(
        HIDDEN_COMMENT_INTERFACE,
        "patch_setText",
        """
            iput-object p1, p0, $body
            iput-object p2, p0, $bodyPreview
            iput-object p3, p0, $richText
            const/4 v0, 0x0
            iput-object v0, p0, $tombstone
            iput-object v0, p0, $annotations
            iput-object v0, p0, $removedBy
            iput-boolean v0, p0, $deletedByAuthor
            return-void
        """
    )

    val author = field("author")
    val redditHandle = field("authorRedditHandle")
    val flairText = field("authorFlairText")
    val flairRichText = field("authorFlairRichText")
    val deletedAccount = field("deletedAccount")

    // The comment header prefers the handle over the author, and it still names the deleted account.
    commentClass.addPatchInterface(
        HIDDEN_COMMENT_INTERFACE,
        "patch_setAuthor",
        """
            iput-object p1, p0, $author
            iput-object p2, p0, $flairText
            const/4 v0, 0x0
            iput-object v0, p0, $redditHandle
            iput-object v0, p0, $flairRichText
            sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
            iput-object v0, p0, $deletedAccount
            return-void
        """
    )
}

/** Lets the extension handle a tap on its own button, before Reddit opens it as a link. */
private fun BytecodePatchContext.hookLinkClicks() {
    val url = RichTextLinkToStringFingerprint.instructionMatches[2].fieldReference
    val link = LinkClickToStringFingerprint.instructionMatches[1].fieldReference

    LinkClickToStringFingerprint.classDef.addPatchInterface(
        LINK_CLICK_INTERFACE,
        "patch_getUrl",
        """
            iget-object v0, p0, $link
            iget-object v0, v0, $url
            return-object v0
        """
    )

    commentLinkHandlerFingerprint(LinkClickToStringFingerprint.classDef.type).let {
        val unit = it.instructionMatches.last().getFieldAccessed()

        // The event is the first parameter.
        it.method.addInstructionsWithLabels(
            0,
            """
                invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->onCommentLinkClick(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :original
                sget-object v0, $unit
                return-object v0
                :original
                nop
            """
        )
    }
}
