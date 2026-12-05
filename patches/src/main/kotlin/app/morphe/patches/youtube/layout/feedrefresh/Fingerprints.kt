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
import app.morphe.patcher.string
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
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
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
    parameters = listOf("L", "L", "Ljava/lang/Object;", "Ljava/lang/String;", "Z", "Z", "L", "Lj$/util/Optional;"),
    filters = listOf(
        string("PaneFragment"),
        fragmentTransactionReplaceCall(fragmentType)
    )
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
 * Base fragment of the pages.
 */
internal object PaneFragmentSaveInstanceStateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("PANE_STATE_HOLDER_KEY"),
        string("PaneFragment.RETAINED_STATE_INDEX_KEY")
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
 * Page of the Shorts player.
 */
internal object ShortsPaneFragmentOnCreateViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("r_pfcv")
    )
)
