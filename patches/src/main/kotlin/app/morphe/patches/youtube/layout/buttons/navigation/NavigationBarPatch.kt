/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * https://github.com/MorpheApp/morphe-patches/pull/2451
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.buttons.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.MdxMediaRouteButtonPerformClickFingerprint
import app.morphe.patches.shared.misc.fix.proto.addParseWithRegistryMethod
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.immutableMethodRef
import app.morphe.patches.shared.misc.fix.proto.mutableCopyMethodRef
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.shared.misc.settings.preference.settingsButtonPreference
import app.morphe.patches.youtube.layout.hide.general.MoreCommentsIconFingerprint
import app.morphe.patches.youtube.layout.hide.shorts.ShortsPlayerViewCreatedFingerprint
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.commandrouter.CommandRouterExecuteCommandFingerprint
import app.morphe.patches.youtube.misc.commandrouter.EXTENSION_COMMAND_ROUTER_INTERFACE
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.contexthook.Endpoint
import app.morphe.patches.youtube.misc.contexthook.addOSNameHook
import app.morphe.patches.youtube.misc.contexthook.clientContextHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.fix.padding.searchResultsListBottomPaddingFingerprint
import app.morphe.patches.youtube.misc.navigation.PivotBarDispatchTouchEventFingerprint
import app.morphe.patches.youtube.misc.navigation.SetEnumMapFingerprint
import app.morphe.patches.youtube.misc.navigation.addBottomBarContainerHook
import app.morphe.patches.youtube.misc.navigation.addBrowseResponseTabsHook
import app.morphe.patches.youtube.misc.navigation.hookNavigationButtonCreated
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_07_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_20_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_33_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.toolbar.hookToolBar
import app.morphe.patches.youtube.misc.toolbar.toolBarHookPatch
import app.morphe.patches.youtube.shared.ActionBarSearchResultsFingerprint
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.ToolBarButtonFingerprint
import app.morphe.util.ResourceGroup
import app.morphe.util.containsLiteralInstruction
import app.morphe.util.copyResources
import app.morphe.util.fiveRegisters
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.insertLiteralOverride
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.util.MethodUtil

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/NavigationBarPatch;"

private const val EXTENSION_SETTING_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/NavigationBarPatch$SettingsController;"

private const val TOOLBAR_BUTTON_PROVIDER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/NavigationBarPatch$ToolbarButtonProvider;"

private const val PIVOT_BAR_ACCESS_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/NavigationBarPatch$PivotBarAccess;"

private const val BOTTOM_UI_HEIGHTS_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/NavigationBarPatch$BottomUiHeightsAccess;"

private const val EXTENSION_SUBSCRIPTIONS_CLASS =
    "Lapp/morphe/extension/youtube/patches/ClassicSubscriptionsLayoutPatch;"

private const val EXTENSION_PIVOT_BAR_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/ClassicSubscriptionsLayoutPatch$PivotBarItemInterface;"

private val hideSearchAppShortcutOption = booleanOption(
    key = "hideSearchAppShortcut",
    default = false,
    title = "Hide Search app shortcut",
    description = "Permanently hides the shortcut to open Search when long pressing the app icon in your launcher."
)

private val hideSubscriptionsAppShortcutOption = booleanOption(
    key = "hideSubscriptionsAppShortcut",
    default = false,
    title = "Hide Subscriptions app shortcut",
    description = "Permanently hides the shortcut to open Subscriptions when long pressing the app icon in your launcher."
)

private val navigationBarResourcePatch = patch {
    execute {
        copyResources(
            "navigationbar",
            ResourceGroup(
                "drawable",
                "morphe_watch_later_selected.xml",
                "morphe_downloads_selected.xml",
                "morphe_history_selected.xml",
                "morphe_outline_video_library_24.xml",
                "morphe_fill_video_library_24.xml"
            )
        )

        val hideSearchAppShortcut by hideSearchAppShortcutOption
        val hideSubscriptionsAppShortcut by hideSubscriptionsAppShortcutOption

        // Verify the file has the expected nodes, even if the patch options are off.
        resourceXml("res/xml/main_shortcuts.xml").use { shortcuts ->
            mapOf(
                "search-shortcut" to hideSearchAppShortcut,
                "subscriptions-shortcut" to hideSubscriptionsAppShortcut
            ).forEach { (shortcutId, hide) ->
                val shortcut = shortcuts.elementByAttribute("android:shortcutId", shortcutId)

                if (hide == true) {
                    shortcut.remove()
                }
            }
        }
    }
}

/**
 * Replaces an extension placeholder method, that takes the bytes of a navigation bar item proto,
 * with code that creates the navigation bar item with the factory of the app.
 * The constructor of the item also uses the decoded endpoint and tab identity of the proto,
 * so the whole factory is used instead of copying the constructor arguments of another item.
 */
internal fun implementPivotBarItemBuilder(placeholder: Fingerprint) {
    val factory = PivotBarRendererFingerprint.method
    val pivotBarItemType = factory.parameterTypes.single().toString()
    val placeholderMethod = placeholder.method

    placeholder.classDef.apply {
        methods.remove(placeholderMethod)
        addMethod(
            name = placeholderMethod.name,
            accessFlags = AccessFlags.getAccessFlagsForMethod(placeholderMethod.accessFlags).toList(),
            returnType = "Ljava/lang/Object;",
            parameters = listOf("[B"),
            smali = """
                # The endpoints are extensions, which are lost if parsed without the registry.
                sget-object v0, $pivotBarItemType->a:$pivotBarItemType
                invoke-static { }, Lcom/google/protobuf/ExtensionRegistryLite;->getGeneratedRegistry()Lcom/google/protobuf/ExtensionRegistryLite;
                move-result-object v1
                invoke-static { v0, p0, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                move-result-object v0
                check-cast v0, $pivotBarItemType
                invoke-static { v0 }, $factory
                move-result-object v0
                const/4 v1, 0x0
                invoke-virtual { v0, v1 }, ${factory.returnType}->orElse(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v0
                return-object v0
            """
        )
    }
}

/**
 * The feature flags of the translucent navigation bar. The navigation bar covering the system navigation
 * buttons and the feed laid out behind it are only right with the window drawn behind the system
 * navigation buttons, which comes from the edge to edge feature flag. The Hide status bar patch can turn
 * that flag off, so the flags are overridden also without the Navigation bar patch, to keep them off then.
 */
internal val translucentNavigationBarFeatureFlagsPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        TranslucentNavigationBarFeatureFlagsFingerprint.matchAll().forEach { match ->
            match.method.apply {
                TRANSLUCENT_NAVIGATION_BAR_FEATURE_FLAGS.forEach { flag ->
                    if (containsLiteralInstruction(flag)) {
                        val override = when (flag) {
                            NAVIGATION_BAR_COVERS_SYSTEM_BUTTONS_FLAG -> "useTranslucentNavigationBar"
                            FEED_BEHIND_NAVIGATION_BAR_FLAG -> "useFeedBehindNavigationBar"
                            TRANSLUCENT_NAVIGATION_BAR_STYLE_FLAG -> "useTranslucentNavigationBarStyle"
                            else -> "useTranslucentNavigationBarBackground"
                        }
                        // Overrides every read of the flag in the method.
                        insertLiteralOverride(flag, "$EXTENSION_CLASS->$override(Z)Z")
                    }
                }
            }
        }
    }
}

/**
 * The glass settings of the navigation bar, which other patches can add to.
 */
internal val navigationBarGlassPreferences = mutableSetOf<BasePreference>()

val navigationBarPatch = patch(
    name = "Navigation bar",
    description = "Adds options to hide and change the bottom navigation bar (such as the Shorts button) "
            + "and the upper navigation toolbar."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        navigationBarHookPatch,
        versionCheckPatch,
        clientContextHookPatch,
        toolBarHookPatch,
        elementProtoParserHookPatch,
        fixProtoLibraryPatch,
        navigationBarResourcePatch,
        translucentNavigationBarFeatureFlagsPatch,
        commandRouterHookPatch,
        authHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    hideSearchAppShortcutOption()
    hideSubscriptionsAppShortcutOption()

    execute {
        val buttonPreferences = setOf(
            SwitchPreference("morphe_hide_home_button"),
            SwitchPreference("morphe_hide_shorts_button"),
            SwitchPreference("morphe_hide_create_button"),
            SwitchPreference("morphe_hide_subscriptions_button"),
            SwitchPreference("morphe_hide_notifications_button"),
            SwitchPreference("morphe_hide_you_button"),
            SwitchPreference("morphe_move_you_button_to_toolbar", summary = true),
            ListPreference("morphe_you_tab_icon"),
            SwitchPreference("morphe_show_search_button"),
            SwitchPreference("morphe_show_watch_later_button"),
            SwitchPreference("morphe_show_downloads_button"),
            SwitchPreference("morphe_show_history_button"),
            settingsButtonPreference("morphe_settings_button"),
            SwitchPreference("morphe_you_button_account_switcher", summary = true),
            NonInteractivePreference(
                "morphe_navigation_buttons_order",
                tag = "app.morphe.extension.youtube.settings.preference.NavigationButtonsOrderPreference",
                selectable = true
            ),
            SwitchPreference("morphe_swap_create_with_notifications_button", summary = true)
        )

        val appearancePreferences = mutableSetOf<BasePreference>(
            SwitchPreference("morphe_hide_navigation_bar"),
            SwitchPreference("morphe_narrow_navigation_buttons", summary = true),
            SwitchPreference("morphe_hide_navigation_button_labels")
        )
        if (is_21_35_or_greater) {
            appearancePreferences += SwitchPreference("morphe_disable_toolbar_navigation_tabs", summary = true)
        }
        appearancePreferences += listOf(
            SwitchPreference("morphe_hide_navigation_new_content_dot"),
            SwitchPreference("morphe_navigation_bar_animations", summary = true),
            ListPreference("morphe_navigation_bar_style")
        )
        if (is_20_31_or_greater) {
            appearancePreferences += SwitchPreference("morphe_disable_auto_hide_navigation_bar", summary = true)
        }

        navigationBarGlassPreferences.clear()
        navigationBarGlassPreferences += setOf(
            SwitchPreference("morphe_navigation_bar_glass", summary = true),
            seekBarPreference("morphe_navigation_bar_glass_opacity", titleKey = "morphe_glass_opacity_title"),
            SwitchPreference("morphe_navigation_bar_glass_round", summary = true),
            SwitchPreference("morphe_navigation_bar_glass_edge", summary = true),
            SwitchPreference("morphe_navigation_bar_glass_edge_match_player", summary = true),
            seekBarPreference("morphe_navigation_bar_glass_bottom_margin"),
            // Height, width and button spacing, with a preview.
            NonInteractivePreference(
                key = "morphe_navigation_bar_glass_height",
                titleKey = "morphe_navigation_bar_glass_size_title",
                summaryKey = "morphe_navigation_bar_glass_size_summary",
                tag = "app.morphe.extension.youtube.settings.preference.YouTubeGlassNavigationBarPreference",
                selectable = true
            )
        )

        PreferenceScreen.NAVIGATION.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_navigation_bar_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    PreferenceCategory(
                        key = "morphe_navigation_bar_buttons_category",
                        titleKey = "morphe_buttons_category_title",
                        sorting = Sorting.UNSORTED,
                        preferences = buttonPreferences
                    ),
                    PreferenceCategory(
                        key = "morphe_navigation_bar_appearance_category",
                        titleKey = "morphe_appearance_title",
                        sorting = Sorting.UNSORTED,
                        preferences = appearancePreferences
                    ),
                    PreferenceCategory(
                        key = "morphe_navigation_bar_glass_category",
                        titleKey = "morphe_glass_category_title",
                        sorting = Sorting.UNSORTED,
                        preferences = navigationBarGlassPreferences
                    )
                )
            )
        )

        // Swap create with notifications button.
        addOSNameHook(
            Endpoint.GUIDE,
            "$EXTENSION_CLASS->swapCreateWithNotificationButton(Ljava/lang/String;)Ljava/lang/String;"
        )
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // Hide navigation button labels.
        CreatePivotBarFingerprint.let {
            it.method.apply {
                val setTextIndex = it.instructionMatches.first().index
                val targetRegister = getInstruction<FiveRegisterInstruction>(setTextIndex).registerC

                addInstruction(
                    setTextIndex,
                    "invoke-static { v$targetRegister }, " +
                            "$EXTENSION_CLASS->hideNavigationButtonLabels(Landroid/widget/TextView;)V"
                )
            }
        }

        // Hook navigation button created, in order to hide them.
        hookNavigationButtonCreated(EXTENSION_CLASS)

        // Select the added Downloads button instead of 'You' for the page it opens.
        PagePivotIdentifierFingerprint.let {
            it.method.apply {
                val getEndpointMethod = it.instructionMatches.first().methodReference
                val pivotIndex = it.instructionMatches.last().index
                val pivotRegister = getInstruction<OneRegisterInstruction>(pivotIndex).registerA

                addInstructions(
                    pivotIndex + 1,
                    """
                        invoke-virtual { p1 }, $getEndpointMethod
                        move-result-object t0
                        invoke-static { v$pivotRegister, t0 }, $EXTENSION_CLASS->getDownloadsPivotIdentifier(Ljava/lang/String;Lcom/google/protobuf/MessageLite;)Ljava/lang/String;
                        move-result-object v$pivotRegister
                    """
                )
            }
        }

        // The app has no selected icon for some icons that the added buttons use.
        val watchLaterIcon = WatchLaterIconEnumFingerprint.instructionMatches.last().getFieldAccessed()
        val downloadsIcon = DownloadsIconEnumFingerprint.instructionMatches.last().getFieldAccessed()
        val historyIcon = HistoryIconEnumFingerprint.instructionMatches.last().getFieldAccessed()
        SetEnumMapFingerprint.let {
            // The navigation bar hook patch adds the notification icon fix to the same method.
            it.clearMatch()

            it.method.apply {
                val putIndex = it.instructionMatches.last().index
                val mapRegister = getInstruction<FiveRegisterInstruction>(putIndex).registerC
                val insertIndex = putIndex + 1

                addInstructions(
                    insertIndex,
                    """
                        sget-object t0, $watchLaterIcon
                        sget-object t1, $downloadsIcon
                        sget-object t2, $historyIcon
                        invoke-static { v$mapRegister, t0, t1, t2 }, $EXTENSION_CLASS->setSelectedNavigationIcons(Ljava/util/EnumMap;Ljava/lang/Enum;Ljava/lang/Enum;Ljava/lang/Enum;)V
                    """
                )
            }
        }

        // Hide navigation bar
        addBottomBarContainerHook("$EXTENSION_CLASS->hideNavigationBar(Landroid/view/View;)V")

        // region Translucent navigation bar

        // Turning on the feature flags of the translucent navigation bar (translucentNavigationBarFeatureFlagsPatch),
        // and the fixes for what they break. Every fix checks that the flags are turned on by this patch,
        // so the fixes do nothing if the flags are left to the account, as with the default navigation bar style.

        // The blurred background of the translucent navigation bar is drawn only if the canvas is
        // hardware accelerated. The transparent and opaque styles always leave it out. On Android 12
        // and 13 the view behind the bar is drawn into the blur without the player surface, which
        // crashes the app while the player moves.
        NavigationBarBlurDrawFingerprint.let {
            // Depending on the account, 21.45+ keeps the recorded blur until the size of the view behind the bar or
            // the place of the bar in the layout changes. The extension also records it again when the bar slides
            // on scroll, or on Android 12 and 13 when the views copied into it change.
            if (is_21_45_or_greater) {
                val recordedField = navigationBarBlurRecordedSetFingerprint(it.originalClassDef)
                    .instructionMatches.last().fieldReference.name

                navigationBarBlurRecordedGetFingerprint(it.originalClassDef, recordedField).let { recorded ->
                    recorded.method.apply {
                        val index = recorded.instructionMatches.first().index
                        val instruction = getInstruction<TwoRegisterInstruction>(index)

                        addInstructions(
                            index + 1,
                            """
                                invoke-static { v${instruction.registerB}, v${instruction.registerA} }, $EXTENSION_CLASS->useRecordedNavigationBarBlur(Landroid/graphics/drawable/Drawable;Z)Z
                                move-result v${instruction.registerA}
                            """
                        )
                    }
                }
            }

            navigationBarBlurSourceDrawFingerprint(it.originalClassDef).matchAllMethodIndicesForEach { index ->
                val instruction = getInstruction(index)
                val (viewRegister, canvasRegister) = instruction.registersUsed
                val invoke = if (instruction.opcode == Opcode.INVOKE_VIRTUAL_RANGE) {
                    "invoke-static/range { v$viewRegister .. v$canvasRegister }"
                } else {
                    "invoke-static { v$viewRegister, v$canvasRegister }"
                }

                replaceInstruction(
                    index,
                    "$invoke, $EXTENSION_CLASS->drawNavigationBarBlurSource(Landroid/view/View;Landroid/graphics/Canvas;)V"
                )
            }

            it.method.apply {
                val index = it.instructionMatches[1].index
                val hardwareAcceleratedRegister = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$hardwareAcceleratedRegister }, $EXTENSION_CLASS->useNavigationBarBlur(Z)Z
                        move-result v$hardwareAcceleratedRegister
                    """
                )
            }
        }

        val navigationBarBottomPaddingMatches = NavigationBarBottomPaddingFingerprint.matchAll()

        // The room for the system navigation buttons is stored in a field of the bar, which the
        // method called right after adds to its height. The extension moves that room below
        // the slim status bar while it is shown, so the bar is given a method that sets it.
        navigationBarBottomPaddingMatches.first().instructionMatches.let { matches ->
            val roomField = matches[0].fieldReference
            val updateHeightMethod = matches[1].getMethodCalled()

            mutableClassDefBy(PIVOT_BAR_CLASS).apply {
                addPatchInterface(
                    PIVOT_BAR_ACCESS_INTERFACE,
                    "patch_setSystemButtonsRoom",
                    """
                        iput p1, p0, $roomField
                        invoke-virtual { p0 }, $updateHeightMethod
                        return-void
                    """
                )
                addPatchInterface(
                    PIVOT_BAR_ACCESS_INTERFACE,
                    "patch_getSystemButtonsRoom",
                    roomField
                )

                // The glass style keeps some room below the buttons, so the capsule floats above
                // the bottom of the screen. The padding of the bar is reset from several places,
                // so the room is kept wherever the padding is set.
                // The room is added to the height when the bar is measured, also while the app
                // animates the height of the bar to hide it.
                addMethod(
                    name = "onMeasure",
                    accessFlags = listOf(AccessFlags.PROTECTED),
                    parameters = listOf("I", "I"),
                    smali = """
                        invoke-static { p0, p2 }, $EXTENSION_CLASS->getNavigationBarHeightMeasureSpec(Landroid/view/View;I)I
                        move-result p2
                        invoke-super { p0, p1, p2 }, $superclass->onMeasure(II)V
                        return-void
                    """
                )

                // The app moves the bar out of the screen by the height it gives the bar, while the
                // player is dragged and when the bar is hidden on scroll, so the room added to the
                // height would stay on screen. The bar is moved down by that room as well.
                addMethod(
                    name = "setTranslationY",
                    parameters = listOf("F"),
                    smali = """
                        invoke-static { p0, p1 }, $EXTENSION_CLASS->getNavigationBarTranslationY(Landroid/view/View;F)F
                        move-result p1
                        invoke-super { p0, p1 }, $superclass->setTranslationY(F)V
                        return-void
                    """
                )

                listOf("setPadding", "setPaddingRelative").forEach { name ->
                    addMethod(
                        name = name,
                        parameters = listOf("I", "I", "I", "I"),
                        smali = """
                            invoke-static { p0, p4 }, $EXTENSION_CLASS->getNavigationBarPadding(Landroid/view/View;I)I
                            move-result p4
                            invoke-super { p0, p1, p2, p3, p4 }, $superclass->$name(IIII)V
                            return-void
                        """
                    )
                }
            }
        }

        // The glass style draws the blurred background of the app inside the capsule. The tint
        // the app draws over the blur makes the capsule dark, so its alpha is lowered.
        NavigationBarBlurTintFingerprint.match(
            NavigationBarBlurTintCallFingerprint.instructionMatches[2].getMethodCalled()
        ).let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val paintRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstruction(
                    index + 1,
                    "invoke-static { v$paintRegister }, $EXTENSION_CLASS->setNavigationBarBlurTint(Landroid/graphics/Paint;)V"
                )
            }
        }

        // With the keyboard open, the bottom inset also holds the keyboard, so the bar covering
        // the system navigation buttons grows as tall as the keyboard and covers the page.
        // The padding is first stored in a field of the bar, and the same register is then passed
        // to setPadding. Some targets set it in two places.
        navigationBarBottomPaddingMatches.forEach { match ->
            match.method.apply {
                val fieldIndex = match.instructionMatches.first().index
                val fieldInstruction = getInstruction<TwoRegisterInstruction>(fieldIndex)
                val paddingRegister = fieldInstruction.registerA
                val navigationBarRegister = fieldInstruction.registerB

                addInstructionsAtControlFlowLabel(
                    fieldIndex,
                    """
                        invoke-static { v$navigationBarRegister, v$paddingRegister }, $EXTENSION_CLASS->getNavigationBarBottomPadding(Landroid/view/View;I)I
                        move-result v$paddingRegister
                    """
                )
            }
        }

        // With the bar covering the system navigation buttons, a flag adds the navigation bar height
        // below the bar fixed at the bottom of some pages, such as the reply bar of the comment
        // replies, so an empty band is left between them. The read is followed to its result,
        // as the method reuses the register of the flag for another flag right after.
        if (is_21_07_or_greater) {
            CommentReplyPaddingFeatureFlagFingerprint.matchAllMethodIndicesForEach { index ->
                val moveResultIndex = indexOfFirstInstructionOrThrow(index, Opcode.MOVE_RESULT)
                val register = getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

                addInstructions(
                    moveResultIndex + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->useFixedBottomBarRoom(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        // The live chat hides its scroll to bottom button by moving it below its container. With the bar covering
        // the system navigation buttons, the room for them is left below the container, so the hidden button
        // is still shown there. The container is set to cut the button off at its bounds.
        MoreCommentsIconFingerprint.apply {
            clearMatch()
            matchAll().forEach { match ->
                match.method.apply {
                    val index = match.instructionMatches.last().index
                    val buttonRegister = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstruction(
                        index + 1,
                        "invoke-static { v$buttonRegister }, $EXTENSION_CLASS->clipLiveChatScrollButton(Landroid/view/View;)V"
                    )
                }
            }
        }

        // The slim status bar ("No connection", "Back online") is laid out below the bar covering
        // the system navigation buttons, so the buttons cover it. The room for the buttons is moved
        // below it while it is shown.
        addBottomBarContainerHook("$EXTENSION_CLASS->watchSlimStatusBar(Landroid/view/View;)V")

        // When the search results page is laid out behind the navigation bar, its list is set to draw into
        // its padding, and the padding is set later, once the window insets are known. If the list
        // is refreshed in between, as when coming back from the Shorts player, it's set to clip to
        // its padding again, so the bottom padding is left as an empty band between the feed and
        // the navigation bar. The list is set to draw into its padding again with the padding.
        searchResultsListBottomPaddingFingerprint().apply {
            method.apply {
                val index = instructionMatches.last().index
                val listRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstructions(
                    index + 1,
                    """
                        invoke-static { }, $EXTENSION_CLASS->isTranslucentNavigationBarBackgroundForced()Z
                        move-result t0
                        if-eqz t0, :keep_clip_to_padding
                        const/4 t0, 0x0
                        invoke-virtual { v$listRegister, t0 }, Landroid/support/v7/widget/RecyclerView;->setClipToPadding(Z)V
                        :keep_clip_to_padding
                        nop
                    """
                )
            }
        }

        // https://github.com/MorpheApp/morphe-patches/issues/5911
        // On a page with two panes, such as the subscriptions on a tablet, the pane on the side is given
        // the room for the navigation bar as bottom padding, so its list ends above the bar, and the room
        // beside the bar is left empty. The room is given to the list instead, which draws into its padding,
        // as the feed beside it. The pane is given no bottom padding when it is moved above the feed,
        // so every padding of the pane set here is handed to the extension.
        if (is_21_30_or_greater) {
            SidePaneBottomPaddingFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(
                    methodCall(definingClass = "Landroid/widget/FrameLayout;", name = "setPadding")
                ).forEach { index ->
                    val instruction = getInstruction<FiveRegisterInstruction>(index)
                    val paneRegister = instruction.registerC
                    val bottomPaddingRegister = instruction.registerG

                    addInstructions(
                        index,
                        """
                            invoke-static { v$paneRegister, v$bottomPaddingRegister }, $EXTENSION_CLASS->getSidePaneBottomPadding(Landroid/view/View;I)I
                            move-result v$bottomPaddingRegister
                        """
                    )
                }
            }
        }

        // endregion

        // With the translucent navigation bar, the navigation bar makes room for the system
        // navigation buttons. If the navigation bar is hidden in the Shorts player, nothing makes
        // that room, so the Shorts player makes it itself. The first parameter is the layout
        // of the Shorts player fragment.
        ShortsPlayerViewCreatedFingerprint.method.apply {
            addInstruction(
                0,
                "invoke-static { p1 }, $EXTENSION_CLASS->setShortsPlayerBottomInset(Landroid/view/View;)V"
            )

            // The height of the navigation bar is passed to the object that reserves that room below
            // the Shorts player, right after the view. Other patches can change the height after
            // it's read, so the room is replaced where it's passed.
            // The index of the height parameter, or null if the method has no view and height parameters.
            fun MethodReference.heightParameterIndex(): Int? {
                val parameterTypes = parameterTypes.map { it.toString() }
                return parameterTypes.indices.firstOrNull { index ->
                    parameterTypes[index] == "Landroid/view/View;" && parameterTypes.getOrNull(index + 1) == "I"
                }?.plus(1)
            }

            val reserveRoomIndex = indexOfFirstInstructionOrThrow {
                opcode == Opcode.INVOKE_DIRECT_RANGE &&
                        getReference<MethodReference>()!!.heightParameterIndex() != null
            }
            val reserveRoomInstruction = getInstruction<RegisterRangeInstruction>(reserveRoomIndex)
            val heightParameterIndex = reserveRoomInstruction.getReference<MethodReference>()!!
                .heightParameterIndex()!!
            // The first register is the instance.
            val heightRegister = reserveRoomInstruction.startRegister + 1 + heightParameterIndex

            addInstructions(
                reserveRoomIndex,
                """
                    invoke-static { v$heightRegister }, $EXTENSION_CLASS->getShortsPlayerBottomRoom(I)I
                    move-result v$heightRegister
                """
            )
        }

        // With the opaque style, paint over the translucent status bar and navigation bar, instead
        // of turning off the feature flags that drive them. Those flags also switch the app out of
        // edge to edge, which moves the whole window layout and breaks everything measuring against it.
        addBottomBarContainerHook("$EXTENSION_CLASS->setNavigationBarOpaque(Landroid/view/View;)V")

        // The glass style draws the navigation bar as a floating translucent capsule,
        // as the background of the navigation bar, without changing its height or layout.
        addBottomBarContainerHook("$EXTENSION_CLASS->setNavigationBarGlass(Landroid/view/View;)V")

        // The translucent theme hands the window a transparent color for the system navigation
        // buttons, so an opaque one is swapped in there instead of turning off the feature flag.
        SystemNavigationBarColorFingerprint.let {
            it.method.apply {
                val colorIndex = it.instructionMatches[1].index
                val colorRegister = getInstruction<OneRegisterInstruction>(colorIndex).registerA

                addInstructions(
                    colorIndex + 1,
                    """
                        invoke-static { v$colorRegister }, $EXTENSION_CLASS->getSystemNavigationBarColor(I)I
                        move-result v$colorRegister
                    """
                )
            }
        }

        AnimatedNavigationTabsFeatureFlagFingerprint.matchAll().forEach {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$EXTENSION_CLASS->useAnimatedNavigationButtons(Z)Z"
            )
        }

        arrayOf(
            PivotBarChangedFingerprint,
            PivotBarStyleFingerprint
        ).forEach { fingerprint ->
            fingerprint.let {
                it.method.apply {
                    val targetIndex = it.instructionMatches[1].index
                    val register = getInstruction<OneRegisterInstruction>(targetIndex).registerA

                    addInstructions(
                        targetIndex + 1,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->enableNarrowNavigationButton(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        if (is_20_31_or_greater) {
            AutoHideNavigationBarOnFeedScrollingFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.last().index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index + 1,
                        """
                            invoke-static { }, $EXTENSION_CLASS->getFeedScrollNavigationBarBehavior()I
                            move-result v$register
                        """
                    )

                    if (!is_21_20_or_greater) {
                        insertLiteralOverride(
                            45677535L,
                            "$EXTENSION_CLASS->useAutoHideNavigationBarFlag(Z)Z"
                        )
                    }
                }
            }

            // The app hides the navigation bar while scrolling only on the pages the server sets, and how
            // it hides the bar depends on the account, so the app never hides it and the extension hides it
            // for every page and account instead. The parameters are the list and the distance scrolled.
            ListScrolledFingerprint.method.addInstruction(
                0,
                "invoke-static { p0, p2 }, $EXTENSION_CLASS->onListScrolled(Landroid/view/View;I)V"
            )

            // The app places the miniplayer and other views above the height it keeps for the navigation bar,
            // which it sets to none only when it hides the bar itself. The extension sets the height again
            // when it hides or shows the bar, and the height is none while the bar is hidden on scroll.
            SetBottomUiHeightFingerprint.let {
                it.method.addInstructions(
                    0,
                    """
                        invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->getBottomUiHeight(${BOTTOM_UI_HEIGHTS_INTERFACE}Ljava/lang/Enum;I)I
                        move-result p2
                    """
                )
                it.classDef.addPatchInterface(BOTTOM_UI_HEIGHTS_INTERFACE, "patch_setBottomUiHeight", it.method)
            }

            // The AI search results hide the navigation bar through the controllers whatever the page sets.
            // If the page is closed while they hide the bar, they also ignore the call to show it again,
            // and the bar stays hidden in all pages, whatever is scrolled.
            // The controllers are not called, and the header of the page still follows the scroll.
            if (is_21_33_or_greater) {
                SearchResultsAutoHideNavigationBarFingerprint.let {
                    it.method.apply {
                        val flagResult = it.instructionMatches[6]
                        addInstruction(
                            flagResult.index + 1,
                            "const/4 v${flagResult.getInstruction<OneRegisterInstruction>().registerA}, 0x0"
                        )

                        val nullCheck = it.instructionMatches[2]
                        addInstruction(
                            nullCheck.index,
                            "const/4 v${nullCheck.getInstruction<OneRegisterInstruction>().registerA}, 0x0"
                        )
                    }
                }
            }

            // Dismissing the miniplayer moves the navigation bar out of the screen, and the app does not always
            // move it back, as it believes the bar did not move. Then the bar stays out of the screen in all pages.
            if (is_21_23_or_greater) {
                AutoHideNavigationBarOnDismissMiniplayerFingerprint.matchAll().forEach { match ->
                    match.method.returnEarly()
                }
            }
        }

        //
        // Clear search when opened
        //

        // Applies to the search page opened from any button, not only the navigation bar,
        // so it is not in the navigation bar screen.
        PreferenceScreen.NAVIGATION.addPreferences(
            SwitchPreference("morphe_clear_search_on_open", summary = true)
        )

        SearchFragmentOnCreateFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getOpenedSearchQuery(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$register
                    """
                )
            }
        }

        //
        // Navigation search and settings button
        //
        ActionBarSearchResultsFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->" +
                            "searchQueryViewLoaded(Landroid/widget/TextView;)V"
                )
            }
        }

        // Create the Search, Settings and Watch later buttons from the home button,
        // also from the home button without a label.
        // Both fingerprints match the same method, which other patches can change before.
        PivotBarRendererFingerprint.clearMatch()
        PivotBarIconOnlyRendererFingerprint.clearMatch()
        mapOf(
            PivotBarRendererFingerprint.instructionMatches[3] to "createPivotBarItems",
            PivotBarIconOnlyRendererFingerprint.instructionMatches.last() to "createIconOnlyPivotBarItems"
        ).entries.sortedByDescending { it.key.index }.forEach { (constructorMatch, extensionMethod) ->
            // The buttons are made right after the constructor of the button, as the return of the
            // button without a label is shared with other kinds of buttons.
            PivotBarRendererFingerprint.method.apply {
                val pivotBarRendererConstructorIndex = constructorMatch.index
                val pivotBarRendererConstructorReference = getInstruction<ReferenceInstruction>(pivotBarRendererConstructorIndex).reference as MethodReference
                val pivotBarRendererConstructorStartRegister = getInstruction<RegisterRangeInstruction>(pivotBarRendererConstructorIndex).startRegister
                val messageLiteIndex = pivotBarRendererConstructorReference.parameterTypes.indexOfFirst { parameterType -> parameterType == "Lcom/google/protobuf/MessageLite;" }
                val messageLiteRegister = pivotBarRendererConstructorStartRegister + messageLiteIndex + 1

                addInstruction(
                    pivotBarRendererConstructorIndex + 1,
                    "invoke-static { v$messageLiteRegister }, " +
                            "$EXTENSION_CLASS->$extensionMethod(Lcom/google/protobuf/MessageLite;)V"
                )
            }
        }

        implementPivotBarItemBuilder(PivotBarItemBuilderFingerprint)

        // The navigation bar handles the touches of its buttons itself, so the long press
        // of the Settings and 'You' buttons is found from the touches of the navigation bar.
        // The touch that ends a long press is replaced, so the button is not tapped.
        // This runs before the touch hook of the navigation bar hook patch, so it is not seen as a tap either.
        // A touch the extension handles itself, such as the search button of the liquid glass navigation bar,
        // is not passed on.
        PivotBarDispatchTouchEventFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->navigationBarTouched(Landroid/view/View;Landroid/view/MotionEvent;)Landroid/view/MotionEvent;
                move-result-object p1
                if-nez p1, :touch
                const/4 t0, 0x1
                return t0
                :touch
                nop
            """
        )

        // Allow the extension to read the proto of navigation bar items,
        // used for the navigation buttons order and the classic Subscriptions button.
        PivotBarRendererFingerprint.classDef.apply {
            val messageLiteField = fields.first { field ->
                field.type == "Lcom/google/protobuf/MessageLite;"
            }
            // The field can also be PivotBarIconOnlyItemRenderer or other renderers.
            mapOf(
                "patch_getPivotBarItemRenderer" to PivotBarRendererFingerprint.instructionMatches[2],
                "patch_getPivotBarIconOnlyItemRenderer" to PivotBarIconOnlyRendererFingerprint.instructionMatches[3]
            ).forEach { (methodName, checkCastMatch) ->
                val rendererType = checkCastMatch.instruction.getReference<TypeReference>()!!.type

                addPatchInterface(
                    EXTENSION_PIVOT_BAR_ITEM_INTERFACE,
                    methodName,
                    """
                        iget-object v0, p0, $messageLiteField
                        instance-of v1, v0, $rendererType
                        if-nez v1, :return
                        const/4 v0, 0x0
                        :return
                        return-object v0
                    """
                )
            }
        }

        //
        // Disable the A/B layout with Subscriptions as a tab of Home.
        //

        if (is_21_35_or_greater) {
            // Show only the selected tab of the Home and Subscriptions feeds.
            // The tab protos are filtered instead of the browse response,
            // because the response would lose the proto extensions if it's parsed again.
            addBrowseResponseTabsHook(
                "$EXTENSION_SUBSCRIPTIONS_CLASS->filterBrowseTabs(Ljava/util/List;)Ljava/util/List;"
            )

            OfflineNavigationBarSubscriptionsFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_SUBSCRIPTIONS_CLASS->hideOfflineSubscriptionsButton(Z)Z"
                )
            }
        }

        //
        // Disable the A/B layout with navigation buttons without labels.
        //

        // Inserted at the start of the method after the other hooks of the method,
        // so the instruction indexes of their matches are still valid.
        PivotBarRendererFingerprint.method.apply {
            val pivotBarItemType = parameterTypes.first().toString()

            addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_SUBSCRIPTIONS_CLASS->convertIconOnlyPivotBarItem(Lcom/google/protobuf/MessageLite;)[B
                    move-result-object v0
                    if-eqz v0, :not_icon_only

                    # The endpoints are extensions, which are lost if parsed without the registry.
                    sget-object v1, $pivotBarItemType->a:$pivotBarItemType
                    invoke-static { }, Lcom/google/protobuf/ExtensionRegistryLite;->getGeneratedRegistry()Lcom/google/protobuf/ExtensionRegistryLite;
                    move-result-object v2
                    invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                    move-result-object p0
                    check-cast p0, $pivotBarItemType
                    :not_icon_only
                    nop
                """
            )
        }

        //
        // Toolbar
        //

        val toolbarPreferences = mutableSetOf(
            SwitchPreference("morphe_hide_toolbar_cast_button", titleKey = "morphe_hide_cast_button_title"),
            SwitchPreference("morphe_hide_toolbar_chat_button"),
            SwitchPreference("morphe_hide_toolbar_companion_button"),
            SwitchPreference("morphe_hide_toolbar_create_button", titleKey = "morphe_hide_create_button_title"),
            SwitchPreference("morphe_hide_toolbar_microphone_button"),
            SwitchPreference("morphe_hide_toolbar_notification_button", titleKey = "morphe_hide_notifications_button_title"),
            SwitchPreference("morphe_hide_toolbar_search_button", titleKey = "morphe_hide_search_button_title"),
            settingsButtonPreference("morphe_toolbar_settings_button"),
            SwitchPreference("morphe_hide_toolbar_settings_button", summary = true),
            NonInteractivePreference(
                "morphe_toolbar_buttons_order",
                tag = "app.morphe.extension.youtube.settings.preference.NavigationButtonsOrderPreference",
                selectable = true
            )
        )

        PreferenceScreen.NAVIGATION.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_toolbar_screen",
                sorting = Sorting.UNSORTED,
                preferences = toolbarPreferences
            )
        )

        // Some pages have their own toolbar, such as the 'You' tab and the channel pages, which the swap
        // of the create button and the fix of its upload button do not change in the toolbar of the guide.
        // The toolbar buttons of all pages are created with their renderer.
        ToolBarButtonFingerprint.let {
            val instructions = it.method.instructions.toList()
            val setShowAsActionIndex = instructions.indexOfFirst { instruction ->
                instruction.getReference<MethodReference>()?.name == "setShowAsAction"
            }
            val rendererIndex = it.method.indexOfFirstInstructionOrThrow(setShowAsActionIndex, Opcode.IGET_OBJECT)
            val rendererField = instructions[rendererIndex].getReference<FieldReference>()!!
            val rendererType = rendererField.type

            it.method.apply {
                val menuItemRegister = getInstruction<FiveRegisterInstruction>(setShowAsActionIndex).registerC
                val menuItemRendererRegister = getInstruction<TwoRegisterInstruction>(rendererIndex).registerA

                addInstruction(
                    rendererIndex + 1,
                    "invoke-static { v$menuItemRegister, v$menuItemRendererRegister }, " +
                            "$EXTENSION_CLASS->hideToolbarSettingsButton(Landroid/view/MenuItem;Lcom/google/protobuf/MessageLite;)V"
                )
            }

            it.classDef.methods.first { method -> MethodUtil.isConstructor(method) }.apply {
                val rendererRegister = parameterTypes.indexOfFirst { type -> type.toString() == rendererType } + 1
                // The ids of the pages whose new content count the button shows, such as of the notifications.
                val countIdsRegister = rendererRegister + 1
                if (validate) {
                    check(parameterTypes[countIdsRegister - 1].toString() == "Ljava/util/List;") {
                        "Unknown parameters of the toolbar button"
                    }
                }
                addInstructions(
                    0,
                    """
                        invoke-static { p$rendererRegister }, $EXTENSION_CLASS->getToolbarButtonRenderer(Lcom/google/protobuf/MessageLite;)Lcom/google/protobuf/MessageLite;
                        move-result-object p$rendererRegister
                        check-cast p$rendererRegister, $rendererType
                        invoke-static/range { p$rendererRegister .. p$countIdsRegister }, $EXTENSION_CLASS->getToolbarButtonCountIds(Lcom/google/protobuf/MessageLite;Ljava/util/List;)Ljava/util/List;
                        move-result-object p$countIdsRegister
                    """
                )
            }

            // The order of the menu items sets the order of the buttons of every toolbar.
            // The method overwrites its only register p0, so a register is added and p0 keeps the button.
            ToolBarButtonOrderFingerprint.method.addFreeRegisters(1).first.apply {
                val returnIndex = indexOfFirstInstructionOrThrow(Opcode.RETURN)
                val orderRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA

                addInstructions(
                    returnIndex,
                    """
                        iget-object p0, p0, $rendererField
                        invoke-static { v$orderRegister, p0 }, $EXTENSION_CLASS->getToolbarButtonOrder(ILcom/google/protobuf/MessageLite;)I
                        move-result v$orderRegister
                    """
                )
            }
        }

        // The create buttons of the Android Automotive layout, which is used to swap the buttons.
        CommandRouterExecuteCommandFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->onCommand(${EXTENSION_COMMAND_ROUTER_INTERFACE}Lcom/google/protobuf/MessageLite;Ljava/util/Map;)Z
                move-result t0
                if-eqz t0, :run_command
                return-void
                :run_command
                nop
            """
        )

        hookToolBar("$EXTENSION_CLASS->hideChatButton")
        hookElement("$EXTENSION_CLASS->hideShortsChatButton")
        hookToolBar("$EXTENSION_CLASS->hideCreateButton")
        hookToolBar("$EXTENSION_CLASS->hideNotificationButton")
        hookToolBar("$EXTENSION_CLASS->hideSearchButton")

        //
        // Toolbar Cast button
        //
        ToolbarCastMenuItemInitializeFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val menuItemRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstruction(
                    index,
                    "invoke-static { v$menuItemRegister }, $EXTENSION_CLASS->hideToolbarCastButton(Landroid/view/MenuItem;)V"
                )
            }
        }

        ToolbarCastMenuItemVisibilityFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val setVisibleInstruction = getInstruction<FiveRegisterInstruction>(index)
                val menuItemRegister = setVisibleInstruction.registerC
                val visibilityRegister = setVisibleInstruction.registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$menuItemRegister, v$visibilityRegister }, $EXTENSION_CLASS->hideToolbarCastButton(Landroid/view/MenuItem;Z)Z
                        move-result v$visibilityRegister
                    """
                )
            }
        }

        // The cast companion features hide the toolbar Cast button or replace it with a button
        // that opens the companion of the watch page. They are turned off to show the Cast button.
        val castCompanionOverride = "$EXTENSION_CLASS->useCastCompanion(Z)Z"

        if (is_21_30_or_greater) {
            // The app hides the toolbar Cast button unless the cast icon awareness allows it.
            // Only the Cast button is changed, so the Companion button is shown as the app shows it.
            // Both flags are read in the same method, so the reads are found by their flag
            // and not by the index of the match, which the other override moves.
            mapOf(
                ToolbarCastButtonAwarenessFeatureFlagFingerprint to 45759129L,
                ToolbarCastButtonAwarenessAlternateFeatureFlagFingerprint to 45758238L
            ).forEach { (fingerprint, flag) ->
                fingerprint.method.insertLiteralOverride(flag, castCompanionOverride)
            }

            // The Cast button uses the media route button, and not the entry point button that shows the companion icon.
            // The flag is read elsewhere for the Cast button of the player, which is left as it is.
            ToolbarCastButtonViewFingerprint.method.insertLiteralOverride(45690090L, castCompanionOverride)

            // The code that connects the toolbar Cast button to the cast devices reads the flag again,
            // to know the type of its view, so the media route button is not used as the entry point button.
            ToolbarCastButtonConnectionFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(45690090L, castCompanionOverride)
            }

            // The media route button opens the cast devices, and not the companion.
            MdxMediaRouteButtonPerformClickFingerprint.method.insertLiteralOverride(45673420L, castCompanionOverride)
            if (is_21_45_or_greater) {
                MdxMediaRouteButtonPerformClickFingerprint.method.insertLiteralOverride(45823676L, castCompanionOverride)
            }
        }

        if (is_21_45_or_greater) {
            // The app adds either the Cast button or the Companion button to the toolbar.
            // The Cast button is always added, and the Companion button is added next to it
            // if the app chose it, see addToolbarCompanionButton().
            val companionButtonClass = ToolbarCompanionButtonFingerprint.classDef
            val castButtonSelection = ToolbarCastButtonSelectionFingerprint.match()

            // The extension gets the Cast button from its provider.
            val getButtonMethod = castButtonSelection.instructionMatches.last().getMethodCalled()
            mutableClassDefBy(getButtonMethod.definingClass).addPatchInterface(
                TOOLBAR_BUTTON_PROVIDER_INTERFACE,
                "patch_getButton",
                getButtonMethod
            )

            // The method returns the button in the register of its first parameter,
            // so the parameters are cloned to keep the provider of the Cast button in p0.
            castButtonSelection.method.cloneParameters().apply {
                instructions.withIndex()
                    .filter { (_, instruction) -> instruction.opcode == Opcode.RETURN_OBJECT }
                    .map { (index, _) -> index }
                    .sortedDescending()
                    .forEach { returnIndex ->
                        val buttonRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA

                        addInstructionsAtControlFlowLabel(
                            returnIndex,
                            """
                                instance-of t0, v$buttonRegister, ${companionButtonClass.type}
                                if-eqz t0, :cast_button
                                # The provider of the Cast button is the first parameter.
                                invoke-static { p0, v$buttonRegister }, $EXTENSION_CLASS->getToolbarCastButton(${TOOLBAR_BUTTON_PROVIDER_INTERFACE}Ljava/lang/Object;)Ljava/lang/Object;
                                move-result-object v$buttonRegister
                                check-cast v$buttonRegister, $returnType
                                :cast_button
                                nop
                            """
                        )
                    }
            }

            // Both buttons have the id of the Cast button, and the toolbar keeps its buttons by their id.
            ToolbarCompanionButtonIdFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->getToolbarCompanionButtonId()I
                    move-result v0
                    return v0
                """
            )

            ToolbarMenuCreateFingerprint.method.addInstruction(
                0,
                "invoke-static { p3 }, $EXTENSION_CLASS->addToolbarCompanionButton(Landroid/util/SparseArray;)V"
            )
        }

        // The toolbar Cast button is always shown. The controller of the cast devices hides and disables
        // its view while casting is not available, which after a cold start can be until the app is opened again.
        MediaRouteButtonSetVisibilityFingerprint.let {
            it.method.addInstructions(
                0,
                """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->getToolbarCastButtonVisibility(Landroid/view/View;I)I
                    move-result p1
                """
            )

            it.classDef.apply {
                // The button does not override setEnabled, so it is added.
                if (methods.any { method -> method.name == "setEnabled" }) {
                    throw PatchException("MediaRouteButton already overrides setEnabled")
                }
                addMethod(
                    name = "setEnabled",
                    parameters = listOf("Z"),
                    smali = """
                        invoke-static { p0, p1 }, $EXTENSION_CLASS->getToolbarCastButtonEnabled(Landroid/view/View;Z)Z
                        move-result p1
                        invoke-super { p0, p1 }, $superclass->setEnabled(Z)V
                        return-void
                    """
                )
            }
        }

        //
        // Hide old search button
        //
        // Old search button appears in the Library tab when the app is first installed,
        // or when 'Disable layout update' is enabled
        // This button cannot be hidden with [toolBarHookPatch]
        OldSearchButtonVisibilityFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index

                replaceInstruction(
                    index,
                    "invoke-static { ${fiveRegisters(index)} }, " +
                            "$EXTENSION_CLASS->hideOldSearchButton(Landroid/view/MenuItem;I)V"
                )
            }
        }

        // Hide microphone button in the search bar while typing.
        SearchButtonsVisibilityFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[2].index

                replaceInstruction(
                    index,
                    "invoke-static { ${fiveRegisters(index)} }, " +
                            "$EXTENSION_CLASS->hideMicrophoneButton(Landroid/view/View;I)V"
                )
            }
        }

        // Hide microphone button in the search bar in search results.
        SearchResultButtonVisibilityFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->" +
                            "hideMicrophoneButton(Landroid/view/View;)V"
                )
            }
        }

        //
        // Show settings button
        //
        hookToolBar("$EXTENSION_CLASS->setToolbarSettingsOnClickListener")

        SettingIntentFingerprint.let {
            it.classDef.apply {
                // Add interface and helper method to allow extension code to open YouTube settings.
                // 21.25+ has an ignored MenuItem parameter.
                val parameters = when (it.method.parameters.size) {
                    0 -> ""
                    1 -> ", v0"
                    else -> throw PatchException("Unpexpected number of parameters")
                }
                addPatchInterface(
                    EXTENSION_SETTING_INTERFACE,
                    "patch_openYouTubeSettings",
                    """
                        const/4 v0, 0x0
                        invoke-virtual { p0 $parameters }, ${it.method}
                        return-void
                    """
                )

                methods.first { method ->
                    MethodUtil.isConstructor(method)
                }.apply {
                    val index = implementation!!.instructions.lastIndex

                    addInstruction(
                        index,
                        "invoke-static { p0 }, $EXTENSION_CLASS->setSettingsController($EXTENSION_SETTING_INTERFACE)V"
                    )
                }
            }
        }

        var topbarButtonRendererClass: String? = null

        TopBarRendererPrimaryFilterFingerprint.let {
            it.method.apply {
                val originalButtonRendererIndex = it.instructionMatches[2].index
                topbarButtonRendererClass = getInstruction<ReferenceInstruction>(originalButtonRendererIndex).reference.toString()

                val onClickListenerIndex = it.instructionMatches[3].index
                val onClickListenerRegister = getInstruction<FiveRegisterInstruction>(onClickListenerIndex).registerC
                val copiedButtonRendererIndex = it.instructionMatches[4].index
                val copiedButtonRendererRegister = getInstruction<OneRegisterInstruction>(copiedButtonRendererIndex).registerA

                addInstruction(
                    copiedButtonRendererIndex + 1,
                    "invoke-static { v$copiedButtonRendererRegister, v$onClickListenerRegister }, " +
                            $$"$$EXTENSION_CLASS->setSearchBarOnClickListener(Lcom/google/protobuf/MessageLite;Landroid/view/View$OnClickListener;)V"
                )
            }
        }

        //
        // Toolbar create button upload
        //

        // The commands of the toolbar buttons are extensions, which are parsed only with the extension registry.
        addParseWithRegistryMethod(EXTENSION_CLASS)

        TopBarRendererSecondaryFilterFingerprint.let {
            it.method.apply {
                var buttonsClass: String? = null
                val iteratorIndex = it.instructionMatches.first().index
                for (i in iteratorIndex until implementation!!.instructions.size) {
                    val instr = getInstruction(i)
                    if (instr.opcode == Opcode.CHECK_CAST) {
                        buttonsClass = (instr as ReferenceInstruction).reference.toString()
                        break
                    }
                }

                val protoListIndex = it.instructionMatches.first().index
                val protoListRegister = getInstruction<FiveRegisterInstruction>(protoListIndex).registerC

                addInstructions(
                    protoListIndex,
                    """
                        invoke-interface { v$protoListRegister }, ${immutableMethodRef.get()}
                        move-result t0
                        
                        # Check if ProtoList is immutable or not.
                        if-nez t0, :immutable
                        
                        # If mutable, copy the ProtoList.
                        invoke-static { v$protoListRegister }, ${mutableCopyMethodRef.get()}
                        move-result-object v$protoListRegister
                        
                        # Generate Settings Button Bytes (BEFORE modifying list)
                        invoke-static { v$protoListRegister }, $EXTENSION_CLASS->createToolbarSettingsButton(Ljava/util/List;)[B
                        move-result-object t1
                        
                        # Modify list (removes hidden buttons to free up layout space)
                        invoke-static { v$protoListRegister }, $EXTENSION_CLASS->modifyToolbarButtons(Ljava/util/List;)V
                        
                        if-eqz t1, :order

                        # Parse bytes back into native Buttons wrapper class
                        sget-object t0, $buttonsClass->a:$buttonsClass
                        invoke-static { t0, t1 }, ${parseByteArrayMethodRef.get()!!}
                        move-result-object t0
                        check-cast t0, $buttonsClass
                        
                        # Append to the list natively
                        invoke-interface { v$protoListRegister, t0 }, Ljava/util/List;->add(Ljava/lang/Object;)Z

                        :order
                        invoke-static { v$protoListRegister }, $EXTENSION_CLASS->applyToolbarButtonsOrder(Ljava/util/List;)V

                        :immutable
                        nop
                    """
                )
            }
        }
    }

    // Hooked after the other patches, such as the Series tracker that adds its button to the same list,
    // so the navigation buttons order sees the buttons of every patch.
    finalize {
        PivotBarRendererListFingerprint.let {
            // The Series tracker patch hooks the same index, which shifts it.
            it.clearMatch()

            it.method.apply {
                val insertMatch = it.instructionMatches[2]
                val insertIndex = insertMatch.index
                val insertRegister =
                    getInstruction<TwoRegisterInstruction>(insertIndex).registerA

                val protoListBuilderMethod = ProtoListFromCollectionFingerprint.method

                addInstructions(
                    insertIndex,
                    """
                        # If there are objects copied to the extension, they are added to the list.
                        invoke-static { v$insertRegister }, $EXTENSION_CLASS->getPivotBarRendererList(Ljava/util/List;)Ljava/util/List;
                        move-result-object v$insertRegister

                        # Convert to proto list.
                        invoke-static { v$insertRegister }, $protoListBuilderMethod
                        move-result-object v$insertRegister
                    """
                )

                if (is_21_35_or_greater) {
                    // Add back the Subscriptions button, if the server moved it to a tab of Home.
                    // The proto is created with the method used for the navigation bar shown
                    // before the guide response is loaded, so the browse endpoint extension is set.
                    // Inserted at the same index as above, so the button is added before the Search
                    // and Settings buttons.
                    val iconTypeLookupMethod = IconTypeFromValueFingerprint.originalMethod

                    val pivotBarItemOptionalType = PivotBarRendererFingerprint.method.returnType

                    addInstructions(
                        insertIndex,
                        """
                            # Add the Subscriptions button, if the server removed it.
                            invoke-static { v$insertRegister }, $EXTENSION_SUBSCRIPTIONS_CLASS->needsSubscriptionsPivotBarItem(Ljava/util/List;)Z
                            move-result t0
                            if-eqz t0, :skip_subscriptions

                            const-string t0, "FEsubscriptions"
                            invoke-static { }, $EXTENSION_SUBSCRIPTIONS_CLASS->getSubscriptionsLabel()Ljava/lang/String;
                            move-result-object t1
                            invoke-static { }, $EXTENSION_SUBSCRIPTIONS_CLASS->getSubscriptionsIconType()I
                            move-result t2
                            invoke-static { t2 }, $iconTypeLookupMethod
                            move-result-object t2
                            invoke-static { }, $EXTENSION_SUBSCRIPTIONS_CLASS->isSubscriptionsIconOnly()Z
                            move-result t3
                            invoke-static { t0, t1, t2, t3 }, ${PivotBarItemProtoFactoryFingerprint.method}
                            move-result-object t0
                            invoke-static { t0 }, ${PivotBarRendererFingerprint.method}
                            move-result-object t0
                            const/4 t1, 0x0
                            invoke-virtual { t0, t1 }, $pivotBarItemOptionalType->orElse(Ljava/lang/Object;)Ljava/lang/Object;
                            move-result-object t0

                            invoke-static { v$insertRegister, t0 }, $EXTENSION_SUBSCRIPTIONS_CLASS->addSubscriptionsPivotBarItem(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
                            move-result-object v$insertRegister
                            :skip_subscriptions
                            nop
                        """
                    )
                }
            }
        }
    }
}
