/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5841
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.exithint

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import com.android.tools.smali.dexlib2.Opcode

/**
 * Loads the "swipe again to exit" text, shows it as a toast and stores the toast.
 */
private fun exitHintToastFilters() = listOf(
    resourceLiteral(ResourceType.STRING, "tap_again_to_exit"),
    methodCall(
        parameters = listOf("Ljava/lang/CharSequence;", "[Ljava/lang/Object;"),
        location = MatchAfterWithin(8)
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
    opcode(Opcode.IPUT_OBJECT, MatchAfterWithin(5))
)

/**
 * Back press handler of the home screen, when back exits the app.
 */
internal object HomeExitHintFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = exitHintToastFilters() + newInstance(
        $$"Lcom/reddit/feedslegacy/switcher/impl/exitapp/RedditExitAppOnDoubleBackClickDelegate$handleAppExit$1;"
    )
)

/**
 * Back press handler of the bottom navigation bar (2026.49.0+).
 */
internal object BottomNavExitHintFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/launch/bottomnav/BottomNavBackExitDelegate$onBackPressedHandler$1;",
    name = "invoke",
    returnType = "V",
    parameters = listOf(),
    filters = exitHintToastFilters()
)
