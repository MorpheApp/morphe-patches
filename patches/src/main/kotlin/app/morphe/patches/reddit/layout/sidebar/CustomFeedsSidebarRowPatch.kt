/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch;"

private const val EXTENSION_PRESENTER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch$SidebarPresenterInterface;"

@Suppress("unused")
val customFeedsSidebarRowPatch = patch(
    name = "Custom Feeds sidebar row",
    description = "Adds an option to show Custom Feeds as its own row above Favorites in the sidebar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        // Replace both List.add() calls of the row.
        CustomFeedsCommunitiesFingerprint.let {
            it.method.apply {
                listOf(it.instructionMatches[1], it.instructionMatches[3]).forEach { match ->
                    val (listRegister, rowRegister) = match.getInstruction<Instruction>().registersUsed

                    replaceInstruction(
                        match.index,
                        "invoke-static { v$listRegister, v$rowRegister }, " +
                                "$EXTENSION_CLASS->addCommunitiesRow(Ljava/util/List;Ljava/lang/Object;)V"
                    )
                }
            }
        }

        CustomFeedsFavoritesFingerprint.let {
            val rowFieldMatch = it.instructionMatches.first()

            // Add an interface to allow extension code to get the obfuscated row field.
            it.classDef.addPatchInterface(
                EXTENSION_PRESENTER_INTERFACE,
                "patch_getCustomFeedsRow",
                rowFieldMatch.fieldReference
            )

            it.method.apply {
                val presenterRegister = rowFieldMatch.getInstruction<TwoRegisterInstruction>().registerB
                val sectionMatch = it.instructionMatches.last()
                val listParameter = CommunityDrawerBuilderFingerprint.originalMethod
                    .parameterTypes.indexOf("Ljava/util/List;")
                val listRegister = sectionMatch.getInstruction<Instruction>().registersUsed[listParameter]

                // Older app versions have no free 4-bit register here,
                // so the extension gets the row from the presenter.
                addInstruction(
                    sectionMatch.index,
                    "invoke-static { v$listRegister, v$presenterRegister }, " +
                            "$EXTENSION_CLASS->addStandaloneRow(Ljava/util/List;$EXTENSION_PRESENTER_INTERFACE)V"
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
