/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedcards

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.compose.modifierType
import app.morphe.patches.reddit.misc.feed.feedHookPatch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.logging.Logger

internal const val CARD_MODIFIER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$CardModifier;"
private const val LAYOUT_COORDINATES_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$LayoutCoordinates;"
internal const val GRAPHICS_LAYER_SCOPE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$GraphicsLayerScope;"
private const val FEED_LIST_OWNER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$FeedListOwner;"
private const val FEED_TYPE_CLASS = "Lcom/reddit/feeds/data/FeedType;"

@Suppress("unused")
val roundedPostCardsPatch = patch(
    name = "Rounded post cards",
    description = "Adds an option to show feed posts as rounded cards with space between them, " +
        "optionally stacked as a deck on home feeds. This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch, feedHookPatch)

    execute {
        // composePatch adds Modifier.patch_clip only with 2026.45.0 and newer.
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Rounded post cards' requires Reddit 2026.45.0+"
            )
        }

        hookPostUnit()
        hookDivider()
        hookBridges()
        hookStackBridges()
        hookFeedSpacing()
        hookStackTapToScroll()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookPostUnit() {
    FeedPostUnitFingerprint.let { match ->
        val method = match.method
        val bgMatch = match.instructionMatches[1]
        val moveResultMatch = match.instructionMatches[2]
        val outerModMatch = match.instructionMatches[3]

        if (outerModMatch.index >= bgMatch.index) {
            throw PatchException("Expected outer modifier call before background call in FeedPostUnitFingerprint")
        }

        val bgRef = bgMatch.methodReference
        val unitModifierType = bgRef.parameterTypes[0].toString()
        val shapeType = bgRef.parameterTypes[2].toString()
        val returnType = bgRef.returnType

        val outerModReg = outerModMatch.instruction.registersUsed.last()
        val bgRegs = bgMatch.instruction.registersUsed
        val colorLowReg = bgRegs[1]
        val shapeReg = bgRegs[3]
        val cardModReg = method.getInstruction<OneRegisterInstruction>(moveResultMatch.index).registerA

        // Insert from highest index down so earlier indices remain valid.
        method.addInstructions(
            moveResultMatch.index + 1,
            """
                invoke-static/range { v$cardModReg .. v$cardModReg }, $EXTENSION_CLASS->clipCard(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v$cardModReg
                check-cast v$cardModReg, $returnType
            """
        )
        method.addInstructionsAtControlFlowLabel(
            bgMatch.index,
            """
                invoke-static/range { v$shapeReg .. v$shapeReg }, $EXTENSION_CLASS->cardShape(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v$shapeReg
                check-cast v$shapeReg, $shapeType
                invoke-static/range { v$colorLowReg .. v${colorLowReg + 1} }, $EXTENSION_CLASS->cardColor(J)J
                move-result-wide v$colorLowReg
            """
        )
        method.addInstructionsAtControlFlowLabel(
            outerModMatch.index,
            """
                invoke-static/range { v$outerModReg .. v$outerModReg }, $EXTENSION_CLASS->outerModifier(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v$outerModReg
                check-cast v$outerModReg, $unitModifierType
            """
        )
    }
}

private fun hookDivider() {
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
}

private fun hookBridges() {
    val shapeMethod = FeedItemLambdaFingerprint.instructionMatches[0].methodReference

    NewRoundedCornerShapeFingerprint.method.addInstructions(
        0,
        """
            const/4 t0, 0x0
            invoke-static { p0, p0, p0, p0, t0 }, $shapeMethod
            move-result-object t0
            return-object t0
        """
    )
}

private fun hookStackBridges() {
    hookModifierBridges()
    hookCoordinatesBridges()
    hookLayerScopeBridges()
}

private fun hookModifierBridges() {
    val graphicsLayerMethod = GraphicsLayerBlockFingerprint.originalMethod
    val onPositionedMethod = OnPositionedUserFingerprint.instructionMatches[1].methodReference
    val wrapContentHeightMethod = WrapContentHeightFingerprint.originalMethod
    val requiredHeightMethod = RequiredHeightFingerprint.originalMethod

    mutableClassDefBy(modifierType).apply {
        addPatchInterface(
            CARD_MODIFIER_INTERFACE,
            "patch_graphicsLayer",
            """
                invoke-static { p0, p1 }, $graphicsLayerMethod
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(
            CARD_MODIFIER_INTERFACE,
            "patch_onGloballyPositioned",
            """
                invoke-static { p0, p1 }, $onPositionedMethod
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(
            CARD_MODIFIER_INTERFACE,
            "patch_wrapContentHeight",
            """
                check-cast p1, ${wrapContentHeightMethod.parameterTypes[1]}
                invoke-static { p0, p1, p2 }, $wrapContentHeightMethod
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(
            CARD_MODIFIER_INTERFACE,
            "patch_requiredHeight",
            """
                invoke-static { p0, p1 }, $requiredHeightMethod
                move-result-object v0
                return-object v0
            """
        )
    }

    val biasVerticalClass = BiasVerticalToStringFingerprint.originalClassDef.type
    NewBiasVerticalFingerprint.method.addInstructions(
        0,
        """
            new-instance t0, $biasVerticalClass
            invoke-direct { t0, p0 }, $biasVerticalClass-><init>(F)V
            return-object t0
        """
    )
}

private fun hookCoordinatesBridges() {
    val parentRef = PositionInParentFingerprint.instructionMatches[0].methodReference
    val localPosRef = PositionInParentFingerprint.instructionMatches[2].methodReference
    val coordsType = PositionInParentFingerprint.originalMethod.parameterTypes[0].toString()
    val attachedMethod = CoordsAttachedFingerprint.originalMethod
    val sizeMethod = CoordsSizeFingerprint.originalMethod

    mutableClassDefBy(coordsType).apply {
        addPatchInterface(
            LAYOUT_COORDINATES_INTERFACE,
            "patch_getParentCoords",
            """
                invoke-interface { p0 }, $parentRef
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(
            LAYOUT_COORDINATES_INTERFACE,
            "patch_localPositionOf",
            """
                check-cast p1, $coordsType
                invoke-interface { p0, p1, p2, p3 }, $localPosRef
                move-result-wide v0
                return-wide v0
            """
        )
        addPatchInterface(
            LAYOUT_COORDINATES_INTERFACE,
            "patch_isAttached",
            """
                invoke-interface { p0 }, $attachedMethod
                move-result v0
                return v0
            """
        )
        addPatchInterface(
            LAYOUT_COORDINATES_INTERFACE,
            "patch_getSize",
            """
                invoke-interface { p0 }, $sizeMethod
                move-result-wide v0
                return-wide v0
            """
        )
    }
}

private fun hookLayerScopeBridges() {
    val shadowMatch = ShadowLayerBlockFingerprint
    val layerScopeType = shadowMatch.instructionMatches[0]
        .instruction.getReference<TypeReference>()!!.type
    val shadowMethod = shadowMatch.instructionMatches[1].methodReference
    val shapeMethod = shadowMatch.instructionMatches[2].methodReference
    val clipMethod = shadowMatch.instructionMatches[3].methodReference

    val resetMatch = LayerScopeResetFingerprint
    val scaleXMethod = resetMatch.instructionMatches[1].methodReference
    val scaleYMethod = resetMatch.instructionMatches[2].methodReference
    val alphaMethod = resetMatch.instructionMatches[3].methodReference
    val translationYMethod = resetMatch.instructionMatches[5].methodReference

    mutableClassDefBy(layerScopeType).apply {
        addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setScaleX", scaleXMethod)
        addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setScaleY", scaleYMethod)
        addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setAlpha", alphaMethod)
        addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setTranslationY", translationYMethod)
        addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setShadowElevation", shadowMethod)
        addPatchInterface(
            GRAPHICS_LAYER_SCOPE_INTERFACE,
            "patch_setShape",
            """
                check-cast p1, ${shapeMethod.parameterTypes[0]}
                invoke-virtual { p0, p1 }, $shapeMethod
                return-void
            """
        )
        addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setClip", clipMethod)
    }

    hookStackBlur()
}

private fun hookFeedSpacing() {
    FeedLazyColumnFingerprint.let { match ->
        val callMatch = match.instructionMatches[1]
        val registers = callMatch.instruction.registersUsed
        val modReg = registers[0]
        val argReg = registers[4]
        val maskReg = registers.last()
        val feedTypeField = match.classDef.fields.singleOrNull { it.type == FEED_TYPE_CLASS }
            ?: throw PatchException("Expected exactly one $FEED_TYPE_CLASS field in ${match.classDef.type}")
        val callRef = callMatch.methodReference
        val callModifierType = callRef.parameterTypes[0].toString()
        val arrangementType = callRef.parameterTypes[4].toString()
        val spacedByMethod = SpacedByFingerprint.originalMethod

        match.classDef.addPatchInterface(FEED_LIST_OWNER_INTERFACE, "patch_getFeedType", feedTypeField)

        val maskResult = if (maskReg <= 255) {
            "move-result v$maskReg"
        } else {
            """
                move-result t0
                move/16 v$maskReg, t0
            """.trimIndent()
        }

        match.method.addInstructionsAtControlFlowLabel(
            callMatch.index,
            """
                invoke-static { }, $EXTENSION_CLASS->isEnabled()Z
                move-result t0
                if-eqz t0, :keep

                invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->feedSpacingDp(Ljava/lang/Object;)F
                move-result t0
                invoke-static/range { t0 .. t0 }, $spacedByMethod
                move-result-object t0
                check-cast t0, $arrangementType
                move-object/16 v$argReg, t0

                invoke-static/range { v$maskReg .. v$maskReg }, $EXTENSION_CLASS->arrangementGivenMask(I)I
                $maskResult

                invoke-static/range { v$modReg .. v$modReg }, $EXTENSION_CLASS->feedListModifier(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object t0
                check-cast t0, $callModifierType
                move-object/16 v$modReg, t0

                :keep
                nop
            """
        )
    }
}
