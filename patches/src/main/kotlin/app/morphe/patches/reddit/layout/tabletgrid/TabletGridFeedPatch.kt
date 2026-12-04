/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4923
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.tabletgrid

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/TabletGridFeedPatch;"

internal const val FEED_TYPE_CLASS = "Lcom/reddit/feeds/data/FeedType;"

@Suppress("unused")
val tabletGridFeedPatch = patch(
    name = "Tablet grid feed",
    description = "Adds an option to show feeds as a grid with 2 or 3 columns on tablets."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        // Number of grid columns.
        CalculateCrossAxisCellSizesFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { p1, v$register }, $EXTENSION_CLASS->getGridColumns(II)I
                        move-result v$register
                    """
                )
            }
        }

        // Show the list feed with the grid feed composable that search results use.
        val gridFeed = SearchGridFeedFingerprint.instructionMatches[1].methodReference
        val gridParameters = gridFeed.parameterTypes.map { it.toString() }
        val footerField = SearchGridFeedFooterFingerprint.instructionMatches[1].fieldReference
        val paddingType = gridParameters[4]

        LatestFeedScreenFingerprint.instructionMatches[1].getMethodCalled().apply {
            val listParameters = parameterTypes.map { it.toString() }

            // Some app versions sort the list feed parameters by type,
            // so the list feed arguments are found by type and not by position.
            // Each argument used is the first of its type, and the first float is the top padding.
            fun listRegister(type: String) = "p${listParameters.indexOf(type)}"

            // The leading grid parameters are the same in all app versions.
            // The number of boolean flags and Compose int flags after them differ.
            // Padding is set to v4 before the other arguments.
            val setGridArguments = gridParameters.mapIndexedNotNull { index, type ->
                val register = "v$index"
                when (index) {
                    // Feed state, event sink, the first function and modifier.
                    0, 1, 2, 3 -> "move-object/from16 $register, ${listRegister(type)}"
                    4 -> null // Padding.
                    5 -> "const/4 $register, 0x0" // Item spacing.
                    6 -> "const/4 $register, 0x0" // Arrangement.
                    7 -> "sget-object $register, $footerField"
                    else -> when (type) {
                        "Z" -> "const/4 $register, 0x1"
                        "I" -> "const/4 $register, 0x0"
                        // Same object the list feed gets, such as the Compose composer.
                        else -> "move-object/from16 $register, ${listRegister(type)}"
                    }
                }
            }.joinToString("\n")

            addInstructions(
                0,
                """
                    move-object/from16 v0, ${listRegister(FEED_TYPE_CLASS)}
                    move-object/from16 v1, ${listRegister(gridParameters[1])}
                    invoke-static { v0, v1 }, $EXTENSION_CLASS->showGridFeed(Ljava/lang/Enum;Ljava/lang/Object;)Z
                    move-result v0
                    if-eqz v0, :list_feed

                    move/from16 v0, ${listRegister("F")}
                    invoke-static { v0 }, $EXTENSION_CLASS->getGridTopPadding(F)F
                    move-result v1
                    const/high16 v0, 0x41800000 # 16.0f
                    new-instance v4, $paddingType
                    invoke-direct { v4, v0, v1, v0, v0 }, $paddingType-><init>(FFFF)V
                    $setGridArguments
                    invoke-static/range { v0 .. v${gridParameters.size - 1} }, $gridFeed
                    return-void

                    :list_feed
                    nop
                """
            )
        }

        // Community header is a View AppBar that needs scroll forwarded from the grid, like Reddit's list feed.
        val gridContentMatch = GridFeedScrollConnectionFingerprint.matchOrNull()
        val interopMethod = NestedScrollInteropConnectionFingerprint.methodOrNull
        if (gridContentMatch != null && interopMethod != null) {
            gridContentMatch.apply {
                val thisRegister = instructionMatches[0]
                    .getInstruction<TwoRegisterInstruction>().registerB
                val callMatch = instructionMatches[1]
                val callInstruction = callMatch.getInstruction<RegisterRangeInstruction>()
                val start = callInstruction.startRegister
                val parentRegister = start + 3
                val tempRegister = start + 4
                val composerRegister = start + 5
                val maskRegister = start + callInstruction.registerCount - 1

                if (thisRegister > 15 || composerRegister > 15) {
                    throw PatchException("Grid scroll connection registers exceed 4-bit range")
                }

                val sinkField = classDef.fields.firstOrNull { it.type == gridParameters[1] }
                    ?: throw PatchException("Missing grid event sink field in ${classDef.type}")
                val parentType = callMatch.methodReference.parameterTypes[3]

                method.addInstructionsWithLabels(
                    callMatch.index,
                    """
                        iget-object v$parentRegister, v$thisRegister, $sinkField
                        invoke-static { v$parentRegister }, $EXTENSION_CLASS->isCommunityFeed(Ljava/lang/Object;)Z
                        move-result v$parentRegister
                        if-nez v$parentRegister, :community_feed
                        const/4 v$parentRegister, 0x0
                        goto :parent_set
                        :community_feed
                        const/4 v$parentRegister, 0x0
                        const/4 v$tempRegister, 0x1
                        invoke-static { v$parentRegister, v$composerRegister, v$tempRegister }, $interopMethod
                        move-result-object v$parentRegister
                        check-cast v$parentRegister, $parentType
                        const/4 v$tempRegister, 0x0
                        # Bit 3 of the Compose defaults mask would replace the parent with null.
                        and-int/lit8 v$maskRegister, v$maskRegister, -0x9
                        :parent_set
                        nop
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
