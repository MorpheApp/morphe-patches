/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7238
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.profile.hidden

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

private const val POSTS_STATE =
    $$"Lcom/reddit/profile/submittedpostsfeed/data/SubmittedPostsFeedPagingDataSource$getPagedData$1;"
private const val COMMENTS_STATE =
    $$"Lcom/reddit/profile/submittedcommentsfeed/data/SubmittedCommentsFeedPagingDataSource$getPagedData$1;"
private const val SEARCH_STATE = "Lcom/reddit/search/remote/RedditRemoteSearchGqlDataSource"
private const val MAPPER_STATE =
    $$"Lcom/reddit/feeds/impl/data/mapper/link/RedditListingFeedElementMapper$getFeedElements$1;"

/**
 * A suspend method, found by the state object it creates. The matches are the field of the state
 * that tells the method to reuse it, and the constructor of the state.
 */
private fun suspendMethodFingerprint(stateClass: String) = Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = stateClass, type = "I"),
        methodCall(definingClass = stateClass, name = "<init>", location = MatchAfterWithin(10))
    )
)

internal val PostsLoaderFingerprint = suspendMethodFingerprint(POSTS_STATE)

internal val CommentsLoaderFingerprint = suspendMethodFingerprint(COMMENTS_STATE)

internal val SearchPostsFingerprint = suspendMethodFingerprint($$"$$SEARCH_STATE$searchPosts$1;")

internal val SearchCommentsFingerprint = suspendMethodFingerprint($$"$$SEARCH_STATE$searchComments$1;")

internal val FeedElementMapperFingerprint = suspendMethodFingerprint(MAPPER_STATE)

/** The post search, where it wraps the results of a search that did not fail. */
internal fun searchSuccessFingerprint(resultsClass: String) = Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        methodCall(definingClass = $$"$$SEARCH_STATE$searchPosts$1;", name = "<init>"),
        methodCall(definingClass = resultsClass, name = "<init>"),
        methodCall(name = "<init>", parameters = listOf("Ljava/lang/Object;"), location = MatchAfterWithin(3))
    )
)

/** The constructor of the search result wrapper, storing the wrapped value. */
internal fun wrappedValueFingerprint(wrapperClass: String) = Fingerprint(
    definingClass = wrapperClass,
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this")
    )
)

internal val ContinuationInterceptedFingerprint = Fingerprint(
    definingClass = "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
    name = "intercepted",
    parameters = listOf()
)

/** A method creating the data source of a profile tab, using the dependency component. */
internal fun profileFeedFactoryFingerprint(dataSourceClass: String) = Fingerprint(
    filters = listOf(
        methodCall(definingClass = dataSourceClass, name = "<init>")
    )
)

/** Places where a lazy dependency of the component is read and used as the given type. */
internal fun lazyDependencyFingerprint(type: String) = Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        methodCall(name = "getValue", parameters = listOf(), location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // The value can be moved to a high register before it is cast.
        checkCast(type, location = MatchAfterWithin(3))
    )
)

private fun toStringFingerprint(vararg filters: InstructionFilter) = Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = filters.toList()
)

/** A read of a field of the class itself, shortly after the previous filter. */
private fun ownField(type: String? = null, opcode: Opcode = Opcode.IGET_OBJECT) = fieldAccess(
    opcode = opcode,
    definingClass = "this",
    type = type,
    location = MatchAfterWithin(8)
)

internal val PageParamsToStringFingerprint = toStringFingerprint(
    string("FeedPageParams(key="),
    ownField("Ljava/lang/String;")
)

internal val PageToStringFingerprint = toStringFingerprint(
    string("PagedData(data="),
    ownField("Ljava/lang/String;"), // Next key.
    ownField("Ljava/util/List;"), // Elements.
    ownField(), // Sort.
    string(", adDistance="),
    ownField("Ljava/lang/Integer;"),
    string(", prefetchDistance="),
    ownField("Ljava/lang/Integer;")
)

internal val NoContentBannerToStringFingerprint = toStringFingerprint(
    string("ProfileNoContentBannerElement(identifier="),
    string(", profileNoContentType="),
    ownField(),
    string(", username="),
    ownField("Ljava/lang/String;")
)

internal val SearchResultsToStringFingerprint = toStringFingerprint(
    string("SearchQueryData(results="),
    ownField("Ljava/lang/String;"), // Cursor.
    ownField("Ljava/util/List;") // Results.
)

internal val SearchCommentToStringFingerprint = toStringFingerprint(
    string("SearchComment(commentId="),
    ownField("Ljava/lang/String;"), // Id.
    string(", createdAt="),
    ownField("J", Opcode.IGET_WIDE),
    string(", score="),
    ownField("I", Opcode.IGET),
    string(", isScoreHidden="),
    ownField("Z", Opcode.IGET_BOOLEAN),
    string(", content="),
    ownField(),
    string(", postInfo="),
    ownField()
)

internal val SearchCommentContentToStringFingerprint = toStringFingerprint(
    string("Content(markdown="),
    ownField("Ljava/lang/String;"),
    string(", isTranslated=")
)

internal val SearchPostInfoToStringFingerprint = toStringFingerprint(
    string("PostInfo(postIdentifier="),
    ownField("Ljava/lang/String;"), // Post id.
    string(", createdUtc="),
    ownField("Ljava/lang/String;"),
    ownField("Ljava/lang/String;"), // Title.
    string(", subredditNamePrefixed="),
    ownField("Ljava/lang/String;")
)

internal val CommentFeedElementToStringFingerprint = toStringFingerprint(
    string("ProfileCommentFeedElement(identifier=")
)

internal val CommentHolderElementToStringFingerprint = toStringFingerprint(
    string("CommentHolderElement(identifier=")
)
