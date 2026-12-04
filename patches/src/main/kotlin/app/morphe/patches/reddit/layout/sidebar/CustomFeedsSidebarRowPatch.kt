/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.layout.navigation.DrawIconFingerprint
import app.morphe.patches.reddit.layout.navigation.HomeTopBarAccountSlotFingerprint
import app.morphe.patches.reddit.layout.navigation.customFeedsListPatch
import app.morphe.patches.reddit.misc.compose.ModifierCompanionFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch;"

private const val EXTENSION_PRESENTER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch$SidebarPresenterInterface;"

private const val CREATE_SCREEN_TYPE =
    "Lcom/reddit/screen/customfeed/create/compose/CreateCustomFeedScreen;"
private const val ICON_ENUM_TYPE = "Lcom/reddit/ui/compose/icons/IconEnum;"

private data class ClickHookRegs(
    val instanceOfIdx: Int,
    val nextInstr: Instruction,
    val indexGetter: MethodReference,
    val itemsField: FieldReference,
    val vThis: Int,
    val vA: Int,
    val vAct: Int,
    val vX: Int,
    val vY: Int,
)

private data class HeaderHookRegs(
    val injectIdx: Int,
    val vA: Int,
    val vB: Int,
    val vC: Int,
    val startGroup: MethodReference,
    val endGroup: MethodReference,
)

@Suppress("unused")
val customFeedsSidebarRowPatch = patch(
    name = "Custom Feeds sidebar row",
    description = "Adds an option to show Custom Feeds as its own collapsible section above Favorites in the sidebar, with a row for each of your custom feeds."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, customFeedsListPatch, versionCheckPatch)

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

        // The section is only verified on 2026.47.0+. Older versions keep the single row.
        if (is_2026_47_0_or_greater) {
            installSectionBridges()
            hookClickMethod()
            hookCreateButton()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun installSectionBridges() {
    makeHeaderItemConstructorPublic()
    verifyIconAndVerificationClasses()

    val headerModelType = resolveHeaderModelType()
    val (dividerType, dividerCtor) = resolveDividerSpec(CommunityDrawerBuilderFingerprint.originalMethod)
    val rowCtor = resolveRowModelConstructor()

    mutableClassDefBy(EXTENSION_CLASS).apply {
        replaceExtensionMethod(
            "newHeaderItem",
            """
                new-instance v0, $HEADER_ITEM_CLASS
                const-string v1, "MORPHE_CUSTOM_FEEDS"
                const/4 v2, 0x0
                const-string v3, "morphe_custom_feeds"
                invoke-direct { v0, v1, v2, v3, p0 }, $HEADER_ITEM_CLASS-><init>(Ljava/lang/String;ILjava/lang/String;I)V
                return-object v0
            """
        )
        replaceExtensionMethod(
            "newHeader",
            """
                check-cast p0, $HEADER_ITEM_CLASS
                new-instance v0, $headerModelType
                const-wide v1, -0x4d6f727068000001L
                move-object v3, p0
                move v4, p1
                const/4 v5, 0x0
                const/4 v6, 0x0
                invoke-direct/range { v0 .. v6 }, $headerModelType-><init>(J${HEADER_ITEM_CLASS}Z${STRING_TYPE}Z)V
                return-object v0
            """
        )
        replaceExtensionMethod(
            "newDivider",
            """
                new-instance v0, $dividerType
                invoke-direct { v0 }, $dividerCtor
                return-object v0
            """
        )
        replaceExtensionMethod("newFeedRow", buildNewFeedRowSmali(rowCtor))
    }
}

private fun hookClickMethod() {
    CommunityDrawerItemClickFingerprint.let {
        it.clearMatch()
        val screenField = it.instructionMatches[0].fieldReference
        val closeSidebarMethod = it.instructionMatches[2].methodReference
        val rebuildMethod = CommunityDrawerBuildListFingerprint.let { buildList ->
            buildList.clearMatch()
            buildList.originalMethod
        }
        addClickPresenterMethods(it.classDef, screenField, closeSidebarMethod, rebuildMethod)
        val regs = resolveClickHookRegs(it.method)
        injectClickHook(it.method, regs)
    }
}

private fun addClickPresenterMethods(
    classDef: MutableClass,
    screenField: FieldReference,
    closeSidebarMethod: MethodReference,
    rebuildMethod: Method,
) {
    val rebuildOpcode = if (AccessFlags.PRIVATE.isSet(rebuildMethod.accessFlags)) {
        "invoke-direct"
    } else {
        "invoke-virtual"
    }

    classDef.apply {
        addPatchInterface(
            EXTENSION_PRESENTER_INTERFACE,
            "patch_closeCustomFeedsSidebar",
            """
                iget-object v0, p0, $screenField
                invoke-virtual { v0 }, $closeSidebarMethod
                return-void
            """
        )
        addPatchInterface(
            EXTENSION_PRESENTER_INTERFACE,
            "patch_rebuildCustomFeedsSidebar",
            """
                $rebuildOpcode { p0 }, $rebuildMethod
                return-void
            """
        )
        addPatchInterface(
            EXTENSION_PRESENTER_INTERFACE,
            "patch_getCustomFeedsActivity",
            """
                iget-object v0, p0, $screenField
                invoke-virtual { v0 }, ${ScreenGetActivityFingerprint.originalMethod}
                move-result-object v0
                return-object v0
            """
        )
    }
}

private fun resolveClickHookRegs(method: MutableMethod): ClickHookRegs {
    val name = method.name
    val instrs = method.implementation?.instructions?.toList().orEmpty()
    val instanceOfIdx = instrs.indexOfFirst { it.opcode == Opcode.INSTANCE_OF }
        .takeIf { it != -1 && it + 1 < instrs.size }
        .orPatchException("Could not find INSTANCE_OF in $name")
    val indexGetter = instrs.firstNotNullOfOrNull { instr ->
        instr.invokeRefOrNull(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)
            ?.takeIf { ref -> ref.parameterTypes.isEmpty() && ref.returnType == "I" }
    }.orPatchException("Could not find index getter in $name")
    val itemsField = instrs.firstNotNullOfOrNull { instr ->
        if (instr.opcode == Opcode.IGET_OBJECT) {
            instr.getReference<FieldReference>()?.takeIf { ref -> ref.type == "Ljava/util/List;" }
        } else {
            null
        }
    }.orPatchException("Could not find items List field in $name")

    val firstInstr = (instrs.firstOrNull() as? TwoRegisterInstruction)
        .orPatchException("Unexpected first instruction in $name")
    val isMoveObj = firstInstr.opcode == Opcode.MOVE_OBJECT ||
        firstInstr.opcode == Opcode.MOVE_OBJECT_FROM16 ||
        firstInstr.opcode == Opcode.MOVE_OBJECT_16
    firstInstr.takeIf { isMoveObj && it.registerB == method.p0Register }
        .orPatchException("Expected move-object of p0 at index 0 in $name")

    val instanceOfInstr = instrs[instanceOfIdx] as TwoRegisterInstruction
    val const4Regs = instrs.drop(instanceOfIdx + 1)
        .filter { it.opcode == Opcode.CONST_4 }
        .take(2)
        .map { (it as OneRegisterInstruction).registerA }
        .takeIf { it.size >= 2 }
        .orPatchException("Could not find two const/4 registers after INSTANCE_OF in $name")

    val vThis = firstInstr.registerA
    val vA = instanceOfInstr.registerA
    val vAct = instanceOfInstr.registerB
    val vX = const4Regs[0]
    val vY = const4Regs[1]
    val regs = listOf(vA, vAct, vThis, vX, vY)
    regs.takeIf { list -> list.all { it in 0..15 } && list.toSet().size == 5 }
        .orPatchException("Invalid click hook registers in $name: $regs")

    return ClickHookRegs(
        instanceOfIdx = instanceOfIdx,
        nextInstr = instrs[instanceOfIdx + 1],
        indexGetter = indexGetter,
        itemsField = itemsField,
        vThis = vThis,
        vA = vA,
        vAct = vAct,
        vX = vX,
        vY = vY
    )
}

private fun injectClickHook(method: MutableMethod, regs: ClickHookRegs) {
    method.addInstructionsWithLabels(
        regs.instanceOfIdx + 1,
        """
            if-eqz v${regs.vA}, :skip
            invoke-virtual { v${regs.vAct} }, ${regs.indexGetter}
            move-result v${regs.vX}
            iget-object v${regs.vY}, v${regs.vThis}, ${regs.itemsField}
            invoke-static { v${regs.vY}, v${regs.vX} }, $EXTENSION_CLASS->onItemClick(Ljava/util/List;I)I
            move-result v${regs.vX}
            if-eqz v${regs.vX}, :skip
            const/4 v${regs.vY}, 0x1
            if-ne v${regs.vX}, v${regs.vY}, :close
            invoke-interface { v${regs.vThis} }, $EXTENSION_PRESENTER_INTERFACE->patch_rebuildCustomFeedsSidebar()V
            return-void
            :close
            invoke-interface { v${regs.vThis} }, $EXTENSION_PRESENTER_INTERFACE->patch_closeCustomFeedsSidebar()V
            return-void
        """,
        ExternalLabel("skip", regs.nextInstr)
    )
}

private fun hookCreateButton() {
    installCreateButtonBridges()
    installDrawAddButtonBridge()

    val drawIconMethod = DrawIconFingerprint.originalMethod
    val regs = resolveHeaderHookRegs(SidebarSectionHeaderFingerprint.method, drawIconMethod)
    injectHeaderHook(SidebarSectionHeaderFingerprint.method, regs)
}

private fun installCreateButtonBridges() {
    val drawIconMethod = DrawIconFingerprint.originalMethod
    val drawIconParams = drawIconMethod.parameterTypes
    val emptyModifierField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference
    val navigatorMethod = CreateCustomFeedNavigatorFingerprint.instructionMatches[1].methodReference

    mutableClassDefBy(EXTENSION_CLASS).apply {
        // 0x18 defaults color and tint so the icon inherits the button's content color.
        replaceExtensionMethod(
            "drawAddIcon",
            """
                sget-object v0, $ICON_ENUM_TYPE->Add:$ICON_ENUM_TYPE
                invoke-virtual { v0 }, $ICON_ENUM_TYPE->getIcon()Lkotlin/jvm/functions/Function2;
                move-result-object v0
                const/4 v1, 0x0
                invoke-static { v1 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                move-result-object v1
                invoke-interface { v0, p0, v1 }, Lkotlin/jvm/functions/Function2;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v0
                if-eqz v0, :done
                check-cast v0, ${drawIconParams[0]}
                move-object v1, p1
                sget-object v2, $emptyModifierField
                check-cast v2, ${drawIconParams[2]}
                const-wide/16 v3, 0x0
                const/4 v5, 0x0
                move-object v6, p0
                check-cast v6, ${drawIconParams[5]}
                const/4 v7, 0x0
                const/16 v8, 0x18
                invoke-static/range { v0 .. v8 }, $drawIconMethod
                :done
                return-void
            """
        )
        replaceExtensionMethod(
            "openCreateScreen",
            """
                new-instance v0, $CREATE_SCREEN_TYPE
                invoke-direct { v0 }, $CREATE_SCREEN_TYPE-><init>()V
                const/4 v1, 0x0
                invoke-static { p0, v0, v1 }, $navigatorMethod
                return-void
            """
        )
    }
}

private fun installDrawAddButtonBridge() {
    val emptyModifierField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference
    val plainStyleField = HomeTopBarAccountSlotFingerprint.instructionMatches[2].fieldReference
    val buttonMethod = HomeTopBarAccountSlotFingerprint.instructionMatches.last().methodReference
    val buttonParams = buttonMethod.parameterTypes

    mutableClassDefBy(EXTENSION_CLASS).replaceExtensionMethod(
        "drawAddButton",
        """
            check-cast p0, Lkotlin/jvm/functions/Function0;
            check-cast p1, ${buttonParams[13]}
            move-object/from16 v0, p0
            sget-object v1, $emptyModifierField
            const/4 v2, 0x0
            invoke-static { }, $EXTENSION_CLASS->getAddIcon()Lkotlin/jvm/functions/Function2;
            move-result-object v3
            const/4 v4, 0x0
            const/4 v5, 0x0
            const/4 v6, 0x0
            const/4 v7, 0x0
            const/4 v8, 0x0
            sget-object v9, $plainStyleField
            sget-object v10, Lcom/reddit/ui/compose/ds/ButtonSize;->XSmall:Lcom/reddit/ui/compose/ds/ButtonSize;
            const/4 v11, 0x0
            const/4 v12, 0x0
            move-object/from16 v13, p1
            const/4 v14, 0x0
            const/4 v15, 0x0
            const/16 v16, 0x19f0
            invoke-static/range { v0 .. v16 }, $buttonMethod
            return-void
        """
    )
}

private fun resolveHeaderHookRegs(method: Method, drawIconMethod: Method): HeaderHookRegs {
    val name = method.name
    val instrs = method.implementation?.instructions?.toList().orEmpty()
    val drawIconIdx = instrs.indexOfFirst { instr ->
        instr.invokeRefOrNull(Opcode.INVOKE_STATIC_RANGE, Opcode.INVOKE_STATIC_RANGE)
            ?.let { ref -> sameSignature(ref, drawIconMethod) } == true
    }.takeIf { it != -1 }
        .orPatchException("Could not find drawIcon call in $name")

    val vC = (instrs[drawIconIdx] as RegisterRangeInstruction).startRegister + 6
    val injectIdx = (0 until drawIconIdx).lastOrNull { idx -> instrs[idx].opcode == Opcode.NEW_INSTANCE }
        .orPatchException("Could not find NEW_INSTANCE before drawIcon call in $name")
    val (vA, vB) = instrs.subList(injectIdx + 1, drawIconIdx)
        .filter { it.opcode == Opcode.CONST_16 }
        .take(2)
        .map { (it as OneRegisterInstruction).registerA }
        .takeIf { it.size >= 2 }
        .orPatchException("Could not find two CONST_16 scratch registers in $name")

    val regs = listOf(vC, vA, vB)
    regs.takeIf { list -> list.all { it in 0..15 } && list.toSet().size == 3 }
        .orPatchException("Invalid header hook registers in $name: $regs")

    val startGroup = instrs.firstNotNullOfOrNull { instr ->
        instr.invokeRefOrNull(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL)
            ?.takeIf { ref ->
                ref.returnType == "V" && ref.parameterTypes.map { p -> p.toString() } == listOf("I")
            }
    }.orPatchException("Could not find Compose startGroup in $name")

    val endGroup = instrs.firstNotNullOfOrNull { instr ->
        instr.invokeRefOrNull(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL)
            ?.takeIf { ref ->
                ref.definingClass == startGroup.definingClass &&
                    ref.returnType == "V" &&
                    ref.parameterTypes.map { p -> p.toString() } == listOf("Z")
            }
    }.orPatchException("Could not find Compose endGroup in $name")

    return HeaderHookRegs(
        injectIdx = injectIdx,
        vA = vA,
        vB = vB,
        vC = vC,
        startGroup = startGroup,
        endGroup = endGroup
    )
}

private fun injectHeaderHook(method: MutableMethod, regs: HeaderHookRegs) {
    method.addInstructions(
        regs.injectIdx,
        """
            const v${regs.vB}, 0x62310000
            invoke-virtual { v${regs.vC}, v${regs.vB} }, ${regs.startGroup}
            move-object/from16 v${regs.vA}, p0
            invoke-static { v${regs.vA}, v${regs.vC} }, $EXTENSION_CLASS->drawCreateButton(Ljava/lang/String;Ljava/lang/Object;)V
            const/4 v${regs.vB}, 0x0
            invoke-virtual { v${regs.vC}, v${regs.vB} }, ${regs.endGroup}
        """
    )
}
