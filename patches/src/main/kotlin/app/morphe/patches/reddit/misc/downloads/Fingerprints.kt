/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.instanceOf
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val ACTION_SHEET_ARGS_CLASS = $$"Lcom/reddit/sharing/actions/ActionSheet$Args;"
private const val CONTENT_RESOLVER_CLASS = "Landroid/content/ContentResolver;"
private const val FULL_BLEED_CONTAINER_EVENT_CLASS =
    "Lcom/reddit/fullbleedcontainer/impl/screen/FullBleedContainerEvent;"
private const val VIDEO_URLS_CLASS = "Lcom/reddit/domain/model/VideoUrls;"

/**
 * Download model of a post, which is obfuscated in some app versions.
 */
internal object LinkDownloadModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", author="),
        string("LinkDownloadModel(subreddit="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

private object ImageDownloadParamsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf(", isGif=", ", linkModel=")
)

/**
 * Sets the image url, which is the only string field, and the download model of the post.
 */
internal object ImageDownloadParamsConstructorFingerprint : Fingerprint(
    classFingerprint = ImageDownloadParamsToStringFingerprint,
    name = "<init>",
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { LinkDownloadModelToStringFingerprint.classDef }
        )
    )
)

internal object DownloadVideoFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = $$"Landroid/app/DownloadManager$Request;",
            name = "<init>"
        ),
        methodCall(
            definingClass = $$"Landroid/app/DownloadManager$Request;",
            name = "setDestinationInExternalPublicDir"
        ),
        string("DownloadManager_not_available"),
        methodCall(
            definingClass = "Landroid/app/DownloadManager;",
            name = "enqueue"
        )
    )
)

/**
 * Downloads and saves an image. The first read of the parameters is at the start of the download.
 */
internal object DownloadImageFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/domain/media/usecase/RedditDownloadMediaUseCase$downloadMediaFile$2;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            name = $$"$params"
        )
    )
)

internal object SaveImageFingerprint : Fingerprint(
    returnType = "Landroid/net/Uri;",
    parameters = listOf("Landroid/net/Uri;", "Ljava/io/File;", "Ljava/lang/String;"),
    filters = listOf(
        string("relative_path"),
        string("datetaken"),
        methodCall(
            definingClass = CONTENT_RESOLVER_CLASS,
            name = "insert"
        )
    )
)

internal object SaveToGalleryFingerprint : Fingerprint(
    name = "invokeSuspend",
    filters = listOf(
        string("reddit_image_"),
        string("datetaken"),
        methodCall(
            definingClass = CONTENT_RESOLVER_CLASS,
            name = "insert"
        )
    )
)

/**
 * Loads the post shown in the share sheet.
 */
internal object ShareSheetLoadLinkFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/sharing/actions/handler/ActionsScreenEventHandler$loadLink$1;",
    name = "invokeSuspend",
    filters = listOf(
        checkCast("Lcom/reddit/domain/model/Link;"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            name = $$"this$0",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Handles a share sheet action. The Download action launches the download of the item in view.
 */
internal object ShareActionDownloadMediaFingerprint : Fingerprint(
    filters = listOf(
        newInstance($$"Lcom/reddit/sharing/actions/handler/ActionsScreenShareActionHandler$downloadMedia$1;"),
        methodCall(
            definingClass = "this",
            returnType = "V",
            parameters = listOf("Lkotlin/jvm/functions/Function1;"),
            location = MatchAfterWithin(8)
        )
    )
)

internal object ShareActionHandlerConstructorFingerprint : Fingerprint(
    classFingerprint = ShareActionDownloadMediaFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = ACTION_SHEET_ARGS_CLASS
        )
    )
)

/**
 * Returns the id of the shared post, or null if the share sheet is not for a post.
 */
internal object ShareSheetPostIdFingerprint : Fingerprint(
    classFingerprint = ShareActionDownloadMediaFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf(ACTION_SHEET_ARGS_CLASS),
    filters = listOf(
        checkCast($$"Lcom/reddit/sharing/custom/ShareableData$ShareablePostData;")
    )
)

/**
 * Returns the url Reddit downloads a video from. Reddit offers no download of a video without one.
 */
internal object RedditVideoGetDownloadUrlFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/domain/model/RedditVideo;",
    name = "getDownloadUrl",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            name = "downloadUrl"
        )
    )
)

/**
 * Video page of the comment video viewer. The match reads its video urls.
 */
internal object CommentVideoPageToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("VideoPageElement(mediaId="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = VIDEO_URLS_CLASS
        )
    )
)

private val videoPageType get() = CommentVideoPageToStringFingerprint.originalClassDef.type

/**
 * Opens the menu of the comment video viewer. The match checks if the page it's opened for is a video page.
 */
internal object CommentVideoOpenMenuFingerprint : Fingerprint(
    filters = listOf(
        newInstance(
            $$"Lcom/reddit/fullbleedcontainer/impl/data/events/OnClickOverflowShownEventHandler$openBottomSheet$1;"
        ),
        instanceOf({ videoPageType }),
        checkCast({ videoPageType }, location = MatchAfterWithin(5))
    )
)

/**
 * Creates the items of the menu of the comment video viewer. The match builds the list of the items.
 */
internal object CommentVideoMenuItemsFingerprint : Fingerprint(
    filters = listOf(
        newInstance($$"Lcom/reddit/fullbleedcontainer/impl/screen/FullBleedContainerEvent$OnReportCommentClicked;"),
        checkCast("Lkotlin/collections/builders/ListBuilder;", location = MatchAfterWithin(8)),
        methodCall(
            definingClass = "Lkotlin/collections/builders/ListBuilder;",
            name = "build",
            location = MatchAfterImmediately()
        )
    )
)

internal object CommentVideoMenuItemConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/fullbleedcontainer/impl/composables/bottomsheet/BottomSheetMenuItemUiState;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = FULL_BLEED_CONTAINER_EVENT_CLASS
        )
    )
)

internal object CommentVideoClickedEventConstructorFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/fullbleedcontainer/impl/screen/FullBleedContainerEvent$OnVideoClicked;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        )
    )
)

/**
 * Sends an event of the comment video viewer to its handler. The match gets the handler of the event type,
 * and the last match returns after the event is handled.
 */
internal object CommentVideoHandleEventFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(FULL_BLEED_CONTAINER_EVENT_CLASS, "L"),
    filters = listOf(
        newInstance(
            $$"Lcom/reddit/fullbleedcontainer/impl/screen/viewmodel/FullBleedContainerViewModel$handleEvents$2$emit$1;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = FULL_BLEED_CONTAINER_EVENT_CLASS,
            type = "Lcom/reddit/fullbleedcontainer/impl/screen/FullBleedContainerEventType;"
        ),
        methodCall(
            definingClass = "Ljava/util/Map;",
            name = "get",
            location = MatchAfterWithin(3)
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            type = "Lkotlin/Unit;"
        )
    )
)
