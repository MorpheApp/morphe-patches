/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5272
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.glassnav

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.reddit.layout.autoscroll.ScreenAttachFingerprint
import app.morphe.patches.reddit.layout.autoscroll.ScreenDetachFingerprint
import app.morphe.patches.reddit.misc.compose.MODIFIER_INTERFACE
import app.morphe.patches.reddit.misc.compose.ModifierCompanionFingerprint
import app.morphe.patches.reddit.misc.compose.VerticalAlignmentConstructorFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.compose.modifierType
import app.morphe.patches.reddit.misc.feed.feedHookPatch
import app.morphe.patches.reddit.misc.feed.listFeedStateType
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/GlassNavigationBarPatch;"
private const val TOP_TABS_EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/GlassNavigationBarTopTabs;"
private const val NEUTRAL_COLORS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/GlassNavigationBarPatch$NeutralColors;"
private const val BAR_LABEL_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/GlassNavigationBarPatch$BarLabel;"
private const val COLUMN_POLICY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/GlassNavigationBarPatch$ColumnPolicy;"
private const val TOP_TABS_LIST_STATE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/GlassNavigationBarTopTabs$ListState;"

@Suppress("unused")
val glassNavigationBarPatch = patch(
    name = "Customize navigation bar",
    description = "Adds options to restyle the bottom navigation bar, or the side rail on tablets, " +
        "as a floating translucent or solid capsule. This patch works with Reddit 2026.24.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch, feedHookPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Customize navigation bar' requires Reddit 2026.24.0+"
            )
        }

        val backdropFingerprint = if (is_2026_47_0_or_greater) {
            BottomNavBackdropFingerprint
        } else {
            BottomNavBackdropLegacyFingerprint
        }

        // region Access to theme classes.

        val backgroundMethod = backdropFingerprint.instructionMatches[2].methodReference
        val railBackgroundMethod = RailBackgroundFingerprint.instructionMatches[3].methodReference

        mutableClassDefBy(backgroundMethod.definingClass).apply {
            addPatchInterface(NEUTRAL_COLORS_INTERFACE, "patch_getBackground", backgroundMethod)
            addPatchInterface(NEUTRAL_COLORS_INTERFACE, "patch_getRailBackground", railBackgroundMethod)
        }

        // endregion

        // region Side rail.

        SideNavRailContentFingerprint.let {
            it.method.apply {
                val modifierIndex = it.instructionMatches[3].index
                val modifierRegister = it.instructionMatches[3].instruction.registersUsed[1]

                addInstructions(
                    modifierIndex,
                    """
                        invoke-static { v$modifierRegister }, $EXTENSION_CLASS->getRailModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                        move-result-object v$modifierRegister
                        check-cast v$modifierRegister, $modifierType
                    """
                )

                val heightIndex = it.instructionMatches[1].index
                val heightRegister = it.instructionMatches[1].instruction.registersUsed[0]

                addInstruction(
                    heightIndex,
                    "invoke-static { v$heightRegister }, " +
                        "$EXTENSION_CLASS->setRailHeight(F)V"
                )
            }
        }

        RailBackgroundFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[3].index
                val register = it.instructionMatches[3].instruction.registersUsed[0]

                replaceInstruction(
                    index,
                    "invoke-static { v$register }, " +
                        "$EXTENSION_CLASS->getRailBackground($NEUTRAL_COLORS_INTERFACE)J"
                )
            }
        }

        // endregion

        // region Bottom navigation bar.

        backdropFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[3].index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->getBarColor(J)J
                        move-result-wide v$register
                    """
                )
            }
        }

        BottomNavBarFingerprint.let {
            it.method.apply {
                val surfaceIndex = it.instructionMatches[2].index
                val surfaceRegisters = it.instructionMatches[2].instruction.registersUsed
                val modifierRegister = surfaceRegisters[0]
                val elevationRegister = surfaceRegisters[2]
                val colorRegister = surfaceRegisters[3]

                addInstructions(
                    surfaceIndex,
                    """
                        invoke-static { v$modifierRegister }, $EXTENSION_CLASS->getBarModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                        move-result-object v$modifierRegister
                        check-cast v$modifierRegister, $modifierType
                        invoke-static { v$elevationRegister }, $EXTENSION_CLASS->getBarElevation(F)F
                        move-result v$elevationRegister
                        invoke-static/range { v$colorRegister .. v${colorRegister + 1} }, $EXTENSION_CLASS->getBarColor(J)J
                        move-result-wide v$colorRegister
                    """
                )

                val drawIndex = it.instructionMatches[0].index
                val drawRegister = it.instructionMatches[0].instruction.registersUsed[1]

                addInstructions(
                    drawIndex,
                    """
                        invoke-static { v$drawRegister }, $EXTENSION_CLASS->getBarDraw(Lkotlin/jvm/functions/Function1;)Lkotlin/jvm/functions/Function1;
                        move-result-object v$drawRegister
                    """
                )
            }
        }

        // Sliding selection draws on the row of buttons. It needs the button positions,
        // which are hooked with Label beside icon on 2026.47.0+.
        if (is_2026_47_0_or_greater) {
            BottomNavRowHeightFingerprint.let {
                val heightCallMatch = it.instructionMatches[2]
                val moveResultMatch = it.instructionMatches[3]
                val register = moveResultMatch.getInstruction<OneRegisterInstruction>().registerA

                it.method.addInstructions(
                    moveResultMatch.index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getBarRowModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                        move-result-object v$register
                        check-cast v$register, ${heightCallMatch.methodReference.returnType}
                    """
                )
            }
        }

        // The row and the bar are taller if the capsule is taller than the row.
        listOf(BottomNavRowHeightFingerprint, BottomNavBarHeightFingerprint).forEach { fingerprint ->
            fingerprint.method.apply {
                // 50dp height of the row.
                val index = fingerprint.instructionMatches[1].index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getBarRowHeight(F)F
                        move-result v$register
                    """
                )
            }
        }

        BottomNavStackHostFingerprint.matchAll().forEach {
            val navStackHostMatch = it.instructionMatches[1]
            val navStackHostMethod = navStackHostMatch.methodReference
            val companionField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference

            // 2026.40.0 and lower can omit the modifier. It is then null and a flag is set that
            // replaces it with the default, so set the default here and clear the flag.
            val helperMethod = it.classDef.addMethod(
                name = "patch_${it.method.name}_navStackHost",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                returnType = navStackHostMethod.returnType,
                parameters = navStackHostMethod.parameterTypes.map { type -> type.toString() },
                smali = """
                    and-int/lit8 v0, p6, 0x1
                    if-eqz v0, :has_modifier
                    sget-object p1, $companionField
                    and-int/lit8 p6, p6, -0x2
                    :has_modifier
                    invoke-static { p1 }, $EXTENSION_CLASS->getContentModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                    move-result-object p1
                    check-cast p1, $modifierType
                    invoke-static/range { p0 .. p6 }, $navStackHostMethod
                    return-void
                """
            )

            val firstRegister = navStackHostMatch.instruction.registersUsed.first()
            val lastRegister = navStackHostMatch.instruction.registersUsed.last()
            it.method.replaceInstruction(
                navStackHostMatch.index,
                "invoke-static/range { v$firstRegister .. v$lastRegister }, $helperMethod"
            )
        }

        // Use the screen being composed, since both screens can be drawn during a transition.
        val contentFingerprint: Fingerprint
        val screenMatchIndex: Int
        val paddingMatchIndex: Int
        if (is_2026_47_0_or_greater) {
            contentFingerprint = NavScreenContentFingerprint
            screenMatchIndex = 0
            paddingMatchIndex = 3
        } else {
            contentFingerprint = NavScreenContentLegacyFingerprint
            screenMatchIndex = 1
            paddingMatchIndex = 4
        }
        val screenMatch = contentFingerprint.instructionMatches[screenMatchIndex]
        val screenRegister = screenMatch.instruction.registersUsed.first()
        val paddingMatch = contentFingerprint.instructionMatches[paddingMatchIndex]
        val paddingRegister = paddingMatch.getInstruction<TwoRegisterInstruction>().registerA
        contentFingerprint.method.addInstructions(
            paddingMatch.index + 1,
            """
                invoke-static { v$screenRegister, v$paddingRegister }, $EXTENSION_CLASS->padContentForBottomNav(Ljava/lang/Object;Z)Z
                move-result v$paddingRegister
            """
        )

        // The lists of these screens end behind the floating bar, so they need space after the last item.
        mapOf(
            CustomFeedsListFingerprint to "setCustomFeedsListPadding",
            CustomFeedCommunitiesListFingerprint to "setCustomFeedCommunitiesListPadding"
        ).forEach { (fingerprint, extensionMethod) ->
            val layoutManagerMatch = fingerprint.instructionMatches.first()
            val listRegister = layoutManagerMatch.instruction.registersUsed.first()
            fingerprint.method.addInstruction(
                layoutManagerMatch.index + 1,
                "invoke-static { v$listRegister }, $EXTENSION_CLASS->$extensionMethod(Landroid/view/ViewGroup;)V"
            )
        }

        FeedBottomPaddingFingerprint.let {
            it.method.apply {
                val bottomPaddingMatch = it.instructionMatches[1]
                val bottomPaddingRegister = bottomPaddingMatch.getInstruction<OneRegisterInstruction>().registerA
                val feedTypeParameter = parameterTypes.indexOfFirst { type ->
                    type.toString() == "Lcom/reddit/feeds/data/FeedType;"
                }

                addInstructions(
                    bottomPaddingMatch.index + 1,
                    """
                        move-object/from16 t0, p$feedTypeParameter
                        invoke-static { v$bottomPaddingRegister, t0 }, $EXTENSION_CLASS->getFeedBottomPadding(FLjava/lang/Enum;)F
                        move-result v$bottomPaddingRegister
                    """
                )
            }
        }

        if (is_2026_47_0_or_greater) {
            NavScreenContentStateConstructorFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p1 }, $EXTENSION_CLASS->setShowBottomNav(Z)V
                """
            )

            ToastBottomPaddingFingerprint.let {
                val animation = it.instructionMatches.last()
                val paddingRegister = animation.instruction.registersUsed.first()
                it.method.addInstructions(
                    animation.index,
                    """
                        invoke-static/range { v$paddingRegister .. v$paddingRegister }, $EXTENSION_CLASS->getToastBottomPadding(F)F
                        move-result v$paddingRegister
                    """
                )
            }

            // Content is not padded for the bar, so the create chat button is moved above it.
            CreateChatButtonFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p1, p2 }, $EXTENSION_CLASS->getCreateChatButtonModifier(${MODIFIER_INTERFACE}Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object p1
                    check-cast p1, $modifierType
                """
            )

            contentFingerprint.method.addInstruction(
                screenMatch.index + 1,
                "invoke-static { v$screenRegister }, $EXTENSION_CLASS->setComposingScreen(Ljava/lang/Object;)V"
            )
        }

        BottomNavBarPlacementFingerprint.let {
            it.method.apply {
                val heightIndex = it.instructionMatches[3].index
                val heightRegister = getInstruction<TwoRegisterInstruction>(heightIndex).registerA
                val roundIndex = it.instructionMatches[5].index
                val slideRegister = it.instructionMatches[5].instruction.registersUsed[0]

                addInstructions(
                    roundIndex,
                    """
                        invoke-static { v$slideRegister, v$heightRegister }, $EXTENSION_CLASS->getBarSlide(FF)F
                        move-result v$slideRegister
                    """
                )
            }
        }

        StaticBottomNavBarFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[0].index
                val modifierRegister = it.instructionMatches[0].instruction.registersUsed[1]

                addInstructions(
                    index,
                    """
                        invoke-static { v$modifierRegister }, $EXTENSION_CLASS->getStaticBarModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                        move-result-object v$modifierRegister
                        check-cast v$modifierRegister, $modifierType
                    """
                )
            }
        }

        if (is_2026_45_0_or_greater) {
            CreateButtonOffsetFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[2].index
                    val register = getInstruction<TwoRegisterInstruction>(index).registerA

                    addInstructions(
                        index + 1,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->getCreateButtonOffset(F)F
                            move-result v$register
                        """
                    )
                }
            }
        }

        // endregion

        // region Bottom bar pill.

        BottomNavButtonFingerprint.matchAll().forEach { match ->
            match.method.apply {
                // Hook the space and the content first, so their indexes stay the same.
                val spaceIndex = match.instructionMatches[3].index
                val spaceRegister = getInstruction<OneRegisterInstruction>(spaceIndex).registerA

                addInstructions(
                    spaceIndex + 1,
                    """
                        invoke-static { v$spaceRegister }, $EXTENSION_CLASS->getBarButtonTopSpace(F)F
                        move-result v$spaceRegister
                    """
                )

                // Full modifier of the button. Drawing added at its end wraps the icon and the label,
                // but not the ripple, which is drawn by an earlier modifier.
                val contentIndex = match.instructionMatches[2].index
                val contentRegister = getInstruction<OneRegisterInstruction>(contentIndex).registerA

                addInstructions(
                    contentIndex + 1,
                    """
                        invoke-static { v$contentRegister }, $EXTENSION_CLASS->getBarButtonContentModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                        move-result-object v$contentRegister
                        check-cast v$contentRegister, $modifierType
                    """
                )

                addInstructions(
                    0,
                    """
                        invoke-static { p3, p4 }, $EXTENSION_CLASS->getBarButtonModifier(Z$MODIFIER_INTERFACE)Ljava/lang/Object;
                        move-result-object p4
                        check-cast p4, $modifierType
                    """
                )
            }
        }

        // endregion

        // region Search button.

        // Older versions do not tell if the current screen shows the bar,
        // so the button would stay on top of screens opened from Home.
        if (is_2026_47_0_or_greater) {
            IsSearchButtonSupportedFingerprint.method.returnEarly(true)

            HomeTopBarFingerprint.let {
                it.method.apply {
                    fun hookModifier(index: Int, register: Int, hookMethod: String) {
                        addInstructionsAtControlFlowLabel(
                            index,
                            """
                                invoke-static { v$register }, $EXTENSION_CLASS->$hookMethod($MODIFIER_INTERFACE)Ljava/lang/Object;
                                move-result-object v$register
                                check-cast v$register, $modifierType
                            """
                        )
                    }

                    // Hook the last instructions first, so the earlier indexes stay the same.
                    val avatarMatch = it.instructionMatches[4]
                    hookModifier(
                        avatarMatch.index,
                        avatarMatch.instruction.registersUsed[3],
                        "getTopBarButtonModifier"
                    )

                    val fieldMatch = it.instructionMatches[3]
                    val fieldParameters = fieldMatch.methodReference.parameterTypes.map { type -> type.toString() }
                    val fieldRegisters = fieldMatch.instruction.registersUsed
                    val composerType = parameterTypes[parameterTypes.size - 2].toString()
                    val composerRegister = fieldRegisters[fieldParameters.indexOf(composerType)]
                    val clickRegister = fieldRegisters[fieldParameters.indexOf("Lkotlin/jvm/functions/Function0;")]

                    // Tabs in top bar.
                    addInstruction(
                        fieldMatch.index + 1,
                        "invoke-static { v$composerRegister }, " +
                            "$TOP_TABS_EXTENSION_CLASS->composeTabsInRow(Ljava/lang/Object;)V"
                    )

                    addInstructionsAtControlFlowLabel(
                        fieldMatch.index,
                        """
                            invoke-static { v$clickRegister }, $EXTENSION_CLASS->getSearchFieldClick(Lkotlin/jvm/functions/Function0;)Lkotlin/jvm/functions/Function0;
                            move-result-object v$clickRegister
                        """
                    )
                    hookModifier(
                        fieldMatch.index,
                        fieldRegisters[fieldParameters.indexOf(modifierType)],
                        "getSearchFieldModifier"
                    )

                    val menuMatch = it.instructionMatches[1]
                    hookModifier(
                        menuMatch.index,
                        menuMatch.instruction.registersUsed[1],
                        "getTopBarButtonModifier"
                    )

                    // Content below the top bar, such as the tabs. No parameter before it is a long.
                    val belowParameter = parameterTypes.indexOfFirst { type ->
                        type.toString() == "Lkotlin/jvm/functions/Function2;"
                    }

                    addInstructions(
                        0,
                        """
                            invoke-static { p$belowParameter }, $TOP_TABS_EXTENSION_CLASS->getTopBarBelow(Lkotlin/jvm/functions/Function2;)Lkotlin/jvm/functions/Function2;
                            move-result-object p$belowParameter
                        """
                    )
                }
            }

            ScreenAttachFingerprint.method.addInstruction(
                0,
                "invoke-static { p0, p1 }, $EXTENSION_CLASS->onScreenAttached(Ljava/lang/Object;Landroid/view/View;)V"
            )

            ScreenDetachFingerprint.method.addInstruction(
                0,
                "invoke-static { p0, p1 }, $EXTENSION_CLASS->onScreenDetached(Ljava/lang/Object;Landroid/view/View;)V"
            )

            // Tabs in top bar.

            val tabRowCallMatch = HomeTabBarFingerprint.instructionMatches[1]

            HomeTabBarFingerprint.method.apply {
                val pagerRegister = tabRowCallMatch.instruction.registersUsed[1]

                addInstructionsAtControlFlowLabel(
                    tabRowCallMatch.index,
                    "invoke-static { v$pagerRegister }, " +
                        "$TOP_TABS_EXTENSION_CLASS->setTabBarPager(Ljava/lang/Object;)V"
                )

                addInstructions(
                    0,
                    """
                        invoke-static { p3 }, $TOP_TABS_EXTENSION_CLASS->spreadTabsEvenly(Z)Z
                        move-result p3
                    """
                )
            }

            // Matched after the tab bar is changed above, so the index is current.
            HomeTabBarOwnHeightFingerprint.let {
                val moveResultMatch = it.instructionMatches[1]
                val heightRegister = moveResultMatch.instruction.registersUsed[0]

                it.method.addInstructions(
                    moveResultMatch.index + 1,
                    """
                        invoke-static { v$heightRegister }, $TOP_TABS_EXTENSION_CLASS->getTabBarHeight(F)F
                        move-result v$heightRegister
                    """
                )
            }

            HomeTabBarWrapperFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { p3 }, $TOP_TABS_EXTENSION_CLASS->getTabBarModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                    move-result-object p3
                    check-cast p3, $modifierType
                """
            )

            TabRowIndicatorCallerFingerprint.matchAll().forEach { match ->
                match.method.apply {
                    val pagerRegister = match.instructionMatches[0].instruction.registersUsed[0]
                    val indicatorMatch = match.instructionMatches[1]
                    val modifierRegister = indicatorMatch.instruction.registersUsed[2]

                    addInstructionsAtControlFlowLabel(
                        indicatorMatch.index,
                        """
                            invoke-static { v$modifierRegister, v$pagerRegister }, $TOP_TABS_EXTENSION_CLASS->getIndicatorModifier(${MODIFIER_INTERFACE}Ljava/lang/Object;)Ljava/lang/Object;
                            move-result-object v$modifierRegister
                            check-cast v$modifierRegister, $modifierType
                        """
                    )
                }
            }

            HomeTabBarHeightCallerFingerprint.matchAll().forEach { match ->
                match.method.apply {
                    val moveResultMatch = match.instructionMatches[1]
                    val heightRegister = moveResultMatch.instruction.registersUsed[0]

                    addInstructions(
                        moveResultMatch.index + 1,
                        """
                            invoke-static { v$heightRegister }, $TOP_TABS_EXTENSION_CLASS->getHeaderHeight(F)F
                            move-result v$heightRegister
                        """
                    )
                }
            }

            HomeTabItemFingerprint.let {
                it.method.apply {
                    // Hook the last instruction first, so the earlier index stays the same.
                    val itemMatch = it.instructionMatches[3]
                    val modifierRegister = itemMatch.instruction.registersUsed[2]

                    addInstructionsAtControlFlowLabel(
                        itemMatch.index,
                        """
                            invoke-static { v$modifierRegister }, $TOP_TABS_EXTENSION_CLASS->getTabModifier($MODIFIER_INTERFACE)Ljava/lang/Object;
                            move-result-object v$modifierRegister
                            check-cast v$modifierRegister, $modifierType
                        """
                    )

                    val paddingMatch = it.instructionMatches[0]
                    val topRegister = paddingMatch.instruction.registersUsed[2]

                    addInstructionsAtControlFlowLabel(
                        paddingMatch.index,
                        """
                            invoke-static { v$topRegister }, $TOP_TABS_EXTENSION_CLASS->getTabTopPadding(F)F
                            move-result v$topRegister
                        """
                    )
                }
            }

            HomeTabLabelFingerprint.let {
                it.method.apply {
                    val textMatch = it.instructionMatches[1]
                    val textRegisters = textMatch.instruction.registersUsed
                    val textParameters = textMatch.methodReference.parameterTypes.map { type -> type.toString() }

                    // A long parameter uses two registers.
                    fun parameterRegister(index: Int) = textRegisters.first() +
                        textParameters.take(index).sumOf { type -> if (type == "J" || type == "D") 2 else 1 }

                    val fontSizeRegister = parameterRegister(3)
                    val lineHeightRegister = parameterRegister(10)
                    val defaultMaskRegister = textRegisters.last()

                    addInstructionsAtControlFlowLabel(
                        textMatch.index,
                        """
                            invoke-static/range { v$fontSizeRegister .. v${fontSizeRegister + 1} }, $TOP_TABS_EXTENSION_CLASS->getLabelFontSize(J)J
                            move-result-wide v$fontSizeRegister
                            invoke-static/range { v$lineHeightRegister .. v${lineHeightRegister + 1} }, $TOP_TABS_EXTENSION_CLASS->getLabelLineHeight(J)J
                            move-result-wide v$lineHeightRegister
                            invoke-static { v$defaultMaskRegister }, $TOP_TABS_EXTENSION_CLASS->getLabelDefaultMask(I)I
                            move-result v$defaultMaskRegister
                        """
                    )
                }
            }

            // See-through top bar once the feed scrolls.
            // The app checks if the list is scrolled with a shared lambda class and a case number.
            NestedListTrackerFingerprint.let {
                val scrolledInitMatch = it.instructionMatches[0]
                val scrolledInit = scrolledInitMatch.methodReference
                // The case number can share a register with another constant that is set earlier in the method.
                val scrolledCaseRegister = scrolledInitMatch.instruction.registersUsed[2]
                val scrolledCaseIndex = it.originalMethod.indexOfFirstInstructionReversedOrThrow(scrolledInitMatch.index) {
                    this is NarrowLiteralInstruction &&
                        (this as? OneRegisterInstruction)?.registerA == scrolledCaseRegister
                }
                val scrolledCase = it.originalMethod.getInstruction<NarrowLiteralInstruction>(
                    scrolledCaseIndex
                ).narrowLiteral

                mutableClassDefBy(listFeedStateType).addPatchInterface(
                    TOP_TABS_LIST_STATE_INTERFACE,
                    "patch_isScrolled",
                    """
                        new-instance v0, ${scrolledInit.definingClass}
                        const v1, $scrolledCase
                        invoke-direct { v0, p0, v1 }, $scrolledInit
                        invoke-interface { v0 }, Lkotlin/jvm/functions/Function0;->invoke()Ljava/lang/Object;
                        move-result-object v0
                        check-cast v0, Ljava/lang/Boolean;
                        invoke-virtual { v0 }, Ljava/lang/Boolean;->booleanValue()Z
                        move-result v0
                        return v0
                    """
                )
            }
        }

        // endregion

        // region Labels.

        val labelConstructor = SideNavRailContentFingerprint.instructionMatches.last().getMethodCalled()
        labelConstructor.addInstructions(
            0,
            """
                invoke-static { p2 }, $EXTENSION_CLASS->showLabel(Z)Z
                move-result p2
            """
        )

        // Give unselected bottom bar buttons a copy of their label item that hides the label,
        // so the button also uses the label as its content description like with labels hidden.
        // The copy is kept in a new field, so the button keeps getting the same item.
        val labelType = labelConstructor.definingClass
        val (labelTextField, labelShownField) = BarLabelConstructorFingerprint.instructionMatches.map {
            it.fieldReference
        }
        mutableClassDefBy(labelType).apply {
            addPatchInterface(BAR_LABEL_INTERFACE, "patch_getLabel", labelTextField)

            val hiddenLabelField = "patch_hiddenLabel"
            fields.add(
                ImmutableField(
                    type,
                    hiddenLabelField,
                    type,
                    AccessFlags.PRIVATE.value,
                    null,
                    null,
                    null
                ).toMutable()
            )

            addMethod(
                name = "patch_getBarButtonLabel",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                parameters = listOf("Z"),
                returnType = type,
                smali = """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->onBarButton($BAR_LABEL_INTERFACE${"Z"})V
                    iget-boolean v0, p0, $labelShownField
                    if-eqz v0, :original
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->showBarButtonLabel($BAR_LABEL_INTERFACE${"Z"})Z
                    move-result v0
                    if-nez v0, :original
                    iget-object v0, p0, $type->$hiddenLabelField:$type
                    if-nez v0, :hidden
                    new-instance v0, $type
                    iget-object v1, p0, $labelTextField
                    const/4 v2, 0x0
                    invoke-direct { v0, v1, v2 }, $type-><init>(Ljava/lang/String;Z)V
                    iput-object v0, p0, $type->$hiddenLabelField:$type
                    :hidden
                    return-object v0
                    :original
                    return-object p0
                """
            )
        }

        BottomNavButtonFingerprint.matchAll().forEach { match ->
            // The label item is the first parameter and the selected state the fourth.
            match.method.addInstructions(
                0,
                """
                    move-object/from16 v0, p0
                    move/from16 v1, p3
                    invoke-virtual { v0, v1 }, $labelType->patch_getBarButtonLabel(Z)$labelType
                    move-result-object v0
                    move-object/from16 p0, v0
                """
            )
        }

        // Label beside icon. The bar does not measure its buttons again when the selection changes,
        // so it must read the selected label from a Compose state, which needs 2026.47.0+.
        if (is_2026_47_0_or_greater) {
            IsLabelBesideIconSupportedFingerprint.method.returnEarly(true)

            BottomNavRowMeasureFingerprint.let {
                val tabLabelField = it.instructionMatches[6].fieldReference
                mutableClassDefBy(tabLabelField.definingClass).addPatchInterface(
                    BAR_LABEL_INTERFACE,
                    "patch_getLabel",
                    tabLabelField
                )

                it.method.apply {
                    // Hook the button constraints first, so the earlier index stays the same.
                    val constraintsMatch = it.instructionMatches[8]
                    val widthRegister = constraintsMatch.instruction.registersUsed[0]
                    val measuredRegister = it.instructionMatches[10].instruction.registersUsed[0]

                    addInstructionsAtControlFlowLabel(
                        constraintsMatch.index,
                        """
                            invoke-static { v$widthRegister, v$measuredRegister }, $EXTENSION_CLASS->getBarItemWidth(ILjava/util/List;)I
                            move-result v$widthRegister
                        """
                    )

                    // Change the widths before the button positions are calculated from them.
                    // Sliding selection keeps both arrays and reads the positions once they are filled.
                    val itemsRegister = it.instructionMatches[0].instruction.registersUsed[0]
                    val positionsMatch = it.instructionMatches[5]
                    val totalRegister = positionsMatch.instruction.registersUsed[0]
                    val widthsRegister = positionsMatch.instruction.registersUsed[1]
                    val positionsRegister = positionsMatch.instruction.registersUsed[2]

                    addInstructions(
                        it.instructionMatches[4].index + 1,
                        """
                            invoke-static { v$widthsRegister, v$totalRegister, v$itemsRegister }, $EXTENSION_CLASS->setBarItemWidths([IILjava/util/List;)V
                            invoke-static { v$widthsRegister, v$positionsRegister, v$itemsRegister }, $EXTENSION_CLASS->setBarItemPositions([I[ILjava/util/List;)V
                        """
                    )
                }
            }

            // The selected button lays out its icon and label in a row.
            val verticalAlignmentConstructor = VerticalAlignmentConstructorFingerprint.originalMethod
            val rowPolicyConstructor = RowMeasurePolicyConstructorFingerprint.originalMethod
            ColumnMeasurePolicyToStringFingerprint.let {
                mutableClassDefBy(it.originalClassDef.type).addPatchInterface(
                    COLUMN_POLICY_INTERFACE,
                    "patch_newRowPolicy",
                    """
                        iget-object v0, p0, ${it.instructionMatches[1].fieldReference}
                        new-instance v1, ${verticalAlignmentConstructor.definingClass}
                        const/4 v2, 0x0
                        invoke-direct { v1, v2 }, $verticalAlignmentConstructor
                        new-instance v2, ${rowPolicyConstructor.definingClass}
                        invoke-direct { v2, v0, v1 }, $rowPolicyConstructor
                        return-object v2
                    """
                )
            }

            BottomNavButtonColumnFingerprint.matchAll().forEach { match ->
                // The parameter registers become free, and p3 keeps the selected state.
                // This must be done after the other hooks of these methods,
                // since those use the original parameter registers.
                match.method.cloneParameters().apply {
                    val indexShift = numberOfParameterRegistersLogical

                    // Hook the space first, so the earlier index stays the same.
                    val spacerMatch = match.instructionMatches.last()
                    val spacerRegister = spacerMatch.getInstruction<OneRegisterInstruction>().registerA

                    addInstructions(
                        spacerMatch.index + indexShift + 1,
                        """
                            invoke-static { v$spacerRegister }, $EXTENSION_CLASS->getBarLabelSpacer($MODIFIER_INTERFACE)Ljava/lang/Object;
                            move-result-object v$spacerRegister
                            check-cast v$spacerRegister, $modifierType
                        """
                    )

                    val policyMatch = match.instructionMatches[2]
                    val policyRegister = policyMatch.getInstruction<OneRegisterInstruction>().registerA

                    addInstructions(
                        policyMatch.index + indexShift + 1,
                        """
                            move-object/from16 p2, v$policyRegister
                            invoke-static { p2, p3 }, $EXTENSION_CLASS->getBarButtonPolicy($COLUMN_POLICY_INTERFACE${"Z"})Ljava/lang/Object;
                            move-result-object v$policyRegister
                        """
                    )
                }
            }
        }

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
