/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5582
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.repostdownload

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.reddit.misc.downloadall.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.downloadall.ShareSheetLoadLinkFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import com.android.tools.smali.dexlib2.Opcode

private val shareActionHandlerType get() = ShareActionDownloadMediaFingerprint.originalClassDef.type

/**
 * Download icon of the share sheet, read right before the content description of its Download action.
 * Two share sheet layouts read the same icon, so the first match is used.
 */
internal object DownloadIconFingerprint : Fingerprint(
    filters = listOf(
        opcode(Opcode.SGET_OBJECT),
        resourceLiteral(ResourceType.STRING, "content_description_download_from_share", location = MatchAfterWithin(3))
    )
)

/**
 * The normal end of loading the post of the share sheet, once its actions and media are ready.
 * The first match reads the share sheet event handler.
 */
internal object ShareSheetLoadLinkEndFingerprint : Fingerprint(
    classFingerprint = ShareSheetLoadLinkFingerprint,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = "Lkotlin/Unit;"),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Constructor of the share sheet event handler, which sets its share action handler.
 */
internal object ShareSheetEventHandlerConstructorFingerprint : Fingerprint(
    definingClass = { ShareSheetLoadLinkEndFingerprint.instructionMatches.first().fieldReference.type },
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { shareActionHandlerType })
    )
)

/**
 * Constructor of the coroutine that downloads the media of the share sheet.
 * Parameters: share action handler, item index since 2026.46.0, continuation.
 */
internal object DownloadMediaConstructorFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/sharing/actions/handler/ActionsScreenShareActionHandler$downloadMedia$1;",
    name = "<init>",
    parameters = {
        if (is_2026_46_0_or_greater) {
            listOf(shareActionHandlerType, "Ljava/lang/Integer;", "L")
        } else {
            listOf(shareActionHandlerType, "L")
        }
    }
)
