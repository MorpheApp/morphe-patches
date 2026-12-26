/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.general

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterLast
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.OpcodesFilter.Companion.opcodesToFilters
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.shared.layout.comments.InformationButtonFingerprint
import app.morphe.patches.youtube.layout.player.overlay.CreatePlayerOverviewFingerprint
import app.morphe.patches.youtube.misc.playservice.is_21_31_or_greater
import app.morphe.patches.youtube.video.speed.custom.TapAndHoldSpeedFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal object HideShowMoreButtonSetViewFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "link_text_start"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/widget/TextView;"
        ),
        resourceLiteral(ResourceType.ID, "expand_button_container"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/view/View;"
        )
    )
)

internal object HideShowMoreButtonGetParentViewFingerprint : Fingerprint(
    classFingerprint = HideShowMoreButtonSetViewFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf()
)

internal object HideShowMoreButtonFingerprint : Fingerprint(
    classFingerprint = HideShowMoreButtonSetViewFingerprint,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/View;->setContentDescription(Ljava/lang/CharSequence;)V"
        )
    )
)

/**
 * 20.21+
 */
internal object HideSubscribedChannelsBarConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "parent_container"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterWithin(3)),
        newInstance($$"Landroid/widget/LinearLayout$LayoutParams;", location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/support/v7/widget/RecyclerView;"
        )
    )
)

internal object HideSubscribedChannelsBarLandscapeFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "parent_view_width_in_wide_mode"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "getDimensionPixelSize"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    )
)

internal object ParseElementFromBufferFingerprint : Fingerprint(
    parameters = listOf("L", "L", "[B", "L", "L"),
    filters = listOf(
        opcode(Opcode.IGET_OBJECT),
        // IGET_BOOLEAN // 20.07+
        methodCall(parameters = listOf("[B", "Z"), location = MatchAfterWithin(1)),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        string("Failed to parse Element."),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "L"
        ),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterWithin(4))
    )
)

private object PlayerOverlayFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    filters = listOf(
        string("player_overlay_in_video_programming")
    )
)

/**
 * Sets the visibility of the channel watermark from a boolean field of the overlay.
 */
internal object ShowWatermarkFingerprint : Fingerprint(
    classFingerprint = PlayerOverlayFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/view/View;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Landroid/view/View;", "Z"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

internal object YouTubeDoodlesImageViewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf("L", "L"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "youtube_logo")
    )
)

internal object AlbumCardsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "album_card"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "inflate",
            returnType = "Landroid/view/View;",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * 21.48 and older.
 */
internal object CrowdfundingBoxFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "donation_companion"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "inflate",
            returnType = "Landroid/view/View;",
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object LiveChatDonatorsBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "live_chat_ticker_item"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "inflate",
            returnType = "Landroid/view/View;",
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Shows a HaTS survey ("Which of these issues do you have?") in the bottom UI container.
 */
internal object HatsSurveyDisplayFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;",
            parameters = listOf(),
            returnType = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/HatsContainer;"
        ),
        methodCall(
            definingClass = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;",
            parameters = listOf("L", "L", "L"),
            returnType = "V"
        )
    )
)

/**
 * Makes the engagement panels extend behind the navigation bar, which hides the bottom
 * of the panels that do not add the bottom padding themselves, such as the live chat.
 */
internal object EngagementPanelEdgeToEdgeFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45744676)
    )
)

/**
 * 20.31 - 21.48.
 */
internal object FilterBarHeightFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "filter_bar_height"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "getDimensionPixelSize",
            returnType = "I",
        ),

        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        literal(45724688L)
    )
)

/**
 * 20.30 and older, and 21.49+.
 */
internal object FilterBarHeightLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "filter_bar_height"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "getDimensionPixelSize",
            returnType = "I",
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        // Another constructor uses the height for the layout parameters of a view.
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 20.10+
 */
internal object RelatedChipCloudFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "related_chip_cloud"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById",
            location = MatchAfterImmediately()
        ),
        checkCast(
            type = "Landroid/support/v7/widget/RecyclerView;",
            location = MatchAfterWithin(2)
        )
    )
)
internal object RelatedChipCloudMirrorClassFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/view/View;"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "related_chip_cloud"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById",
            location = MatchAfterImmediately()
        ),
        checkCast(
            type = "Landroid/support/v7/widget/RecyclerView;",
            location = MatchAfterWithin(2)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById",
            location = MatchAfterWithin(6)
        ),
        checkCast(
            type = "Landroid/support/v7/widget/RecyclerView;",
            location = MatchAfterWithin(2)
        )
    )
)

internal object SearchResultsChipBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "bar_container_height"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "getDimensionPixelSize",
            returnType = "I",
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        resourceLiteral(ResourceType.DIMEN, "bar_separator_height")
    )
)

/**
 * Binds a chip cloud renderer shown as an item of a list, such as the filter bar
 * at the top of the search results (server A/B test).
 * The last two matches add the chip cloud to the container of the item.
 */
internal object ChipCloudPresenterBindFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/widget/FrameLayout;",
            name = "removeAllViews"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/widget/HorizontalScrollView;",
            name = "removeAllViews",
            location = MatchAfterWithin(3)
        ),
        string("chipCloudController"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/widget/FrameLayout;",
            name = "addView",
            parameters = listOf("Landroid/view/View;")
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/widget/FrameLayout;",
            name = "addView",
            parameters = listOf("Landroid/view/View;")
        )
    )
)

/**
 * 21.11+
 *
 * Resolves against each class found by [ShowFloatingMicrophoneButtonParentFingerprint].
 */
internal object ShowFloatingMicrophoneButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Lcom/google/android/libraries/quantum/fab/FloatingActionButton;", "Landroid/view/ViewStub;"),
    filters = opcodesToFilters(Opcode.IGET_BOOLEAN)
)

/**
 * 21.25+
 *
 * Same as [ShowFloatingMicrophoneButtonFingerprint], but the button is inflated later from a ViewStub.
 * Used instead of [ShowFloatingMicrophoneButtonFingerprint] with some server layout experiments.
 */
internal object ShowFloatingMicrophoneButtonStubFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/view/ViewStub;", "Landroid/view/ViewStub;"),
    filters = opcodesToFilters(Opcode.IGET_BOOLEAN)
)

/**
 * 21.11+
 *
 * Matches more than one class. YouTube has two floating button controllers,
 * and a server flag chooses which one the app uses.
 */
internal object ShowFloatingMicrophoneButtonParentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    strings = listOf("Current FAB View Wrapper does not support this operation. Text: ")
)

/**
 * ~ 21.10
 */
internal object ShowFloatingMicrophoneButtonLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "fab"),
        checkCast("/FloatingActionButton;", location = MatchAfterWithin(10)),
        opcode(Opcode.IGET_BOOLEAN, location = MatchAfterWithin(15))
    )
)

/**
 * Creates the text of an element, such as the subtitle of a feed video.
 *
 * Without the first string, this also matches a similar method of the experimental
 * multiplatform text, which does not create the feed video subtitles.
 */
internal object HideViewCountFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Ljava/lang/CharSequence;",
    filters = listOf(
        string("Font fetching future task failed."), // Unique string in only one method.
        string("Has attachmentRuns but drawableRequester is missing."),
        methodCall(smali = "Landroid/util/TypedValue;->applyDimension(IFLandroid/util/DisplayMetrics;)F"),
        methodCall( // Sets the span of the returned string.
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Landroid/text/SpannableString;", "Ljava/lang/Object;", "I", "Z", "I"),
            returnType = "V",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Binds a video of a list of native views. Its text is the upload time and the view count
 * of the video, such as "2 years ago - 1M" with a dot, and either can be missing.
 */
internal object CompactVideoViewCountFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("fixed_width"),
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        string(" \u00b7 ", location = MatchAfterWithin(5)),
        // Checks if the video has a view count.
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z")
    )
)

/**
 * Binds a video of the watch history. It is the same row of [CompactVideoViewCountFingerprint] with another
 * renderer, and the text is only created if the video has a view count.
 */
internal object HistoryVideoViewCountFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        // Checks if the video has an upload time.
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        string(" \u00b7 ", location = MatchAfterWithin(6)),
        opcode(Opcode.APUT_OBJECT, MatchAfterImmediately()),
        // Adds the view count to the texts.
        opcode(Opcode.APUT_OBJECT, MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/text/TextUtils;->concat([Ljava/lang/CharSequence;)Ljava/lang/CharSequence;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Constructor of a row of the playlist panel of the player, also used by the mixes, which shows
 * the view count and the upload time of its video in a text view of its own, such as "1M - 2y ago" with a dot.
 */
internal object PlaylistPanelVideoInfoConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "video_info"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById",
            location = MatchAfterWithin(3)
        ),
        checkCast("Landroid/widget/TextView;", location = MatchAfterWithin(2)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/widget/TextView;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Sets the text of the view count and upload time of a row of the playlist panel.
 *
 * @param videoInfoField The text view of [PlaylistPanelVideoInfoConstructorFingerprint].
 */
internal fun getPlaylistPanelVideoInfoSetTextFingerprint(videoInfoField: FieldReference) = Fingerprint(
    definingClass = videoInfoField.definingClass,
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            reference = { videoInfoField }
        ),
        methodCall(
            smali = "Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V",
            location = MatchAfterWithin(6)
        )
    )
)

/**
 * 20.51 and lower. 21.23+ shows the rows of a playlist as Litho elements,
 * whose metadata is changed by [HideViewCountFingerprint].
 *
 * Constructor of a row of a playlist, which shows the view count and the upload time
 * of its video in a text view of its own, such as "1M views • 2 years ago".
 */
internal object PlaylistVideoViewCountConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "view_count_upload_info"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById",
            location = MatchAfterWithin(3)
        ),
        checkCast("Landroid/widget/TextView;", location = MatchAfterWithin(2)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/widget/TextView;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 20.51 and lower.
 *
 * Sets the text of the view count and upload time of a row of a playlist.
 *
 * @param viewCountField The text view of [PlaylistVideoViewCountConstructorFingerprint].
 */
internal fun getPlaylistVideoViewCountSetTextFingerprint(viewCountField: FieldReference) = Fingerprint(
    definingClass = viewCountField.definingClass,
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            reference = { viewCountField }
        ),
        methodCall( // Sets the text of the text view.
            opcode = Opcode.INVOKE_STATIC,
            returnType = "V",
            location = MatchAfterWithin(20)
        )
    )
)

internal object SearchBoxTypingStringFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/Collection;"),
        methodCall(smali = "Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V", location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;"),
        methodCall(smali = "Ljava/lang/String;->isEmpty()Z", location = MatchAfterWithin(5)),
        resourceLiteral(ResourceType.DIMEN, "suggestion_category_divider_height")
    )
)

private object SearchSuggestionEndpointConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        string("\u2026 ")
    )
)

internal object SearchSuggestionEndpointFingerprint : Fingerprint(
    classFingerprint = SearchSuggestionEndpointConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"
        )
    )
)

internal object LatestVideosContentPillFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "content_pill"),
        methodCall(
            smali = "Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;Z)Landroid/view/View;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object LatestVideosBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Z"),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "bar"),
        methodCall(
            smali = "Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;Z)Landroid/view/View;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object BottomSheetMenuItemBuilderFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_STATIC,
            returnType = "Ljava/lang/CharSequence;",
            parameters = listOf("L")
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        string("Text missing for BottomSheetMenuItem.")
    )
)

internal object ContextualMenuItemBuilderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.SYNTHETIC),
    returnType = "V",
    parameters = listOf("L", "L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "Ljava/lang/CharSequence;",
        ),
        checkCast(
            type = "Landroid/widget/TextView;",
            location = MatchAfterWithin(3),
        ),
        methodCall(
            smali = "Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V",
            location = MatchAfterWithin(5),
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "I",
            location = MatchAfterWithin(7),
        ),
        resourceLiteral(ResourceType.ATTR, "ytTextPrimary"),
    )
)

internal object ContextualMenuItemBuilderOnClickFingerprint : Fingerprint(
    classFingerprint = ContextualMenuItemBuilderFingerprint,
    name = "onClick",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_STATIC, location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Lists the items of a menu for the popup menus.
 */
internal object MenuItemListBuilderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("L", "Ljava/lang/Object;", "L", "L"),
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;"),
        methodCall(smali = "Ljava/util/Iterator;->hasNext()Z"),
        methodCall(smali = "Ljava/util/Iterator;->next()Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "Ljava/lang/Object;", "L", "L"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(parameters = listOf("Ljava/lang/Iterable;"), location = MatchAfterImmediately())
    )
)

/**
 * Replaces the placeholder of a conditional menu item, such as the download item, with the items
 * it resolves to, once they are loaded in the background.
 */
internal object ConditionalMenuItemResolvedFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(smali = "Lj$/util/Collection$-EL;->stream(Ljava/util/Collection;)Lj$/util/stream/Stream;"),
        methodCall(definingClass = "Lj$/util/stream/Stream;", name = "filter", location = MatchAfterWithin(15)),
        methodCall(definingClass = "Lj$/util/stream/Stream;", name = "collect", location = MatchAfterWithin(15)),
        methodCall(name = "remove", parameters = listOf("I"), returnType = "Ljava/lang/Object;"),
        methodCall(
            name = "addAll",
            parameters = listOf("I", "Ljava/util/Collection;"),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Adds the items of the toolbar menu, such as the overflow menu of a playlist page.
 */
internal object ActionBarMenuBuilderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/util/SparseArray;->size()I"),
        methodCall(smali = "Landroid/view/MenuInflater;->inflate(ILandroid/view/Menu;)V"),
        methodCall(smali = "Landroid/view/Menu;->add(IIILjava/lang/CharSequence;)Landroid/view/MenuItem;"),
        // The titles of the items added without a title are set after all the items are added,
        // and so is if an item is a button of the toolbar.
        methodCall(smali = "Landroid/view/Menu;->getItem(I)Landroid/view/MenuItem;"),
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * Item of the menu of a toolbar.
 */
internal object ToolbarMenuItemSetShowAsActionFingerprint : Fingerprint(
    name = "setShowAsAction",
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        string("SHOW_AS_ACTION_ALWAYS, SHOW_AS_ACTION_IF_ROOM, and SHOW_AS_ACTION_NEVER are mutually exclusive."),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I")
    )
)

/**
 * 21.25+
 *
 * Tab builder of a tabs bar, which builds the tab with the tab position of the bar.
 */
internal object ChannelTabBuilderFingerprint : Fingerprint(
    isStatic = false,
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Ljava/lang/CharSequence;",
        "Ljava/lang/CharSequence;",
        "Z",
        "L",
        "Z"
    ),
    filters = listOf(
        methodCall(
            definingClass = "this",
            returnType = "Landroid/view/View;",
            parameters = listOf(
                "Ljava/lang/CharSequence;",
                "Ljava/lang/CharSequence;",
                "Z",
                "L",
                "I",
                "Z"
            )
        )
    )
)

// 21.24 and older
internal object ChannelTabBuilderLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Ljava/lang/CharSequence;",
        "Ljava/lang/CharSequence;",
        "Z",
        "L"
    ),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/google/android/libraries/youtube/rendering/ui/tabs/DefaultTabsBar;",
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/tabs/DefaultTabsBar;",
            returnType = "Landroid/view/View;"
        )
    )
)

internal object ChannelTabRendererFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        opcode(Opcode.IF_EQ),
        anyInstruction(
            methodCall(
                opcode = Opcode.INVOKE_INTERFACE,
                returnType = "V",
                parameters = listOf("I", "Z", "Z", "Z")
            ),
            methodCall( // ~21.25
                opcode = Opcode.INVOKE_INTERFACE,
                returnType = "V",
                parameters = listOf("I", "Z", "Z")
            ),
            methodCall( // ~21.16 and older
                opcode = Opcode.INVOKE_INTERFACE,
                returnType = "V",
                parameters = listOf("I")
            ),
            location = MatchAfterWithin(3)
        ),
        opcode(
            Opcode.RETURN_VOID,
            MatchAfterImmediately()
        )
    ),
    strings = listOf(
        "TabRenderer.content contains SectionListRenderer but the tab does not have a section list controller."
    )
)

internal object ChannelTabAddFingerprint : Fingerprint(
    classFingerprint = ChannelTabRendererFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = {
        if (is_21_31_or_greater)
            listOf("L", "I", "L")
        else
            listOf("L", "I")
    },
    filters = listOf(
        methodCall("Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z")
    )
)

/**
 * Binds a button renderer, such as the live chat Shop button, to an engagement panel header button.
 */
internal object EngagementPanelHeaderButtonFingerprint : Fingerprint(
    classFingerprint = InformationButtonFingerprint,
    returnType = "V",
    parameters = listOf("Landroid/widget/ImageView;", "L"),
    filters = listOf(
        methodCall(
            smali = $$"Landroid/widget/ImageView;->setOnClickListener(Landroid/view/View$OnClickListener;)V"
        ),
        // Icon type to drawable resource.
        methodCall(
            returnType = "I",
            parameters = listOf("L")
        ),
        methodCall(
            smali = "Landroid/widget/ImageView;->setImageResource(I)V",
            location = MatchAfterWithin(5)
        )
    )
)

internal object CreateSearchSuggestionsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "I"),
    filters = listOf(
        methodCall(
            smali = "Ljava/util/Iterator;->next()Ljava/lang/Object;"
        ),
        literal(
            0,
            location = MatchAfterWithin(30)
        ),
        methodCall(
            smali = "Landroid/widget/ImageView;->setVisibility(I)V",
            location = MatchAfterWithin(10)
        ),
        literal(
            8,
            location = MatchAfterWithin(10)
        ),
        methodCall(
            smali = "Landroid/widget/ImageView;->setVisibility(I)V",
            location = MatchAfterWithin(10)
        ),
        methodCall(
            smali = "Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V",
        ),
        methodCall(
            smali = "Landroid/net/Uri;->parse(Ljava/lang/String;)Landroid/net/Uri;",
        ),
        literal(
            0,
            location = MatchAfterWithin(20)
        )
    ),
    strings = listOf("ss_rds")
)

internal object TooltipAnchorViewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/view/View;"
        ),
        resourceLiteral(ResourceType.LAYOUT, "tooltip_content_view"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "Landroid/view/View;",
            name = "inflate",
            returnType = "Landroid/view/View;",
            location = MatchAfterWithin(10)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object ThumbnailAndEmojiPickerContainerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "thumbnail_and_emoji_picker_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object InlineExtraButtonsContainerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/ViewGroup;",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "inline_extra_buttons_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object LiveChatHeartButtonContainerFingerprint : Fingerprint(
    returnType = "Landroid/view/ViewGroup;",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "lwe_heart_button_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object MoreCommentsIconFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "more_comments_icon"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object AccountListParentFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "compact_list_item")
    )
)

internal object AccountListFingerprint : Fingerprint(
    classFingerprint = AccountListParentFingerprint,
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL, AccessFlags.SYNTHETIC),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ATTR, "ytCallToAction"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "setText")
    )
)

internal object AccountMenuParentFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "account_compact_link"),
        opcode(Opcode.CONST_4, location = MatchAfterWithin(5)),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterWithin(5)),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object AccountMenuFingerprint : Fingerprint(
    classFingerprint = AccountMenuParentFingerprint,
    returnType = "V",
    filters = opcodesToFilters(
        Opcode.INVOKE_STATIC,
        Opcode.MOVE_RESULT_OBJECT,
        Opcode.INVOKE_STATIC,
        Opcode.IGET,
        Opcode.AND_INT_LIT16
    )
)

internal object AccountMenuLegacyParentFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "compact_link"),
        opcode(Opcode.CONST_4, location = MatchAfterWithin(5)),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterWithin(5)),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object AccountMenuLegacyFingerprint : Fingerprint(
    classFingerprint = AccountMenuLegacyParentFingerprint,
    returnType = "V",
    filters = opcodesToFilters(
        Opcode.INVOKE_STATIC,
        Opcode.MOVE_RESULT_OBJECT,
        Opcode.INVOKE_STATIC,
        Opcode.IGET,
        Opcode.AND_INT_LIT16
    )
)

internal object SyncButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "sync_button"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "inflate",
            returnType = "Landroid/view/View;",
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object PanelSubheaderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "panel_header"),
        resourceLiteral(ResourceType.ID, "close_button"),
        resourceLiteral(ResourceType.ID, "panel_subheader"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "removeAllViews",
            location = MatchAfterLast()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "setVisibility"
        )
    )
)

internal object JewelsButtonContainerFingerprint : Fingerprint(
    returnType = "Landroid/view/ViewGroup;",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "jewels_button_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Starts the live chat of a live chat renderer with the reload continuation data
 * of its first continuation. The match at index 2 is the read of the reload continuation data.
 */
internal object LiveChatControllerStartFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(name = "get", parameters = listOf("I"), returnType = "Ljava/lang/Object;"),
        opcode(Opcode.CHECK_CAST, MatchAfterWithin(4)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(5)),
        // Creates the continuation from the continuation data.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/Object;"),
            location = MatchAfterWithin(6)
        ),
        methodCall(definingClass = "Ljava/lang/String;", name = "equals", location = MatchAfterWithin(10))
    )
)

/**
 * Requests the chat of a continuation, when the live chat starts or its chat filter is changed.
 * The last match is the field that tells if the first response is still awaited.
 */
internal object LiveChatControllerRequestFingerprint : Fingerprint(
    classFingerprint = LiveChatControllerStartFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(smali = "Ljava/util/Collections;->singletonList(Ljava/lang/Object;)Ljava/util/List;"),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I"),
        // Requests the chat, unless the same request is in progress.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(5)),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("L"),
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Resumes a paused live chat with the continuations of its last response, which the last match reads.
 */
internal object LiveChatControllerResumeFingerprint : Fingerprint(
    classFingerprint = LiveChatControllerStartFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        // The state of a paused chat.
        literal(2, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/List;")
    )
)

/**
 * Pauses a started live chat. The responses of a paused live chat are dropped.
 */
internal object LiveChatControllerPauseFingerprint : Fingerprint(
    classFingerprint = LiveChatControllerStartFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        // The state of a started chat.
        literal(1, location = MatchAfterImmediately()),
        // The state of a paused chat.
        literal(2, location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I", location = MatchAfterImmediately())
    )
)

/**
 * Stops the live chat and clears its messages.
 */
internal object LiveChatControllerStopFingerprint : Fingerprint(
    classFingerprint = LiveChatControllerStartFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/util/List;"),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I")
    )
)

/**
 * Shows the messages of a response that was not dropped.
 */
internal object LiveChatControllerResponseFingerprint : Fingerprint(
    classFingerprint = LiveChatControllerStartFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/util/List;")
    )
)

/**
 * Shows an error message with a retry button in the live chat.
 */
internal object LiveChatControllerErrorFingerprint : Fingerprint(
    classFingerprint = LiveChatControllerStartFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/CharSequence;", "Ljava/lang/Runnable;")
)

/**
 * Starts the live chat when its panel is shown, unless the panel already shows the same chat and
 * the live chat controller is not stopped, which the last match checks.
 */
internal fun liveChatPanelStartFingerprint(controllerType: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
            returnType = "Z"
        ),
        methodCall(
            definingClass = controllerType,
            parameters = listOf(),
            returnType = "Z",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * 21.46+ Shows the live chat gift button as an overlay above a placeholder in the chat input bar.
 */
internal object LiveChatJewelsButtonOverlayFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45858211L)
    )
)

internal object HideTimeBarEntryPointContainerFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "time_bar_entry_point_tap_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * 21.23+
 *
 * Sets the visibility of the button next to the timestamp, which shows the chapter title,
 * or 'In this video' for videos without chapters.
 */
internal object TimeBarEntryPointVisibilityFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        methodCall( // If the chapter title is shown.
            definingClass = "this",
            returnType = "Z",
            parameters = listOf("Z")
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        fieldAccess( // The button.
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        methodCall( // Sets the visibility of the button.
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Z", "Z"),
            location = MatchAfterWithin(6)
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * 21.22 and lower. Legacy version of [TimeBarEntryPointVisibilityFingerprint].
 *
 * The button next to the timestamp is always shown, and the chapter title and 'In this video'
 * inside it are shown separately. Sets the visibility of the chapter title.
 */
internal object TimeBarChapterTitleVisibilityLegacyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        methodCall(smali = "Landroid/widget/TextView;->setContentDescription(Ljava/lang/CharSequence;)V"),
        fieldAccess( // The chapter title.
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        ),
        methodCall( // Sets the visibility of the chapter title.
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Z", "Z"),
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * 21.22 and lower. Legacy version of [TimeBarEntryPointVisibilityFingerprint].
 *
 * Sets the text and the visibility of 'In this video'.
 * It reads a field of the class of [TimeBarChapterTitleVisibilityLegacyFingerprint].
 */
internal object TimeBarTimelineTitleVisibilityLegacyFingerprint : Fingerprint(
    name = "accept",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(smali = "Landroid/widget/TextView;->setContentDescription(Ljava/lang/CharSequence;)V"),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = { TimeBarChapterTitleVisibilityLegacyFingerprint.originalClassDef.type }
        ),
        methodCall( // Sets the visibility of 'In this video'.
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Z", "Z")
        )
    )
)

/**
 * A row of an app bar menu.
 */
internal object ListMenuItemViewOnMeasureFingerprint : Fingerprint(
    definingClass = "Landroid/support/v7/view/menu/ListMenuItemView;",
    name = "onMeasure",
    returnType = "V",
    parameters = listOf("I", "I")
)

/**
 * Binds the chapter title shown next to the timestamp.
 */
internal object HideTimeBarChapterTitleFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "youtube_controls_bottom_ui_container"),
        resourceLiteral(ResourceType.ID, "time_bar_chapter_title"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Called while the fullscreen "More videos" panel is dragged.
 * Shows the player controls when the drag goes up while the panel is peeking.
 */
internal object ShowControlsOnRelatedPanelDragFingerprint : Fingerprint(
    classFingerprint = CreatePlayerOverviewFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        opcode(Opcode.IF_GEZ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf(),
            returnType = "V"
        ),
        opcode(Opcode.RETURN_VOID, MatchAfterImmediately())
    )
)

/**
 * Rounded box of an element in the fullscreen engagement panel, such as the channel bar.
 */
internal object MetadataHighlightsColumnMeasureFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/player/overlay/fullscreenengagement/layout/MetadataHighlightsColumnLinearLayout;",
    name = "onMeasure",
    returnType = "V",
    parameters = listOf("I", "I")
)

/**
 * Enum of the timeline marker types, such as chapters.
 */
internal object TimelineMarkerTypeFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("AD_MARKER", "LIVE_AD_MARKER", "HEATMAP_MARKER")
)

/**
 * Adds a list of timeline markers of a type with a key, such as the Base64 entity key
 * of the auto-generated chapters.
 */
internal object AddTimelineMarkersFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "L", "L"),
    filters = listOf(
        methodCall(smali = "Ljava/util/Map;->containsKey(Ljava/lang/Object;)Z"),
        methodCall(smali = "Lj$/util/DesugarCollections;->synchronizedMap(Ljava/util/Map;)Ljava/util/Map;"),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = { TimelineMarkerTypeFingerprint.originalClassDef.type },
            type = { TimelineMarkerTypeFingerprint.originalClassDef.type }
        )
    )
)

/**
 * Restores the speed when tap and hold ends. It is in the class that overrides the speed,
 * which [TapAndHoldSpeedFingerprint] reads.
 */
internal object TapAndHoldSpeedEndFingerprint : Fingerprint(
    definingClass = { TapAndHoldSpeedFingerprint.instructionMatches[6].fieldReference.type },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = { "V" },
    parameters = { listOf() }
)

/**
 * Builds the layouts of Litho texts.
 */
internal object LithoTextLayoutFingerprint : Fingerprint(
    returnType = "Landroid/text/Layout;",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "obtain"),
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "setMaxLines"),
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "build")
    ),
    strings = listOf(
        "TextLayoutBuilder",
        "Hit bug #35412, retrying with Spannables removed"
    )
)

/**
 * Matches the two RenderNext paragraph implementations. Each chooses between a single-line
 * BoringLayout and a StaticLayout.
 */
internal object RenderNextParagraphLayoutFingerprint : Fingerprint(
    isStatic = true,
    returnType = "Landroid/text/Layout;",
    parameters = listOf(
        "Ljava/lang/CharSequence;",
        "Landroid/text/TextPaint;",
        "I",
        $$"Landroid/text/Layout$Alignment;",
        "Landroid/text/TextDirectionHeuristic;",
        "Z",
        "Z",
        $$"Landroid/text/TextUtils$TruncateAt;",
        "I",
        "Z",
        "L",
        "L",
        "Ljava/lang/Integer;"
    ),
    filters = listOf(
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "obtain"),
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "setMaxLines"),
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "build")
    )
)
