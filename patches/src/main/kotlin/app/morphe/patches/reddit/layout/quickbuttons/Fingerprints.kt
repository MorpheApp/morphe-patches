/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.postbuttons.ActionBarActionToStringFingerprint
import app.morphe.patches.reddit.misc.downloads.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.downloads.ShareSheetLoadLinkFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_42_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_43_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private val shareActionHandlerType
    get() = if (is_2026_42_0_or_greater) {
        ShareActionDownloadMediaFingerprint.originalClassDef.type
    } else {
        ShareActionDownloadMediaLegacyFingerprint.originalClassDef.type
    }

private val downloadActionType: String
    get() {
        val instanceOf = ShareActionDownloadMediaLegacyFingerprint.instructionMatches.first().instruction
        return ((instanceOf as ReferenceInstruction).reference as TypeReference).type
    }

/**
 * Constructor of the state of an action bar button, which sets its content description, label,
 * modifier, enabled state, click and a long value.
 */
internal object ActionBarActionFieldsFingerprint : Fingerprint(
    classFingerprint = ActionBarActionToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;",
        "L",
        "L",
        "Z",
        "Lkotlin/jvm/functions/Function0;",
        "J",
        "I"
    ),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lkotlin/jvm/functions/Function0;",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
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
 * Handles a share sheet action before 2026.42.0, where the share action handler has no method
 * that launches a download. The first match checks if the action is Download.
 */
internal object ShareActionDownloadMediaLegacyFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L", $$"Lcom/reddit/sharing/SharingNavigator$ShareTrigger;", "L"),
    filters = listOf(
        opcode(Opcode.INSTANCE_OF),
        newInstance(
            $$"Lcom/reddit/sharing/actions/handler/ActionsScreenShareActionHandler$downloadMedia$1;",
            location = MatchAfterWithin(5)
        )
    )
)

internal object DownloadPermissionLegacyFingerprint : Fingerprint(
    filters = listOf(
        newInstance($$"Lcom/reddit/sharing/actions/handler/action/DownloadMediaEventHandler$handleDownload$1;"),
        fieldAccess(
            definingClass = "Lcom/reddit/sharing/custom/model/ShareScreenPermissionRequester;",
            name = "DownloadMedia"
        ),
        methodCall(name = "getRequestCode", returnType = "I"),
        methodCall(parameters = listOf("Lcom/reddit/screen/BaseScreen;", "I"), returnType = "Z")
    )
)

internal object MediaPermissionGrantedLegacyFingerprint : Fingerprint(
    definingClass = { DownloadPermissionLegacyFingerprint.instructionMatches.last().methodReference.definingClass },
    returnType = "Z",
    parameters = listOf("[Ljava/lang/String;", "[I"),
    filters = listOf(string("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
)

internal object DownloadPermissionResultLegacyFingerprint : Fingerprint(
    classFingerprint = ActionSheetViewModelFingerprint,
    returnType = "V",
    parameters = listOf("I", "[Ljava/lang/String;", "[I"),
    filters = listOf(
        methodCall(returnType = "Lcom/reddit/sharing/actions/ActionsViewModel;"),
        methodCall(name = "<init>", parameters = listOf("Lcom/reddit/sharing/custom/model/ShareScreenPermissionRequester;"))
    )
)

/**
 * Static initializer of the Download action of the share sheet, which sets its instance.
 */
internal object ShareDownloadActionFingerprint : Fingerprint(
    definingClass = { downloadActionType },
    name = "<clinit>",
    filters = listOf(
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this", type = { downloadActionType })
    )
)

/**
 * Opens the share sheet before 2026.44.0, where a server flag selects between the share sheet
 * and an older one. The second match checks the flag.
 */
internal object ShareSheetSelectionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Context;",
        "Lcom/reddit/sharing/custom/ShareableData;",
        "L",
        $$"Lcom/reddit/sharing/SharingNavigator$ShareTrigger;",
        "L",
        "Ljava/lang/Integer;",
        "Z",
        "Ljava/lang/Boolean;"
    ),
    filters = listOf(
        // The caller can set the flag.
        methodCall(smali = "Ljava/lang/Boolean;->booleanValue()Z"),
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(15)),
        methodCall(returnType = "Lcom/reddit/sharing/actions/ActionSheet;"),
        methodCall(returnType = "Lcom/reddit/sharing/custom/ShareBottomSheet;")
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

/**
 * Constructor of the share sheet view model, which sets its event handler.
 */
internal object ShareSheetViewModelConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/sharing/actions/ActionsViewModel;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { ShareSheetLoadLinkEndFingerprint.instructionMatches.first().fieldReference.type }
        )
    )
)

internal object ActionItemConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/sharing/actions/ActionItem;",
    name = "<init>",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR)
)

internal object ActionItemClickedToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("OnActionItemClicked(actionItem=")
    )
)

/**
 * ID of a share sheet item, which is the hash code of the object matched third.
 */
private fun sheetItemIdFilters(label: String, iconName: String) = listOf(
    resourceLiteral(ResourceType.STRING, label),
    fieldAccess(
        opcode = Opcode.SGET_OBJECT,
        definingClass = "Lcom/reddit/ui/compose/icons/IconEnum;",
        name = iconName,
        location = MatchAfterWithin(8)
    ),
    fieldAccess(
        opcode = Opcode.SGET_OBJECT,
        location = MatchAfterWithin(5)
    ),
    methodCall(
        definingClass = "Ljava/lang/Object;",
        name = "hashCode",
        location = MatchAfterWithin(5)
    )
)

internal object CopyLinkItemIdFingerprint : Fingerprint(
    classFingerprint = ShareSheetEventHandlerConstructorFingerprint,
    returnType = "Ljava/util/List;",
    parameters = listOf("Ljava/util/List;"),
    filters = sheetItemIdFilters("label_copy_link_v2", "Link")
)

internal object CopyTextItemIdFingerprint : Fingerprint(
    classFingerprint = ShareSheetLoadLinkFingerprint,
    filters = sheetItemIdFilters("label_copy_text", "Duplicate")
)

internal object AwardItemIdFingerprint : Fingerprint(
    classFingerprint = ShareSheetLoadLinkFingerprint,
    filters = sheetItemIdFilters("label_overflow_award_post", "Award")
)

/**
 * Click of the Repost button of a post in the feeds, which sends an event with the ids of the post.
 * The Share button can use the same class.
 */
internal object FeedRepostClickFingerprint : Fingerprint(
    name = "invoke",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lkotlin/jvm/functions/Function1;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(5)
        ),
        newInstance(
            "Lcom/reddit/feeds/impl/ui/events/OnClickRepost;",
            location = MatchAfterWithin(5)
        )
    )
)

internal object FeedRepostClickHolderFieldFingerprint : Fingerprint(
    classFingerprint = FeedRepostClickFingerprint,
    name = "invoke",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { FeedRepostClickFingerprint.instructionMatches[0].fieldReference.definingClass }
        )
    )
)

internal object FeedRepostClickElementFieldFingerprint : Fingerprint(
    classFingerprint = FeedRepostClickFingerprint,
    name = "invoke",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { FeedRepostClickFingerprint.instructionMatches[1].fieldReference.definingClass }
        )
    )
)

/**
 * Parameters: link id, unique id, promoted, menu type, trigger, post id, and a flag since 2026.43.0.
 */
internal object OverflowMenuOpenedConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnOverflowMenuOpened;",
    name = "<init>",
    parameters = {
        val parameters = listOf(
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "Z",
            "Lcom/reddit/feeds/ui/OverflowMenuType;",
            "Lcom/reddit/feeds/ui/OverflowMenuTrigger;",
            "L"
        )
        if (is_2026_43_0_or_greater) parameters + "Z" else parameters
    }
)

internal object FeedPostIdFieldFingerprint : Fingerprint(
    classFingerprint = FeedRepostClickFingerprint,
    name = "invoke",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { FeedRepostClickFingerprint.instructionMatches[1].fieldReference.definingClass },
            type = { OverflowMenuOpenedConstructorFingerprint.originalMethod.parameterTypes[5].toString() }
        )
    )
)

/**
 * Coroutine that shows the post menu of the feeds.
 */
internal object ShowActionSheetFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/feeds/impl/ui/actions/OnOverflowMenuOpenedEventHandler$showActionSheet$2;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = "Lkotlin/Unit;"),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

internal object ShowActionSheetLinkFingerprint : Fingerprint(
    classFingerprint = ShowActionSheetFingerprint,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/domain/model/Link;"
        )
    )
)

/**
 * Runs the post menu item of an id.
 */
internal object HandleActionFingerprint : Fingerprint(
    definingClass = { ShowActionSheetFingerprint.instructionMatches.first().fieldReference.type },
    name = "handleAction",
    parameters = listOf("I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/LinkedHashMap;")
    )
)

/**
 * toString of an item of the post menu, which logs its text and content description.
 */
internal object OverflowItemToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("HeaderOverflowItemUiState(icon="),
        string(", text=", location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(4)),
        string(", contentDescription=", location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(4))
    )
)

/**
 * Handles the events of the post page.
 */
internal object PostDetailEventFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel;",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        newInstance($$"Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel$onPostDetailEvent$1;")
    )
)

/**
 * Handles the events of the post page before 2026.43.0. It is a coroutine, and resuming it
 * passes no event.
 */
internal object PostDetailEventLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel;",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L", "L"),
    filters = listOf(
        newInstance($$"Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel$handleEvent$1;")
    )
)

/**
 * Gets the post of the post page from its state.
 */
internal object PostDetailLinkFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/events/handlers/topappbar/TopAppBarOnOverflowMenuClickedEventHandler;",
    name = "handleEvent",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = "stateProducer"),
        methodCall(returnType = "Lcom/reddit/domain/model/Link;", location = MatchAfterWithin(5))
    )
)

internal object PostDetailViewModelStateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostDetailLinkFingerprint.instructionMatches.first().fieldReference.type }
        )
    )
)

internal const val ICON_STYLE_CLASS = "Lcom/reddit/ui/compose/icons/IconStyle;"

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
 * Gets the view model of the share sheet screen.
 */
internal object ActionSheetViewModelFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/sharing/actions/ActionSheet;",
    returnType = "Lcom/reddit/sharing/actions/ActionsViewModel;",
    parameters = emptyList()
)

/**
 * Closes a bottom sheet screen. The match checks if it is already closed.
 */
internal object CloseBottomSheetFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/ComposeBottomSheetScreen;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "Z",
            parameters = emptyList(),
            location = MatchFirst()
        )
    )
)

/**
 * Draws the content of a bottom sheet screen. Parameters: composer, flags.
 */
internal object BottomSheetContentFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/ComposeBottomSheetScreen;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "I")
)

/**
 * Gets the state of a view model. The first call starts the view model.
 */
internal object CompositionViewModelStateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/presentation/CompositionViewModel;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = emptyList()
)

/**
 * The second match gets what is shared by the share sheet.
 */
internal object ShareSheetArgsToStringFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/sharing/actions/ActionSheet$Args;",
    name = "toString",
    filters = listOf(
        string("Args(data="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/sharing/custom/ShareableData;",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * The last match gets the id of the shared post with its prefix. The id before it is another one for ads.
 */
internal object ShareablePostDataToStringFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/sharing/custom/ShareableData$ShareablePostData;",
    name = "toString",
    filters = listOf(
        string(", kindWithId="),
        string("ShareablePostData(linkId=", location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Launches the coroutine of the Copy text action. The second match is the launch call,
 * and its first parameter is the coroutine scope.
 */
internal object ShareActionCopyTextFingerprint : Fingerprint(
    definingClass = { shareActionHandlerType },
    filters = listOf(
        newInstance($$"Lcom/reddit/sharing/actions/handler/ActionsScreenShareActionHandler$copyText$1;"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(
                "L",
                "Lkotlin/coroutines/CoroutineContext;",
                "Lkotlinx/coroutines/CoroutineStart;",
                "Lkotlin/jvm/functions/Function2;",
                "I"
            ),
            location = MatchAfterWithin(5)
        )
    )
)

private val coroutineScopeType
    get() = ShareActionCopyTextFingerprint.instructionMatches.last()
        .methodReference.parameterTypes.first().toString()

/**
 * Constructor of the share sheet action handler. The matches set the arguments of the share sheet,
 * the coroutine scope of the share sheet and the coroutine scope of the user session.
 */
internal object ShareActionHandlerScopeConstructorFingerprint : Fingerprint(
    definingClass = { shareActionHandlerType },
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = $$"Lcom/reddit/sharing/actions/ActionSheet$Args;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { coroutineScopeType }
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { coroutineScopeType }
        )
    )
)

/**
 * Static initializer of the outlined or filled icons, which sets the icon of the drawable.
 */
internal fun iconFingerprint(drawableName: String, iconType: String) = Fingerprint(
    name = "<clinit>",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, drawableName),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, type = iconType, location = MatchAfterWithin(5))
    )
)
