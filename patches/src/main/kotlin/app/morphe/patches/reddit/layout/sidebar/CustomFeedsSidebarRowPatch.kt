/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch;"

private fun isRowFieldGet(instruction: Instruction, rowField: FieldReference): Boolean =
    instruction.opcode == Opcode.IGET_OBJECT &&
        instruction.getReference<FieldReference>() == rowField

private fun isListAdd(instruction: Instruction): Boolean =
    instruction.opcode == Opcode.INVOKE_INTERFACE &&
        instruction.getReference<MethodReference>()?.let { ref ->
            ref.definingClass == "Ljava/util/List;" &&
                ref.name == "add" &&
                ref.returnType == "Z" &&
                ref.parameterTypes.size == 1 &&
                ref.parameterTypes[0].toString() == "Ljava/lang/Object;"
        } == true

private fun isCollectionsKtCall(instruction: Instruction): Boolean =
    instruction.opcode == Opcode.INVOKE_STATIC &&
        instruction.getReference<MethodReference>()?.definingClass == "Lkotlin/collections/CollectionsKt;"

private fun isBuilderCall(instruction: Instruction, builderMethod: MethodReference): Boolean =
    (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
        instruction.getReference<MethodReference>() == builderMethod

@Suppress("unused")
val customFeedsSidebarRowPatch = patch(
    name = "Custom Feeds sidebar row",
    description = "Adds an option to show Custom Feeds as its own row above Favorites in the sidebar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        val rowField = CustomFeedsRowFieldFingerprint.instructionMatches.last().fieldReference
        val builderMethod = CommunityDrawerBuilderFingerprint.method
        val listParameterIndex = builderMethod.parameterTypes.indexOf("Ljava/util/List;")

        CommunityDrawerBuildListFingerprint.method.apply {
            val methodInstructions = instructions.toList()
            val communityAddIndices = (1 until methodInstructions.size).filter { i ->
                isListAdd(methodInstructions[i]) && isRowFieldGet(methodInstructions[i - 1], rowField)
            }
            if (communityAddIndices.isEmpty()) {
                throw PatchException("Could not find Communities List.add calls for Custom Feeds")
            }

            val favoritesPrependIndex = (0 until methodInstructions.size - 1).firstOrNull { i ->
                isRowFieldGet(methodInstructions[i], rowField) &&
                    isCollectionsKtCall(methodInstructions[i + 1])
            } ?: throw PatchException("Could not find Favorites prepend for Custom Feeds")

            val favoritesCallIndex = (favoritesPrependIndex + 2 until methodInstructions.size)
                .firstOrNull { i -> isBuilderCall(methodInstructions[i], builderMethod) }
                ?: throw PatchException("Could not find Favorites section call")

            val listRegister = methodInstructions[favoritesCallIndex].registersUsed[listParameterIndex]

            communityAddIndices.forEach { index ->
                val (listReg, rowReg) = methodInstructions[index].registersUsed
                replaceInstruction(
                    index,
                    "invoke-static { v$listReg, v$rowReg }, " +
                        "$EXTENSION_CLASS->addToCommunities(Ljava/util/List;Ljava/lang/Object;)V"
                )
            }

            val freeRegister = findFreeRegister(favoritesCallIndex, listRegister)
            addInstructions(
                favoritesCallIndex,
                """
                    iget-object v$freeRegister, p0, $rowField
                    invoke-static { v$listRegister, v$freeRegister }, $EXTENSION_CLASS->addStandaloneRow(Ljava/util/List;Ljava/lang/Object;)V
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
