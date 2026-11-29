/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5577
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.suspensionbanner

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.instanceOf

/**
 * Determines whether to show the account suspension or ban banner.
 */
internal object ShouldShowSuspendedBannerFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Lkotlin/coroutines/jvm/internal/ContinuationImpl;"),
    filters = listOf(
        instanceOf($$"Lcom/reddit/safety/appeals/usersuspended/UserSuspendedBannerUtilImpl$shouldShowSuspendedBanner$1;")
    )
)
