/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5272
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.glassnav

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.misc.version.is_2026_50_0_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val BOTTOM_NAV_SCREEN_CLASS = "Lcom/reddit/launch/bottomnav/BottomNavScreen;"
private const val BOTTOM_NAV_WIDGET_CLASS = "Lcom/reddit/widget/bottomnav/a;"

internal object BottomNavBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        // Modifier.drawWithContent
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "Lkotlin/jvm/functions/Function1;"),
            returnType = "L"
        ),
        string("bottom_nav", location = MatchAfterWithin(40)),
        // Surface
        methodCall(
            parameters = listOf("L", "L", "F", "J", "L", "Lkotlin/jvm/functions/Function2;", "L", "I", "I"),
            returnType = "V",
            location = MatchAfterWithin(40)
        )
    )
)

/**
 * Row of buttons in the bottom navigation bar, with a height of 50dp.
 */
internal object BottomNavRowHeightFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        literal(28f),
        literal(50f),
        // Modifier.height
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Height of the bottom navigation bar, which is the row of buttons (50dp)
 * plus the system navigation bar below it.
 */
internal object BottomNavBarHeightFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET,
            definingClass = BOTTOM_NAV_WIDGET_CLASS,
            type = "I"
        ),
        literal(50f, location = MatchAfterWithin(15)),
        opcode(Opcode.ADD_FLOAT_2ADDR, location = MatchAfterWithin(5))
    )
)

/**
 * Content of the side rail. The buttons are spaced evenly if the rail is not tall enough.
 */
internal object SideNavRailContentFingerprint : Fingerprint(
    filters = listOf(
        literal(500f),
        // Dp.compareTo
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("F", "F"),
            returnType = "I",
            location = MatchAfterWithin(5)
        ),
        // Arrangement.spacedBy
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("F", "Z", "L")
        ),
        // Modifier of the column with the buttons.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "Landroidx/compose/ui/b;",
            parameters = listOf("L", "L"),
            returnType = "L"
        ),
        literal(64f),
        literal(48f, location = MatchAfterWithin(10)),
        // Label of a button and if it is shown. Also used by the bottom navigation bar.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("Ljava/lang/String;", "Z")
        )
    )
)

/**
 * A color of the theme, used as the background of a modifier.
 * 2026.50.0+ reads the palette of the theme with a getter instead of a field.
 */
private val themeBackgroundFilters = listOf(
    checkCast("L"),
    anyInstruction(
        opcode(Opcode.IGET_OBJECT),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "L"
        ),
        location = MatchAfterImmediately()
    ),
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        parameters = listOf(),
        returnType = "J",
        location = MatchAfterWithin(5)
    ),
    opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
    // Modifier.background
    methodCall(
        opcode = Opcode.INVOKE_STATIC,
        parameters = listOf("L", "J", "L"),
        returnType = "L",
        location = MatchAfterWithin(5)
    )
)

private val bottomNavBackdropFilters = themeBackgroundFilters + methodCall(
    // Modifier.graphicsLayer
    definingClass = "Landroidx/compose/ui/graphics/d;",
    parameters = listOf("L", "Lkotlin/jvm/functions/Function1;"),
    location = MatchAfterWithin(40)
)

/**
 * 2026.47.0+
 */
internal object BottomNavBackdropFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Lkotlin/jvm/functions/Function0;",
        "Z",
        "L",
        "L",
        "Landroidx/compose/runtime/internal/a;",
        "L",
        "I"
    ),
    filters = bottomNavBackdropFilters
)

/**
 * 2026.46.0 and lower.
 */
internal object BottomNavBackdropLegacyFingerprint : Fingerprint(
    definingClass = BOTTOM_NAV_SCREEN_CLASS,
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = bottomNavBackdropFilters
)

internal object RailBackgroundFingerprint : Fingerprint(
    definingClass = BOTTOM_NAV_SCREEN_CLASS,
    returnType = "V",
    filters = listOf(
        newInstance($$"Lcom/reddit/launch/bottomnav/BottomNavScreen$NavStackHostContent$2$1;")
    ) + themeBackgroundFilters
)

/**
 * Host of all screens that are behind the bottom navigation bar.
 * Matches 2 methods with 2026.46.0 and lower, because the layouts with and without
 * the side rail each have their own copy.
 */
internal object BottomNavStackHostFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = BOTTOM_NAV_SCREEN_CLASS,
            type = "Lcom/reddit/navstack/"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            definingClass = "Lcom/reddit/navstack/",
            parameters = listOf("L", "L", "Z", "L", "L", "I", "I"),
            returnType = "V"
        )
    )
)

private object NavScreenContentStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string(
            "NavScreenContentState(showBottomNav=",
            comparison = StringComparisonType.STARTS_WITH
        ),
    )
)

/**
 * 2026.47.0+
 *
 * The first two parameters are showBottomNav and padContentForBottomNav.
 * 2026.49.0 adds a parameter at the end.
 */
internal object NavScreenContentStateConstructorFingerprint : Fingerprint(
    classFingerprint = NavScreenContentStateToStringFingerprint,
    name = "<init>"
)

/**
 * 2026.47.0+
 *
 * Composable of each screen in the navigation stack of the navigation bar screen.
 * Builds the [NavScreenContentStateConstructorFingerprint] state of the screen.
 */
internal object NavScreenContentFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        checkCast("Lcom/reddit/screen/BaseScreen;"),
        string("bottomNavAccessibilityFeatures"),
        methodCall(definingClass = "Lcom/reddit/screen/BaseScreen;", parameters = emptyList(), returnType = "L"),
        // If the content ends above the navigation bar.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN),
        newInstance({ NavScreenContentStateToStringFingerprint.originalClassDef.type })
    )
)

/**
 * Same as [NavScreenContentFingerprint] before 2026.47.0, which pads the content of the screen itself.
 */
internal object NavScreenContentLegacyFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("bottomNavAccessibilityFeatures"),
        checkCast("Lcom/reddit/screen/BaseScreen;"),
        // If the navigation bar is shown.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN),
        methodCall(definingClass = "Lcom/reddit/screen/BaseScreen;", parameters = emptyList(), returnType = "L"),
        // If the content ends above the navigation bar.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN),
        literal(50f)
    )
)

internal object CustomFeedsListFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/customfeed/mine/MyCustomFeedsScreen;",
    returnType = "Landroid/view/View;",
    filters = listOf(
        methodCall(definingClass = "Landroidx/recyclerview/widget/RecyclerView;", name = "setLayoutManager")
    )
)

/**
 * Communities tab of a custom feed.
 */
internal object CustomFeedCommunitiesListFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/customfeed/communitylist/CustomFeedCommunityListScreen;",
    returnType = "Landroid/view/View;",
    filters = listOf(
        methodCall(definingClass = "Landroidx/recyclerview/widget/RecyclerView;", name = "setLayoutManager")
    )
)

/**
 * Composable that shows a feed as a list, with the height of the system navigation bar as the bottom padding.
 */
internal object FeedBottomPaddingFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/composables/feed/",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        // Density.toDp
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("I"),
            returnType = "F"
        ),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        methodCall(definingClass = "Lcom/google/accompanist/swiperefresh/")
    )
)

internal object ToastBottomPaddingFingerprint : Fingerprint(
    filters = listOf(
        string("Toast bottom padding"),
        methodCall(
            definingClass = "Landroidx/compose/animation/core/",
            parameters = listOf("F", "L", "Ljava/lang/String;", "L", "I", "I"),
            returnType = "L"
        )
    )
)

/**
 * Places the bottom navigation bar of screens where it hides while scrolling.
 */
internal object BottomNavBarPlacementFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        // (1 - shownFraction) * height
        methodCall(definingClass = "Ljava/lang/Number;", name = "floatValue"),
        opcode(Opcode.SUB_FLOAT_2ADDR, location = MatchAfterWithin(5)),
        // Must be immediately, because a similar lambda negates this to slide the top bar up.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterImmediately()),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterWithin(5)),
        opcode(Opcode.MUL_FLOAT_2ADDR, location = MatchAfterWithin(5)),
        // Float.roundToInt
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("F"),
            returnType = "I",
            location = MatchAfterWithin(5)
        ),
        // PlacementScope.placeRelative
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L", "I", "I"),
            returnType = "V",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Bottom navigation bar of screens where it does not hide while scrolling.
 */
internal object StaticBottomNavBarFingerprint : Fingerprint(
    definingClass = BOTTOM_NAV_SCREEN_CLASS,
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = listOf(
        // Modifier of the bar.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "Landroidx/compose/ui/b;",
            parameters = listOf("L", "L"),
            returnType = "L"
        ),
        methodCall(
            definingClass = "Ljava/lang/Integer;",
            name = "valueOf",
            location = MatchAfterWithin(35)
        ),
        // Content of the bar.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = BOTTOM_NAV_SCREEN_CLASS,
            type = "Landroidx/compose/runtime/internal/a;",
            location = MatchAfterWithin(25)
        )
    )
)

/**
 * Offset of the create post button that floats above the bottom navigation bar, 2026.45.0+
 */
internal object CreateButtonOffsetFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = BOTTOM_NAV_SCREEN_CLASS
        ),
        methodCall(definingClass = "Ljava/lang/Number;", name = "floatValue"),
        // Height of the bar.
        opcode(Opcode.INT_TO_FLOAT),
        // Not lower than the system navigation bar.
        methodCall(
            definingClass = "Ljava/lang/Math;",
            name = "max",
            parameters = listOf("I", "I"),
            returnType = "I"
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.NEG_INT, location = MatchAfterWithin(5))
    )
)

/**
 * 2026.47.0+
 *
 * Create chat button. Parameters: modifier, chat view source, ..., composer, changed flags.
 */
internal object CreateChatButtonFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "L",
        $$"Lcom/reddit/matrix/analytics/MatrixAnalytics$ChatViewSource;",
        "L",
        "L",
        "I"
    ),
    filters = listOf(
        newInstance("Lcom/reddit/matrix/feature/fab/CreateChatFabViewModel;")
    )
)

internal object IsSearchButtonSupportedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/GlassNavigationBarPatch;",
    name = "isSearchButtonSupported",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Top of Home with the menu button, the search field and the avatar.
 */
internal object HomeTopBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("home_revamp_m1_app_bar"),
        // Menu button.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            name = "invoke",
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
            returnType = "Ljava/lang/Object;"
        ),
        string("main_top_app_bar_search"),
        // Search field. The order of its parameters differs between app versions.
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            returnType = "V"
        ),
        // Avatar.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I", "I", "L", "L", "Landroidx/compose/runtime/internal/a;"),
            returnType = "V"
        )
    )
)

/**
 * Parameters of the home feed tab row. 2026.50.0+ has another boolean parameter.
 */
private fun homeTabBarParameters() = listOf(
    "L",
    "L",
    "Lkotlin/jvm/functions/Function1;",
    "Z",
    "Z",
    "Lcom/reddit/listing/model/sort/SortType;",
    "Lkotlin/jvm/functions/Function2;",
    "F"
) + if (is_2026_50_0_or_greater) listOf("Z", "L", "I") else listOf("L", "I")

/**
 * Home feed tab row (For You, Following, Popular), 2026.45.0+
 */
internal object HomeTabBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { homeTabBarParameters() },
    filters = listOf(
        string("home_tab_bar"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "Ljava/util/List;",
                "L",
                "L",
                "Z",
                "Lcom/reddit/ui/compose/ds/TabsArrangement;",
                "L",
                "Lcom/reddit/ui/compose/ds/TabSize;",
                "L",
                "Lkotlin/jvm/functions/Function1;",
                "L",
                "Landroidx/compose/runtime/internal/a;",
                "L",
                "I",
                "I"
            ),
            returnType = "V"
        )
    )
)

/**
 * Wrapper around the home tab bar with its modifier and top padding, 2026.45.0+
 * 2026.50.0+ has another boolean parameter.
 */
internal object HomeTabBarWrapperFingerprint : Fingerprint(
    classFingerprint = HomeTabBarFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = {
        listOf(
            "L",
            "L",
            "Lkotlin/jvm/functions/Function1;",
            "L",
            "Z",
            "Lcom/reddit/listing/model/sort/SortType;",
            "Lkotlin/jvm/functions/Function2;",
            "F"
        ) + if (is_2026_50_0_or_greater) listOf("Z", "L", "I") else listOf("L", "I")
    }
)

/**
 * Height of the home feed tab row header, 2026.45.0+
 * 2026.50.0+ has another boolean parameter.
 */
internal object HomeTabBarHeightFingerprint : Fingerprint(
    classFingerprint = HomeTabBarFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "F",
    parameters = { if (is_2026_50_0_or_greater) listOf("Z", "Z", "L") else listOf("Z", "L") },
    filters = listOf(opcode(Opcode.RETURN))
)

/**
 * Item of the home feed tab row, 2026.47.0+
 */
internal object HomeTabItemFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf("L", "F", "F", "F", "F", "I"),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        string("home_tab_", location = MatchAfterWithin(3)),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "Landroidx/compose/runtime/internal/a;",
                "Lkotlin/jvm/functions/Function0;",
                "L",
                "Z",
                "Z",
                "Lcom/reddit/ui/compose/ds/TabSize;",
                "Lkotlin/jvm/functions/Function2;",
                "Lkotlin/jvm/functions/Function2;",
                "L",
                "Ljava/lang/String;",
                "L",
                "L",
                "I",
                "I"
            ),
            returnType = "V"
        )
    )
)

/**
 * Label of an item in the home feed tab row, 2026.47.0+
 */
internal object HomeTabLabelFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTabUiModel;",
            type = "Ljava/lang/String;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "Ljava/lang/String;", "L", "J", "J", "L", "L", "L", "J", "L", "I", "J",
                "I", "Z", "I", "I", "Lkotlin/jvm/functions/Function1;", "L", "L", "I", "I", "I"
            ),
            returnType = "V",
            location = MatchAfterWithin(40)
        )
    )
)

/**
 * Indicator of a tab row. Uses a RoundedCornerShape, 2026.47.0+
 * The tab row is the class of the method that [HomeTabBarFingerprint] calls to draw it.
 */
internal object TabRowIndicatorFingerprint : Fingerprint(
    definingClass = { HomeTabBarFingerprint.instructionMatches[1].methodReference.definingClass },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "L", "L", "Z"),
    filters = listOf(
        literal(2.0f),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("F"),
            returnType = "L",
            location = MatchAfterWithin(6)
        )
    )
)

/**
 * The pager state of the tab row, the second parameter of the tab row that [HomeTabBarFingerprint] calls.
 */
private val tabRowPagerType
    get() = HomeTabBarFingerprint.instructionMatches[1].methodReference.parameterTypes[1].toString()

/**
 * Calls the indicator of a tab row ([TabRowIndicatorFingerprint]) with the pager state of the tab row, 2026.47.0+
 * Some 2026.47.0 builds read the pager state from a field of the indicator lambda,
 * and newer builds cast it.
 */
internal object TabRowIndicatorCallerFingerprint : Fingerprint(
    filters = listOf(
        anyInstruction(
            checkCast({ tabRowPagerType }),
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = { tabRowPagerType })
        ),
        methodCall(reference = { TabRowIndicatorFingerprint.originalMethod })
    )
)

/**
 * Uses the height of the home feed tab row header ([HomeTabBarHeightFingerprint]).
 * The tab bar ([HomeTabBarFingerprint]) uses the height too, so its class is excluded.
 */
internal object HomeTabBarHeightCallerFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(reference = { HomeTabBarHeightFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    ),
    custom = { _, classDef -> classDef.type != HomeTabBarFingerprint.originalClassDef.type }
)

/**
 * Height of the home feed tab row header ([HomeTabBarHeightFingerprint]) used by the tab bar
 * ([HomeTabBarFingerprint]) itself, 2026.45.0+
 */
internal object HomeTabBarOwnHeightFingerprint : Fingerprint(
    classFingerprint = HomeTabBarFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { homeTabBarParameters() },
    filters = listOf(
        methodCall(reference = { HomeTabBarHeightFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Button in the bottom navigation bar. Its parameters start with
 * (L, Function0, String, Z selected, Modifier) in all versions, and the later ones differ.
 */
internal object BottomNavButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("bottom_nav_button"),
        // Modifier.testTag, the last modifier of the button before its content.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "Ljava/lang/String;"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // Space above the icon.
        literal(8f),
        // Modifier.height
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Tracks if a nested list feed is scrolled, with a shared lambda class that checks the list state.
 */
internal object NestedListTrackerFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/feeds/ui/composables/NestedListTrackerKt$NestedListTracker$1$1;",
    name = "invokeSuspend",
    filters = listOf(
        // Shared lambda class: list state, case number.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("Landroidx/compose/foundation/lazy/", "I")
        ),
        // derivedStateOf
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Lkotlin/jvm/functions/Function0;"),
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Measures the buttons of the bottom navigation bar.
 */
internal object BottomNavRowMeasureFingerprint : Fingerprint(
    definingClass = { BottomNavRowHeightFingerprint.originalClassDef.type },
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            definingClass = "Ljava/util/List;",
            name = "size"
        ),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.DIV_INT, MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            name = "getLayoutDirection",
            returnType = "Landroidx/compose/ui/unit/LayoutDirection;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I", "[I", "[I", "Z"),
            returnType = "V",
            location = MatchAfterWithin(10)
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;"),
        string("width and height must be >= 0"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I", "I", "I", "I"),
            returnType = "J",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("J"),
            returnType = "L",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            definingClass = "Ljava/util/ArrayList;",
            name = "add",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Layout of a bottom bar button. Its content is a column with the space above the label.
 */
internal object BottomNavButtonColumnFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("bottom_nav_button"),
        // columnMeasurePolicy
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L", "L", "I"),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        // Space above the label.
        literal(2f),
        // Modifier.height
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Label item of a bottom bar or side rail button.
 */
internal object BarLabelConstructorFingerprint : Fingerprint(
    definingClass = { SideNavRailContentFingerprint.instructionMatches.last().methodReference.definingClass },
    name = "<init>",
    parameters = listOf("Ljava/lang/String;", "Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/String;"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, type = "Z")
    )
)

/**
 * Compose ColumnMeasurePolicy, with its arrangement field.
 */
internal object ColumnMeasurePolicyToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("ColumnMeasurePolicy(verticalArrangement="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(5))
    )
)

private object RowMeasurePolicyToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("RowMeasurePolicy(horizontalArrangement=")
    )
)

/**
 * Compose RowMeasurePolicy(horizontalArrangement, verticalAlignment).
 */
internal object RowMeasurePolicyConstructorFingerprint : Fingerprint(
    classFingerprint = RowMeasurePolicyToStringFingerprint,
    name = "<init>",
    parameters = listOf("L", "L")
)

internal object IsLabelBesideIconSupportedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/GlassNavigationBarPatch;",
    name = "isLabelBesideIconSupported",
    returnType = "Z",
    parameters = listOf()
)
