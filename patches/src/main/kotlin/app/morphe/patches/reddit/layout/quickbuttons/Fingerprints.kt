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
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.postbuttons.ActionBarActionToStringFingerprint
import app.morphe.patches.reddit.misc.downloadall.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.downloadall.ShareSheetLoadLinkFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private val shareActionHandlerType get() = ShareActionDownloadMediaFingerprint.originalClassDef.type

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
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lkotlin/jvm/functions/Function0;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

internal object ShareSheetLoadLinkEndFingerprint : Fingerprint(
    classFingerprint = ShareSheetLoadLinkFingerprint,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = "Lkotlin/Unit;"),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

internal object ShareSheetEventHandlerConstructorFingerprint : Fingerprint(
    definingClass = { ShareSheetLoadLinkEndFingerprint.instructionMatches.first().fieldReference.type },
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { shareActionHandlerType })
    )
)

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

internal object ShareSheetViewModelConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/sharing/actions/ActionsViewModel;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { ShareSheetLoadLinkEndFingerprint.instructionMatches.first().fieldReference.type }
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterWithin(5))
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
        location = MatchAfterImmediately()
    ),
    methodCall(
        definingClass = "Ljava/lang/Object;",
        name = "hashCode",
        location = MatchAfterImmediately()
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
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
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

internal object OverflowMenuOpenedConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnOverflowMenuOpened;",
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Z",
        "Lcom/reddit/feeds/ui/OverflowMenuType;",
        "Lcom/reddit/feeds/ui/OverflowMenuTrigger;",
        "L",
        "Z"
    )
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

internal object ShowActionSheetFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/feeds/impl/ui/actions/OnOverflowMenuOpenedEventHandler$showActionSheet$2;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = "Lkotlin/Unit;"),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

internal object HandleActionFingerprint : Fingerprint(
    definingClass = { ShowActionSheetFingerprint.instructionMatches.first().fieldReference.type },
    name = "handleAction",
    parameters = listOf("I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/LinkedHashMap;")
    )
)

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

internal object PostDetailEventFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel;",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        newInstance($$"Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel$onPostDetailEvent$1;")
    )
)

internal object PostDetailLinkFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/events/handlers/topappbar/TopAppBarOnOverflowMenuClickedEventHandler;",
    name = "handleEvent",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = "stateProducer"),
        methodCall(returnType = "Lcom/reddit/domain/model/Link;", location = MatchAfterImmediately())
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

internal object KotlinUnitFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/QuickButtonsPatch;",
    name = "kotlinUnit"
)
