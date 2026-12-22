/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4923
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.tabletgrid

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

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

        // The community header is a View above the feed, and collapses and expands with the
        // nested scroll interop connection. The list feed passes it to the feed scroll connection
        // of community feeds, but the grid feed never does.
        val interopMethod = ListFeedContentFingerprint.instructionMatches[2].methodReference
        val sinkType = gridParameters[1]

        GridFeedContentFingerprint.let {
            it.method.apply {
                val connectionCall = it.instructionMatches[1]
                val connectionParameters =
                    connectionCall.methodReference.parameterTypes.map { type -> type.toString() }
                val registers = connectionCall.instruction.registersUsed

                val interopIndex = connectionParameters.indexOf(interopMethod.returnType)
                val interopRegister = registers[interopIndex]
                // Composer is the last object parameter, followed by the Compose int flags.
                val composerRegister = registers[connectionParameters.indexOfLast { type -> type != "I" }]
                // Compose default parameters mask, where a set bit replaces the argument with null.
                val defaultsMaskRegister = registers.last()
                val interopDefaultBitCleared = (1 shl interopIndex).inv()

                val sinkField = findFieldStoredFromConstructorParameter(it.classDef, sinkType)

                // Returns the interop connection for community feeds, or null.
                val getInteropMethod = it.classDef.addMethod(
                    name = "patch_getCommunityFeedInteropConnection",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                    returnType = interopMethod.returnType,
                    parameters = listOf(interopMethod.parameterTypes[1].toString()),
                    smali = """
                        iget-object v0, p0, $sinkField
                        invoke-static { v0 }, $EXTENSION_CLASS->isCommunityGridFeed(Ljava/lang/Object;)Z
                        move-result v0
                        if-eqz v0, :not_community
                        # No host view, and the defaults mask bit that uses the current view.
                        const/4 v0, 0x0
                        const/4 v1, 0x1
                        invoke-static { v0, p1, v1 }, $interopMethod
                        move-result-object v0
                        return-object v0
                        :not_community
                        const/4 v0, 0x0
                        return-object v0
                    """
                )

                addInstructions(
                    connectionCall.index,
                    """
                        invoke-direct { p0, v$composerRegister }, $getInteropMethod
                        move-result-object v$interopRegister
                        if-eqz v$interopRegister, :not_community
                        and-int/lit8 v$defaultsMaskRegister, v$defaultsMaskRegister, $interopDefaultBitCleared
                        :not_community
                        nop
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

// Merged R8 lambdas store the sink in an Object field, so the typed constructor parameter finds it.
private fun findFieldStoredFromConstructorParameter(
    classDef: ClassDef,
    parameterType: String
): FieldReference = classDef.methods.filter { it.name == "<init>" }.firstNotNullOfOrNull { constructor ->
    val types = constructor.parameterTypes.map { it.toString() }
    val parameterIndex = types.indexOf(parameterType)
    if (parameterIndex < 0) return@firstNotNullOfOrNull null

    val thisRegister = constructor.p0Register
    val parameterRegister = thisRegister + 1 +
        types.take(parameterIndex).sumOf { if (it == "J" || it == "D") 2 else 1 }

    constructor.implementation?.instructions?.firstOrNull { instruction ->
        instruction.opcode == Opcode.IPUT_OBJECT &&
            (instruction as TwoRegisterInstruction).registerA == parameterRegister &&
            instruction.registerB == thisRegister
    }?.let { (it as ReferenceInstruction).reference as FieldReference }
} ?: throw PatchException("Could not find field initialized from $parameterType in ${classDef.type}")
