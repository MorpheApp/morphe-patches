/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.checkCast
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.reddit.layout.autoscroll.ScreenAttachFingerprint
import app.morphe.patches.reddit.layout.autoscroll.ScreenDetachFingerprint
import app.morphe.patches.reddit.layout.sidebar.ScreenGetActivityFingerprint
import app.morphe.patches.reddit.misc.compose.ModifierCompanionFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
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
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableField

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

private const val DEEP_LINK_ACTIVITY_CLASS = "Lcom/reddit/frontpage/RedditDeepLinkActivity;"

private const val EXTENSION_SHORTCUT_HIGHLIGHT_CLASS =
    "Lapp/morphe/extension/reddit/patches/NavigationShortcutHighlight;"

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

    dependsOn(settingsPatch, versionCheckPatch, composePatch, customFeedsListPatch)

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

        if (!is_2026_46_0_or_greater) {
            // The profile button is not added and the icon is never used,
            // but the class must implement every method of the interface.
            mutableClassDefBy(tabModelType).addPatchInterface(
                EXTENSION_NAVIGATION_TAB_INTERFACE,
                "patch_getIcon",
                """
                    const/4 v0, 0x0
                    return-object v0
                """
            )
        } else {
            mutableClassDefBy(tabModelType).addPatchInterface(
                EXTENSION_NAVIGATION_TAB_INTERFACE,
                "patch_getIcon",
                BottomNavTabUiModelToStringFingerprint.instructionMatches.last().fieldReference
            )

            val clickConstructor = BottomNavTabClickFingerprint.method
            val clickType = clickConstructor.definingClass
            val createProfileScreen = createProfileScreenInstructions(
                screenRegister = "v1",
                usernameRegister = "v0",
                destinationRegister = "v2",
                nullRegister = "v3"
            )
            val pushScreenMethod = ProfileScreenNavigatorFingerprint.instructionMatches[2].methodReference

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

                // Builds the signed-in user's profile screen opened at the destination named by the parameter,
                // or returns null while signed out.
                addPatchInterface(
                    EXTENSION_NAVIGATION_SCREEN_INTERFACE,
                    "patch_createProfileScreen",
                    """
                        invoke-virtual { p0 }, ${BottomNavScreenSessionFingerprint.method}
                        move-result-object v0
                        invoke-interface { v0 }, Lcom/reddit/session/Session;->getMode()Lcom/reddit/session/mode/common/SessionMode;
                        move-result-object v1
                        sget-object v2, Lcom/reddit/session/mode/common/SessionMode;->LOGGED_IN:Lcom/reddit/session/mode/common/SessionMode;
                        if-ne v1, v2, :signed_out
                        invoke-interface { v0 }, Lcom/reddit/session/Session;->getUsername()Ljava/lang/String;
                        move-result-object v0
                        if-eqz v0, :signed_out
                        invoke-static { p1 }, Lcom/reddit/profile/navigation/UserProfileDestination;->valueOf(Ljava/lang/String;)Lcom/reddit/profile/navigation/UserProfileDestination;
                        move-result-object v2
                        $createProfileScreen
                        return-object v1
                        :signed_out
                        const/4 v0, 0x0
                        return-object v0
                    """
                )

                // Runs the long click handler of the Profile tab, which opens the account switcher.
                BottomNavProfileLongClickFingerprint.let { longClick ->
                    val longClickCase = longClick.method.getInstruction<NarrowLiteralInstruction>(
                        longClick.instructionMatches[1].index
                    ).narrowLiteral
                    val longClickConstructor = longClick.instructionMatches[2].methodReference
                    val longClickType = longClickConstructor.definingClass

                    addPatchInterface(
                        EXTENSION_NAVIGATION_SCREEN_INTERFACE,
                        "patch_longClickProfileTab",
                        """
                            new-instance v0, $longClickType
                            const v1, $longClickCase
                            invoke-direct { v0, v1, p0, p1 }, $longClickConstructor
                            invoke-virtual { v0 }, $longClickType->invoke()Ljava/lang/Object;
                            return-void
                        """
                    )
                }

                // Pushes a screen over the current tab using Reddit's navigator.
                addPatchInterface(
                    EXTENSION_NAVIGATION_SCREEN_INTERFACE,
                    "patch_pushScreen",
                    """
                        invoke-virtual { p0 }, ${ScreenGetActivityFingerprint.originalMethod}
                        move-result-object v0
                        if-eqz v0, :no_activity
                        check-cast p1, Lcom/reddit/screen/BaseScreen;
                        const/4 v1, 0x0
                        invoke-static { v0, p1, v1 }, $pushScreenMethod
                        const/4 v0, 0x1
                        return v0
                        :no_activity
                        const/4 v0, 0x0
                        return v0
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
                    // Builds the avatar icon the 'You' tab shows while signed in, in its unselected state.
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
                // Any style of the class with the Brand style, from which the extension finds the Brand style.
                val brandStyleClass = BrandButtonStyleToStringFingerprint.originalClassDef
                val brandClassStyleField = brandStyleClass.staticFields.first { field ->
                    field.type == brandStyleClass.type
                }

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
                        invoke-static { p1 }, $EXTENSION_PROFILE_BUTTON_CLASS->getIcon(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v4
                        check-cast v4, ${buttonParameters[3]}
                        const/4 v5, 0x0
                        const/4 v6, 0x0
                        const/4 v7, 0x0
                        const/4 v8, 0x0
                        const/4 v9, 0x0
                        sget-object v10, $plainStyleField
                        sget-object v11, $brandClassStyleField
                        invoke-static { v10, v11 }, $EXTENSION_PROFILE_BUTTON_CLASS->getBrandStyle(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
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
                    // The modifier can be moved to the button registers after this index,
                    // so use the register the parameter of the lambda is cast in.
                    val modifierIndex = indexOfFirstInstructionReversedOrThrow(
                        loggedOutMatch.index,
                        checkCast(buttonParameters[1].toString())
                    )
                    val modifierRegister = getInstruction<OneRegisterInstruction>(modifierIndex).registerA
                    val composerRegister = buttonStartRegister + 13

                    addInstructions(
                        insertIndex,
                        """
                            invoke-static { v$modifierRegister, v$composerRegister }, $drawProfileButtonMethod
                        """
                    )
                }
            }

            // Gives the profile button the long click of the Profile tab.
            // 2026.52.0+ has 2 classes of the button content, and an experiment decides which one is used.
            val combinedClickableMethod = CombinedClickableFingerprint.method
            ButtonClickableFingerprint.matchAll(1..2).forEach { match ->
                val clickableMatch = match.instructionMatches.first()
                val clickableMethod = clickableMatch.methodReference

                // Same parameters as the clickable modifier. Uses the combined clickable modifier
                // with the long click the extension returns for the click, if any.
                val patchClickableMethod = match.classDef.addMethod(
                    name = "patch_clickable",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                    parameters = clickableMethod.parameterTypes.map { type -> type.toString() },
                    returnType = clickableMethod.returnType,
                    smali = """
                        invoke-static { p6 }, $EXTENSION_PROFILE_BUTTON_CLASS->getLongClick(Lkotlin/jvm/functions/Function0;)Lkotlin/jvm/functions/Function0;
                        move-result-object v7
                        if-eqz v7, :clickable
                        move-object/from16 v0, p0
                        move-object/from16 v1, p1
                        move-object/from16 v2, p2
                        move/from16 v3, p3
                        move-object/from16 v4, p4
                        move-object/from16 v5, p5
                        const/4 v6, 0x0
                        move-object/from16 v8, p6
                        const/4 v9, 0x0
                        invoke-static/range { v0 .. v9 }, $combinedClickableMethod
                        move-result-object v0
                        return-object v0
                        :clickable
                        invoke-static/range { p0 .. p6 }, $clickableMethod
                        move-result-object v0
                        return-object v0
                    """
                )

                match.method.apply {
                    val clickableInstruction = getInstruction<RegisterRangeInstruction>(clickableMatch.index)
                    val startRegister = clickableInstruction.startRegister
                    val endRegister = startRegister + clickableInstruction.registerCount - 1

                    replaceInstruction(
                        clickableMatch.index,
                        "invoke-static/range { v$startRegister .. v$endRegister }, $patchClickableMethod"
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

                it.method.addInstructions(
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
        }

        // endregion

        // region Shortcut buttons

        // Uses the Search tab click hook.
        if (is_2026_47_0_or_greater) {
            val iconRegistryField = IconRegistryFingerprint.let {
                val field = ImmutableField(
                    it.classDef.type,
                    "patch_iconRegistry",
                    "Ljava/util/Map;",
                    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                    null,
                    null,
                    null
                )
                it.classDef.staticFields.add(field.toMutable())

                // Keep the map the app builds and discards.
                it.method.addInstructions(
                    it.instructionMatches.last().index,
                    """
                        move-result-object v0
                        sput-object v0, $field
                    """
                )

                field
            }

            val drawIconMethod = DrawIconFingerprint.method
            val drawIconParameters = drawIconMethod.parameterTypes

            // Draws the icon. 0x1c uses the default modifier, tint and flag.
            mutableClassDefBy(drawIconParameters[0].toString()).addPatchInterface(
                EXTENSION_SHORTCUT_ICON_INTERFACE,
                "patch_drawIcon",
                """
                    move-object v0, p0
                    const/4 v1, 0x0
                    const/4 v2, 0x0
                    const-wide/16 v3, 0x0
                    const/4 v5, 0x0
                    move-object v6, p1
                    check-cast v6, ${drawIconParameters[5]}
                    const/4 v7, 0x0
                    const/16 v8, 0x1c
                    invoke-static/range { v0 .. v8 }, $drawIconMethod
                    return-void
                """
            )

            val tabModelConstructor = BottomNavTabUiModelConstructorFingerprint.method
            val composableLambdaConstructor = ComposableLambdaConstructorFingerprint.method

            mutableClassDefBy(tabModelType).apply {
                // Creates a tab UI model with the given label and icon content.
                // Like the Search tab, it uses the MyCommunities tab.
                addPatchInterface(
                    EXTENSION_SHORTCUT_TAB_FACTORY_INTERFACE,
                    "patch_newShortcutTab",
                    """
                        check-cast p3, ${composableLambdaConstructor.parameterTypes[2]}
                        new-instance v4, $COMPOSABLE_LAMBDA_TYPE
                        const/4 v5, 0x0
                        invoke-direct { v4, p2, v5, p3 }, $composableLambdaConstructor
                        new-instance v0, $tabModelType
                        sget-object v1, Lcom/reddit/launch/bottomnav/BottomNavTab;->MyCommunities:Lcom/reddit/launch/bottomnav/BottomNavTab;
                        move v2, p1
                        move v3, p1
                        const/4 v6, 0x0
                        invoke-direct/range { v0 .. v6 }, $tabModelConstructor
                        return-object v0
                    """
                )

                // Reading the field initializes the icon registry class, which builds the map.
                addPatchInterface(
                    EXTENSION_SHORTCUT_TAB_FACTORY_INTERFACE,
                    "patch_getIconRegistry",
                    """
                        sget-object v0, $iconRegistryField
                        return-object v0
                    """
                )
            }

            // Labels of the Favorite and Custom feed buttons show the chosen subreddit and feed.
            val labelField = BottomNavTabUiModelToStringFingerprint.instructionMatches[2].fieldReference
            val labelMethods = listOf(BottomNavButtonLabelFingerprint.method) +
                    BottomNavTabContentFingerprint.matchAll().map { it.method }

            labelMethods.forEach { method ->
                method.findInstructionIndicesReversedOrThrow(fieldAccess(labelField, Opcode.IGET)).forEach { index ->
                    val labelResIdRegister = method.getInstruction<TwoRegisterInstruction>(index).registerA
                    val moveResultIndex = method.indexOfFirstInstructionOrThrow(index, Opcode.MOVE_RESULT_OBJECT)
                    val labelRegister = method.getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

                    method.addInstructions(
                        moveResultIndex + 1,
                        """
                            invoke-static { v$labelResIdRegister, v$labelRegister }, $EXTENSION_SHORTCUTS_CLASS->getBarLabel(ILjava/lang/String;)Ljava/lang/String;
                            move-result-object v$labelRegister
                        """
                    )
                }
            }

            // The Custom feed button offers the custom feeds the app loaded.
            CustomFeedShortcutIncludedFingerprint.method.returnEarly(true)

            // Shortcut links open in the current MainActivity instead of a new one.
            mutableClassDefBy(DEEP_LINK_ACTIVITY_CLASS).apply {
                addMethod(
                    name = "startActivity",
                    accessFlags = listOf(AccessFlags.PUBLIC),
                    parameters = listOf("Landroid/content/Intent;"),
                    smali = """
                        invoke-static { p0, p1 }, $EXTENSION_SHORTCUTS_CLASS->onDeepLinkStartActivity(Landroid/app/Activity;Landroid/content/Intent;)V
                        invoke-super { p0, p1 }, $superclass->startActivity(Landroid/content/Intent;)V
                        return-void
                    """
                )
            }

            // Select the shortcut buttons while their page is shown.
            ScreenAttachFingerprint.method.addInstruction(
                0,
                "invoke-static { p0, p1 }, " +
                        "$EXTENSION_SHORTCUT_HIGHLIGHT_CLASS->onScreenAttached(Ljava/lang/Object;Landroid/view/View;)V"
            )

            ScreenDetachFingerprint.method.addInstruction(
                0,
                "invoke-static { p0 }, " +
                        "$EXTENSION_SHORTCUT_HIGHLIGHT_CLASS->onScreenDetached(Ljava/lang/Object;)V"
            )

            // The 'You' avatar captures the selection before the button wrapper sets the tab tint.
            ProfileTabAvatarIconFingerprint.apply {
                val iconConstructor = instructionMatches[4]
                val selected = iconConstructor.instruction.registersUsed[2]
                method.addInstructions(
                    iconConstructor.index,
                    """
                        invoke-static { v$selected }, $EXTENSION_SHORTCUT_HIGHLIGHT_CLASS->isProfileSelected(Z)Z
                        move-result v$selected
                    """
                )
            }

            BottomNavButtonWrapperFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p2, p3 }, $EXTENSION_SHORTCUT_HIGHLIGHT_CLASS->isTabSelected(Ljava/lang/String;Z)Z
                    move-result p3
                """
            )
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
                val iconButtonMatch = it.instructionMatches[2]
                val iconButtonMethod = iconButtonMatch.methodReference
                val iconType = iconButtonMethod.parameterTypes[0].toString()
                val modifierCompanionField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference

                // Draws the Create button with the same composable as the Search button.
                // 0x1400000014 is the packed 20x20 dp size the app uses for top bar icons.
                // 0x180000 are the changed flags the app passes for the Search button.
                // The Search button tags the empty Modifier. Use it directly, as the app can reuse
                // the register of the Search button modifier for other values.
                val drawCreateButtonMethod = it.classDef.addMethod(
                    name = "patch_drawCreateButton",
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                    parameters = listOf("Ljava/lang/Object;", iconButtonMethod.parameterTypes[8].toString(), "Z"),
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
                        invoke-static { p0 }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->getDescription(Ljava/lang/Object;)Ljava/lang/String;
                        move-result-object v2
                        move-object v3, v2
                        move/from16 v4, p2
                        invoke-static { p0 }, $EXTENSION_SUBREDDIT_CREATE_BUTTON_CLASS->getClick(Ljava/lang/Object;)Lkotlin/jvm/functions/Function0;
                        move-result-object v5
                        sget-object v6, $modifierCompanionField
                        const/4 v7, 0x0
                        move-object/from16 v8, p1
                        const/high16 v9, 0x180000
                        invoke-static/range { v0 .. v9 }, $iconButtonMethod
                        :disabled
                        return-void
                    """
                )

                it.method.apply {
                    val insertIndex = iconButtonMatch.index + 1
                    val expandedRegister = iconButtonMatch.instruction.registersUsed[4]
                    val composerRegister = iconButtonMatch.instruction.registersUsed[8]

                    addInstructions(
                        insertIndex,
                        """
                            invoke-static { p0, v$composerRegister, v$expandedRegister }, $drawCreateButtonMethod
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
