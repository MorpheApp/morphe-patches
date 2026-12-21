/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6808
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/RecentlyVisitedLimitPatch;"

@Suppress("unused")
val recentlyVisitedLimitPatch = patch(
    name = "Recently visited community limit",
    description = "Adds an option to set how many communities Reddit keeps in Recently Visited."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        RecentSubredditsQueryFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->getQueryLimit(I)I
                move-result p1
            """
        )

        RecentSubredditsCleanupFingerprint.let {
            val query = it.instructionMatches.first()
            val register = query.getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstructions(
                query.index + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getCleanupQuery(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$register
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
