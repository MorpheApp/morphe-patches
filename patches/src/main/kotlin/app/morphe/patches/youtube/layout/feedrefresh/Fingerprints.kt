/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedrefresh

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.hide.general.HideSubscribedChannelsBarConstructorFingerprint
import app.morphe.patches.youtube.misc.navigation.SearchResultsFragmentOnCreateViewFingerprint
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_16_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_29_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Stores when the loaded feed expires (the first field) and when the feed refresh is scheduled
 * (the second field), both in milliseconds.
 */
internal object FeedExpirationFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("FEmemberships_and_purchases"),
        string("FEmembership_detail"),
        opcode(Opcode.ADD_LONG),
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        anyInstruction(
            opcode(Opcode.ADD_LONG),
            opcode(Opcode.ADD_LONG_2ADDR),
            location = InstructionLocation.MatchAfterWithin(10)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * If the Home feed is refreshed when the Home button is tapped while the feed is scrolled to the top.
 */
internal object HomeButtonRefreshFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    filters = listOf(
        literal(45870802L)
    )
)

/**
 * Hides a fragment in a fragment transaction. The first field read is the fragment manager
 * of the fragment, the second one the fragment manager of the transaction.
 */
internal object FragmentTransactionHideFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        opcode(Opcode.IF_EQZ, location = InstructionLocation.MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        string("Cannot hide Fragment attached to a different FragmentManager. Fragment ")
    )
)

/**
 * Gives the view of a fragment, and throws if the fragment has no view.
 * The first filter reads the view of the fragment.
 */
internal object FragmentRequireViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/view/View;"),
        string(" did not return a View from onCreateView() or this was called before onCreateView().")
    )
)

internal object FragmentTransactionShowFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("Cannot show Fragment attached to a different FragmentManager. Fragment ")
    )
)

internal object FragmentTransactionRemoveFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("Cannot remove Fragment attached to a different FragmentManager. Fragment ")
    )
)

/**
 * Adds an operation of a fragment to a fragment transaction, such as add or replace.
 */
internal object FragmentTransactionDoAddOpFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I", "L", "Ljava/lang/String;", "I"),
    filters = listOf(
        string("Can't change container ID of fragment ")
    )
)

/**
 * The fragment, which the hide method of the fragment transaction takes.
 */
private val fragmentType: String
    get() = FragmentTransactionHideFingerprint.originalMethod.parameterTypes.first().toString()

/**
 * The fragment manager of the fragment, which the hide method reads first.
 */
private val fragmentManagerType: String
    get() = FragmentTransactionHideFingerprint.instructionMatches[0].fieldReference.type

/**
 * The fragment manager runs the commit runnables of a transaction after it executes it.
 */
internal object FragmentManagerCommitRunnablesFingerprint : Fingerprint(
    definingClass = { fragmentManagerType },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/ArrayList;"),
        methodCall(
            definingClass = "Ljava/util/ArrayList;",
            name = "get",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        checkCast("Ljava/lang/Runnable;", location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            definingClass = "Ljava/lang/Runnable;",
            name = "run",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

internal fun fragmentTransactionReplaceCall(
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = methodCall(
    parameters = { listOf("I", fragmentType, "Ljava/lang/String;") },
    returnType = "V",
    location = location
)

/**
 * Shows a page of the navigation, in place of the current page.
 */
internal object FragmentNavigatorShowPageFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fragmentTransactionReplaceCall(),
        string("FragmentNavigator.save() was not followed by a push() or restore().")
    )
)

/**
 * Before 21.30, shows a page of the navigation with a replace call without a tag, in a transaction
 * of the fragment manager that it gets from the navigator. Before 21.07, this is a lambda.
 */
internal object FragmentNavigatorShowPageLegacyFingerprint : Fingerprint(
    filters = listOf(
        methodCall(returnType = { fragmentManagerType }, parameters = listOf()),
        methodCall(
            parameters = { listOf("I", fragmentType) },
            returnType = "V",
            location = InstructionLocation.MatchAfterWithin(20)
        ),
        string("FragmentNavigator.save() was not followed by a push() or restore().")
    )
)

/**
 * Shows a page of the pane navigator in place of the current page, which the pane navigator
 * does in place of the fragment navigator on some app versions, such as 21.30.
 * The first parameter is the descriptor of the page in the back stack.
 */
internal object PaneNavigatorShowPaneFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "Ljava/lang/Object;", "Ljava/lang/String;", "I", "I", "Z", "Z"),
    filters = listOf(
        string("PaneFragment"),
        fragmentTransactionReplaceCall()
    )
)

/**
 * Same as [PaneNavigatorShowPaneFingerprint], for the pages opened with an endpoint.
 */
internal object PaneNavigatorShowPaneWithEndpointFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("PaneFragment"),
        fragmentTransactionReplaceCall()
    ),
    // The parameters are the descriptor of the page, its saved state, the endpoint, the tag, two flags
    // and the command, and on some app versions also an optional value at the end.
    custom = { method, _ ->
        val parameters = method.parameterTypes
        parameters.size in 7..8 &&
                parameters[2] == "Ljava/lang/Object;" &&
                parameters[3] == "Ljava/lang/String;" &&
                parameters[4] == "Z" &&
                parameters[5] == "Z"
    }
)

/**
 * The pane navigator adds the first page of a tab to the end of the back stack of the tab.
 * The first field read is the back stack of the tab, the second one its list of entries.
 */
internal object PaneNavigatorBackStackFingerprint : Fingerprint(
    classFingerprint = PaneNavigatorShowPaneFingerprint,
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/util/LinkedList;",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.NEW_INSTANCE, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(name = "<init>", location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            definingClass = "Ljava/util/LinkedList;",
            name = "addLast",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * The back stack of the navigator is read to find the tag of the last entry, before the page is shown.
 */
internal object FragmentNavigatorBackStackFingerprint : Fingerprint(
    classFingerprint = FragmentNavigatorShowPageFingerprint,
    returnType = "V",
    filters = listOf(
        fieldAccess(
            type = { FragmentNavigatorShowPageFingerprint.originalClassDef.type },
            opcodes = listOf(Opcode.IGET_OBJECT)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/Object;",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            returnType = "Ljava/lang/Object;",
            parameters = listOf(),
            location = InstructionLocation.MatchAfterImmediately()
        ),
        fragmentTransactionReplaceCall(InstructionLocation.MatchAfterWithin(20)),
        string("FragmentNavigator.save() was not followed by a push() or restore().")
    )
)

/**
 * The navigator that [FragmentNavigatorShowPageLegacyFingerprint] gets the fragment manager from.
 */
private val legacyNavigatorType: String
    get() = FragmentNavigatorShowPageLegacyFingerprint.instructionMatches[0].methodReference.definingClass

/**
 * Before 21.30, the back stack of the navigator is read to find the last entry, before the page is shown.
 * Matched in the method of [FragmentNavigatorShowPageLegacyFingerprint].
 */
internal object FragmentNavigatorBackStackLegacyFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(type = { legacyNavigatorType }, opcodes = listOf(Opcode.IGET_OBJECT)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { legacyNavigatorType },
            type = "Ljava/lang/Object;",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            returnType = "Ljava/lang/Object;",
            parameters = listOf(),
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * The fragment navigator saves the back stack of the tab that is left, by the id of the tab.
 * The first field read is the map of the saved back stacks, the second one the back stack.
 */
internal object FragmentNavigatorSavedBackStacksFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(string("restore must be preceded by emptying the backstack"))
    ),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/Object;"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/Object;",
            location = InstructionLocation.MatchAfterWithin(3)
        ),
        methodCall(
            definingClass = "Ljava/util/Map;",
            name = "put",
            location = InstructionLocation.MatchAfterWithin(3)
        )
    )
)

/**
 * Base fragment of the pages.
 */
internal object PaneFragmentSaveInstanceStateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("[TransactionTooLargeHandler] fragment bundle exceeds MAX_PARCEL_SIZE, clearing. Size (bytes): ")
    )
)

private val paneFragmentType: String
    get() = PaneFragmentSaveInstanceStateFingerprint.originalClassDef.type

/**
 * The page style provider of the page, if it has one, updates the page style.
 */
private fun paneFragmentOnStartPageStyleFilters() = listOf(
    fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
    opcode(Opcode.IF_EQZ, location = InstructionLocation.MatchAfterImmediately()),
    methodCall(
        opcode = Opcode.INVOKE_INTERFACE,
        returnType = "Ljava/lang/Object;",
        parameters = listOf(),
        location = InstructionLocation.MatchAfterImmediately()
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
    opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
    methodCall(
        opcode = Opcode.INVOKE_INTERFACE,
        returnType = "V",
        location = InstructionLocation.MatchAfterImmediately()
    )
)

/**
 * When the page starts, it updates the page style if it has a page style provider (first interface calls),
 * then tells the two listeners of the current page, held by one object, that it is the current page.
 * 21.50+
 */
internal object PaneFragmentOnStartFingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = paneFragmentOnStartPageStyleFilters() + listOf(
        // Skips the listeners of the current page when the page is the Shorts player, for example.
        opcode(Opcode.IF_NEZ),
        // Holder of the listeners.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * When the page starts, it updates the page style if it has a page style provider (first interface calls),
 * then tells the app that it is the current page (last interface call).
 * 21.49
 */
internal object PaneFragmentOnStart2149Fingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = paneFragmentOnStartPageStyleFilters() + listOf(
        // Skips the listeners of the current page when the page is the Shorts player, for example.
        opcode(Opcode.IF_NEZ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = { listOf(paneFragmentType) },
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Before 20.51, when the page starts, it updates the page style if it has a page style provider.
 * The pause and resume methods update the toolbar in the same way, but with the view lifecycle owner,
 * so the cast of the provided object and the page passed to it tell the start method apart.
 */
internal object PaneFragmentOnStartBefore2051Fingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "this", returnType = "Z", parameters = listOf()),
        opcode(Opcode.MOVE_RESULT, location = InstructionLocation.MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = InstructionLocation.MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Ljava/lang/Object;",
            parameters = listOf(),
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = { listOf(fragmentType) },
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Before 20.51, when the page resumes, it tells the listeners of the navigator that it is the current page,
 * unless it is the Shorts player.
 */
internal object PaneFragmentOnResumeBefore2051Fingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("reel_watch_pager_fragment"),
        // Skips the listeners when the page is the Shorts player.
        opcode(Opcode.IF_NEZ, location = InstructionLocation.MatchAfterWithin(5)),
        // The navigator.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        // The listeners of the current page.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Ljava/lang/Object;"),
            location = InstructionLocation.MatchAfterImmediately()
        ),
        // The observers of the current page.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Ljava/lang/Object;"),
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * 21.44+ When a browse page, such as Home, resumes, it gives the container of the pages the background
 * color the server sends for the page, or the background of the theme again if there is none.
 */
internal object BrowsePageServerBackgroundColorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(45874937L),
        resourceLiteral(ResourceType.ID, "pane_fragment_container"),
        methodCall(smali = "Landroid/view/View;->setBackgroundColor(I)V")
    )
)

/**
 * 21.49+ When the search results resume, they give the container of the pages the background
 * color the server sends for them, or the background of the theme again if there is none.
 */
internal object SearchResultsServerBackgroundColorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(45906445L),
        resourceLiteral(ResourceType.ID, "pane_fragment_container"),
        methodCall(smali = "Landroid/view/View;->setBackgroundColor(I)V")
    )
)

/**
 * When the search results start, they give their search query to the search button of the toolbar
 * (first field), which opens the search with it. When search results stop, they clear it.
 */
internal object SearchResultsOnStartFingerprint : Fingerprint(
    classFingerprint = SearchResultsFragmentOnCreateViewFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * When the page starts, it tells the app that it is the current page (first interface call),
 * then, if a flag is on, updates the page style (last interface call).
 * 21.48 and older.
 */
internal object PaneFragmentOnStartLegacyFingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // Skips the listeners of the current page when the page is the Shorts player, for example.
        opcode(Opcode.IF_NEZ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = { listOf(paneFragmentType) },
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            definingClass = "this",
            returnType = "Z",
            parameters = listOf(),
            location = InstructionLocation.MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT, location = InstructionLocation.MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = InstructionLocation.MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Ljava/lang/Object;",
            parameters = listOf(),
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Trace event of the fragment resume, which the pages read when they resume. 20.51+
 */
internal object FragmentOnResumeTraceEventFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("FRAGMENT_ON_RESUME"),
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterWithin(5)
        )
    )
)

/**
 * Before 20.51, the fragment manager calls the resume method of the fragment (first match),
 * then sends the resume event of the lifecycle.
 */
internal object FragmentResumeLegacyFingerprint : Fingerprint(
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { fragmentType },
            parameters = listOf(),
            returnType = "V"
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            name = "ON_RESUME",
            location = InstructionLocation.MatchAfterWithin(10)
        )
    )
)

/**
 * After the filter that tells the resume method apart, the page tells the toolbar if a flag is on.
 */
private fun paneFragmentToolbarOnResumeFilters() = listOf(
    methodCall(definingClass = "this", returnType = "Z", parameters = listOf()),
    opcode(Opcode.MOVE_RESULT, location = InstructionLocation.MatchAfterImmediately()),
    opcode(Opcode.IF_EQZ, location = InstructionLocation.MatchAfterImmediately()),
    fieldAccess(
        opcode = Opcode.IGET_OBJECT,
        definingClass = "this",
        location = InstructionLocation.MatchAfterImmediately()
    ),
    // The toolbar, from its provider.
    methodCall(
        returnType = "Ljava/lang/Object;",
        parameters = listOf(),
        location = InstructionLocation.MatchAfterImmediately()
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
    // The lifecycle owner of the view of the page.
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        parameters = listOf(),
        location = InstructionLocation.MatchAfterImmediately()
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = InstructionLocation.MatchAfterImmediately()),
    methodCall(
        opcode = Opcode.INVOKE_INTERFACE,
        returnType = "V",
        location = InstructionLocation.MatchAfterImmediately()
    )
)

/**
 * When the page resumes, it tells the toolbar (last interface call) if a flag is on, and the toolbar
 * then shows the buttons of the page. The pause method does the same, so the first filter,
 * the trace event of the Resume, tells the Resume method apart. 20.51+
 */
internal object PaneFragmentToolbarOnResumeFingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            reference = { FragmentOnResumeTraceEventFingerprint.instructionMatches[1].fieldReference },
            opcode = Opcode.SGET_OBJECT
        )
    ) + paneFragmentToolbarOnResumeFilters()
)

/**
 * Same as [PaneFragmentToolbarOnResumeFingerprint] before 20.51, where the first filter is the call
 * to the Resume method of the superclass.
 */
internal object PaneFragmentToolbarOnResumeBefore2051Fingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(reference = { FragmentResumeLegacyFingerprint.instructionMatches.first().methodReference })
    ) + paneFragmentToolbarOnResumeFilters()
)

/**
 * The toolbar of the pages, which the page tells when it resumes.
 */
private val toolbarType: String
    get() = (
            if (is_20_51_or_greater) PaneFragmentToolbarOnResumeFingerprint
            else PaneFragmentToolbarOnResumeBefore2051Fingerprint
            ).instructionMatches.last().methodReference.definingClass

internal const val DEFAULT_TABS_BAR_CLASS = "Lcom/google/android/libraries/youtube/rendering/ui/tabs/DefaultTabsBar;"

/**
 * Method of the page that gives the toolbar that the page uses, as when the page puts its tabs in the bar of the tabs.
 */
internal object PaneFragmentToolbarFingerprint : Fingerprint(
    classFingerprint = PaneFragmentSaveInstanceStateFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = { toolbarType },
    parameters = { listOf() }
)

/**
 * Method of the toolbar that gives the bar of the tabs under the toolbar, which the pages share.
 */
internal object ToolbarTabsBarFingerprint : Fingerprint(
    definingClass = { toolbarType },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.ABSTRACT),
    returnType = DEFAULT_TABS_BAR_CLASS,
    parameters = listOf()
)

/**
 * Method of the toolbar that gives the view that holds the bar of the tabs.
 */
internal object ToolbarTabsBarContainerFingerprint : Fingerprint(
    definingClass = { toolbarType },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.ABSTRACT),
    returnType = "Landroid/view/ViewGroup;",
    parameters = listOf()
)

/**
 * The bar of the tabs, which [DEFAULT_TABS_BAR_CLASS] extends.
 */
private val tabsBarType: String
    get() = classDefBy(DEFAULT_TABS_BAR_CLASS).superclass!!

/**
 * Removes the tabs of the bar of the tabs (first and third fields) and unselects its tab (last field).
 */
internal object TabsBarClearTabsFingerprint : Fingerprint(
    definingClass = { tabsBarType },
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/widget/LinearLayout;"
        ),
        methodCall(
            definingClass = "Landroid/widget/LinearLayout;",
            name = "removeAllViews",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/ArrayList;",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            definingClass = "Ljava/util/ArrayList;",
            name = "clear",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        literal(-1, location = InstructionLocation.MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Removes the tabs of the bar of the tabs, and moves the line under the selected tab
 * to the first tab (first field) with no offset (second field).
 */
internal object TabsBarClearIndicatorFingerprint : Fingerprint(
    definingClass = DEFAULT_TABS_BAR_CLASS,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // The call to the method of the superclass.
        methodCall(reference = { TabsBarClearTabsFingerprint.originalMethod }),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = InstructionLocation.MatchAfterWithin(2)
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "F",
            location = InstructionLocation.MatchAfterWithin(2)
        )
    )
)

/**
 * Moves the line under the selected tab to a tab with an offset, as the pages of the tabs scroll.
 */
internal object TabsBarMoveIndicatorFingerprint : Fingerprint(
    definingClass = DEFAULT_TABS_BAR_CLASS,
    returnType = "V",
    parameters = listOf("I", "F", "Z"),
    filters = listOf(
        fieldAccess(
            reference = { TabsBarClearIndicatorFingerprint.instructionMatches[1].fieldReference },
            opcode = Opcode.IPUT
        ),
        fieldAccess(
            reference = { TabsBarClearIndicatorFingerprint.instructionMatches[2].fieldReference },
            opcode = Opcode.IPUT,
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Shows a tab of the bar of the tabs as selected or not.
 */
internal object TabsBarShowTabSelectedFingerprint : Fingerprint(
    definingClass = { tabsBarType },
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.ABSTRACT),
    returnType = "V",
    parameters = listOf("I", "Z")
)

/**
 * Gives the panels of a page, such as the comments of the posts, to the panels that the pages share,
 * and stores them in the page.
 */
internal object BrowsePageRegisterPanelsFingerprint : Fingerprint(
    classFingerprint = FeedExpirationFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Ljava/util/List;"),
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;", location = InstructionLocation.MatchFirst()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/List;"),
        methodCall(
            smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Factory of the row of the subscribed channels. 21.16 to 21.28
 */
private object BrowsePageRowFactoryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    filters = listOf(
        methodCall(reference = { HideSubscribedChannelsBarConstructorFingerprint.method })
    )
)

/**
 * Creates the row of the subscribed channels of a page.
 */
internal object BrowsePageCreateRowFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    parameters = listOf("Z"),
    returnType = "V",
    filters = listOf(
        methodCall(
            reference = {
                if (is_21_16_or_greater && !is_21_29_or_greater) BrowsePageRowFactoryFingerprint.method
                else HideSubscribedChannelsBarConstructorFingerprint.method
            }
        )
    )
)

/**
 * Moves a row of a page, such as the subscribed channels, into the toolbar that the pages share.
 */
internal object ToolbarAddRowFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/view/ViewGroup;"),
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/view/ViewGroup;->getParent()Landroid/view/ViewParent;"),
        // The view of the toolbar that holds the rows.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/view/ViewGroup;",
            location = InstructionLocation.MatchAfterWithin(4)
        ),
        opcode(Opcode.IF_EQ, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/view/ViewGroup;->removeView(Landroid/view/View;)V",
            location = InstructionLocation.MatchAfterWithin(2)
        ),
        methodCall(
            smali = "Landroid/view/ViewGroup;->addView(Landroid/view/View;)V",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_VOID, location = InstructionLocation.MatchAfterImmediately())
    )
)

/**
 * Removes a row of a page from the toolbar, when the page is destroyed.
 * Matched in the class of [ToolbarAddRowFingerprint].
 */
internal object ToolbarRemoveRowFingerprint : Fingerprint(
    classFingerprint = ToolbarAddRowFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/view/ViewGroup;"),
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/view/ViewGroup;->getParent()Landroid/view/ViewParent;"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/view/ViewGroup;",
            location = InstructionLocation.MatchAfterWithin(2)
        ),
        opcode(Opcode.IF_NE, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/view/ViewGroup;->removeView(Landroid/view/View;)V",
            location = InstructionLocation.MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_VOID, location = InstructionLocation.MatchAfterImmediately())
    )
)

/**
 * Page of the Shorts player.
 */
internal object ShortsPaneFragmentOnCreateViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("r_pfcv")
    )
)

/**
 * Inline playback of the feeds, which plays above the pages.
 * 21.46+ has a second controller that the app can use instead, so every match is patched.
 */
internal object InlinePlaybackLifecycleControllerFingerprint : Fingerprint(
    filters = listOf(
        string("Requested Playback when currentRequest has status "),
        // The result of a playback that is not started.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/Throwable;"),
            returnType = "L"
        )
    )
)

/**
 * Matched in each class of [InlinePlaybackLifecycleControllerFingerprint].
 */
internal object InlinePlaybackLifecycleControllerConstructorFingerprint : Fingerprint(
    name = "<init>"
)

/**
 * Stops the current inline playback, unless there is none, or it is already stopping.
 * The stopping state is an int in one controller and an enum value in the other,
 * so the state check between the filters is not matched.
 * Matched in each class of [InlinePlaybackLifecycleControllerFingerprint].
 */
internal object InlinePlaybackStopFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    returnType = "L",
    filters = listOf(
        // The current playback request.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        opcode(Opcode.IF_EQZ, location = InstructionLocation.MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            returnType = "V",
            location = InstructionLocation.MatchAfterWithin(10)
        )
    )
)
