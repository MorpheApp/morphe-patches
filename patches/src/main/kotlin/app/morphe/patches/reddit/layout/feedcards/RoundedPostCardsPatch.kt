/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedcards

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.autoscroll.MainActivityOnResumeFingerprint
import app.morphe.patches.reddit.misc.compose.OffsetFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.compose.modifierType
import app.morphe.patches.reddit.misc.feed.feedHookPatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val CARD_MODIFIER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$CardModifier;"
private const val GRAPHICS_LAYER_SCOPE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$GraphicsLayerScope;"

@Suppress("unused")
val roundedPostCardsPatch = patch(
    name = "Rounded post cards",
    description = "Adds an option to show feed posts as rounded cards with space between them, " +
        "optionally stacked as a deck on home feeds. This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch, feedHookPatch)

    execute {
        // composePatch adds Modifier.patch_clip and newRoundedCornerShape only with 2026.40.0 and newer.
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Rounded post cards' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        // region Cards.

        PostUnitFingerprint.matchAll().forEach { match ->
            match.method.apply {
                val backgroundMatch = match.instructionMatches[1]
                val backgroundRegisters = backgroundMatch.instruction.registersUsed
                val modifierRegister = backgroundRegisters[0]
                val colorRegister = backgroundRegisters[1]
                val shapeRegister = backgroundRegisters[3]
                val backgroundCall = backgroundMatch.methodReference

                val cardIndex = match.instructionMatches[2].index
                val cardRegister = getInstruction<OneRegisterInstruction>(cardIndex).registerA

                // Insert from the last index to the first, so the indexes stay valid.
                addInstructions(
                    cardIndex + 1,
                    """
                        invoke-static { v$cardRegister }, $EXTENSION_CLASS->clipCard(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$cardRegister
                        check-cast v$cardRegister, ${backgroundCall.returnType}
                    """
                )

                addInstructionsAtControlFlowLabel(
                    backgroundMatch.index,
                    """
                        invoke-static { v$modifierRegister }, $EXTENSION_CLASS->getOuterModifier(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$modifierRegister
                        check-cast v$modifierRegister, ${backgroundCall.parameterTypes[0]}
                        invoke-static { v$shapeRegister }, $EXTENSION_CLASS->getCardShape(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$shapeRegister
                        check-cast v$shapeRegister, ${backgroundCall.parameterTypes[2]}
                        invoke-static/range { v$colorRegister .. v${colorRegister + 1} }, $EXTENSION_CLASS->getCardColor(J)J
                        move-result-wide v$colorRegister
                    """
                )
            }
        }

        FeedDividerFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->hideDivider()Z
                move-result t0
                if-eqz t0, :show
                return-void
                :show
                nop
            """
        )

        FeedLazyColumnFingerprint.let {
            it.method.apply {
                val columnMatch = it.instructionMatches[2]
                val modifierRegister = columnMatch.instruction.registersUsed[0]

                addInstructionsAtControlFlowLabel(
                    columnMatch.index,
                    """
                        invoke-static { v$modifierRegister }, $EXTENSION_CLASS->getFeedListModifier(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$modifierRegister
                        check-cast v$modifierRegister, ${columnMatch.methodReference.parameterTypes[0]}
                    """
                )

                val feedTypeIndex = it.instructionMatches[1].index
                val feedTypeRegister = getInstruction<TwoRegisterInstruction>(feedTypeIndex).registerA

                addInstruction(
                    feedTypeIndex + 1,
                    "invoke-static { v$feedTypeRegister }, " +
                        "$EXTENSION_CLASS->setFeedListType(Ljava/lang/Enum;)V"
                )
            }
        }

        // endregion

        // region Compose access for the stacked cards.

        mutableClassDefBy(modifierType).apply {
            // then(pointerInteropFilter(onTouchEvent, requestDisallowInterceptTouchEvent = null))
            // Before 2026.45.0 the method has a receiver and does the then() itself.
            addPatchInterface(
                CARD_MODIFIER_INTERFACE,
                "patch_pointerInteropFilter",
                if (is_2026_45_0_or_greater) {
                    """
                        const/4 v0, 0x0
                        invoke-static { p1, v0 }, ${PointerInteropFilterFingerprint.originalMethod}
                        move-result-object v0
                        invoke-interface { p0, v0 }, ${OffsetFingerprint.instructionMatches[1].methodReference}
                        move-result-object v0
                        return-object v0
                    """
                } else {
                    """
                        const/4 v0, 0x0
                        invoke-static { p0, v0, p1 }, ${LegacyPointerInteropFilterFingerprint.originalMethod}
                        move-result-object v0
                        return-object v0
                    """
                }
            )
        }

        GraphicsLayerScopeResetFingerprint.instructionMatches.let { matches ->
            mutableClassDefBy(graphicsLayerScopeType).apply {
                listOf(
                    "patch_setScaleX" to 1,
                    "patch_setScaleY" to 2,
                    "patch_setAlpha" to 3,
                    "patch_setTranslationY" to 5,
                    "patch_setShadowElevation" to 6,
                    "patch_setShape" to 10,
                    "patch_setClip" to 11,
                    "patch_setRenderEffect" to 12
                ).forEach { (methodName, matchIndex) ->
                    addPatchInterface(
                        GRAPHICS_LAYER_SCOPE_INTERFACE,
                        methodName,
                        matches[matchIndex].methodReference
                    )
                }
            }
        }

        // The last parameter is the edge treatment TileMode.Clamp.
        NewBlurEffectFingerprint.method.addInstructions(
            0,
            """
                new-instance t0, $blurEffectType
                const/4 t1, 0x0
                invoke-direct { t0, p0, p0, t1 }, ${BlurLayerBlockFingerprint.instructionMatches[1].methodReference}
                return-object t0
            """
        )

        // endregion

        // Tapping a card in the stack scrolls to it.
        MainActivityOnResumeFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityResumed(Landroid/app/Activity;)V"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
