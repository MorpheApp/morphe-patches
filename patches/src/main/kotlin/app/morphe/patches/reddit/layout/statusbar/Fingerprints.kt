/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.statusbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.Opcode

// If the side rail is shown.
private val sideRailFilters = listOf(
    methodCall(
        opcode = Opcode.INVOKE_STATIC,
        parameters = listOf("L"),
        returnType = "Z"
    ),
    opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
)

// The feed, followed by the background of the app bar.
private val feedFilters = listOf(
    // Modifier of the feed.
    methodCall(
        opcode = Opcode.INVOKE_STATIC,
        definingClass = "Landroidx/compose/ui/input/nestedscroll/c;"
    ),
    // WindowInsets.statusBars
    methodCall(
        opcode = Opcode.INVOKE_STATIC,
        parameters = listOf("L"),
        returnType = "L",
        location = MatchAfterWithin(20)
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    // Modifier.windowInsetsPadding
    methodCall(
        opcode = Opcode.INVOKE_STATIC,
        parameters = listOf("L", "L"),
        returnType = "L",
        location = MatchAfterWithin(5)
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),

    // Modifier.background of the app bar.
    methodCall(
        opcode = Opcode.INVOKE_STATIC,
        parameters = listOf("L", "J", "L"),
        returnType = "L"
    )
)

private val appBarLayerFilters = listOf(
    // Modifier.graphicsLayer, with the alpha of the app bar.
    methodCall(
        definingClass = "Landroidx/compose/ui/graphics/d;",
        returnType = "L",
        location = MatchAfterWithin(50)
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
)

/**
 * Home feed and the app bar above it, 2026.41.0+
 */
internal object HomeScaffoldFingerprint : Fingerprint(
    returnType = "V",
    filters = sideRailFilters + feedFilters + appBarLayerFilters
)

/**
 * Home feed and the app bar above it, 2026.40.0.
 * The side rail is checked after the feed.
 */
internal object HomeScaffoldLegacyFingerprint : Fingerprint(
    returnType = "V",
    filters = feedFilters + sideRailFilters + appBarLayerFilters
)

internal object HomeTopBarHeightFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feedslegacy/switcher/impl/homepager/compose/HomePagerScreen;",
    returnType = "F",
    parameters = listOf(),
    filters = listOf(
        anyInstruction(
            // Height between the feed tabs being hidden and shown.
            methodCall(
                opcode = Opcode.INVOKE_STATIC,
                parameters = listOf("F", "F", "F"),
                returnType = "F"
            ),
            // 2026.50.0+ calculates the height in another method.
            methodCall(
                opcode = Opcode.INVOKE_STATIC,
                parameters = listOf("F", "Z", "F", "F"),
                returnType = "F"
            )
        )
    )
)
