/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.blockedcomments

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.collapsedcomments.COMMENT_CLASS
import app.morphe.patches.reddit.misc.collapsedcomments.commentCollapsedSetterPatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_41_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.removeFlags
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ShowBlockedCommentsPatch;"
private const val HIDDEN_COMMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowBlockedCommentsPatch$HiddenComment;"
private const val LINK_CLICK_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowBlockedCommentsPatch$LinkClick;"

@Suppress("unused")
val showBlockedCommentsPatch = patch(
    name = "Show comments from users who blocked you",
    description = "Adds an option to show the comments of users who blocked you, by looking them up " +
        "while logged out."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, commentCollapsedSetterPatch)

    execute {
        // region Let the extension fill in a comment. The fields of the model are final.

        val commentClass = mutableClassDefBy(COMMENT_CLASS)

        fun field(name: String) = commentClass.fields.single { it.name == name }.apply {
            removeFlags(AccessFlags.FINAL)
        }

        val clearRichEntityAnnotations = if (is_2026_37_0_or_greater) {
            "iput-object v0, p0, ${field("richEntityAnnotations")}"
        } else {
            ""
        }
        val clearTombstone = if (is_2026_41_0_or_greater) {
            "iput-object v0, p0, ${field("commentTombstone")}"
        } else {
            ""
        }

        commentClass.addPatchInterface(
            HIDDEN_COMMENT_INTERFACE,
            "patch_setText",
            """
                iput-object p1, p0, ${field("body")}
                iput-object p2, p0, ${field("bodyPreview")}
                iput-object p3, p0, ${field("rtjson")}
                const/4 v0, 0x0
                $clearRichEntityAnnotations
                $clearTombstone
                iput-object v0, p0, ${field("removedByCategory")}
                iput-boolean v0, p0, ${field("isDeletedByRedditor")}
                return-void
            """
        )

        // The comment header prefers the handle over the author, and it still names the deleted account.
        commentClass.addPatchInterface(
            HIDDEN_COMMENT_INTERFACE,
            "patch_setAuthor",
            """
                iput-object p1, p0, ${field("author")}
                iput-object p2, p0, ${field("authorFlairText")}
                const/4 v0, 0x0
                iput-object v0, p0, ${field("authorRedditHandle")}
                iput-object v0, p0, ${field("authorFlairRichText")}
                sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
                iput-object v0, p0, ${field("deletedAccount")}
                return-void
            """
        )

        // endregion

        // region Pass the loaded comments to the extension.

        listOf(
            CommentListMapperFingerprint,
            CommentListWithPostInfoMapperFingerprint
        ).forEach { fingerprint ->
            fingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-static { v$register }, $EXTENSION_CLASS->showBlockedComments(Ljava/util/List;)V"
                    )
                }
            }
        }

        DeletedCommentMapperFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { v$register }, $EXTENSION_CLASS->addPlaceholder(Ljava/lang/Object;)V"
                )
            }
        }

        // endregion

        // region Handle a tap on the button of the extension, before Reddit opens it as a link.

        val linkField = LinkClickToStringFingerprint.instructionMatches[1].fieldReference
        val urlField = RichTextLinkToStringFingerprint.instructionMatches[2].fieldReference

        LinkClickToStringFingerprint.classDef.addPatchInterface(
            LINK_CLICK_INTERFACE,
            "patch_getUrl",
            """
                iget-object v0, p0, $linkField
                iget-object v0, v0, $urlField
                return-object v0
            """
        )

        commentLinkHandlerFingerprint(LinkClickToStringFingerprint.classDef.type).let {
            val unitField = it.instructionMatches[1].fieldReference

            // The event is the first parameter.
            it.method.addInstructions(
                0,
                """
                    invoke-static { p1 }, $EXTENSION_CLASS->onCommentLinkClick(Ljava/lang/Object;)Z
                    move-result t0
                    if-eqz t0, :original
                    sget-object t0, $unitField
                    return-object t0
                    :original
                    nop
                """
            )
        }

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
