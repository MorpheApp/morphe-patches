/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5577
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.suspensionbanner

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.instanceOf
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * Decides whether Home and Inbox show the account suspension banner.
 * Reddit 2026.37.0 and newer.
 */
internal object ShouldShowSuspendedBannerFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Lkotlin/coroutines/jvm/internal/ContinuationImpl;"),
    filters = listOf(
        instanceOf($$"Lcom/reddit/safety/appeals/usersuspended/UserSuspendedBannerUtilImpl$shouldShowSuspendedBanner$1;")
    )
)

private fun isSuspendedFilters() = listOf(
    methodCall(name = "isSuspended", returnType = "Z"),
    opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
)

/**
 * Shows the suspension banner on Home if the account is suspended.
 * Before 2026.37.0.
 */
internal object HomeSuspendedBannerLegacyFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/feedslegacy/switcher/impl/homepager/HomePagerScreenPresenter$checkSuspendedReasonForAccount$1$1;",
    name = "invokeSuspend",
    returnType = "Ljava/lang/Object;",
    filters = isSuspendedFilters()
)

/**
 * Creates the Inbox view and shows the suspension banner if the account is suspended.
 * Before 2026.37.0.
 */
internal object InboxSuspendedBannerLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/notification/impl/ui/pager/InboxTabPagerScreen;",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    filters = listOf(string("userSuspendedBannerUtil")) + isSuspendedFilters()
)
