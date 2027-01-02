/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.mediaviewer

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Media viewer (full bleed player) activity.
 */
private const val MEDIA_VIEWER_ACTIVITY = "Lcom/reddit/fullbleedplayer/common/FbpActivity;"

internal object MediaViewerOnResumeFingerprint : Fingerprint(
    definingClass = MEDIA_VIEWER_ACTIVITY,
    name = "onResume",
    returnType = "V",
    parameters = emptyList()
)

internal object MediaViewerFinishAfterTransitionFingerprint : Fingerprint(
    definingClass = MEDIA_VIEWER_ACTIVITY,
    name = "finishAfterTransition",
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "finishAfterTransition")
    )
)

/**
 * Composable of the media viewer (full bleed player) caption, user info and action bar.
 */
internal object MediaViewerChromeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("userInfoAndActionBarAlpha")
    )
)

/**
 * toString of the media viewer chrome state, which logs whether the overlay is visible.
 */
internal object FullBleedChromeStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("FullBleedChromeState(userViewState="),
        string(", isVisible="),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Screen level composable of the media viewer, which reads the chrome state of the current post.
 */
internal object ActiveMediaViewerChromeFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        methodCall(
            returnType = { FullBleedChromeStateToStringFingerprint.originalClassDef.type },
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            { FullBleedChromeStateToStringFingerprint.instructionMatches.last().fieldReference },
            opcode = Opcode.IGET_BOOLEAN,
            location = MatchAfterWithin(42)
        ),
        methodCall(
            definingClass = "Lcom/reddit/fullbleedplayer/FbpVideoControls;",
            name = "isSeekbarDocked",
            location = MatchAfterWithin(49)
        )
    )
)

/**
 * Creates the media viewer chrome state of a post, when it is shown in the media viewer.
 */
internal object CreateFullBleedChromeStateFingerprint : Fingerprint(
    returnType = { FullBleedChromeStateToStringFingerprint.originalClassDef.type },
    parameters = listOf("Lcom/reddit/domain/model/Link;", "L", "Ljava/lang/String;", "Ljava/lang/String;"),
    filters = listOf(
        newInstance(type = { FullBleedChromeStateToStringFingerprint.originalClassDef.type })
    )
)

/**
 * Media viewer pager. When the comments sheet is hidden, a dock with the "See the conversation"
 * button is shown below the media, and the pager is padded at the bottom to make room for it:
 * 60dp, plus room for a docked seekbar.
 */
internal object JoinConversationDockFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        methodCall(
            definingClass = "Lcom/reddit/fullbleedplayer/FbpVideoControls;",
            name = "isSeekbarDocked"
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        // Whether the dock is shown.
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(3)),
        literal(60, listOf(Opcode.ADD_INT_LIT8))
    )
)

/**
 * Media viewer bottom controls before 2026.32.0. The "See the conversation" button is drawn
 * below the video controls when the flag checked right after the controls is set.
 */
internal object JoinConversationButtonLegacyFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        string("bottom_controls"),
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(6)),
        string("joinConversationScrubAlpha", location = MatchAfterWithin(20))
    )
)

/**
 * Page of the media viewer pager. Pages are padded for the navigation bar at the bottom,
 * and for the status bar at the top, except images and videos.
 */
internal object MediaViewerPageFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = "Lcom/reddit/fullbleedplayer/FbpVideoControls;",
            name = "isSeekbarDocked"
        ),
        fieldAccess(
            definingClass = "Landroid/content/res/Configuration;",
            name = "orientation",
            location = MatchAfterWithin(6)
        ),
        // Navigation bar padding.
        methodCall(
            parameters = listOf("L"),
            returnType = "L",
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
        ),
        // Images and videos skip the status bar padding.
        opcode(Opcode.IF_NEZ, location = MatchAfterWithin(3)),
        // Status bar padding.
        methodCall(
            parameters = listOf("L"),
            returnType = "L",
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Test tags of the media viewer screen and pagers, each drawn with the theme background color.
 * Video pages don't draw their own background, so the pager color shows around them.
 */
internal val MEDIA_VIEWER_BACKGROUND_TAGS = listOf(
    "fbp_screen",
    "fbp_screen_horizontal_pager",
    "fbp_horizontal_pager"
)

// Modifier.background(color, shape).
internal val mediaViewerBackgroundCallFilter = methodCall(
    parameters = listOf("L", "J", "L"),
    opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
)

/**
 * Bottom sheet menu host around the media viewer pager, with the theme background color.
 * It covers the page area between the system bars.
 */
internal object MediaViewerBottomSheetMenuFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        anyInstruction(
            newInstance($$"Lcom/reddit/fullbleedplayer/ui/composables/BottomSheetMenuKt$BottomSheetMenu$2$1;"),
            // Renamed in 2026.53.0.
            newInstance($$"Lcom/reddit/fullbleedplayer/ui/composables/BottomSheetMenuKt$FbpOverflowSheet$2$1;")
        ),
        mediaViewerBackgroundCallFilter
    )
)

/**
 * Top fade of a media viewer page, a gradient from the theme background color. Since 2026.26.0.
 */
internal object MediaViewerTopGradientFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/fullbleedplayer/ui/composables/a;",
    returnType = "V",
    filters = listOf(
        literal(80f),
        methodCall(
            definingClass = "Ljava/util/Arrays;",
            name = "asList"
        )
    )
)

/**
 * Video player shared by the feed and the media viewer.
 * Its background is black, or the theme background color with some experiments since 2026.20.0.
 */
internal object VideoPlayerBackgroundFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(
            definingClass = "Lcom/reddit/features/VideoThumbnailFadeInVariant;",
            name = "CONTROL"
        ),
        methodCall(
            returnType = "Ljava/lang/Object;",
            parameters = listOf("L"),
            opcode = Opcode.INVOKE_VIRTUAL
        ),
        mediaViewerBackgroundCallFilter
    )
)

/**
 * Static initializer of the Android composition locals, which creates LocalContext.
 */
internal object LocalContextFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt;",
    name = "<clinit>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = $$"Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt$LocalContext$1;",
            name = "INSTANCE"
        ),
        // LocalContext field.
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(2)
        )
    )
)

/**
 * Media viewer chrome before 2026.37.0. Right after building the fade gradient from an array of
 * (position, color) pairs, Reddit can swap in a darker static gradient.
 */
internal object MediaViewerChromeLegacyFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            parameters = listOf("[Lkotlin/Pair;", "I"),
            returnType = "L",
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // The darker gradient.
        fieldAccess(opcode = Opcode.SGET_OBJECT, location = MatchAfterImmediately()),
        string("userInfoAndActionBarAlpha")
    )
)

// Color.copy(alpha) calls that construct the fade's color stops.
internal val mediaViewerFadeAlphaFilter = methodCall(
    parameters = listOf("F", "J"),
    returnType = "J",
    opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
)

// Color.copy(alpha) calls before 2026.45.0, with the alpha as the last parameter.
internal val mediaViewerFadeAlphaLegacyFilter = methodCall(
    parameters = listOf("J", "F"),
    returnType = "J",
    opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
)

/**
 * Lazy value of whether the media viewer chains posts vertically (swipe up for the next post),
 * instead of horizontally.
 */
internal object VerticalChainingFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            definingClass = "Lcom/reddit/fullbleedplayer/FbpRedesignM3Variant;",
            name = "VERTICAL_CHAINING"
        ),
        methodCall(
            smali = "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Media viewer pager state constructor, which calls the vertical chaining flag getter.
 * Used before Reddit 2026.37.0, where the flag is a plain getter.
 */
internal object VerticalChainingLegacyFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    filters = listOf(
        methodCall(returnType = "Z", parameters = listOf()),
        methodCall(
            smali = "Lcom/reddit/domain/model/media/MediaContext;->isImage()Z",
            location = MatchAfterWithin(10)
        ),
        newInstance("Lcom/reddit/fullbleedplayer/data/viewstateproducers/PagerStateProducer\$1;")
    )
)

private const val MEDIA_CONTEXT_CLASS = "Lcom/reddit/domain/model/media/MediaContext;"

private fun recommendedPostsRequestFilters(endpointClass: String) = listOf(
    methodCall(definingClass = MEDIA_CONTEXT_CLASS, name = "getSeedSubredditIds"),
    anyInstruction(
        methodCall(definingClass = MEDIA_CONTEXT_CLASS, name = "getListingType"),
        // 2026.50.0+ gets the listing type with a method of the data source.
        methodCall(
            definingClass = "this",
            parameters = listOf(MEDIA_CONTEXT_CLASS),
            returnType = "Lcom/reddit/listing/common/ListingType;"
        )
    ),
    fieldAccess(definingClass = endpointClass, name = "COMMUNITY"),
    methodCall(definingClass = "Lcom/reddit/domain/model/listing/Listing;", name = "<init>")
)

/**
 * RemoteGqlLinkDataSource.getRecommendedMedia, which loads the posts of the media viewer.
 */
internal object RecommendedMediaRequestFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = recommendedPostsRequestFilters("Lcom/reddit/type/MediaFeedEndpoint;")
)

/**
 * RemoteGqlLinkDataSource.getRecommendedVideos, which loads the posts of the video viewer.
 */
internal object RecommendedVideosRequestFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = recommendedPostsRequestFilters("Lcom/reddit/type/VideoFeedEndpoint;")
)

internal object IsHideOverlayIncludedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/HideMediaViewerComponentsPatch;",
    name = "isHideOverlayIncluded"
)

internal object IsHideStatusBarIncludedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/HideMediaViewerComponentsPatch;",
    name = "isHideStatusBarIncluded"
)
