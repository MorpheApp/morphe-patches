/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4542
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.layout.buttons.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.validate
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.music.layout.miniplayer.miniplayerColorHookPatch
import app.morphe.patches.music.layout.subscriptions.subscriptionsFeedPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_30_or_greater
import app.morphe.patches.music.misc.playservice.is_9_38_or_greater
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.is_9_50_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.misc.toolbar.addToolbarButton
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.shared.MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE
import app.morphe.patches.shared.misc.fix.proto.addParseWithRegistryMethod
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.shared.misc.settings.preference.settingsButtonPreference
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstLiteralInstructionOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.util.MethodUtil

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/NavigationBarPatch;"
private const val EXTENSION_BACK_CALLBACK_INTERFACE = $$"Lapp/morphe/extension/music/patches/NavigationBarPatch$BackCallback;"
private const val EXTENSION_GLASS_CLASS = "Lapp/morphe/extension/music/patches/MusicGlassNavigationBar;"
private const val EXTENSION_GLASS_MINIPLAYER_CLASS = "Lapp/morphe/extension/music/patches/MusicGlassMiniplayer;"
private const val EXTENSION_TIME_BAR_INTERFACE = $$"Lapp/morphe/extension/music/patches/MusicGlassMiniplayer$TimeBar;"

val navigationBarPatch = patch(
    name = "Navigation bar",
    description = "Adds options to hide and change the bottom navigation bar (such as the Upgrade button) "
            + "and the upper navigation toolbar."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // The color of the album art, for the tint of the glass.
        miniplayerColorHookPatch,
        // If a song plays, for the spinning artwork of the glass miniplayer.
        mediaSessionHookPatch,
        // The page of the Subscriptions button.
        subscriptionsFeedPatch,
        fixProtoLibraryPatch,
        versionCheckPatch,
        patch {
            execute {
                copyResources(
                    "musicnavigationbar",
                    ResourceGroup(
                        "drawable",
                        "morphe_music_downloads_selected.xml",
                        "morphe_music_subscriptions.xml",
                        "morphe_music_subscriptions_fill.xml",
                        "morphe_music_subscriptions_outline.xml"
                    )
                )
            }
        }
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.NAVIGATION.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_navigation_bar_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    PreferenceCategory(
                        key = "morphe_music_navigation_bar_buttons_category",
                        titleKey = "morphe_buttons_category_title",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_music_hide_navigation_bar_home_button"),
                            SwitchPreference("morphe_music_hide_navigation_bar_samples_button"),
                            SwitchPreference("morphe_music_hide_navigation_bar_explore_button"),
                            SwitchPreference("morphe_music_hide_navigation_bar_library_button"),
                            SwitchPreference("morphe_music_hide_navigation_bar_upgrade_button"),
                            SwitchPreference("morphe_music_restore_navigation_bar_samples_tab", summary = true),
                            SwitchPreference("morphe_music_show_navigation_bar_subscriptions_button", summary = true),
                            SwitchPreference("morphe_music_show_navigation_bar_downloads_button"),
                            settingsButtonPreference("morphe_music_navigation_bar_settings_button"),
                            NonInteractivePreference(
                                "morphe_music_navigation_buttons_order",
                                titleKey = "morphe_navigation_buttons_order_title",
                                summaryKey = "morphe_navigation_buttons_order_summary",
                                tag = "app.morphe.extension.music.settings.preference.NavigationButtonsOrderPreference",
                                selectable = true
                            )
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_music_navigation_bar_appearance_category",
                        titleKey = "morphe_appearance_title",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_music_hide_navigation_bar", titleKey = "morphe_hide_navigation_bar_title"),
                            SwitchPreference("morphe_music_hide_navigation_bar_labels", titleKey = "morphe_hide_navigation_button_labels_title")
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_music_navigation_bar_glass_category",
                        titleKey = "morphe_glass_category_title",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_music_navigation_bar_glass", titleKey = "morphe_navigation_bar_glass_title", summary = true),
                            // Height, width, button spacing, opacity and rim brightness, with a preview.
                            NonInteractivePreference(
                                key = "morphe_music_navigation_bar_glass_height",
                                titleKey = "morphe_music_navigation_bar_glass_size_title",
                                summaryKey = "morphe_music_navigation_bar_glass_size_summary",
                                tag = "app.morphe.extension.music.settings.preference.MusicGlassNavigationBarPreference",
                                selectable = true
                            ),
                            SwitchPreference("morphe_music_navigation_bar_glass_full_width", summary = true),
                            SwitchPreference("morphe_music_navigation_bar_glass_round", summary = true),
                            seekBarPreference("morphe_music_navigation_bar_glass_blur"),
                            SwitchPreference("morphe_music_navigation_bar_glass_light", summary = true),
                            SwitchPreference("morphe_music_navigation_bar_glass_album_tint", summary = true),
                            SwitchPreference("morphe_music_navigation_bar_glass_hide_indicator", summary = true)
                        )
                    )
                )
            )
        )

        PreferenceScreen.NAVIGATION.addPreferences(
            SwitchPreference("morphe_music_back_opens_home", summary = true)
        )

        PreferenceScreen.MINIPLAYER_GLASS.addPreferences(
            SwitchPreference("morphe_music_miniplayer_glass", summary = true),
            SwitchPreference("morphe_music_miniplayer_glass_merge_navigation_bar", summary = true),
            SwitchPreference("morphe_music_miniplayer_glass_normal_in_panels", summary = true),
            // Corner radius, artwork padding, rim brightness and opacity, with a preview.
            NonInteractivePreference(
                key = "morphe_music_miniplayer_glass_corner_radius",
                titleKey = "morphe_music_miniplayer_glass_style_title",
                summaryKey = "morphe_music_miniplayer_glass_style_summary",
                tag = "app.morphe.extension.music.settings.preference.MusicGlassMiniplayerPreference",
                selectable = true
            ),
            seekBarPreference(
                "morphe_music_miniplayer_glass_blur",
                titleKey = "morphe_music_navigation_bar_glass_blur_title"
            ),
            SwitchPreference(
                "morphe_music_miniplayer_glass_light",
                titleKey = "morphe_music_navigation_bar_glass_light_title",
                summary = true
            ),
            SwitchPreference(
                "morphe_music_miniplayer_glass_album_tint",
                titleKey = "morphe_music_navigation_bar_glass_album_tint_title",
                summary = true
            ),
            SwitchPreference("morphe_music_miniplayer_glass_spinning_artwork", summary = true),
            SwitchPreference("morphe_music_miniplayer_glass_hide_progress_bar", summary = true),
        )

        addSetPlaybackStateHook(
            "$EXTENSION_GLASS_MINIPLAYER_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V"
        )

        // The time bars of the player and of the miniplayer share an obfuscated class. The time bar
        // of the miniplayer has no id, so the class is marked for the glass miniplayer to find it.
        val timeBarClass = classDefBy(MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE).superclass!!
        mutableClassDefBy(timeBarClass).interfaces.add(EXTENSION_TIME_BAR_INTERFACE)

        TabLayoutTextFingerprint.let {
            it.method.apply {
                // Modify in reverse order to preserve match indices.

                // Hide navigation buttons.
                val pivotTabIndex = it.instructionMatches.last().index
                val pivotTabRegister = getInstruction<FiveRegisterInstruction>(pivotTabIndex).registerC

                addInstructions(
                    pivotTabIndex,
                    """
                        invoke-static { v$pivotTabRegister }, $EXTENSION_CLASS->hideNavigationButton(Landroid/view/View;)V
                        invoke-static { v$pivotTabRegister }, $EXTENSION_CLASS->setNavigationSettingsButton(Landroid/view/View;)V
                        invoke-static { v$pivotTabRegister }, $EXTENSION_CLASS->setNavigationSubscriptionsButton(Landroid/view/View;)V
                        invoke-static { v$pivotTabRegister }, $EXTENSION_CLASS->setNavigationDownloadsButton(Landroid/view/View;)V
                        invoke-static { v$pivotTabRegister }, $EXTENSION_GLASS_CLASS->navigationTabCreated(Landroid/view/View;)V
                    """
                )

                // Set navigation enum and hide navigation buttons.
                val enumIndex = it.instructionMatches[7].index
                val enumRegister = getInstruction<OneRegisterInstruction>(enumIndex).registerA

                addInstruction(
                    enumIndex + 1,
                    "invoke-static { v$enumRegister }, $EXTENSION_CLASS->setLastAppNavigationEnum(Ljava/lang/Enum;)V"
                )

                // Hide navigation labels.
                val labelIndex = it.instructionMatches[3].index
                val targetRegister = getInstruction<OneRegisterInstruction>(labelIndex).registerA

                addInstruction(
                    labelIndex + 1,
                    "invoke-static { v$targetRegister }, $EXTENSION_CLASS->hideNavigationLabel(Landroid/widget/TextView;)V"
                )
            }
        }

        // Region for the Samples, Subscriptions, Downloads and Settings buttons in the navigation bar.
        // The buttons are created with the factory of the buttons shown before the guide response is loaded.
        val navigationButtonFactory = DefaultNavigationButtonsFingerprint.instructionMatches.last().getMethodCalled()
        val factoryType = navigationButtonFactory.definingClass

        val factoryCall = if (AccessFlags.STATIC.isSet(navigationButtonFactory.accessFlags)) {
            // The factory is private, and the extension calls it.
            navigationButtonFactory.accessFlags = (navigationButtonFactory.accessFlags and
                    AccessFlags.PRIVATE.value.inv()) or AccessFlags.PUBLIC.value

            "invoke-static { p1, p2, p3 }, $navigationButtonFactory"
        } else {
            // 9.50+ the factory is a private instance method. It stays private because the app
            // calls it with invoke-direct, and a public method calls it for the extension.
            val factoryBridge = ImmutableMethod(
                factoryType,
                "patch_createNavigationButton",
                navigationButtonFactory.parameters,
                navigationButtonFactory.returnType,
                AccessFlags.PUBLIC.value or AccessFlags.FINAL.value,
                null,
                null,
                MutableMethodImplementation(4),
            ).toMutable().apply {
                addInstructions(
                    0,
                    """
                        invoke-direct { p0, p1, p2, p3 }, $navigationButtonFactory
                        move-result-object p0
                        return-object p0
                    """
                )
            }
            mutableClassDefBy(factoryType).methods.add(factoryBridge)

            """
                check-cast p0, $factoryType
                invoke-virtual { p0, p1, p2, p3 }, $factoryBridge
            """
        }

        val iconType = navigationButtonFactory.parameterTypes[2].toString()
        // The fields of the enum constants are obfuscated, so the icon type is found by its value.
        val iconTypeLookupMethod = Fingerprint(
            definingClass = iconType,
            isStatic = true,
            returnType = iconType,
            parameters = listOf("I")
        ).originalMethod

        // The method has only its parameter registers, so the icon type replaces its value in p3.
        Fingerprint(definingClass = EXTENSION_CLASS, name = "createNavigationButton").method.addInstructions(
            0,
            """
                invoke-static { p3 }, $iconTypeLookupMethod
                move-result-object p3
                $factoryCall
                move-result-object p0
                return-object p0
            """
        )

        // The endpoint of the Samples button is an extension of its command, which is kept only with the registry.
        addParseWithRegistryMethod(EXTENSION_CLASS)

        NavigationButtonsListFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[1].index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA
                // The object the list is stored in. Since 9.50 it is also the button factory.
                val factoryRegister = getInstruction<TwoRegisterInstruction>(index).registerB

                // A branch jumps straight to the field put, so the code goes at its label.
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$factoryRegister, v$register }, $EXTENSION_CLASS->addNavigationButtons(Ljava/lang/Object;Ljava/util/List;)Ljava/util/List;
                        move-result-object v$register
                    """
                )
            }
        }

        // The glass navigation bar and miniplayer use the floating miniplayer of the app.
        if (is_9_39_or_greater) {
            FloatingMiniplayerFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_GLASS_CLASS->useFloatingMiniplayer(Z)Z"
                )
            }
        }

        // The app opens the Downloads page in the Library tab, and shows the Library button as selected.
        // With the Downloads button the page has its own tab.
        val (libraryTabPageFingerprint, checkIndices) = if (is_9_30_or_greater) {
            // The method returns after the first check if the page is not part of the library.
            LibraryTabPageFingerprint to listOf(0)
        } else {
            LibraryTabPageLegacyFingerprint to listOf(4, 1)
        }
        libraryTabPageFingerprint.let {
            it.method.apply {
                // Modify in reverse order to preserve match indices.
                checkIndices.forEach { checkIndex ->
                    val pageRegister = it.instructionMatches[checkIndex]
                        .getInstruction<FiveRegisterInstruction>().registerD
                    val resultIndex = it.instructionMatches[checkIndex + 1].index
                    val resultRegister = getInstruction<OneRegisterInstruction>(resultIndex).registerA

                    addInstructions(
                        resultIndex + 1,
                        """
                            invoke-static { v$pageRegister }, $EXTENSION_CLASS->isDownloadsButtonPage(Ljava/lang/String;)Z
                            move-result t0
                            if-eqz t0, :not_downloads_button
                            const/4 v$resultRegister, 0x0
                            :not_downloads_button
                            nop
                        """
                    )
                }
            }
        }

        // The chips of the Downloads page show other pages of the library in the same tab,
        // so the Downloads button always opens its page and not the last page of the tab.
        OpenTabFingerprint.let {
            it.method.apply {
                // Modify in reverse order to preserve match indices.
                addInstruction(
                    it.instructionMatches[5].index,
                    "invoke-static { p1 }, $EXTENSION_CLASS->openPageOfTab(Ljava/lang/String;)V"
                )

                listOf(4, 1).forEach { matchIndex ->
                    val index = it.instructionMatches[matchIndex].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index + 1,
                        """
                            invoke-static { p1 }, $EXTENSION_CLASS->isDownloadsButtonPage(Ljava/lang/String;)Z
                            move-result t0
                            if-eqz t0, :not_downloads_button
                            const/4 v$register, 0x0
                            :not_downloads_button
                            nop
                        """
                    )
                }
            }
        }

        // The Library button opens the page of the library that was used last, also after a restart.
        // If that is the Downloads page then open the library, the same as the app does for the old liked page.
        OpenPageFingerprint.let {
            it.method.apply {
                val pageRegister = it.instructionMatches[1].getInstruction<FiveRegisterInstruction>().registerC
                val resultIndex = it.instructionMatches[2].index
                val resultRegister = getInstruction<OneRegisterInstruction>(resultIndex).registerA

                addInstructions(
                    resultIndex + 1,
                    """
                        invoke-static { v$pageRegister, v$resultRegister }, $EXTENSION_CLASS->openLibrary(Ljava/lang/String;Z)Z
                        move-result v$resultRegister
                    """
                )
            }
        }

        // The Subscriptions button and the selected Downloads button have their own icons, and the glass
        // navigation bar shows the indicator behind the button the app shows as selected.
        NavigationButtonIconsFingerprint.let {
            it.method.apply {
                val setIconIndex = it.instructionMatches.last().index
                val setIconInstruction = getInstruction<FiveRegisterInstruction>(setIconIndex)
                val iconIdRegister = setIconInstruction.registerD
                addInstructionsAtControlFlowLabel(
                    setIconIndex,
                    """
                        invoke-static { v${setIconInstruction.registerC}, v$iconIdRegister }, $EXTENSION_CLASS->getNavigationButtonIcon(Landroid/widget/ImageView;I)I
                        move-result v$iconIdRegister
                    """
                )

                val selectedRegister = getInstruction<OneRegisterInstruction>(it.instructionMatches[1].index).registerA
                val iconIndex = it.instructionMatches[4].index
                val iconRegister = getInstruction<OneRegisterInstruction>(iconIndex).registerA

                addInstructions(
                    iconIndex + 1,
                    """
                        invoke-static { v$iconRegister, v$selectedRegister }, $EXTENSION_CLASS->setNavigationButtonSelected(Landroid/view/View;Z)V
                        invoke-static { v$iconRegister, v$selectedRegister }, $EXTENSION_GLASS_CLASS->navigationButtonIconSet(Landroid/view/View;Z)V
                    """
                )

                // The parameter can also be the ID of a page, which the app shows without changing the selected button.
                val equalsIndex = it.instructionMatches.first().index
                val equalsInstruction = getInstruction<FiveRegisterInstruction>(equalsIndex)
                addInstruction(
                    equalsIndex,
                    "invoke-static { v${equalsInstruction.registerC}, v${equalsInstruction.registerD} }, " +
                            "$EXTENSION_CLASS->setSelectedButton(Ljava/lang/String;Ljava/lang/String;)V"
                )
            }
        }

        // Back opens the Home tab, and closes the app from there if it is used again. The first page of a tab
        // has no page to go back to, so the back callback of the app is enabled for it.
        UpdateBackCallbackFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_BACK_CALLBACK_INTERFACE,
                "patch_updateBackCallback",
                it.originalMethod
            )

            it.method.apply {
                val index = it.instructionMatches[1].index
                val peerRegister = getInstruction<TwoRegisterInstruction>(index).registerB
                val enabledRegister = getInstruction<FiveRegisterInstruction>(index + 1).registerD

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$peerRegister, v$enabledRegister }, $EXTENSION_CLASS->isBackCallbackEnabled(${EXTENSION_BACK_CALLBACK_INTERFACE}Z)Z
                        move-result v$enabledRegister
                    """
                )
            }
        }

        BackCallbackFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->onBack()Z
                move-result t0
                if-eqz t0, :open_previous_page
                return-void
                :open_previous_page
                nop
            """
        )

        // The glass navigation bar leaves the room around the capsule clear, so the page is laid out
        // behind the bar, down to the bottom of the screen.
        WatchWhileLayoutOnMeasureFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val call = getInstruction<FiveRegisterInstruction>(index)
                val contentRegister = call.registerC
                val heightRegister = call.registerE

                addInstructions(
                    index,
                    """
                        invoke-static { v$contentRegister, v$heightRegister }, $EXTENSION_GLASS_CLASS->getContentHeight(Landroid/view/View;I)I
                        move-result v$heightRegister
                    """
                )
            }
        }

        //
        // Toolbar
        //

        val toolbarPreferences = setOf(
            SwitchPreference("morphe_music_hide_activity_button"),
            SwitchPreference("morphe_music_hide_ask_music_button"),
            SwitchPreference("morphe_music_hide_cast_button", titleKey = "morphe_hide_cast_button_title"),
            SwitchPreference("morphe_music_hide_history_button"),
            SwitchPreference(
                "morphe_music_hide_samples_button",
                titleKey = "morphe_music_hide_navigation_bar_samples_button_title"
            ),
            SwitchPreference("morphe_music_hide_search_button", titleKey = "morphe_hide_search_button_title"),
            SwitchPreference("morphe_music_hide_sound_search_button"),
            SwitchPreference("morphe_music_hide_voice_search_button"),
            settingsButtonPreference("morphe_music_toolbar_settings_button")
        )

        PreferenceScreen.NAVIGATION.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_toolbar_screen",
                sorting = Sorting.UNSORTED,
                preferences = toolbarPreferences
            )
        )

        // Settings button in the top bar.
        addToolbarButton(
            "morphe_settings_menu_item",
            "settings",
            "$EXTENSION_CLASS->showToolbarSettingsButton(Landroid/view/Menu;)V"
        )

        // Region for hide history button in the top bar.
        HistoryMenuItemFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[1].index
                val register = getInstruction<FiveRegisterInstruction>(index).registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->hideHistoryButton(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        HistoryMenuItemOfflineTabFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<FiveRegisterInstruction>(index).registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->hideHistoryButton(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        // Region for hide cast and search buttons in the top bar.
        val searchButton = resourceId(ResourceType.LAYOUT, "search_button")

        listOfNotNull(
            // 9.50+ the player overlay chip was removed.
            if (is_9_50_or_greater) null else Triple(
                PlayerOverlayChipFingerprint,
                resourceId(ResourceType.ID, "player_overlay_chip"),
                "hideCastButton"
            ),
            Triple(SearchActionViewFingerprint, searchButton, "hideSearchButton")
        ).forEach { (fingerprint, resourceIdLiteral, methodName) ->
            fingerprint.method.apply {
                val resourceIndex = indexOfFirstLiteralInstructionOrThrow(resourceIdLiteral)
                val targetIndex = indexOfFirstInstructionOrThrow(
                    resourceIndex, Opcode.MOVE_RESULT_OBJECT
                )
                val targetRegister = getInstruction<OneRegisterInstruction>(targetIndex).registerA

                addInstruction(
                    targetIndex + 1,
                    "invoke-static { v$targetRegister }, " +
                            "$EXTENSION_CLASS->$methodName(Landroid/view/View;)V"
                )
            }
        }

        // Region for hide activity button in the top bar.
        // Every top bar button of a page is built by this one method, for example the search button
        // on an artist page. Only the activity button is created with a notification count
        // key (an Optional field of the class), so that tells it apart from the others.
        TopBarMenuItemImageViewFingerprint.let {
            it.method.apply {
                val targetIndex = it.instructionMatches[1].index
                val targetRegister = getInstruction<OneRegisterInstruction>(targetIndex).registerA
                val optionalField = it.instructionMatches.last().fieldReference
                val insertIndex = targetIndex + 1

                addInstructions(
                    insertIndex,
                    """
                        iget-object t0, p0, $optionalField
                        if-eqz t0, :not_activity_button
                        invoke-virtual { t0 }, ${optionalField.type}->isPresent()Z
                        move-result t0
                        if-eqz t0, :not_activity_button
                        invoke-static { v$targetRegister }, $EXTENSION_CLASS->hideActivityButton(Landroid/view/View;)V
                        :not_activity_button
                        nop
                    """
                )

                // Ask Music and Samples buttons are told apart by the icon of the button renderer,
                // the constructor parameter right before the notification count key.
                val classDef = it.classDef
                val parameterTypes = classDef.methods.first { method ->
                    MethodUtil.isConstructor(method)
                }.parameterTypes.map { type -> type.toString() }
                val optionalIndex = parameterTypes.indexOf(optionalField.type)
                if (validate) {
                    check(optionalIndex > 0) { "Unknown parameters of the top bar button" }
                }
                val rendererType = parameterTypes[optionalIndex - 1]
                val rendererField = classDef.fields.single { field -> field.type == rendererType }

                addInstructions(
                    insertIndex,
                    """
                        iget-object t0, p0, ${classDef.type}->${rendererField.name}:$rendererType
                        invoke-static { v$targetRegister, t0 }, $EXTENSION_CLASS->hideTopBarButton(Landroid/view/View;Ljava/lang/Object;)V
                    """
                )
            }
        }

        // Region for hide voice search and sound search buttons in the search bar.
        SearchVoiceButtonsFingerprint.matchAll().forEach { match ->
            // Insert at the later index first, so the earlier index stays valid.
            arrayOf(
                match.instructionMatches[3] to "hideSoundSearchButton",
                match.instructionMatches[1] to "hideVoiceSearchButton"
            ).forEach { (moveResult, methodName) ->
                val register = moveResult.getInstruction<OneRegisterInstruction>().registerA

                match.method.addInstruction(
                    moveResult.index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->$methodName(Landroid/view/View;)V"
                )
            }
        }

        // Region for hide cast button in the player.
        MediaRouteButtonFingerprint.classDef.methods.single { method ->
            method.name == "setVisibility"
        }.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->hideCastButton(I)I
                move-result p1
            """
        )

        // Region for hide Ask Music button in the player, miniplayer and fullscreen.
        // All three take the button renderer from one method. Without a renderer
        // the app hides the buttons and the space next to them on its own.
        if (is_9_38_or_greater) {
            PlayerAskMusicButtonRendererFingerprint.instructionMatches.first().getMethodCalled().apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    // A branch jumps straight to the return, so the code goes at its label.
                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->hidePlayerAskMusicButton(Ljava/lang/Object;)Ljava/lang/Object;
                            move-result-object v$register
                            check-cast v$register, $returnType
                        """
                    )
                }
            }
        }

        // Ensure the first ImageView has 'layout_weight' to stay properly sized
        // when the TextView is hidden.
        resourceXml("res/layout/image_with_text_tab.xml").use { layout ->
            layout.elements("ImageView").first().let {
                if (!it.hasAttribute("android:layout_weight")) it.setAttribute("android:layout_weight", "0.5")
            }
        }

        // The floating miniplayer, used with the glass navigation bar and miniplayer, gets the same room
        // on its sides as the pages and the capsule. The attribute is only read by the floating miniplayer.
        if (is_9_39_or_greater) {
            listOf(
                "res/layout/watch_while_layout.xml",
                // Inflated instead of the layout above when a server flag defers the player.
                "res/layout/watch_while_layout_deferred.xml"
            ).forEach { path ->
                resourceXml(path).use { layout ->
                    val root = layout.root
                    root.attributeNames.filter { it.endsWith(":floatingMiniPlayerHorizontalMargin") }
                        .forEach { root.setAttribute(it, "@dimen/item_large_spacing") }
                }
            }
        }
    }
}
