/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal val ADD_METHOD_CALL = methodCall(
    opcode = Opcode.INVOKE_INTERFACE,
    smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z"
)

private const val BOTTOM_NAV_SCREEN = "Lcom/reddit/launch/bottomnav/BottomNavScreen;"
internal const val BOTTOM_NAV_TAB = "Lcom/reddit/launch/bottomnav/BottomNavTab;"

internal object MainActivityOnNewIntentFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/main/MainActivity;",
    name = "onNewIntent",
    parameters = listOf("Landroid/content/Intent;"),
    returnType = "V"
)

internal object HandleNavigationDeepLinkFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/main/MainActivity;",
    parameters = listOf("Landroid/content/Intent;", "Z"),
    filters = listOf(string("com.reddit.frontpage.defer_deeplink"))
)

internal object CreateBottomNavScreenFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/main/MainActivity;",
    parameters = listOf("Lcom/reddit/screen/BaseScreen;"),
    returnType = BOTTOM_NAV_SCREEN,
    filters = listOf(
        string("com.reddit.arg.initial_tab"),
        methodCall(smali = "$BOTTOM_NAV_SCREEN-><init>(Landroid/os/Bundle;)V")
    )
)

internal object SelectBottomNavTabFingerprint : Fingerprint(
    parameters = listOf(BOTTOM_NAV_TAB, "Z"),
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "$BOTTOM_NAV_TAB->Inbox:$BOTTOM_NAV_TAB"),
        newInstance("Lcom/reddit/launch/bottomnav/BottomNavScreenPresenter\$selectAndHandleTabSelection\$1;")
    )
)

internal object BottomNavPresenterFingerprint : Fingerprint(
    definingClass = BOTTOM_NAV_SCREEN,
    parameters = listOf(),
    returnType = { SelectBottomNavTabFingerprint.originalClassDef.type },
    filters = listOf(string("presenter"))
)

internal object BottomNavScreenListBuilderFingerprint : Fingerprint(
    definingClass = BOTTOM_NAV_SCREEN,
    returnType = "L",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        newInstance("Ljava/util/ArrayList;"),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Ljava/util/Iterator;->hasNext()Z"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = BOTTOM_NAV_TAB
        )
    )
)

/**
 * Integer constant, such as the Compose group key or lambda case number passed to the next call.
 */
private fun intConstant(location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()) = anyInstruction(
    opcode(Opcode.CONST_4),
    opcode(Opcode.CONST_16),
    opcode(Opcode.CONST),
    opcode(Opcode.CONST_HIGH16),
    location = location
)

/**
 * Navigation tab UI model toString.
 */
internal object BottomNavTabUiModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("BottomNavTabUiModel(tab="),
        string(", labelResId="),
        fieldAccess(
            opcode = Opcode.IGET,
            type = "I",
            location = MatchAfterWithin(5)
        ),
        string(", icon="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Constructor of the factory that holds one tab UI model per navigation tab.
 */
internal object BottomNavTabFactoryConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "label_games")
    )
)

/**
 * Builds the list of tab UI models shown in the navigation bar.
 */
internal object BottomNavTabFactoryListFingerprint : Fingerprint(
    classFingerprint = BottomNavTabFactoryConstructorFingerprint,
    returnType = "L",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            smali = "Ljava/util/Arrays;->asList([Ljava/lang/Object;)Ljava/util/List;"
        )
    )
)

/**
 * toString of the design system button style with the Brand style. The style classes extend the type
 * of the style parameter of the button that [HomeTopBarAccountSlotFingerprint] matches.
 * 2026.48.0 and lower have the Brand style in the class of the Plain style, 2026.49.0 in a class
 * of its own.
 */
internal object BrandButtonStyleToStringFingerprint : Fingerprint(
    superclass = { HomeTopBarAccountSlotFingerprint.instructionMatches.last().methodReference.parameterTypes[9] },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Brand")
    )
)

/**
 * Constructor of the click handler a navigation bar tab runs when tapped.
 */
internal object BottomNavTabClickFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.SYNTHETIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(
        "Lcom/reddit/launch/bottomnav/BottomNavScreen;",
        "L",
        "Lcom/reddit/launch/usecase/BottomNavTabListUseCaseParams;"
    )
)

/**
 * Trailing slot of the Home top bar, which draws the Log in button while signed out.
 */
internal object HomeTopBarAccountSlotFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "Lcom/reddit/feedslegacy/switcher/impl/homepager/compose/HomePagerScreen;",
            type = "Lcom/reddit/session/Session;"
        ),
        methodCall(smali = "Lcom/reddit/session/Session;->isLoggedOut()Z"),
        // Plain button style of the Log in button.
        fieldAccess(opcode = Opcode.SGET_OBJECT),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = "Lcom/reddit/ui/compose/ds/ButtonSize;->Medium:Lcom/reddit/ui/compose/ds/ButtonSize;",
            location = MatchAfterImmediately()
        ),
        // Design system button: click, modifier, ..., size, ..., composer and the changed and default flags.
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            returnType = "V",
            parameters = listOf(
                "Lkotlin/jvm/functions/Function0;",
                "L",
                "Lkotlin/jvm/functions/Function2;",
                "Lkotlin/jvm/functions/Function2;",
                "Z",
                "Z",
                "Lkotlin/jvm/functions/Function2;",
                "Lkotlin/jvm/functions/Function2;",
                "L",
                "L",
                "Lcom/reddit/ui/compose/ds/ButtonSize;",
                "Ljava/lang/String;",
                "Ljava/lang/String;",
                "L",
                "I",
                "I",
                "I"
            )
        )
    )
)

/**
 * Icon of the 'You' tab, which shows the user's avatar while signed in.
 */
internal object ProfileTabAvatarIconFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "avatar_long_click_label"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/reddit/session/mode/common/SessionMode;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Lcom/reddit/session/mode/common/SessionMode;"),
            returnType = "Z",
            location = MatchAfterWithin(3)
        ),
        // Lambda case number.
        intConstant(MatchAfterWithin(5)),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("Ljava/lang/Object;", "Z", "I"),
            location = MatchAfterWithin(5)
        ),
        // Compose group key.
        intConstant(MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I", "L", "L"),
            returnType = "Landroidx/compose/runtime/internal/a;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Navigation bar tab list builder, where the Profile tab gets the long click handler that opens the account switcher.
 */
internal object BottomNavProfileLongClickFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/bottomnav/BottomNavScreen;",
    returnType = "L",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = "Lcom/reddit/launch/bottomnav/BottomNavTab;->Profile:Lcom/reddit/launch/bottomnav/BottomNavTab;"
        ),
        // Lambda case number.
        intConstant(MatchAfterWithin(3)),
        // Lambda constructor: case number, screen, tab model.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("I", "Ljava/lang/Object;", "Ljava/lang/Object;"),
            location = MatchAfterImmediately()
        ),
        // Tab button: tab model, click, content, long click.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L", "L", "L", "L"),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Content of the design system button, which makes the button clickable.
 * 2026.52.0+ has 2 classes of it. Use with matchAll().
 */
internal object ButtonClickableFingerprint : Fingerprint(
    name = "invoke",
    filters = listOf(
        // Clickable modifier: modifier, interaction source, indication, enabled, click label, role, click.
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            returnType = "L",
            parameters = listOf(
                "L",
                "L",
                "L",
                "Z",
                "Ljava/lang/String;",
                "L",
                "Lkotlin/jvm/functions/Function0;"
            )
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/reddit/ui/compose/ds/ButtonSize;"
        )
    )
)

/**
 * Combined clickable modifier, in the class of the clickable modifier that [ButtonClickableFingerprint] matches.
 * Parameters: modifier, interaction source, indication, enabled, click label, role, long click label, long click,
 * click and the default flags.
 */
internal object CombinedClickableFingerprint : Fingerprint(
    definingClass = {
        ButtonClickableFingerprint.matchAll(1..2).first().instructionMatches.first().methodReference.definingClass
    },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf(
        "L",
        "L",
        "L",
        "Z",
        "Ljava/lang/String;",
        "L",
        "Ljava/lang/String;",
        "Lkotlin/jvm/functions/Function0;",
        "Lkotlin/jvm/functions/Function0;",
        "I"
    )
)

internal object BottomNavScreenResourceBuilderLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/bottomnav/BottomNavScreen;",
    returnType = "L",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            parameters = listOf("Ljava/lang/String;", "L")
        ),
        ADD_METHOD_CALL
    ),
    strings = listOf("answersFeatures")
)

/**
 * Composable of the community top bar that draws the Search button.
 */
internal object SubredditToolbarFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        string("subreddit_toolbar_search_button"),
        // Modifier testTag. 2026.48.0 moves the modifier to another register in between.
        methodCall(
            parameters = listOf("L", "Ljava/lang/String;"),
            returnType = "L",
            location = MatchAfterWithin(2)
        ),
        // Icon button: icon, label, content description, click label, expanded, click,
        // modifier, interaction source, composer, changed flags.
        methodCall(
            definingClass = "this",
            returnType = "V",
            parameters = listOf(
                "L",
                "Ljava/lang/String;",
                "Ljava/lang/String;",
                "Ljava/lang/String;",
                "Z",
                "Lkotlin/jvm/functions/Function0;",
                "L",
                "L",
                "L",
                "I"
            )
        )
    )
)

internal object SubredditHeaderStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("SubredditHeaderState(displayName="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Search button of the Home top bar. Home has two top bar variants that both match,
 * and both use the same search icon.
 */
internal object SearchIconFingerprint : Fingerprint(
    filters = listOf(
        string("main_top_app_bar_search"),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            type = COMPOSABLE_LAMBDA_TYPE,
            location = MatchAfterWithin(8)
        )
    )
)

/**
 * Constructor of the navigation tab UI model with all fields.
 */
internal object BottomNavTabUiModelConstructorFingerprint : Fingerprint(
    classFingerprint = BottomNavTabUiModelToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Lcom/reddit/launch/bottomnav/BottomNavTab;",
        "I",
        "I",
        COMPOSABLE_LAMBDA_TYPE,
        "Ljava/lang/Integer;",
        "Ljava/lang/Integer;"
    )
)

/**
 * Invoke method of the click handler a navigation bar tab runs when tapped.
 */
internal object BottomNavTabClickInvokeFingerprint : Fingerprint(
    classFingerprint = BottomNavTabClickFingerprint,
    name = "invoke",
    parameters = listOf(),
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        // Tab UI model of the clicked tab.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { BottomNavTabUiModelToStringFingerprint.originalClassDef.type }
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/Unit;"
        )
    )
)

/**
 * Extension method patched to return true when Search-tab creation is supported.
 */
internal object IsSearchTabSupportedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch;",
    name = "isSearchTabSupported",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Static initializer of the map of Reddit icon names to icons. The app discards the map.
 */
internal object IconRegistryFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        string("accessibility"),
        string("settings-fill"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("[Lkotlin/Pair;"),
            returnType = "Ljava/util/Map;"
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * Draws a Reddit icon inside a Compose slot.
 */
internal object DrawIconFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/String;", "L", "J", "Z", "L", "I", "I")
)

/**
 * Constructor of the Compose lambda the tab UI model uses for its icon.
 */
internal object ComposableLambdaConstructorFingerprint : Fingerprint(
    definingClass = COMPOSABLE_LAMBDA_TYPE,
    name = "<init>",
    parameters = listOf("I", "Z", "L")
)

/**
 * Composable that renders a navigation bar button's label.
 * Each switch case reads the label of the tab UI model.
 */
internal object BottomNavButtonLabelFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        string("bottom_nav_button_label")
    )
)

/**
 * Builds the label text and content of a navigation bar tab. Matches more than one class.
 */
internal object BottomNavTabContentFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L", "L", "L", "L"),
    filters = listOf(
        fieldAccess(
            reference = { BottomNavTabUiModelToStringFingerprint.instructionMatches[2].fieldReference },
            opcode = Opcode.IGET
        ),
        methodCall(
            smali = "Landroid/content/Context;->getString(I)Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Repository method loading all custom feeds for the signed-in user.
 */
internal object MyCustomFeedsListFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/lang/String;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
        "Z"
    ),
    filters = listOf(
        string("GraphQL response missing 'allMultireddits' field for MyMultiredditsQuery"),
        methodCall(
            definingClass = "Lcom/reddit/domain/model/listing/Listing;",
            name = "<init>"
        )
    )
)

/**
 * Draws a bottom navigation bar button with one of its two layouts. Its parameters start with
 * (label item, click, label string, selected). The layout methods have one flags parameter less.
 */
internal object BottomNavButtonWrapperFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/widget/bottomnav/",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "Lkotlin/jvm/functions/Function0;",
        "Ljava/lang/String;",
        "Z",
        "L",
        "Lkotlin/jvm/functions/Function0;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Lkotlin/jvm/functions/Function2;",
        "Lkotlin/jvm/functions/Function2;",
        "L",
        "L",
        "I",
        "I"
    )
)

/**
 * Repository method loading authored custom feeds for the signed-in user.
 */
internal object MyAuthoredCustomFeedsListFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/lang/String;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
        "Z"
    ),
    filters = listOf(
        string("GraphQL response missing 'authoredMultireddits' field for MyAuthoredMultiredditsQuery"),
        methodCall(
            definingClass = "Lcom/reddit/domain/model/listing/Listing;",
            name = "<init>"
        )
    )
)

internal object CustomFeedShortcutIncludedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/CustomFeedShortcut;",
    name = "isShortcutIncluded",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Session getter of the bottom navigation screen.
 */
internal object BottomNavScreenSessionFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/bottomnav/BottomNavScreen;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Lcom/reddit/session/Session;",
    parameters = listOf()
)

/**
 * Navigates to a user's profile screen, pushing it over the current tab.
 */
internal object ProfileScreenNavigatorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Context;",
        "Ljava/lang/String;",
        "Z",
        "Lcom/reddit/profile/navigation/UserProfileDestination;",
        "Lcom/reddit/analytics/goodvisits/screenreferrer/AnalyticsScreenReferrer;",
        "Z"
    ),
    filters = listOf(
        string("username"),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "Lcom/reddit/profile/ui/screens/detail/ProfileDetailsScreen;",
            name = "<init>"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "V",
            parameters = listOf(
                "Landroid/content/Context;",
                "Lcom/reddit/screen/BaseScreen;",
                "L"
            )
        )
    )
)
