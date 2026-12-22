/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.parametersMatch
import app.morphe.patcher.string
import app.morphe.patches.reddit.misc.settings.IconComposableFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Repository method that takes the requested number of communities for the sidebar or "See all".
 */
internal object RecentSubredditsQueryFingerprint : Fingerprint(
    parameters = listOf("I"),
    filters = listOf(
        string("recent_subreddits"),
        string("subreddit_mutations")
    )
)

/**
 * Database callback that deletes older communities after a visit is recorded.
 */
internal object RecentSubredditsCleanupFingerprint : Fingerprint(
    parameters = listOf("Ljava/lang/Object;"),
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        string(
            "SELECT subredditId FROM recent_subreddits ORDER BY lastVisited DESC LIMIT 25",
            StringComparisonType.CONTAINS
        )
    )
)

internal const val HEADER_ITEM_CLASS = "Lcom/reddit/screens/drawer/community/HeaderItem;"

internal const val COMMUNITY_ICON_CLASS = "Lcom/reddit/presentation/subreddit/view/CommunityIcon;"

internal const val SUBREDDIT_ICON_URL_CLASS =
    $$"Lcom/reddit/presentation/subreddit/view/SubredditIcon$Url;"

internal const val SUBREDDIT_ICON_DEFAULT_CLASS =
    $$"Lcom/reddit/presentation/subreddit/view/SubredditIcon$Default;"

internal const val CREATE_CUSTOM_FEED_SCREEN_CLASS =
    "Lcom/reddit/screen/customfeed/create/compose/CreateCustomFeedScreen;"

private const val COMMUNITY_DRAWER_SCREEN_CLASS =
    "Lcom/reddit/screens/drawer/community/CommunityDrawerScreen;"

private const val BIND_LIST_ON_VIEW_CLASS =
    $$"Lcom/reddit/screens/drawer/community/CommunityDrawerPresenter$bindListOnView$2;"

private object CommunityDrawerBuilderParentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = $$"Lcom/reddit/navdrawer/analytics/CommunityDrawerAnalytics$Section;",
    parameters = listOf(HEADER_ITEM_CLASS),
    filters = listOf(
        methodCall("Ljava/lang/Enum;->ordinal()I"),
        fieldAccess($$"Lcom/reddit/navdrawer/analytics/CommunityDrawerAnalytics$Section;->" +
                $$"ABOUT:Lcom/reddit/navdrawer/analytics/CommunityDrawerAnalytics$Section;")
    )
)

internal object CommunityDrawerBuilderFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuilderParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    filters = listOf(
        methodCall("Ljava/util/Collection;->isEmpty()Z"),
    ),
    custom = { method, _ ->
        parametersMatch(
            method.parameters,
            listOf(
                "L",
                "Ljava/util/List;",
                "Ljava/util/Collection;",
                "L",
                "L",
                "Z",
                "I"
            )
        ) || parametersMatch( // 2026.12.0+
            method.parameters,
            listOf(
                "Ljava/util/List;",
                "Ljava/util/Collection;",
                "L",
                "L",
                "Z",
                "I"
            )
        )
    }
)

internal object CtaItemUiModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("CTAItemUiModel(uniqueId="),
        string(", titleResId="),
        fieldAccess(opcode = Opcode.IGET, type = "I", definingClass = "this", location = MatchAfterWithin(5))
    )
)

internal object GenericItemUiModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("GenericItemUiModel(uniqueId="),
        string(", titleResId="),
        fieldAccess(opcode = Opcode.IGET, type = "I", definingClass = "this", location = MatchAfterWithin(5))
    )
)

internal object DividerItemUiModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("DividerItemUiModel(uniqueId=", StringComparisonType.STARTS_WITH)
    )
)

/**
 * Presenter method that builds the sidebar list.
 */
internal object CommunityDrawerBuildListFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // Field of the finished list.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;"
        ),
        newInstance(BIND_LIST_ON_VIEW_CLASS)
    )
)

/**
 * Presenter method that handles the click of a sidebar item.
 * It casts the item to the row type of [CtaItemUiModelToStringFingerprint].
 */
internal object CommunityDrawerItemClickFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuildListFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = COMMUNITY_DRAWER_SCREEN_CLASS
        ),
        checkCast({ CtaItemUiModelToStringFingerprint.originalClassDef.type }),
        // Closes the sidebar.
        methodCall(
            definingClass = COMMUNITY_DRAWER_SCREEN_CLASS,
            returnType = "V",
            parameters = listOf()
        ),
        fieldAccess($$"Lcom/reddit/navdrawer/analytics/CommunityDrawerAnalytics$Noun;->" +
                $$"REDDIT_RULES:Lcom/reddit/navdrawer/analytics/CommunityDrawerAnalytics$Noun;")
    )
)

/**
 * Activity getter of the screen class that the sidebar screen extends.
 */
internal object ScreenGetActivityFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/navstack/",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/app/Activity;",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/app/Activity;->isDestroyed()Z"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/bluelinelabs/conductor/ScreenController;"
        )
    )
)

/**
 * Passes the finished sidebar list to the adapter.
 */
internal object CommunityDrawerBindListFingerprint : Fingerprint(
    definingClass = BIND_LIST_ON_VIEW_CLASS,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/List;")
    )
)

internal object HeaderItemUiModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("HeaderItemUiModel(uniqueId=")
    )
)

/**
 * Presenter constructor that creates the Custom Feeds row.
 */
internal object CustomFeedsRowFieldFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuildListFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/screens/drawer/community/GenericPredefinedUiModelType;",
            name = "CUSTOM_FEEDS"
        ),
        // Field of the row.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this"
        )
    )
)

private val customFeedsRowField = { CustomFeedsRowFieldFingerprint.instructionMatches.last().fieldReference }

/**
 * Presenter method that adds the Custom Feeds row to the Communities section,
 * before the communities if the row is a favorite and after them otherwise.
 */
internal object CustomFeedsCommunitiesFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuildListFingerprint,
    returnType = "V",
    filters = listOf(
        fieldAccess(reference = customFeedsRowField, opcode = Opcode.IGET_OBJECT),
        methodCall(smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z", location = MatchAfterImmediately()),
        fieldAccess(reference = customFeedsRowField, opcode = Opcode.IGET_OBJECT),
        methodCall(smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z", location = MatchAfterImmediately())
    )
)

/**
 * Presenter method that adds the Favorites section,
 * with the Custom Feeds row first if the row is a favorite.
 */
internal object CustomFeedsFavoritesFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuildListFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(reference = customFeedsRowField, opcode = Opcode.IGET_OBJECT),
        // Kotlin plus(element, collection), which puts the row first.
        methodCall(
            parameters = listOf("Ljava/lang/Object;", "Ljava/util/Collection;"),
            returnType = "Ljava/util/ArrayList;",
            location = MatchAfterImmediately()
        ),
        // Adds the Favorites section.
        methodCall(reference = { CommunityDrawerBuilderFingerprint.originalMethod })
    )
)

/**
 * Constructor of a sidebar section type, which is private.
 */
internal object HeaderItemConstructorFingerprint : Fingerprint(
    definingClass = HEADER_ITEM_CLASS,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "I", "Ljava/lang/String;", "I")
)

/**
 * Constructor of the section header row: unique id, section type, is collapsed,
 * badge count and show badge when expanded.
 */
internal object HeaderItemUiModelConstructorFingerprint : Fingerprint(
    classFingerprint = HeaderItemUiModelToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = listOf("J", HEADER_ITEM_CLASS, "Z", "Ljava/lang/String;", "Z")
)

/**
 * Creates the divider row before a section.
 */
internal object DividerItemUiModelConstructorFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuilderParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    filters = listOf(
        methodCall("Ljava/util/Collection;->isEmpty()Z"),
        newInstance({ DividerItemUiModelToStringFingerprint.originalClassDef.type }),
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>", location = MatchAfterImmediately())
    )
)

internal object SubredditItemUiModelToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("SubredditItemUiModel(uniqueId=")
    )
)

/**
 * Parameters of the community row constructor: unique id, icon, prefixed display name, name, id,
 * kind with id, is favorite, is user, handle, verification status, accessibility name and removable.
 */
internal val subredditItemUiModelParameters = listOf(
    "J",
    COMMUNITY_ICON_CLASS,
    "Ljava/lang/String;",
    "Ljava/lang/String;",
    "Ljava/lang/String;",
    "Ljava/lang/String;",
    "Ljava/lang/Boolean;",
    "Z",
    "L",
    "Lcom/reddit/useridentity/ProfileVerificationStatus;",
    "Ljava/lang/String;",
    "Z"
)

/**
 * Constructor of a community row. Before 2026.47.0 it has the Kotlin default arguments flags
 * as last parameter.
 */
internal object SubredditItemUiModelConstructorFingerprint : Fingerprint(
    classFingerprint = SubredditItemUiModelToStringFingerprint,
    name = "<init>",
    returnType = "V",
    custom = { method, _ ->
        parametersMatch(method.parameters, subredditItemUiModelParameters) ||
                parametersMatch(method.parameters, subredditItemUiModelParameters + "I")
    }
)

internal object SubredditIconUrlConstructorFingerprint : Fingerprint(
    definingClass = SUBREDDIT_ICON_URL_CLASS,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Ljava/lang/Integer;", "Ljava/lang/String;")
)

internal object SubredditIconDefaultConstructorFingerprint : Fingerprint(
    definingClass = SUBREDDIT_ICON_DEFAULT_CLASS,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Z", "Ljava/lang/Integer;")
)

/**
 * Presenter method that handles the click of a sidebar item.
 * The first matched instruction gets the clicked item from the list.
 */
internal object CommunityDrawerItemClickedFingerprint : Fingerprint(
    classFingerprint = CommunityDrawerBuildListFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->get(I)Ljava/lang/Object;"),
        // Base class of the sidebar items.
        checkCast(
            { HeaderItemUiModelToStringFingerprint.originalClassDef.superclass!! },
            location = MatchAfterWithin(5)
        ),
        checkCast({ CtaItemUiModelToStringFingerprint.originalClassDef.type })
    )
)

/**
 * Composable that draws a sidebar section header: title, is collapsed, modifier, ...
 */
internal object SidebarSectionHeaderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Z", "L", "Z", "Ljava/lang/String;", "Z", "L", "I"),
    filters = listOf(
        // Test tag made from the title.
        methodCall(smali = "Ljava/lang/String;->toLowerCase(Ljava/util/Locale;)Ljava/lang/String;"),
        string(" "),
        string("_"),
        // startReplaceGroup(key) of the empty badge group.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "V"
        ),
        // endReplaceGroup()
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Z"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        checkCast("Lcom/reddit/ui/compose/icons/IconStyle;"),
        // Draws the expand or collapse icon.
        methodCall(reference = { IconComposableFingerprint.originalMethod })
    )
)

/**
 * Opens the Create Custom Feed screen from the user's custom feeds screen.
 */
internal object CreateCustomFeedNavigatorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/customfeed/mine/",
    filters = listOf(
        newInstance(CREATE_CUSTOM_FEED_SCREEN_CLASS),
        string("initial_subreddit_name"),
        methodCall(
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            returnType = "V",
            parameters = listOf("Landroid/content/Context;", "Lcom/reddit/screen/BaseScreen;", "L")
        )
    )
)

internal object SectionIncludedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch;",
    name = "isSectionIncluded",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Bind method that sets the title of a row of [CtaItemUiModelToStringFingerprint].
 * This is the adapter bind method, or the view holder bind method with 2026.40.0 and lower.
 */
internal object CtaItemBindTitleFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        // Title resource id.
        fieldAccess(
            opcode = Opcode.IGET,
            reference = { CtaItemUiModelToStringFingerprint.instructionMatches.last().fieldReference }
        ),
        methodCall(
            definingClass = "Landroid/widget/TextView;",
            name = "setText",
            parameters = listOf("I"),
            location = MatchAfterWithin(5)
        )
    )
)
