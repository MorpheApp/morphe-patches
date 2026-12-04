/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.collapsedheaders

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Constructor of the top bar state used by profile and custom feed pages. The parameter is if the header starts expanded.
 */
internal object TopBarStateConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        literal(1.0f),
        fieldAccess(definingClass = "Lkotlin/ranges/IntRange;", type = "Lkotlin/ranges/IntRange;")
    )
)

/**
 * Decides if the community header starts collapsed, which Reddit does for subscribers who are not moderators.
 */
internal object SubredditHeaderCollapseFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/pager/v2/SubredditPagerViewModel;",
    returnType = "V",
    parameters = listOf("Lcom/reddit/domain/model/Subreddit;", "Z"),
    filters = listOf(
        methodCall(definingClass = "Lcom/reddit/domain/model/Subreddit;", name = "getUserIsSubscriber"),
        methodCall(definingClass = "Lkotlin/jvm/internal/Intrinsics;", name = "areEqual"),
        methodCall(definingClass = "Lcom/reddit/domain/model/Subreddit;", name = "getUserIsModerator"),
        methodCall(definingClass = "Lkotlin/jvm/internal/Intrinsics;", name = "areEqual"),
        methodCall(
            definingClass = "Lcom/reddit/screens/pager/v2/SubredditPagerV2Screen;",
            returnType = "V",
            parameters = listOf("Z")
        )
    )
)
