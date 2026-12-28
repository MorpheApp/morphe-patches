/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.snapscroll

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.volumekeys.volumeKeyNavigationPatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/SnapFeedScrollPatch;"
private const val FLING_ANIMATION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SnapFeedScrollPatch$FlingAnimation;"
private const val DEFAULT_FLING_BEHAVIOR_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SnapFeedScrollPatch$DefaultFlingBehavior;"
private const val SNAP_LAYOUT_PROVIDER_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/SnapFeedScrollPatch$SnapLayoutProvider;"

@Suppress("unused")
val snapFeedScrollPatch = patch(
    name = "Snap feed scrolling",
    description = "Adds an option to make each flick on a feed glide to the next or previous post. " +
        "This patch works with Reddit 2026.37.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch,
        versionCheckPatch,
        volumeKeyNavigationPatch
    )

    execute {
        // 'Volume key navigation' tracks the feeds only with 2026.37.0 and newer.
        if (!is_2026_37_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Snap feed scrolling' does not work with Reddit 2026.36.0 and earlier"
            )
        }

        FlingAnimationFingerprint.let {
            val this0Field = it.instructionMatches[0].fieldReference
            val scrollableStateField = ScrollingLogicConstructorFingerprint.instructionMatches[1].fieldReference

            it.classDef.addPatchInterface(
                FLING_ANIMATION_INTERFACE,
                "patch_getScrollableState",
                """
                    iget-object v0, p0, $this0Field
                    iget-object v0, v0, $scrollableStateField
                    return-object v0
                """
            )

            val flingCall = it.instructionMatches[1]
            // performFling(scope, velocity, continuation) on the fling behavior.
            val registers = flingCall.instruction.registersUsed
            val behaviorRegister = registers[0]
            val velocityRegister = registers[2]
            val lambdaRegister = registers[3]

            it.method.addInstructions(
                flingCall.index,
                """
                    invoke-static { v$lambdaRegister, v$behaviorRegister, v$velocityRegister }, $EXTENSION_CLASS->getFlingBehavior(${FLING_ANIMATION_INTERFACE}Ljava/lang/Object;F)Ljava/lang/Object;
                    move-result-object v$behaviorRegister
                    check-cast v$behaviorRegister, ${flingCall.methodReference.definingClass}
                """
            )
        }

        val approachMethod = SnapFlingResultFingerprint.instructionMatches[1].methodReference
        val snapMethod = SnapFlingResultFingerprint.instructionMatches[2].methodReference
        val providerInterface = approachMethod.definingClass
        val snapFlingConstructor = SnapFlingBehaviorConstructorFingerprint.originalMethod
        val snapSpecInterface = snapFlingConstructor.parameterTypes[2].toString()
        val decayField = DefaultFlingDecayFingerprint.instructionMatches[0].fieldReference
        val springFactoryMethod = SpringFactoryFingerprint.originalMethod

        mutableClassDefBy(decayField.definingClass).addPatchInterface(
            DEFAULT_FLING_BEHAVIOR_INTERFACE,
            "patch_newSnapFlingBehavior",
            """
                check-cast p1, $providerInterface
                iget-object v0, p0, $decayField
                const/4 v1, 0x0
                const/4 v2, 0x0
                invoke-static { p2, p3, v1, v2 }, $springFactoryMethod
                move-result-object v1
                check-cast v1, $snapSpecInterface
                new-instance v2, ${snapFlingConstructor.definingClass}
                invoke-direct { v2, p1, v0, v1 }, $snapFlingConstructor
                return-object v2
            """
        )

        mutableClassDefBy(SNAP_LAYOUT_PROVIDER_CLASS).apply {
            interfaces.add(providerInterface)
            addMethod(
                name = approachMethod.name,
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = approachMethod.returnType,
                parameters = listOf("F", "F"),
                smali = """
                    invoke-static { p1, p2 }, $EXTENSION_CLASS->getApproachOffset(FF)F
                    move-result v0
                    return v0
                """
            )
            addMethod(
                name = snapMethod.name,
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                returnType = snapMethod.returnType,
                parameters = listOf("F"),
                smali = """
                    invoke-static { p1 }, $EXTENSION_CLASS->getSnapOffset(F)F
                    move-result v0
                    return v0
                """
            )
        }

        // Custom feeds are not tracked by 'Volume key navigation', so record their list state.
        CustomFeedContentFingerprint.let {
            val castIndex = it.instructionMatches.first().index
            val stateRegister = it.method.getInstruction<OneRegisterInstruction>(castIndex).registerA

            it.method.addInstruction(
                castIndex + 1,
                "invoke-static { v$stateRegister }, " +
                    "$EXTENSION_CLASS->onCustomFeedListState(Ljava/lang/Object;)V"
            )
        }

        // Community feeds have their own list state, which 'Volume key navigation' does not track.
        CommunityFeedListStateFingerprint.let {
            val fieldIndex = it.instructionMatches.first().index
            val stateRegister = it.method.getInstruction<OneRegisterInstruction>(fieldIndex).registerA

            it.method.addInstruction(
                fieldIndex + 1,
                "invoke-static { v$stateRegister }, " +
                    "$EXTENSION_CLASS->onCustomFeedListState(Ljava/lang/Object;)V"
            )
        }

        // Post screens use a feed list for their comments, which must not snap.
        PostDetailListStateFingerprint.matchAll().forEach {
            val moveResultIndex = it.instructionMatches[1].index
            val stateRegister = it.method.getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

            it.method.addInstruction(
                moveResultIndex + 1,
                "invoke-static { v$stateRegister }, " +
                    "$EXTENSION_CLASS->onPostListState(Ljava/lang/Object;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
