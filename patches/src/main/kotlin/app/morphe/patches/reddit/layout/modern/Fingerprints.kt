/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.modern

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

// 2026.24.0 and earlier
internal object HomeRevampVariantFingerprint : Fingerprint(
    definingClass = "/HomeRevampVariant;",
    name = "isEnabled",
    returnType = "Z",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf()
)

internal const val FOR_YOU_FOLLOWING_VARIANT_CLASS =
    "Lcom/reddit/feeds/domain/features/ForYouFollowingVariant;"

internal const val HOME_PAGER_SCREEN_TAB_CLASS =
    "Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTab;"

private const val HOME_PAGER_SCREEN_HOME_TAB_CLASS =
    $$"Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTab$HomeTab;"

private const val HOME_PAGER_SCREEN_FOLLOWING_TAB_CLASS =
    $$"Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTab$FollowingTab;"

private const val HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS =
    "Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTabUiModel;"

private const val FOLLOWING_FEED_SCREEN_CLASS =
    "Lcom/reddit/feeds/following/impl/ui/FollowingFeedScreen;"

internal const val POPULAR_FEED_SCREEN_CLASS =
    "Lcom/reddit/feeds/popular/impl/ui/PopularFeedScreen;"

/**
 * Options of the For You and Following home variant (isEnabled, isCenterFillLayoutEnabled, ...),
 * which all return false for the control group.
 *
 * 2026.40.0+
 */
internal object ForYouFollowingVariantOptionFingerprint : Fingerprint(
    definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS,
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        opcode(Opcode.RETURN)
    )
)

/**
 * Variant of the "android_for_you_following" experiment, which shows the modern home
 * with the For You, Following and Popular tabs. Null if the user is not in the experiment.
 *
 * 2026.43.0+
 */
internal object ForYouFollowingVariantFingerprint : Fingerprint(
    returnType = FOR_YOU_FOLLOWING_VARIANT_CLASS,
    parameters = listOf(),
    filters = listOf(
        checkCast(FOR_YOU_FOLLOWING_VARIANT_CLASS),
        // The cast variant is returned directly, so it is hooked after the cast.
        opcode(Opcode.RETURN_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Creates the tab UI models of the home pager from its tabs (Home, Following, Popular).
 *
 * 2026.40.0+
 */
internal object HomePagerTabUiModelsFingerprint : Fingerprint(
    returnType = "Ljava/util/ArrayList;",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        newInstance(HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS)
    )
)

/**
 * If the For You and Following home is enabled, which reads the experiment variant.
 *
 * 2026.40.0 - 2026.42.0
 */
internal object LegacyForYouFollowingEnabledFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        checkCast(FOR_YOU_FOLLOWING_VARIANT_CLASS),
        methodCall(
            definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS,
            name = "isEnabled",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Content of the home pager, which reads the experiment variant to check if the tabs can be swiped.
 *
 * 2026.40.0 - 2026.42.0
 */
internal object LegacyForYouFollowingPagerSwipeFingerprint : Fingerprint(
    filters = listOf(
        checkCast(FOR_YOU_FOLLOWING_VARIANT_CLASS),
        methodCall(
            definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS,
            name = "isPagerSwipeEnabled",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Content of the home pager, which hides the tab bar while scrolling if the variant does not use
 * the center fill layout. The first read of the variant is used for this, and the second for the layout.
 *
 * 2026.40.0 - 2026.42.0
 */
internal object LegacyForYouFollowingTabBarAutoHideFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        checkCast(FOR_YOU_FOLLOWING_VARIANT_CLASS),
        methodCall(
            definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS,
            name = "isCenterFillLayoutEnabled",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Creates the tabs of the home pager (Home, and Following if signed in).
 *
 * 2026.40.0 - 2026.42.0
 */
internal object LegacyHomePagerTabsFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = HOME_PAGER_SCREEN_HOME_TAB_CLASS),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = HOME_PAGER_SCREEN_FOLLOWING_TAB_CLASS),
        opcode(Opcode.RETURN_OBJECT)
    )
)

/**
 * Same method as [HomePagerTabUiModelsFingerprint]. It picks the title of each tab,
 * and throws an exception for a tab it does not know.
 *
 * 2026.40.0
 */
internal object LegacyHomePagerTabTitleFingerprint : Fingerprint(
    returnType = "Ljava/util/ArrayList;",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        newInstance(HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = HOME_PAGER_SCREEN_FOLLOWING_TAB_CLASS),
        // Last instruction before the tab is created, where the code of all titles continues.
        opcode(Opcode.CONST_4),
        methodCall(
            definingClass = HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS,
            name = "<init>",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Same method as [LegacyHomePagerTabTitleFingerprint]. Tabs also have a list of trailing content,
 * such as the sort dropdown of the Following tab.
 *
 * 2026.41.0 - 2026.42.0
 */
internal object LegacyHomePagerTabTitleAndContentFingerprint : Fingerprint(
    returnType = "Ljava/util/ArrayList;",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        newInstance(HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = HOME_PAGER_SCREEN_FOLLOWING_TAB_CLASS),
        // Empty list, used for a tab without trailing content.
        opcode(Opcode.SGET_OBJECT),
        // Last instruction before the tab is created, where the code of all titles continues.
        opcode(Opcode.CONST_4),
        methodCall(
            definingClass = HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS,
            name = "<init>",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Creates the screen of a home pager tab from the tab id. Unknown ids show the home feed.
 *
 * 2026.40.0 - 2026.42.0
 */
internal object LegacyHomePagerTabScreenFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        // Tab id.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS,
            type = "Ljava/lang/String;"
        ),
        newInstance(FOLLOWING_FEED_SCREEN_CLASS),
        // First instruction after the screen of any tab is created.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/reddit/analytics/deeplink/DeepLinkAnalytics;"
        )
    )
)

/**
 * If the Popular tab is shown on the home feed. Shown for the For You name variant
 * if the user is signed in, not incognito, and the Popular tab experiment flag is on.
 *
 * 2026.43.0+
 */
internal object PopularHomeTabFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS, name = "FOR_YOU_NAME"),
        methodCall(definingClass = "Lcom/reddit/session/Session;", name = "isLoggedOut"),
        methodCall(definingClass = "Lcom/reddit/session/Session;", name = "isIncognito")
    )
)

internal const val POPULAR_HOME_TAB_VARIANT_CLASS =
    "Lcom/reddit/feeds/features/delegates/PopularHomeTabVariant;"

/**
 * 2026.49.0+
 */
internal object PopularHomeTabVariantFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = POPULAR_HOME_TAB_VARIANT_CLASS,
    parameters = listOf(),
    filters = listOf(
        fieldAccess(definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS, name = "FOR_YOU_NAME"),
        methodCall(definingClass = "Lcom/reddit/session/Session;", name = "isLoggedOut")
    )
)

/**
 * If the tabs of the home feed can be switched by swiping. False for every variant of 2026.43.0+.
 *
 * 2026.40.0+
 */
internal object PagerSwipeEnabledFingerprint : Fingerprint(
    definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS,
    name = "isPagerSwipeEnabled",
    returnType = "Z",
    parameters = listOf()
)

private const val HOME_PAGER_COMPOSE_PACKAGE =
    "Lcom/reddit/feedslegacy/switcher/impl/homepager/compose/"

private const val HOME_PAGER_SCREEN_CLASS =
    "${HOME_PAGER_COMPOSE_PACKAGE}HomePagerScreen;"

private const val FEED_SELECTION_SOURCE_CLASS =
    $$"Lcom/reddit/feedslegacy/switcher/impl/homepager/HomePagerScreenContract$FeedSelectionSource;"

/**
 * Tab bar of the home feed tabs. The first parameter is the list of tab models,
 * and the third parameter is the click handler of the tabs.
 *
 * 2026.40.0+
 */
internal object HomeTabBarContentFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS),
        string("home_tab_bar")
    )
)

/**
 * Home pager content that converts the list of tab models to the list type of the tab bar.
 *
 * 2026.40.0+
 */
internal object HomeTabListConversionFingerprint : Fingerprint(
    definingClass = HOME_PAGER_SCREEN_CLASS,
    returnType = "V",
    filters = listOf(
        methodCall(definingClass = HOME_PAGER_SCREEN_CLASS, parameters = listOf(), returnType = "Ljava/util/List;"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/Iterable;"),
            returnType = { HomeTabBarContentFingerprint.originalMethod.parameterTypes.first().toString() },
            location = MatchAfterWithin(5)
        ),
        methodCall(definingClass = FOR_YOU_FOLLOWING_VARIANT_CLASS, name = "isCenterFillLayoutEnabled")
    )
)

internal object HomeTabModelConstructorFingerprint : Fingerprint(
    definingClass = HOME_PAGER_SCREEN_TAB_UI_MODEL_CLASS,
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = HOME_PAGER_SCREEN_TAB_CLASS)
    )
)

/**
 * Click handler of the home feed tabs, with the home pager screen as its first field.
 *
 * 2026.40.0+
 */
internal object HomeTabClickFingerprint : Fingerprint(
    definingClass = HOME_PAGER_COMPOSE_PACKAGE,
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(definingClass = "Ljava/lang/Integer;", name = "intValue"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = HOME_PAGER_SCREEN_CLASS),
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = FEED_SELECTION_SOURCE_CLASS, name = "FEED_PILLS")
    )
)
