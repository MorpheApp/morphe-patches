/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_25_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch;"

private const val EXTENSION_HEADER_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$NavigationButtonInterface;"

private const val EXTENSION_NAVIGATION_TAB_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$NavigationTabInterface;"

private const val EXTENSION_NAVIGATION_TAB_FACTORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$NavigationTabFactoryInterface;"

private const val EXTENSION_NAVIGATION_SCREEN_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$NavigationScreenInterface;"

private const val EXTENSION_SEARCH_TAB_FACTORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$SearchTabFactoryInterface;"

private const val EXTENSION_SHORTCUTS_CLASS =
    "Lapp/morphe/extension/reddit/patches/NavigationShortcuts;"

private const val EXTENSION_CUSTOM_FEED_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFeedShortcut;"

private const val EXTENSION_SHORTCUT_ICON_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$ShortcutIconInterface;"

private const val EXTENSION_SHORTCUT_TAB_FACTORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideNavigationButtonsPatch$ShortcutTabFactoryInterface;"

private const val EXTENSION_PROFILE_BUTTON_CLASS =
    "Lapp/morphe/extension/reddit/patches/NavigationProfileButtonPatch;"

private const val EXTENSION_AVATAR_ICON_FACTORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/NavigationProfileButtonPatch$AvatarIconFactory;"

private const val EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS =
    "Lapp/morphe/extension/reddit/patches/SubredditCreateButtonPatch;"

private const val EXTENSION_HEADER_STATE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SubredditCreateButtonPatch$HeaderState;"

internal const val COMPOSABLE_LAMBDA_TYPE = "Landroidx/compose/runtime/internal/a;"

@Suppress("unused")
val hideNavigationButtonsPatch = patch(
    name = "Hide navigation buttons",
    description = "Adds an editor to reorder, remove and add back buttons or add shortcut buttons in the navigation bar, " +
        "and an option to show a Create post button in communities when the Create button is removed."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        // region legacy method
        if (!is_2026_25_0_or_greater) {
            val navigationButtonInnerMethod =
                BottomNavScreenResourceBuilderLegacyFingerprint.instructionMatches[0]
                    .methodReference

            mutableClassDefBy(navigationButtonInnerMethod.definingClass).apply {
                // Add interface and helper methods to allow extension code to call obfuscated methods.
                // Add methods to access obfuscated navigation button fields.
                val labelField = fields.single { field ->
                    field.type == "Ljava/lang/String;"
                }
                addPatchInterface(EXTENSION_HEADER_ITEM_INTERFACE, "patch_getLabel", labelField)
            }

            BottomNavScreenResourceBuilderLegacyFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(ADD_METHOD_CALL).forEach { index ->
                    val instruction = getInstruction<FiveRegisterInstruction>(index)

                    val listRegister = instruction.registerC
                    val objectRegister = instruction.registerD

                    replaceInstruction(
                        index,
                        "invoke-static { v$listRegister, v$objectRegister }, " +
                                "$EXTENSION_CLASS->hideNavigationButtonsLegacy(Ljava/util/List;Ljava/lang/Object;)V"
                    )
                }
            }
        }

        // endregion

        // region modern method

        val tabModelType = BottomNavScreenListBuilderFingerprint.let {
            val tabField = it.instructionMatches.last().fieldReference
            mutableClassDefBy(tabField.definingClass).apply {
                addPatchInterface(EXTENSION_NAVIGATION_TAB_INTERFACE, "patch_getTab", tabField)
                addPatchInterface(
                    EXTENSION_NAVIGATION_TAB_INTERFACE,
                    "patch_getLabelResId",
                    BottomNavTabUiModelToStringFingerprint.instructionMatches[2].fieldReference
                )
            }

            // The tab list params parameter was added with 2026.45.0.
            val editTabsCall = if (is_2026_45_0_or_greater) {
                "invoke-static { p1, p0, p2 }, $EXTENSION_CLASS->editNavigationTabs(Ljava/lang/Iterable;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Iterable;"
            } else {
                "invoke-static { p1, p0 }, $EXTENSION_CLASS->editNavigationTabs(Ljava/lang/Iterable;Ljava/lang/Object;)Ljava/lang/Iterable;"
            }
            it.method.addInstructions(
                0,
                """
                    $editTabsCall
                    move-result-object p1
                """
            )

            tabField.definingClass
        }

        if (is_2026_40_0_or_greater) {
            BottomNavTabFactoryConstructorFingerprint.classDef.apply {
                val factoryType = type
                val tabModelFields = instanceFields.filter { field -> field.type == tabModelType }

                // Returns every pre-built tab UI model, including the ones the app doesn't show.
                addPatchInterface(
                    EXTENSION_NAVIGATION_TAB_FACTORY_INTERFACE,
                    "patch_getTabModels",
                    buildString {
                        appendLine("const/16 v0, ${tabModelFields.size}")
                        appendLine("new-array v0, v0, [Ljava/lang/Object;")
                        tabModelFields.forEachIndexed { index, field ->
                            appendLine("iget-object v1, p0, $factoryType->${field.name}:${field.type}")
                            appendLine("const/16 v2, $index")
                            appendLine("aput-object v1, v0, v2")
                        }
                        appendLine("return-object v0")
                    }
                )
            }

            BottomNavTabFactoryListFingerprint.let {
                it.method.apply {
                    val moveResultIndex = it.instructionMatches.first().index + 1
                    val listRegister = getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

                    addInstructions(
                        moveResultIndex + 1,
                        """
                            invoke-static { v$listRegister }, $EXTENSION_CLASS->addHiddenTabModels(Ljava/util/List;)Ljava/util/List;
                            move-result-object v$listRegister
                        """
                    )

                    addInstructions(
                        0,
                        "invoke-static { p0 }, $EXTENSION_CLASS->setTabFactory(Ljava/lang/Object;)V"
                    )
                }
            }
        }

        // endregion

        // region Profile button in the top bar

        if (is_2026_46_0_or_greater) {
            mutableClassDefBy(tabModelType).addPatchInterface(
                EXTENSION_NAVIGATION_TAB_INTERFACE,
                "patch_getIcon",
                BottomNavTabUiModelToStringFingerprint.instructionMatches.last().fieldReference
            )

            val clickConstructor = BottomNavTabClickFingerprint.method
            val clickType = clickConstructor.definingClass

            BottomNavScreenListBuilderFingerprint.classDef.apply {
                // Opens a tab as if its navigation bar button was tapped.
                addPatchInterface(
                    EXTENSION_NAVIGATION_SCREEN_INTERFACE,
                    "patch_openTab",
                    """
                        new-instance v0, $clickType
                        check-cast p1, ${clickConstructor.parameterTypes[1]}
                        check-cast p2, ${clickConstructor.parameterTypes[2]}
                        invoke-direct { v0, p0, p1, p2 }, $clickConstructor
                        invoke-virtual { v0 }, $clickType->invoke()Ljava/lang/Object;
                        return-void
                    """
                )
            }

            ProfileTabAvatarIconFingerprint.let {
                val sessionModeField = it.instructionMatches[1].fieldReference
                val signedInMethod = it.instructionMatches[2].methodReference
                val iconCase = it.method.getInstruction<NarrowLiteralInstruction>(
                    it.instructionMatches[3].index
                ).narrowLiteral
                val iconConstructor = it.instructionMatches[4].methodReference
                val rememberKey = it.method.getInstruction<NarrowLiteralInstruction>(
                    it.instructionMatches[5].index
                ).narrowLiteral
                val rememberMethod = it.instructionMatches[6].methodReference

                mutableClassDefBy(sessionModeField.definingClass).apply {
                    // Builds the avatar icon the You tab shows while signed in, in its unselected state.
                    addPatchInterface(
                        EXTENSION_AVATAR_ICON_FACTORY_INTERFACE,
                        "patch_createAvatarIcon",
                        """
                            iget-object v0, p0, $sessionModeField
                            invoke-static { v0 }, $signedInMethod
                            move-result v0
                            if-eqz v0, :signed_out
                            new-instance v0, ${iconConstructor.definingClass}
                            const/4 v1, 0x0
                            const v2, $iconCase
                            invoke-direct { v0, p0, v1, v2 }, $iconConstructor
                            const v1, $rememberKey
                            check-cast p1, ${rememberMethod.parameterTypes[2]}
                            invoke-static { v1, v0, p1 }, $rememberMethod
                            move-result-object v0
                            return-object v0
                            :signed_out
                            const/4 v0, 0x0
                            return-object v0
                        """
                    )

                    methods.filter { method -> method.name == "<init>" }.forEach { constructor ->
                        constructor.addInstructions(
                            constructor.indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                            "invoke-static { p0 }, $EXTENSION_PROFILE_BUTTON_CLASS->setAvatarIconFactory(Ljava/lang/Object;)V"
                        )
                    }
                }
            }

            HomeTopBarAccountSlotFingerprint.let {
                val loggedOutMatch = it.instructionMatches[1]
                val plainStyleField = it.instructionMatches[2].fieldReference
                val buttonMatch = it.instructionMatches.last()
                val buttonMethod = buttonMatch.methodReference
                val buttonParameters = buttonMethod.parameterTypes

                // Draws an icon-only Brand style XSmall button, like the app's own top bar buttons.
                // 0xc30, 0x6 and 0x19f4 are the Compose changed and default flags for the arguments passed here.
                val drawProfileButtonMethod = it.classDef.addMethod(
                    name = "patch_drawProfileButton",
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
                    smali = """
                        invoke-static { }, $EXTENSION_PROFILE_BUTTON_CLASS->isEnabled()Z
                        move-result v0
                        if-eqz v0, :disabled
                        invoke-static { }, $EXTENSION_PROFILE_BUTTON_CLASS->getClick()Lkotlin/jvm/functions/Function0;
                        move-result-object v1
                        move-object/from16 v2, p0
                        check-cast v2, ${buttonParameters[1]}
                        const/4 v3, 0x0
                        invoke-static/range { p1 .. p1 }, $EXTENSION_PROFILE_BUTTON_CLASS->getIcon(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v4
                        check-cast v4, ${buttonParameters[3]}
                        const/4 v5, 0x0
                        const/4 v6, 0x0
                        const/4 v7, 0x0
                        const/4 v8, 0x0
                        const/4 v9, 0x0
                        sget-object v10, $plainStyleField
                        invoke-static { v10 }, $EXTENSION_PROFILE_BUTTON_CLASS->getBrandStyle(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v10
                        check-cast v10, ${buttonParameters[9]}
                        sget-object v11, Lcom/reddit/ui/compose/ds/ButtonSize;->XSmall:Lcom/reddit/ui/compose/ds/ButtonSize;
                        const/4 v12, 0x0
                        const/4 v13, 0x0
                        move-object/from16 v14, p1
                        check-cast v14, ${buttonParameters[13]}
                        const/16 v15, 0xc30
                        const/16 v16, 0x6
                        const/16 v17, 0x19f4
                        invoke-static/range { v1 .. v17 }, $buttonMethod
                        :disabled
                        return-void
                    """
                )

                it.method.apply {
                    val insertIndex = loggedOutMatch.index + 2
                    val buttonStartRegister = getInstruction<RegisterRangeInstruction>(buttonMatch.index).startRegister
                    val modifierRegister = buttonStartRegister + 1
                    val composerRegister = buttonStartRegister + 13
                    val loggedOutRegister = getInstruction<OneRegisterInstruction>(loggedOutMatch.index + 1).registerA

                    val registerProvider = getFreeRegisterProvider(
                        insertIndex,
                        2,
                        modifierRegister,
                        composerRegister,
                        loggedOutRegister
                    )
                    val freeModifierRegister = registerProvider.getFreeRegister4Bit()
                    val freeComposerRegister = registerProvider.getFreeRegister4Bit()

                    addInstructions(
                        insertIndex,
                        """
                            move-object/from16 v$freeModifierRegister, v$modifierRegister
                            move-object/from16 v$freeComposerRegister, v$composerRegister
                            invoke-static { v$freeModifierRegister, v$freeComposerRegister }, $drawProfileButtonMethod
                        """
                    )
                }
            }

            setExtensionIsPatchIncluded(EXTENSION_PROFILE_BUTTON_CLASS)
        }

        // endregion

        // region Search tab

        // Same versions as the glass Search button, which provides the search action.
        if (is_2026_47_0_or_greater) {
            val searchIconField = SearchIconFingerprint.matchAll(1..2).first()
                .instructionMatches.last().fieldReference
            val tabModelConstructor = BottomNavTabUiModelConstructorFingerprint.method

            // Creates a tab UI model for Search. MyCommunities is a tab the app never shows,
            // so the injected model can use it.
            mutableClassDefBy(tabModelType).addPatchInterface(
                EXTENSION_SEARCH_TAB_FACTORY_INTERFACE,
                "patch_newSearchTab",
                """
                    new-instance v0, $tabModelType
                    sget-object v1, Lcom/reddit/launch/bottomnav/BottomNavTab;->MyCommunities:Lcom/reddit/launch/bottomnav/BottomNavTab;
                    const v2, ${resourceId(ResourceType.STRING, "action_search")}
                    const v3, ${resourceId(ResourceType.STRING, "click_label_search_reddit")}
                    sget-object v4, $searchIconField
                    const/4 v5, 0x0
                    const/4 v6, 0x0
                    invoke-direct/range { v0 .. v6 }, $tabModelConstructor
                    return-object v0
                """
            )

            BottomNavTabClickInvokeFingerprint.let {
                val tabModelField = it.instructionMatches.first().fieldReference
                val unitField = it.instructionMatches.last().fieldReference

                it.method.addInstructionsWithLabels(
                    0,
                    """
                        move-object/from16 v0, p0
                        iget-object v0, v0, $tabModelField
                        invoke-static { v0 }, $EXTENSION_CLASS->onTabClick(Ljava/lang/Object;)Z
                        move-result v0
                        if-eqz v0, :original
                        sget-object v0, $unitField
                        return-object v0
                        :original
                        nop
                    """
                )
            }

            IsSearchTabSupportedFingerprint.method.returnEarly(true)
            applyShortcutTabsIfSupported(tabModelType, tabModelConstructor)
        }

        // endregion

        // region Create button in communities

        if (is_2026_37_0_or_greater) {
            SubredditHeaderStateToStringFingerprint.let {
                it.classDef.addPatchInterface(
                    EXTENSION_HEADER_STATE_INTERFACE,
                    "patch_getDisplayName",
                    it.instructionMatches.last().fieldReference
                )
            }

            SubredditToolbarFingerprint.let {
                val testTagMatch = it.instructionMatches[1]
                val iconButtonMatch = it.instructionMatches[2]
                val iconButtonMethod = iconButtonMatch.methodReference
                val iconType = iconButtonMethod.parameterTypes[0].toString()

                // Draws the Create button with the same composable as the Search button.
                // 0x1400000014 is the packed 20x20 dp size the app uses for top bar icons.
                // 0x180000 are the changed flags the app passes for the Search button.
                val drawCreateButtonMethod = it.classDef.addMethod(
                    name = "patch_drawCreateButton",
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                    parameters = listOf("Ljava/lang/Object;", testTagMatch.methodReference.returnType, iconButtonMethod.parameterTypes[8].toString(), "Z"),
                    smali = """
                        invoke-static { }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->isEnabled()Z
                        move-result v0
                        if-eqz v0, :disabled
                        new-instance v0, $iconType
                        const-wide v1, 0x1400000014L
                        invoke-static { }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->getIcon()I
                        move-result v3
                        const/4 v4, 0x0
                        invoke-direct/range { v0 .. v4 }, $iconType-><init>(JIZ)V
                        invoke-static { }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->getLabel()Ljava/lang/String;
                        move-result-object v1
                        invoke-static/range { p0 .. p0 }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->getDescription(Ljava/lang/Object;)Ljava/lang/String;
                        move-result-object v2
                        move-object v3, v2
                        move/from16 v4, p3
                        invoke-static/range { p0 .. p0 }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->getClick(Ljava/lang/Object;)Lkotlin/jvm/functions/Function0;
                        move-result-object v5
                        move-object/from16 v6, p1
                        const/4 v7, 0x0
                        move-object/from16 v8, p2
                        const/high16 v9, 0x180000
                        invoke-static/range { v0 .. v9 }, $iconButtonMethod
                        :disabled
                        return-void
                    """
                )

                it.method.apply {
                    val insertIndex = iconButtonMatch.index + 1
                    // Modifier before the test tag of the Search button is applied.
                    val modifierRegister = testTagMatch.instruction.registersUsed[0]
                    val expandedRegister = iconButtonMatch.instruction.registersUsed[4]
                    val composerRegister = iconButtonMatch.instruction.registersUsed[8]

                    val registerProvider = getFreeRegisterProvider(
                        insertIndex,
                        4,
                        p0Register,
                        modifierRegister,
                        expandedRegister,
                        composerRegister
                    )
                    val freeStateRegister = registerProvider.getFreeRegister4Bit()
                    val freeModifierRegister = registerProvider.getFreeRegister4Bit()
                    val freeComposerRegister = registerProvider.getFreeRegister4Bit()
                    val freeExpandedRegister = registerProvider.getFreeRegister4Bit()

                    addInstructions(
                        insertIndex,
                        """
                            move-object/from16 v$freeStateRegister, p0
                            move-object/from16 v$freeModifierRegister, v$modifierRegister
                            move-object/from16 v$freeComposerRegister, v$composerRegister
                            move/from16 v$freeExpandedRegister, v$expandedRegister
                            invoke-static { v$freeStateRegister, v$freeModifierRegister, v$freeComposerRegister, v$freeExpandedRegister }, $drawCreateButtonMethod
                        """
                    )
                }
            }

            setExtensionIsPatchIncluded(EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS)
        }

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun findComposableLambdaCtor(): Method? =
    classDefByOrNull(COMPOSABLE_LAMBDA_TYPE)?.methods?.firstOrNull { method ->
        method.name == "<init>" &&
            method.parameterTypes.size == 3 &&
            method.parameterTypes[0].toString() == "I" &&
            method.parameterTypes[1].toString() == "Z" &&
            method.parameterTypes[2].toString().startsWith("L")
    }

private fun hookIconRegistry(iconRegistryMatch: Match) {
    val method = iconRegistryMatch.method
    val insertIndex = iconRegistryMatch.instructionMatches.last().index + 1
    val nextInstruction = method.instructions.getOrNull(insertIndex)
    val isMoveResult = nextInstruction?.opcode in setOf(
        Opcode.MOVE_RESULT,
        Opcode.MOVE_RESULT_WIDE,
        Opcode.MOVE_RESULT_OBJECT
    )
    val hasLabels = method.implementation?.instructions?.getOrNull(insertIndex)?.location?.labels?.isNotEmpty() == true
    if (nextInstruction == null || isMoveResult || hasLabels) {
        throw PatchException("Unexpected instruction after icon registry map call: ${nextInstruction?.opcode}")
    }

    method.addInstructions(
        insertIndex,
        """
            move-result-object v0
            invoke-static { v0 }, $EXTENSION_SHORTCUTS_CLASS->setIconRegistry(Ljava/util/Map;)V
        """
    )
}

private fun addShortcutIconInterface(drawIconMatch: Match) {
    val drawIconMethod = drawIconMatch.originalMethod
    val drawIconParams = drawIconMethod.parameterTypes
    mutableClassDefBy(drawIconParams[0].toString()).addPatchInterface(
        EXTENSION_SHORTCUT_ICON_INTERFACE,
        "patch_drawIcon",
        """
            move-object v0, p0
            const/4 v1, 0x0
            const/4 v2, 0x0
            const-wide/16 v3, 0x0
            const/4 v5, 0x0
            move-object v6, p1
            check-cast v6, ${drawIconParams[5]}
            const/4 v7, 0x0
            const/16 v8, 0x1c
            invoke-static/range { v0 .. v8 }, $drawIconMethod
            return-void
        """
    )
}

private fun addShortcutTabFactory(
    tabModelType: String,
    tabModelConstructor: Method,
    composableLambdaCtor: Method,
    iconRegistryClassType: String,
) {
    val blockParamType = composableLambdaCtor.parameterTypes[2].toString()
    val iconRegistryClassName = iconRegistryClassType
        .removeSurrounding("L", ";")
        .replace('/', '.')
    mutableClassDefBy(tabModelType).apply {
        addPatchInterface(
            EXTENSION_SHORTCUT_TAB_FACTORY_INTERFACE,
            "patch_newShortcutTab",
            """
                new-instance v4, $COMPOSABLE_LAMBDA_TYPE
                move v5, p2
                const/4 v6, 0x0
                move-object v7, p3
                check-cast v7, $blockParamType
                invoke-direct { v4, v5, v6, v7 }, $composableLambdaCtor
                new-instance v0, $tabModelType
                sget-object v1, Lcom/reddit/launch/bottomnav/BottomNavTab;->MyCommunities:Lcom/reddit/launch/bottomnav/BottomNavTab;
                move v2, p1
                move v3, p1
                const/4 v5, 0x0
                const/4 v6, 0x0
                invoke-direct/range { v0 .. v6 }, $tabModelConstructor
                return-object v0
            """
        )
        addPatchInterface(
            EXTENSION_SHORTCUT_TAB_FACTORY_INTERFACE,
            "patch_getIconRegistryClassName",
            """
                const-string v0, "$iconRegistryClassName"
                return-object v0
            """
        )
    }
}

private fun applyShortcutTabsIfSupported(tabModelType: String, tabModelConstructor: Method) {
    val iconRegistryMatch = IconRegistryFingerprint.matchOrNull()
    val drawIconMatch = DrawIconFingerprint.matchOrNull()
    val composableLambdaCtor = findComposableLambdaCtor()
    if (iconRegistryMatch == null || drawIconMatch == null || composableLambdaCtor == null) {
        return
    }

    hookIconRegistry(iconRegistryMatch)
    addShortcutIconInterface(drawIconMatch)
    addShortcutTabFactory(
        tabModelType,
        tabModelConstructor,
        composableLambdaCtor,
        iconRegistryMatch.classDef.type
    )

    Fingerprint(
        definingClass = EXTENSION_SHORTCUTS_CLASS,
        name = "isSupported",
        returnType = "Z",
        parameters = listOf()
    ).method.returnEarly(true)

    hookFavoriteBarLabels(tabModelType)
    listOf(MyCustomFeedsListFingerprint, MyAuthoredCustomFeedsListFingerprint).forEach(::hookCustomFeedsFingerprint)
}

private fun hookCustomFeedsFingerprint(fingerprint: Fingerprint) {
    val match = fingerprint.matchOrNull() ?: return
    val initMatch = match.instructionMatches.last()
    val rangeInst = initMatch.instruction as? RegisterRangeInstruction ?: return
    // First constructor argument after `this` is the List<Multireddit>.
    val listReg = rangeInst.startRegister + 1
    match.method.addInstructions(
        initMatch.index + 1,
        "invoke-static/range { v$listReg .. v$listReg }, $EXTENSION_CUSTOM_FEED_CLASS->rememberFeeds(Ljava/util/List;)V"
    )
}

private fun hookFavoriteBarLabels(tabModelType: String) {
    val labelField = BottomNavTabUiModelToStringFingerprint.instructionMatches[2].fieldReference
    BottomNavButtonLabelFingerprint.matchOrNull()?.let {
        hookLabelReads(it.method, labelField)
    }
    Fingerprint(
        parameters = listOf(tabModelType, "L", "L", "L"),
        returnType = "L",
        filters = listOf(
            fieldAccess(labelField, Opcode.IGET),
            methodCall(smali = "Landroid/content/Context;->getString(I)Ljava/lang/String;")
        )
    ).matchAllOrNull()?.forEach { match ->
        hookLabelReads(match.method, labelField)
    }
}

private class LabelSite(
    val insertIndex: Int,
    val idRegister: Int,
    val stringRegister: Int,
)

private fun hookLabelReads(method: MutableMethod, labelField: FieldReference) {
    val sites = method.instructions.indices.reversed().mapNotNull {
        findLabelSite(method.instructions, it, labelField)
    }
    sites.forEach { site ->
        method.addInstructions(
            site.insertIndex,
            """
                invoke-static { v${site.idRegister}, v${site.stringRegister} }, $EXTENSION_SHORTCUTS_CLASS->getBarLabel(ILjava/lang/String;)Ljava/lang/String;
                move-result-object v${site.stringRegister}
            """
        )
    }
}

private fun findLabelSite(
    instructions: List<Instruction>,
    igetIndex: Int,
    labelField: FieldReference,
): LabelSite? {
    val iget = (instructions[igetIndex] as? TwoRegisterInstruction)
        ?.takeIf { it.opcode == Opcode.IGET && (it as? ReferenceInstruction)?.reference == labelField }
    val idRegister = iget?.registerA?.takeIf { it <= 15 } ?: return null
    return findStringInvokeIndex(instructions, igetIndex, idRegister)?.let { invokeIndex ->
        (instructions.getOrNull(invokeIndex + 1) as? OneRegisterInstruction)
            ?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT && it.registerA <= 15 }
            ?.let { moveResult -> LabelSite(invokeIndex + 2, idRegister, moveResult.registerA) }
    }
}

private fun findStringInvokeIndex(
    instructions: List<Instruction>,
    igetIndex: Int,
    idRegister: Int,
): Int? {
    val maxIndex = minOf(igetIndex + 3, instructions.lastIndex)
    return ((igetIndex + 1)..maxIndex).firstOrNull { j ->
        val methodRef = (instructions[j] as? ReferenceInstruction)?.reference as? MethodReference
        methodRef?.returnType == "Ljava/lang/String;" &&
            instructions[j].registersUsed.lastOrNull() == idRegister
    }
}
