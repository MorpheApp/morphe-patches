/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7238
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.profile.hidden

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

private const val LOAD_POSTS_STATE_CLASS =
    $$"Lcom/reddit/profile/submittedpostsfeed/data/SubmittedPostsFeedPagingDataSource$getPagedData$1;"
private const val LOAD_COMMENTS_STATE_CLASS =
    $$"Lcom/reddit/profile/submittedcommentsfeed/data/SubmittedCommentsFeedPagingDataSource$getPagedData$1;"
private const val SEARCH_POSTS_STATE_CLASS =
    $$"Lcom/reddit/search/remote/RedditRemoteSearchGqlDataSource$searchPosts$1;"
private const val SEARCH_COMMENTS_STATE_CLASS =
    $$"Lcom/reddit/search/remote/RedditRemoteSearchGqlDataSource$searchComments$1;"
private const val GET_FEED_ELEMENTS_STATE_CLASS =
    $$"Lcom/reddit/feeds/impl/data/mapper/link/RedditListingFeedElementMapper$getFeedElements$1;"

/**
 * Loads a page of the Posts tab of a profile.
 */
internal object LoadPostsPageFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L", "L"),
    filters = listOf(
        methodCall(definingClass = LOAD_POSTS_STATE_CLASS, name = "<init>"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(
            parameters = listOf(),
            returnType = "Lcom/reddit/type/FeedLayout;",
            // The provider of the sort order is used the same way a few instructions earlier.
            location = MatchAfterWithin(2)
        ),
        // Removes the elements that earlier pages already have.
        methodCall(
            parameters = listOf("L", "I", "Ljava/lang/String;"),
            returnType = "L"
        )
    )
)

/**
 * Loads a page of the Comments tab of a profile.
 */
internal object LoadCommentsPageFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L", "L"),
    filters = listOf(
        methodCall(definingClass = LOAD_COMMENTS_STATE_CLASS, name = "<init>"),
        // Removes the elements that earlier pages already have.
        methodCall(
            parameters = listOf("L", "I", "Ljava/lang/String;"),
            returnType = "L"
        )
    )
)

internal object SearchPostsFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = SEARCH_POSTS_STATE_CLASS,
            name = "label"
        ),
        methodCall(definingClass = SEARCH_POSTS_STATE_CLASS, name = "<init>"),
        methodCall(
            definingClass = { SearchResultsToStringFingerprint.originalClassDef.type },
            name = "<init>"
        ),
        // Wraps the results of a search that did not fail.
        methodCall(
            name = "<init>",
            parameters = listOf("Ljava/lang/Object;"),
            location = MatchAfterWithin(5)
        )
    )
)

internal object SearchCommentsFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = SEARCH_COMMENTS_STATE_CLASS,
            name = "label"
        ),
        methodCall(definingClass = SEARCH_COMMENTS_STATE_CLASS, name = "<init>")
    )
)

internal object SearchSuccessConstructorFingerprint : Fingerprint(
    definingClass = { SearchPostsFingerprint.instructionMatches.last().methodReference.definingClass },
    name = "<init>",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this")
    )
)

/**
 * Constructor with default arguments.
 */
internal object SearchContextConstructorFingerprint : Fingerprint(
    definingClass = { SearchPostsFingerprint.originalMethod.parameterTypes[1] },
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/Boolean;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/Boolean;",
        "Ljava/lang/Boolean;",
        "Lcom/reddit/search/analytics/SearchStructureType;",
        "Lcom/reddit/domain/model/search/SearchCorrelation;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "I"
    )
)

/**
 * The other constructors call this one.
 */
internal object SearchCorrelationConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/domain/model/search/SearchCorrelation;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/domain/model/search/OriginElement;"
        )
    )
)

/**
 * Creates the feed elements of posts.
 */
internal object GetFeedElementsFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = GET_FEED_ELEMENTS_STATE_CLASS,
            name = "label"
        ),
        methodCall(definingClass = GET_FEED_ELEMENTS_STATE_CLASS, name = "<init>")
    )
)

internal object ContinuationInterceptedFingerprint : Fingerprint(
    definingClass = "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
    name = "intercepted",
    parameters = listOf()
)

/**
 * Methods that get the search data source from the dependency component.
 */
internal object SearchDependencyFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        // Is always called on the field, and other dependencies are read before and after it.
        methodCall(name = "getValue", parameters = listOf(), location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        checkCast(
            type = { SearchPostsFingerprint.originalClassDef.interfaces.single() },
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Methods that get the feed element mapper from the dependency component.
 */
internal object FeedElementMapperDependencyFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        // Is always called on the field, and other dependencies are read before and after it.
        methodCall(name = "getValue", parameters = listOf(), location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        checkCast(
            type = { GetFeedElementsFingerprint.originalClassDef },
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Creates the data source of the Posts tab. Uses the dependency component.
 */
internal object CreatePostsFeedFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(
        newInstance(type = { LoadPostsPageFingerprint.originalClassDef }),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = {
                SearchDependencyFingerprint.matchAll().first()
                    .instructionMatches.first().fieldReference.definingClass
            },
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Creates the data source of the Comments tab. Uses the dependency component.
 */
internal object CreateCommentsFeedFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(
        newInstance(type = { LoadCommentsPageFingerprint.originalClassDef }),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = {
                SearchDependencyFingerprint.matchAll().first()
                    .instructionMatches.first().fieldReference.definingClass
            },
            location = MatchAfterWithin(10)
        )
    )
)

internal object PageParamsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("FeedPageParams(key="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string(", currentFeedSize="),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I")
    )
)

internal object PageToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("PagedData(data="),
        // Next key.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        // Elements.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/List;"),
        // Sort.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        string(", adDistance="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/Integer;"),
        string(", prefetchDistance="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/Integer;")
    )
)

internal object PageConstructorFingerprint : Fingerprint(
    classFingerprint = PageToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Ljava/util/List;", // Elements.
        "Ljava/lang/String;", // Next key.
        "L", // Sort.
        "Ljava/lang/Integer;", // Ad distance.
        "Ljava/lang/Integer;", // Prefetch distance.
        "Ljava/util/List;" // Errors.
    )
)

internal object NoContentBannerToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("ProfileNoContentBannerElement(identifier="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/type/ProfileNoContentType;"
        ),
        string(", username="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object SearchResultsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("SearchQueryData(results="),
        // Cursor of the next page.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        // Results.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/List;")
    )
)

internal object SearchCommentToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("SearchComment(commentId="),
        // Id.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string(", createdAt="),
        fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = "this", type = "J"),
        string(", score="),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        string(", isScoreHidden="),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z"),
        string(", content="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        string(", postInfo="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this")
    )
)

internal object SearchCommentContentToStringFingerprint : Fingerprint(
    definingClass = { SearchCommentToStringFingerprint.instructionMatches[9].fieldReference.type },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Content(markdown="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object SearchCommentPostToStringFingerprint : Fingerprint(
    definingClass = { SearchCommentToStringFingerprint.instructionMatches[11].fieldReference.type },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("PostInfo(postIdentifier="),
        // Post id.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string(", createdUtc="),
        // Post id with the prefix of its kind.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        // Title.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string(", subredditNamePrefixed="),
        // Subreddit name.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        // Subreddit name with the r/ or u/ prefix.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object CommentElementToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("ProfileCommentFeedElement(identifier=")
    )
)

internal object CommentElementConstructorFingerprint : Fingerprint(
    classFingerprint = CommentElementToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;", // Comment id.
        "Ljava/time/Instant;", // Creation time.
        "Ljava/lang/Float;", // Score.
        "Ljava/lang/String;", // Markdown.
        "Ljava/lang/String;", // Subreddit name.
        "Ljava/lang/String;", // Post id.
        "Ljava/lang/String;", // Post title.
        "Lcom/reddit/type/VoteState;",
        "Z", // If the overflow menu is shown.
        "L" // Media.
    )
)

internal object CommentHolderElementToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("CommentHolderElement(identifier=")
    )
)

internal object CommentHolderElementConstructorFingerprint : Fingerprint(
    classFingerprint = CommentHolderElementToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;", // Comment id.
        "L", // Comment element.
        "L" // Element below the comment.
    )
)
