/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.postdetails

import app.morphe.patcher.Fingerprint

/**
 * Coroutine state of the request for the posts of a feed by their ids.
 */
internal object PostsByIdsStateConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/data/remote/RemoteGqlLinkDataSource\$getHomeFeedPostsByIds\$1;",
    name = "<init>"
)
