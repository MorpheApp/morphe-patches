/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.postcardstyle

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.feedcards.PostUnitFingerprint
import app.morphe.patches.reddit.layout.flair.FeedPostSectionToStringFingerprint
import app.morphe.patches.reddit.layout.fullwidth.FeedPostStyleToStringFingerprint
import app.morphe.patches.reddit.layout.fullwidth.MediaInsetGetterFingerprint
import app.morphe.patches.reddit.layout.fullwidth.feedPostStyleMediaInsetFingerprint
import app.morphe.patches.reddit.layout.glassnav.BottomNavButtonFingerprint
import app.morphe.patches.reddit.layout.navigation.COMPOSABLE_LAMBDA_TYPE
import app.morphe.patches.reddit.layout.navigation.ComposableLambdaConstructorFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_50_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val FEED_POST_SECTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostCardStylePatch$FeedPostSection;"
private const val POST_SECTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostCardStylePatch$PostSection;"

@Suppress("unused")
val postCardStylePatch = patch(
    name = "Post card style",
    description = "Adds an option to restyle feed posts with a picture, gallery or video so the media blends " +
        "into the title and the action buttons float over it as glass. " +
        "This patch works with Reddit 2026.50.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch)

    execute {
        if (!is_2026_50_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Post card style' does not work with Reddit 2026.49.0 and earlier"
            )
        }

        // region Feed post section loop and interfaces.

        FeedPostSectionUnitFingerprint.let { match ->
            val sectionsField = match.instructionMatches[2].fieldReference
            val sectionKeyMethod = match.instructionMatches[6].methodReference
            val drawSectionMethod = match.instructionMatches[9].methodReference
            val sectionType = sectionKeyMethod.definingClass

            match.classDef.addPatchInterface(
                FEED_POST_SECTION_INTERFACE,
                "patch_getSections",
                """
                    iget-object v0, p0, $sectionsField
                    check-cast v0, Ljava/util/List;
                    return-object v0
                """
            )
            mutableClassDefBy(sectionType).apply {
                addPatchInterface(POST_SECTION_INTERFACE, "patch_getKey", sectionKeyMethod)
                addPatchInterface(
                    POST_SECTION_INTERFACE,
                    "patch_draw",
                    """
                        check-cast p1, ${drawSectionMethod.parameterTypes[0]}
                        check-cast p2, ${drawSectionMethod.parameterTypes[1]}
                        invoke-interface { p0, p1, p2, p3 }, $drawSectionMethod
                        return-void
                    """
                )
            }

            match.method.apply {
                val hookAIdx = match.instructionMatches[1].index
                val hookAInst = getInstruction<TwoRegisterInstruction>(hookAIdx)
                val flagReg = hookAInst.registerA
                val selfReg = hookAInst.registerB

                val sectionReg = getInstruction<OneRegisterInstruction>(match.instructionMatches[5].index).registerA
                val modifierType = match.instructionMatches[7].methodReference.returnType
                val alphaMoveIdx = match.instructionMatches[8].index
                val modReg = getInstruction<OneRegisterInstruction>(alphaMoveIdx).registerA

                val drawIdx = match.instructionMatches[9].index
                val drawInst = getInstruction(drawIdx)
                val drawRegs = drawInst.registersUsed
                val drawInvoke = if (drawInst is RegisterRangeInstruction) {
                    val start = drawInst.startRegister
                    "invoke-static/range { v$start .. v${start + 3} }, " +
                        "$EXTENSION_CLASS->drawSection(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)V"
                } else {
                    "invoke-static { v${drawRegs[0]}, v${drawRegs[1]}, v${drawRegs[2]}, v${drawRegs[3]} }, " +
                        "$EXTENSION_CLASS->drawSection(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)V"
                }

                // Edit from the highest index down so earlier indices stay valid.
                replaceInstruction(drawIdx, drawInvoke)
                addInstructions(
                    alphaMoveIdx + 1,
                    """
                        invoke-static { v$modReg, v$sectionReg }, $EXTENSION_CLASS->sectionModifier(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$modReg
                        check-cast v$modReg, $modifierType
                    """
                )
                addInstructions(
                    hookAIdx + 1,
                    """
                        invoke-static { v$selfReg, v$flagReg }, $EXTENSION_CLASS->beginCard(Ljava/lang/Object;Z)Z
                        move-result v$flagReg
                    """
                )
            }
        }

        // endregion

        // region Modifier.testTag for floating button pills.

        // Matches two buttons on purpose, and both call the same Modifier.testTag.
        BottomNavButtonFingerprint.matchAll().first().instructionMatches[1].getMethodCalled().apply {
            addInstructions(
                0,
                """
                    invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->tagModifier(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;
                    move-result-object t0
                    check-cast t0, ${parameterTypes[0]}
                    move-object/from16 p0, t0
                """
            )
        }

        // endregion

        // region Media inset getter shared with Full width feed media.

        val styleClass = FeedPostStyleToStringFingerprint.classDef
        val insetGetterName = MediaInsetGetterFingerprint.method.name

        feedPostStyleMediaInsetFingerprint(
            styleClass.superclass!!,
            insetGetterName
        ).matchAll().forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA
                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->insetMedia(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // endregion

        // region Dark colors wrapper for text and icons over the picture.

        val wrapperMethod = DarkThemeWrapperFingerprint.instructionMatches[2].methodReference
        val darkMethod = DarkThemeWrapperFingerprint.instructionMatches[3].methodReference
        val colorsType = wrapperMethod.parameterTypes[0].toString()
        val composerType = wrapperMethod.parameterTypes[5].toString()
        if (darkMethod.returnType != colorsType) {
            throw PatchException("Expected dark colors helper returning $colorsType, found ${darkMethod.returnType}")
        }

        DarkColorsFingerprint.method.addInstructions(
            0,
            """
                check-cast p0, $composerType
                invoke-static { p0 }, $darkMethod
                move-result-object t0
                return-object t0
            """
        )

        WithColorsFingerprint.method.addInstructions(
            0,
            """
                check-cast p0, $colorsType
                check-cast p1, ${wrapperMethod.parameterTypes[1]}
                check-cast p2, ${wrapperMethod.parameterTypes[2]}
                check-cast p3, ${wrapperMethod.parameterTypes[3]}
                check-cast p4, $COMPOSABLE_LAMBDA_TYPE
                check-cast p5, $composerType
                invoke-static/range { p0 .. p7 }, $wrapperMethod
                return-void
            """
        )

        val composableLambdaCtor = ComposableLambdaConstructorFingerprint.method
        NewComposableLambdaFingerprint.method.addInstructions(
            0,
            """
                new-instance t0, $COMPOSABLE_LAMBDA_TYPE
                check-cast p2, ${composableLambdaCtor.parameterTypes[2]}
                invoke-direct { t0, p0, p1, p2 }, $composableLambdaCtor
                return-object t0
            """
        )

        KotlinUnitFingerprint.method.addInstructions(
            0,
            """
                sget-object t0, ${KotlinUnitClassFingerprint.instructionMatches[0].fieldReference}
                return-object t0
            """
        )

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }

    finalize {
        if (!is_2026_50_0_or_greater) return@finalize

        // Finalize runs after Rounded post cards, so observe the final card color.
        PostUnitFingerprint.clearMatch()
        val unitType = FeedPostSectionToStringFingerprint.classDef.type
        val postUnitMatch = PostUnitFingerprint.matchAll().single { it.classDef.type == unitType }
        postUnitMatch.method.apply {
            val backgroundMatch = postUnitMatch.instructionMatches[1]
            val colorRegister = backgroundMatch.instruction.registersUsed[1]
            addInstructionsAtControlFlowLabel(
                backgroundMatch.index,
                "invoke-static/range { v$colorRegister .. v${colorRegister + 1} }, " +
                    "$EXTENSION_CLASS->observeCardColor(J)V"
            )
        }

        // Finalize runs after Full width feed media, so both patches can wrap the YouTube rounding calls.
        YoutubeVideoSectionFingerprint.let { match ->
            val roundMethod = match.instructionMatches[2].methodReference
            val roundType = roundMethod.returnType
            val roundIndices = listOf(
                match.instructionMatches[2].index to match.instructionMatches[3].index,
                match.instructionMatches[5].index to match.instructionMatches[6].index
            )
            val inset16Idx = match.instructionMatches[0].index
            val inset32Idx = match.instructionMatches[4].index

            match.method.apply {
                val edits = mutableListOf<Pair<Int, () -> Unit>>()
                for ((callIdx, moveIdx) in roundIndices) {
                    val argReg = getInstruction(callIdx).registersUsed.single()
                    val resReg = getInstruction<OneRegisterInstruction>(moveIdx).registerA
                    edits.add(
                        callIdx to {
                            addInstructions(moveIdx + 1, "check-cast v$resReg, $roundType")
                            replaceInstruction(
                                callIdx,
                                "invoke-static/range { v$argReg .. v$argReg }, " +
                                    "$EXTENSION_CLASS->youtubeShape(Ljava/lang/Object;)Ljava/lang/Object;"
                            )
                        }
                    )
                }
                for ((idx, helper) in listOf(inset16Idx to "youtubeInset", inset32Idx to "youtubeWidthInset")) {
                    val reg = getInstruction<OneRegisterInstruction>(idx).registerA
                    edits.add(
                        idx to {
                            addInstructions(
                                idx + 1,
                                """
                                    invoke-static/range { v$reg .. v$reg }, $EXTENSION_CLASS->$helper(F)F
                                    move-result v$reg
                                """
                            )
                        }
                    )
                }

                // Edit from the highest index down so earlier indices stay valid.
                for ((_, apply) in edits.sortedByDescending { it.first }) {
                    apply()
                }
                addInstructions(
                    0,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->beginYoutube(Ljava/lang/Object;)V"
                )
            }

            RoundMediaFingerprint.method.addInstructions(
                0,
                """
                    check-cast p0, ${roundMethod.parameterTypes[0]}
                    invoke-static { p0 }, $roundMethod
                    move-result-object t0
                    return-object t0
                """
            )
        }
    }
}
