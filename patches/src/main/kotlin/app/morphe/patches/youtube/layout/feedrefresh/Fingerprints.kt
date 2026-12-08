/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedrefresh

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.InstructionLocation
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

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
 * The fragment manager runs the commit runnables of a transaction after it executes it.
 */
internal fun fragmentManagerCommitRunnablesFingerprint(fragmentManagerType: String) = Fingerprint(
    definingClass = fragmentManagerType,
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
    fragmentType: String,
    location: InstructionLocation = InstructionLocation.MatchAfterAnywhere()
) = methodCall(
    parameters = listOf("I", fragmentType, "Ljava/lang/String;"),
    returnType = "V",
    location = location
)

/**
 * Shows a page of the navigation, in place of the current page.
 */
internal fun fragmentNavigatorShowPageFingerprint(fragmentType: String) = Fingerprint(
    returnType = "V",
    filters = listOf(
        fragmentTransactionReplaceCall(fragmentType),
        string("FragmentNavigator.save() was not followed by a push() or restore().")
    )
)

/**
 * Before 21.30, shows a page of the navigation with a replace call without a tag, in a transaction
 * of the fragment manager that it gets from the navigator. Before 21.07, this is a lambda.
 */
internal fun fragmentNavigatorShowPageLegacyFingerprint(fragmentManagerType: String, fragmentType: String) =
    Fingerprint(
        filters = listOf(
            methodCall(returnType = fragmentManagerType, parameters = listOf()),
            methodCall(
                parameters = listOf("I", fragmentType),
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
internal fun paneNavigatorShowPaneFingerprint(fragmentType: String) = Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "Ljava/lang/Object;", "Ljava/lang/String;", "I", "I", "Z", "Z"),
    filters = listOf(
        string("PaneFragment"),
        fragmentTransactionReplaceCall(fragmentType)
    )
)

/**
 * Same as [paneNavigatorShowPaneFingerprint], for the pages opened with an endpoint.
 */
internal fun paneNavigatorShowPaneWithEndpointFingerprint(fragmentType: String) = Fingerprint(
    returnType = "V",
    filters = listOf(
        string("PaneFragment"),
        fragmentTransactionReplaceCall(fragmentType)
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
 * The back stack of the navigator is read to find the tag of the last entry, before the page is shown.
 */
internal fun fragmentNavigatorBackStackFingerprint(navigatorType: String, fragmentType: String) = Fingerprint(
    definingClass = navigatorType,
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = navigatorType),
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
        fragmentTransactionReplaceCall(fragmentType, InstructionLocation.MatchAfterWithin(20)),
        string("FragmentNavigator.save() was not followed by a push() or restore().")
    )
)

/**
 * Before 21.30, the back stack of the navigator is read to find the last entry, before the page is shown.
 */
internal fun fragmentNavigatorBackStackLegacyFingerprint(
    showPageClassType: String,
    showPageMethodName: String,
    navigatorType: String
) = Fingerprint(
    definingClass = showPageClassType,
    name = showPageMethodName,
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = navigatorType),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = navigatorType,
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
 * Base fragment of the pages.
 */
internal object PaneFragmentSaveInstanceStateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("[TransactionTooLargeHandler] fragment bundle exceeds MAX_PARCEL_SIZE, clearing. Size (bytes): ")
    )
)

/**
 * When the page starts, it updates the page style if it has a page style provider (first interface calls),
 * then tells the app that it is the current page (last interface call).
 * 21.49+
 */
internal fun paneFragmentOnStartFingerprint(paneFragmentType: String) = Fingerprint(
    definingClass = paneFragmentType,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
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
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(paneFragmentType),
            returnType = "V",
            location = InstructionLocation.MatchAfterImmediately()
        )
    )
)

/**
 * Before 20.51, when the page starts, it updates the page style if it has a page style provider.
 */
internal fun paneFragmentOnStartBefore2051Fingerprint(paneFragmentType: String) = Fingerprint(
    definingClass = paneFragmentType,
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
)

/**
 * Before 20.51, when the page resumes, it tells the listeners of the navigator that it is the current page,
 * unless it is the Shorts player.
 */
internal fun paneFragmentOnResumeBefore2051Fingerprint(paneFragmentType: String) = Fingerprint(
    definingClass = paneFragmentType,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("reel_watch_pager_fragment"),
        // The navigator.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = InstructionLocation.MatchAfterWithin(5)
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
 * When the page starts, it tells the app that it is the current page (first interface call),
 * then, if a flag is on, updates the page style (last interface call).
 * 21.48 and older.
 */
internal fun paneFragmentOnStartLegacyFingerprint(paneFragmentType: String) = Fingerprint(
    definingClass = paneFragmentType,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(paneFragmentType),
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
internal fun fragmentResumeLegacyFingerprint(fragmentType: String) = Fingerprint(
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = fragmentType,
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
 * When the page resumes, it tells the toolbar (last interface call) if a flag is on, and the toolbar
 * then shows the buttons of the page. The pause method does the same, so the first filter
 * tells the resume method apart.
 */
internal fun paneFragmentOnResumeFingerprint(paneFragmentType: String, resumeFilter: InstructionFilter) =
    Fingerprint(
        definingClass = paneFragmentType,
        returnType = "V",
        parameters = listOf(),
        filters = listOf(
            resumeFilter,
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
    )

internal const val DEFAULT_TABS_BAR_CLASS = "Lcom/google/android/libraries/youtube/rendering/ui/tabs/DefaultTabsBar;"

/**
 * Method of the page that gives the toolbar that the page uses, as when the page puts its tabs in the bar of the tabs.
 */
internal fun paneFragmentToolbarFingerprint(paneFragmentType: String, toolbarType: String) = Fingerprint(
    definingClass = paneFragmentType,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = toolbarType,
    parameters = listOf()
)

/**
 * Method of the toolbar that gives the bar of the tabs under the toolbar, which the pages share.
 */
internal fun toolbarTabsBarFingerprint(toolbarType: String) = Fingerprint(
    definingClass = toolbarType,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.ABSTRACT),
    returnType = DEFAULT_TABS_BAR_CLASS,
    parameters = listOf()
)

/**
 * Method of the toolbar that gives the view that holds the bar of the tabs.
 */
internal fun toolbarTabsBarContainerFingerprint(toolbarType: String) = Fingerprint(
    definingClass = toolbarType,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.ABSTRACT),
    returnType = "Landroid/view/ViewGroup;",
    parameters = listOf()
)

/**
 * Removes the tabs of the bar of the tabs (first and third fields) and unselects its tab (last field).
 */
internal fun tabsBarClearTabsFingerprint(tabsBarType: String) = Fingerprint(
    definingClass = tabsBarType,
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
internal fun tabsBarClearIndicatorFingerprint(clearTabsMethod: MethodReference) = Fingerprint(
    definingClass = DEFAULT_TABS_BAR_CLASS,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_SUPER,
            definingClass = clearTabsMethod.definingClass,
            name = clearTabsMethod.name,
            parameters = listOf(),
            returnType = "V"
        ),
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
internal fun tabsBarMoveIndicatorFingerprint(indicatorTabField: FieldReference, indicatorOffsetField: FieldReference) =
    Fingerprint(
        definingClass = DEFAULT_TABS_BAR_CLASS,
        returnType = "V",
        parameters = listOf("I", "F", "Z"),
        filters = listOf(
            fieldAccess(opcode = Opcode.IPUT, reference = indicatorTabField),
            fieldAccess(
                opcode = Opcode.IPUT,
                reference = indicatorOffsetField,
                location = InstructionLocation.MatchAfterImmediately()
            )
        )
    )

/**
 * Shows a tab of the bar of the tabs as selected or not.
 */
internal fun tabsBarShowTabSelectedFingerprint(tabsBarType: String) = Fingerprint(
    definingClass = tabsBarType,
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.ABSTRACT),
    returnType = "V",
    parameters = listOf("I", "Z")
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
 * 21.49 also has an obfuscated copy of the controller, so the class is matched by name too.
 */
internal object InlinePlaybackLifecycleControllerFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/ui/inline/DefaultInlinePlaybackLifecycleController;",
    filters = listOf(
        string("Requested Playback when currentRequest has status ")
    )
)

/**
 * 21.47 and older. The controller class is obfuscated and has no duplicate.
 */
internal object InlinePlaybackLifecycleControllerLegacyFingerprint : Fingerprint(
    filters = listOf(
        string("Requested Playback when currentRequest has status ")
    )
)

internal fun inlinePlaybackLifecycleControllerConstructorFingerprint(
    controllerFingerprint: Fingerprint
) = Fingerprint(
    classFingerprint = controllerFingerprint,
    name = "<init>"
)

/**
 * Stops the current inline playback, unless it is already stopping (state 3).
 */
internal fun inlinePlaybackStopFingerprint(
    controllerFingerprint: Fingerprint
) = Fingerprint(
    classFingerprint = controllerFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    returnType = "L",
    filters = listOf(
        opcode(Opcode.IGET),
        literal(3, location = InstructionLocation.MatchAfterImmediately()),
        anyInstruction(
            opcode(Opcode.IF_EQ),
            opcode(Opcode.IF_NE),
            location = InstructionLocation.MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            returnType = "V"
        )
    )
)
