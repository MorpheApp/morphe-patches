/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.postdetails

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.Opcode

private const val FETCH_AND_PERSIST_LINKS_CONTINUATION =
    $$"Lcom/reddit/feeds/impl/data/RedditFeedLinkRepository$fetchAndPersistLinks$1;"

private const val GET_REMOTE_HOME_FEED_LINKS_CONTINUATION =
    $$"Lcom/reddit/link/impl/data/repository/RedditLinkRepository$getRemoteHomeFeedLinks$1;"

/**
 * RedditLinkRepository.getRemoteHomeFeedLinks, which requests full posts by their ids.
 */
internal object GetRemoteHomeFeedLinksFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/link/impl/data/repository/",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/util/List;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"
    ),
    filters = listOf(
        newInstance(GET_REMOTE_HOME_FEED_LINKS_CONTINUATION),
        methodCall(
            definingClass = GET_REMOTE_HOME_FEED_LINKS_CONTINUATION,
            name = "<init>"
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/coroutines/intrinsics/CoroutineSingletons;",
            name = "COROUTINE_SUSPENDED"
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = GET_REMOTE_HOME_FEED_LINKS_CONTINUATION,
            name = "label",
            type = "I"
        ),
        // Value of the successful result.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/Object;"
        ),
        checkCast(
            "Lcom/reddit/domain/model/listing/Listing;",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * RedditFeedLinkRepository.fetchAndPersistLinks, which loads the full posts
 * of a feed page after the page is shown.
 */
internal object FetchAndPersistLinksFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/impl/data/",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        newInstance(FETCH_AND_PERSIST_LINKS_CONTINUATION),
        // Link repository, which is created the first time it is used.
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "L"
        ),
        checkCast(
            type = { GetRemoteHomeFeedLinksFingerprint.originalClassDef },
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * The feed pagers have this repository as a constructor parameter,
 * so it is created before the first page of a feed is processed.
 */
internal object FeedLinkRepositoryConstructorFingerprint : Fingerprint(
    classFingerprint = FetchAndPersistLinksFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)
