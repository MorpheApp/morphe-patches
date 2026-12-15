/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.viewedposts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.instanceOf
import app.morphe.patcher.string

/**
 * Marks a post as read when the user opens it.
 */
internal object MarkLinkAsReadFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/lang/String;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"
    ),
    filters = listOf(
        instanceOf("Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$markLinkAsRead\$1;")
    )
)

/**
 * Marks posts as seen when they are visible in a feed.
 */
internal object MarkLinksAsSeenFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/util/List;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"
    ),
    filters = listOf(
        instanceOf("Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$markLinksAsSeen\$1;")
    )
)

/**
 * Sets the active session, also when the app starts.
 */
internal object SwitchSessionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Lcom/reddit/session/Session;",
        "Z",
        "Z",
        "Z",
        "Lcom/reddit/session/manager/storage/ExplicitLogoutStateChange;"
    ),
    filters = listOf(
        string("active_session_mode")
    )
)
