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
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.reddit.misc.downloadall.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.downloadall.ShareSheetLoadLinkFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import com.android.tools.smali.dexlib2.Opcode

internal const val ICON_STYLE_CLASS = "Lcom/reddit/ui/compose/icons/IconStyle;"

private val shareActionHandlerType get() = ShareActionDownloadMediaFingerprint.originalClassDef.type

/**
 * Icon of the Download button of the media viewer, which reads the current icon style.
 */
internal object IconStyleFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/fullbleedplayer/composables/IconType$Download;",
    name = "toIcon",
    filters = listOf(
        // Icon style composition local.
        fieldAccess(opcode = Opcode.SGET_OBJECT),
        // Composer.consume
        methodCall(returnType = "Ljava/lang/Object;", location = MatchAfterWithin(3)),
        checkCast(ICON_STYLE_CLASS, location = MatchAfterWithin(3))
    )
)

/**
 * Static initializer of the outlined icons, which sets the download icon.
 */
internal object OutlinedDownloadIconFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_download"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
    )
)

/**
 * Static initializer of the filled icons, which sets the download icon.
 */
internal object FilledDownloadIconFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_download_fill"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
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
