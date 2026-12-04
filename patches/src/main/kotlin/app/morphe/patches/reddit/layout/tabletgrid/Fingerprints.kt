/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4923
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.tabletgrid

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Latest feed screen, which calls the composable that shows a feed as a list.
 */
internal object LatestFeedScreenFingerprint : Fingerprint(
    filters = listOf(
        string("latest_screen_surface"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            definingClass = "Lcom/reddit/feeds/ui/composables/feed/",
            returnType = "V"
        )
    )
)

/**
 * Search results, which call the composable that shows a feed as a staggered grid.
 */
internal object SearchGridFeedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("search_screen_surface"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            definingClass = "Lcom/reddit/feeds/ui/composables/feed/",
            returnType = "V"
        )
    )
)

/**
 * Footer that search results pass to the grid feed.
 */
internal object SearchGridFeedFooterFingerprint : Fingerprint(
    classFingerprint = SearchGridFeedFingerprint,
    filters = listOf(
        string("search_screen_surface"),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            type = {
                SearchGridFeedFingerprint.instructionMatches[1]
                    .methodReference.parameterTypes[7]
            }
        )
    )
)

/**
 * Staggered grid cells with a fixed number of columns.
 */
internal object FixedStaggeredGridCellsFingerprint : Fingerprint(
    name = "<init>",
    parameters = listOf("I"),
    filters = listOf(
        string("grid with no rows/columns")
    )
)

internal object CalculateCrossAxisCellSizesFingerprint : Fingerprint(
    classFingerprint = FixedStaggeredGridCellsFingerprint,
    returnType = "[I",
    parameters = listOf("I", "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "this",
            type = "I"
        )
    )
)

/**
 * Compose nested-scroll interop connection builder.
 */
internal object NestedScrollInteropConnectionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("Landroid/view/View;", "L", "I"),
    filters = listOf(
        fieldAccess(definingClass = "Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt;")
    )
)

/**
 * Grid feed content, which builds the feed scroll connection with no parent.
 */
internal object GridFeedScrollConnectionFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            definingClass = "Lcom/reddit/feeds/ui/composables/feed/",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            definingClass = "Landroidx/compose/ui/input/nestedscroll/",
            location = MatchAfterWithin(4)
        )
    ),
    custom = { _, classDef ->
        classDef.fields.any { it.type == "Landroidx/compose/foundation/lazy/staggeredgrid/b;" }
    }
)
