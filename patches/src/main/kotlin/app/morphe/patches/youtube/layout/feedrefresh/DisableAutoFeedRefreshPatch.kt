/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedrefresh

import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_50_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch;"

private const val EXTENSION_FRAGMENT_TRANSACTION_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$FragmentTransaction;"

private const val EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$FragmentNavigator;"

private const val EXTENSION_PANE_NAVIGATOR_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$PaneNavigator;"

private const val EXTENSION_PANE_NAVIGATOR_TAB_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$PaneNavigatorTab;"

private const val EXTENSION_PANE_BACK_STACK_ENTRY_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$PaneBackStackEntry;"

private const val EXTENSION_PANE_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$PaneFragment;"

private const val EXTENSION_SHORTS_PANE_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$ShortsPaneFragment;"

private const val EXTENSION_SERVER_BACKGROUND_COLOR_PAGE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$ServerBackgroundColorPage;"

private const val EXTENSION_SEARCH_QUERY_PAGE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$SearchQueryPage;"

private const val EXTENSION_TABS_BAR_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$TabsBar;"

private const val EXTENSION_PANELS_PAGE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$PanelsPage;"

private const val EXTENSION_TOOLBAR_ROWS_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$ToolbarRows;"

private const val EXTENSION_INLINE_PLAYBACK_CONTROLLER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$InlinePlaybackController;"

/**
 * Keeps a page that a page is opened from, so going back shows it as it was left.
 */
internal val keepPagesPatch = patch(
    description = "Keeps the pages and the search results under the page opened from them."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        browseIdHookPatch,
        buildRequestPatch
    )

    execute {
        // The pages with the content of the user are built again if it was edited.
        hookBuildRequest("$EXTENSION_CLASS->onRequest")

        // The pages and the search results are only hidden under the page opened from them,
        // so going back shows them as they were left, without rebuilding them.
        val hideMethod = FragmentTransactionHideFingerprint.method
        val fragmentType = hideMethod.parameterTypes.first().toString()
        val fragmentManagerField = FragmentTransactionHideFingerprint.instructionMatches[0].fieldReference
        val transactionManagerField = FragmentTransactionHideFingerprint.instructionMatches[2].fieldReference
        val commitRunnablesField = FragmentManagerCommitRunnablesFingerprint.instructionMatches.first().fieldReference

        // The pane navigator shows the pages in place of the fragment navigator on some app versions,
        // such as 21.30, and it shows all the pages on 20.26. 21.50+ no longer has the pane navigator.
        val paneNavigatorShowPaneMatch = if (is_21_50_or_greater) {
            null
        } else {
            PaneNavigatorShowPaneFingerprint.match()
        }
        val showPageMatch = if (is_21_30_or_greater) {
            FragmentNavigatorShowPageFingerprint.match()
        } else {
            null
        }
        // Before 21.30, the fragment navigator shows the pages with a replace call without a tag.
        val legacyShowPageMatch = if (is_20_51_or_greater && !is_21_30_or_greater) {
            FragmentNavigatorShowPageLegacyFingerprint.match()
        } else {
            null
        }
        val replaceMethod = showPageMatch?.instructionMatches?.first()?.methodReference
            ?: PaneNavigatorShowPaneFingerprint.instructionMatches.last().methodReference

        mutableClassDefBy(hideMethod.definingClass).apply {
            addPatchInterface(
                EXTENSION_FRAGMENT_TRANSACTION_INTERFACE,
                "patch_add",
                """
                    check-cast p2, $fragmentType
                    # FragmentTransaction.OP_ADD
                    const/4 v0, 0x1
                    invoke-virtual { p0, p1, p2, p3, v0 }, ${FragmentTransactionDoAddOpFingerprint.method}
                    return-void
                """
            )
            addPatchInterface(EXTENSION_FRAGMENT_TRANSACTION_INTERFACE, "patch_replace", replaceMethod)
            addPatchInterface(EXTENSION_FRAGMENT_TRANSACTION_INTERFACE, "patch_hide", hideMethod)
            addPatchInterface(
                EXTENSION_FRAGMENT_TRANSACTION_INTERFACE,
                "patch_remove",
                FragmentTransactionRemoveFingerprint.method
            )
            addPatchInterface(
                EXTENSION_FRAGMENT_TRANSACTION_INTERFACE,
                "patch_show",
                FragmentTransactionShowFingerprint.method
            )
            addPatchInterface(
                EXTENSION_FRAGMENT_TRANSACTION_INTERFACE,
                "patch_isAddedToManager",
                """
                    check-cast p1, $fragmentType
                    iget-object v0, p1, $fragmentManagerField
                    iget-object v1, p0, $transactionManagerField
                    if-ne v0, v1, :not_added
                    const/4 v0, 0x1
                    return v0
                    :not_added
                    const/4 v0, 0x0
                    return v0
                """
            )
            addPatchInterface(
                EXTENSION_FRAGMENT_TRANSACTION_INTERFACE,
                "patch_runOnCommit",
                """
                    iget-object v0, p0, $commitRunnablesField
                    if-nez v0, :add
                    new-instance v0, Ljava/util/ArrayList;
                    invoke-direct { v0 }, Ljava/util/ArrayList;-><init>()V
                    iput-object v0, p0, $commitRunnablesField
                    :add
                    invoke-virtual { v0, p1 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                    return-void
                """
            )
        }

        val paneFragmentType = PaneFragmentSaveInstanceStateFingerprint.classDef.type

        // The page tells the toolbar when it resumes, and the toolbar then shows the buttons of the page.
        // A page shown again was not paused under the other page, so it tells the toolbar when it is shown,
        // after the page above it was paused.
        val paneFragmentOnResume = if (is_20_51_or_greater) {
            PaneFragmentToolbarOnResumeFingerprint
        } else {
            PaneFragmentToolbarOnResumeBefore2051Fingerprint
        }
        val toolbarFlagCall = paneFragmentOnResume.instructionMatches[1]
        val toolbarProviderField = paneFragmentOnResume.instructionMatches[4].fieldReference
        val toolbarProviderCall = paneFragmentOnResume.instructionMatches[5]
        val viewLifecycleOwnerMethod = paneFragmentOnResume.instructionMatches[7].methodReference
        val toolbarOnResumeMethod = paneFragmentOnResume.instructionMatches[9].methodReference

        // The page tells the toolbar when it resumes, and the toolbar then shows the buttons of the page.
        // A page shown again was not paused under the other page, so it tells the toolbar when it is shown,
        // after the page above it was paused.
        val showsToolbarButtons = """
            ${toolbarFlagCall.instruction.opcode.name} { p0 }, ${toolbarFlagCall.methodReference}
            move-result v0
            if-eqz v0, :toolbar_done
            iget-object v0, p0, $toolbarProviderField
            ${toolbarProviderCall.instruction.opcode.name} { v0 }, ${toolbarProviderCall.methodReference}
            move-result-object v0
            invoke-virtual { p0 }, $viewLifecycleOwnerMethod
            move-result-object v1
            invoke-interface { v0, v1 }, $toolbarOnResumeMethod
            :toolbar_done
        """

        // The pages share the bar of the tabs under the toolbar, and the page opened from a page
        // puts its own tabs in it. A page shown again puts its tabs back, as it does when it is created.
        val paneFragmentToolbarMethod = PaneFragmentToolbarFingerprint.method
        mutableClassDefBy(paneFragmentType).apply {
            listOf(
                "patch_getTabsBar" to ToolbarTabsBarFingerprint.method,
                "patch_getTabsBarContainer" to ToolbarTabsBarContainerFingerprint.method
            ).forEach { (name, toolbarMethod) ->
                addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    name,
                    """
                        invoke-virtual { p0 }, $paneFragmentToolbarMethod
                        move-result-object v0
                        if-eqz v0, :no_toolbar
                        invoke-interface { v0 }, $toolbarMethod
                        move-result-object v0
                        return-object v0
                        :no_toolbar
                        const/4 v0, 0x0
                        return-object v0
                    """
                )
            }

            // Before Android 11, the views of the hidden pages are moved after the view of the page shown.
            val fragmentViewField = FragmentRequireViewFingerprint.instructionMatches.first().fieldReference
            addPatchInterface(
                EXTENSION_PANE_FRAGMENT_INTERFACE,
                "patch_getView",
                """
                    iget-object v0, p0, $fragmentViewField
                    return-object v0
                """
            )
        }

        mutableClassDefBy(DEFAULT_TABS_BAR_CLASS).apply {
            val clearTabs = TabsBarClearTabsFingerprint
            val tabsLayoutField = clearTabs.instructionMatches[0].fieldReference
            val tabsField = clearTabs.instructionMatches[2].fieldReference
            val selectedTabField = clearTabs.instructionMatches[5].fieldReference
            // The other fields that the pages set are the listeners of the tabs.
            val listenerFields = clearTabs.classDef.fields.filter { field ->
                AccessFlags.PUBLIC.isSet(field.accessFlags)
                        && !AccessFlags.STATIC.isSet(field.accessFlags)
                        && !AccessFlags.FINAL.isSet(field.accessFlags)
                        && field.type.startsWith("L")
                        && field.name != tabsLayoutField.name
                        && field.name != tabsField.name
            }
            val clearIndicator = TabsBarClearIndicatorFingerprint
            val indicatorTabField = clearIndicator.instructionMatches[1].fieldReference
            val indicatorOffsetField = clearIndicator.instructionMatches[2].fieldReference

            addPatchInterface(EXTENSION_TABS_BAR_INTERFACE, "patch_clearTabs", clearIndicator.method)
            addPatchInterface(EXTENSION_TABS_BAR_INTERFACE, "patch_getTabs", tabsField)
            addPatchInterface(
                EXTENSION_TABS_BAR_INTERFACE,
                "patch_addTab",
                """
                    iget-object v0, p0, $tabsField
                    invoke-virtual { v0, p1 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                    iget-object v0, p0, $tabsLayoutField
                    invoke-virtual { v0, p1 }, Landroid/widget/LinearLayout;->addView(Landroid/view/View;)V
                    return-void
                """
            )
            addPatchInterface(EXTENSION_TABS_BAR_INTERFACE, "patch_getSelectedTab", selectedTabField)
            addPatchInterface(
                EXTENSION_TABS_BAR_INTERFACE,
                "patch_selectTab",
                """
                    if-ltz p1, :done
                    iput p1, p0, $selectedTabField
                    const/4 v0, 0x1
                    invoke-virtual { p0, p1, v0 }, ${TabsBarShowTabSelectedFingerprint.method}
                    :done
                    return-void
                """
            )
            addPatchInterface(EXTENSION_TABS_BAR_INTERFACE, "patch_getIndicatorTab", indicatorTabField)
            addPatchInterface(EXTENSION_TABS_BAR_INTERFACE, "patch_getIndicatorOffset", indicatorOffsetField)
            addPatchInterface(
                EXTENSION_TABS_BAR_INTERFACE,
                "patch_moveIndicator",
                """
                    const/4 v0, 0x1
                    invoke-virtual { p0, p1, p2, v0 }, ${TabsBarMoveIndicatorFingerprint.method}
                    return-void
                """
            )
            addPatchInterface(
                EXTENSION_TABS_BAR_INTERFACE,
                "patch_getListeners",
                listenerFields.withIndex().joinToString(
                    separator = "\n",
                    prefix = """
                        const/16 v0, ${listenerFields.size}
                        new-array v0, v0, [Ljava/lang/Object;
                    """,
                    postfix = "\nreturn-object v0"
                ) { (index, field) ->
                    """
                        const/16 v1, $index
                        iget-object v2, p0, $field
                        aput-object v2, v0, v1
                    """
                }
            )
            addPatchInterface(
                EXTENSION_TABS_BAR_INTERFACE,
                "patch_setListeners",
                listenerFields.withIndex().joinToString(
                    separator = "\n",
                    postfix = "\nreturn-void"
                ) { (index, field) ->
                    """
                        const/16 v0, $index
                        aget-object v1, p1, v0
                        check-cast v1, ${field.type}
                        iput-object v1, p0, $field
                    """
                }
            )
        }

        // A page that is created removes the panels of the previous page. A page shown again was not created again,
        // so it gives its panels again, as the app does with the stored panels of a page that it creates again.
        BrowsePageRegisterPanelsFingerprint.let {
            val panelsField = it.instructionMatches[1].fieldReference

            it.classDef.addPatchInterface(
                EXTENSION_PANELS_PAGE_INTERFACE,
                "patch_registerPanels",
                """
                    iget-object v0, p0, $panelsField
                    new-instance v1, Ljava/util/ArrayList;
                    invoke-direct { v1, v0 }, Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V
                    # The method adds the panels to the list again.
                    invoke-interface { v0 }, Ljava/util/List;->clear()V
                    invoke-virtual { p0, v1 }, ${it.method}
                    return-void
                """
            )
        }

        // A page removes its rows from the toolbar when it is destroyed, and a hidden page is not destroyed,
        // so its rows are taken out of the toolbar while it is hidden.
        BrowsePageCreateRowFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setRowPage(Ljava/lang/Object;)V"
        )
        ToolbarAddRowFingerprint.let {
            it.classDef.apply {
                addPatchInterface(EXTENSION_TOOLBAR_ROWS_INTERFACE, "patch_addRow", it.method)
                addPatchInterface(
                    EXTENSION_TOOLBAR_ROWS_INTERFACE,
                    "patch_removeRow",
                    ToolbarRemoveRowFingerprint.method
                )
            }

            it.method.addInstructionsWithLabels(
                0,
                """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->addToolbarRow(${EXTENSION_TOOLBAR_ROWS_INTERFACE}Landroid/view/ViewGroup;)Z
                    move-result v0
                    if-nez v0, :add
                    return-void
                    :add
                    nop
                """
            )
        }
        ToolbarRemoveRowFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->removeToolbarRow(Landroid/view/ViewGroup;)V"
        )

        if (is_21_49_or_greater) {
            val onStartFingerprint = if (is_21_50_or_greater) {
                PaneFragmentOnStartFingerprint
            } else {
                PaneFragmentOnStart2149Fingerprint
            }
            onStartFingerprint.let {
                val pageStyleProviderField = it.instructionMatches[0].fieldReference
                val pageStyleProviderMethod = it.instructionMatches[2].methodReference
                val pageStyleType = it.instructionMatches[4].getInstruction<ReferenceInstruction>().reference
                val pageStyleMethod = it.instructionMatches[5].methodReference
                val currentPageListenerField = it.instructionMatches[7].fieldReference

                val tellsCurrentPage = if (is_21_50_or_greater) {
                    // The listeners object holds both listeners of the current page.
                    listOf(8, 11).joinToString(
                        separator = "\n",
                        prefix = "iget-object v0, p0, $currentPageListenerField\n"
                    ) { matchIndex ->
                        val listenerField = it.instructionMatches[matchIndex].fieldReference
                        val listenerType = it.instructionMatches[matchIndex + 1]
                            .getInstruction<ReferenceInstruction>().reference
                        val listenerCall = it.instructionMatches[matchIndex + 2]
                        """
                            iget-object v1, v0, $listenerField
                            check-cast v1, $listenerType
                            ${listenerCall.instruction.opcode.name} { v1, p0 }, ${listenerCall.methodReference}
                        """
                    }
                } else {
                    """
                        iget-object v0, p0, $currentPageListenerField
                        invoke-interface { v0, p0 }, ${it.instructionMatches[8].methodReference}
                    """
                }

                mutableClassDefBy(paneFragmentType).addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    "patch_onShown",
                    """
                        $tellsCurrentPage
                        iget-object v0, p0, $pageStyleProviderField
                        if-eqz v0, :done
                        invoke-interface { v0 }, $pageStyleProviderMethod
                        move-result-object v0
                        check-cast v0, $pageStyleType
                        invoke-interface { v0, p0 }, $pageStyleMethod
                        :done
                        $showsToolbarButtons
                        return-void
                    """
                )
            }
        } else if (is_20_51_or_greater) {
            PaneFragmentOnStartLegacyFingerprint.let {
                val currentPageListenerField = it.instructionMatches[1].fieldReference
                val currentPageListenerMethod = it.instructionMatches[2].methodReference

                mutableClassDefBy(paneFragmentType).addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    "patch_onShown",
                    """
                        iget-object v0, p0, $currentPageListenerField
                        invoke-interface { v0, p0 }, $currentPageListenerMethod
                        ${updatePageStyle(it.instructionMatches, 3)}
                        $showsToolbarButtons
                        return-void
                    """
                )
            }
        } else {
            val onResumeMatch = PaneFragmentOnResumeBefore2051Fingerprint.match()
            val navigatorField = onResumeMatch.instructionMatches[2].fieldReference
            val currentPageListenersField = onResumeMatch.instructionMatches[3].fieldReference
            val currentPageListenersMethod = onResumeMatch.instructionMatches[4].methodReference
            val currentPageObserversField = onResumeMatch.instructionMatches[5].fieldReference
            val currentPageObserversMethod = onResumeMatch.instructionMatches[6].methodReference

            PaneFragmentOnStartBefore2051Fingerprint.let {

                mutableClassDefBy(paneFragmentType).addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    "patch_onShown",
                    """
                        iget-object v0, p0, $navigatorField
                        iget-object v1, v0, $currentPageListenersField
                        invoke-virtual { v1, p0 }, $currentPageListenersMethod
                        iget-object v1, v0, $currentPageObserversField
                        invoke-virtual { v1, p0 }, $currentPageObserversMethod
                        ${updatePageStyle(it.instructionMatches, 0)}
                        $showsToolbarButtons
                        return-void
                    """
                )
            }
        }

        // When the app comes back from the background, the hidden pages start again with the page shown.
        // A hidden page skips the listeners of the current page, as the pages that are not the current page do.
        when {
            is_21_50_or_greater -> PaneFragmentOnStartFingerprint to 6
            is_21_49_or_greater -> PaneFragmentOnStart2149Fingerprint to 6
            is_20_51_or_greater -> PaneFragmentOnStartLegacyFingerprint to 0
            else -> PaneFragmentOnResumeBefore2051Fingerprint to 1
        }.let { (fingerprint, skipMatchIndex) ->
            val skipIndex = fingerprint.instructionMatches[skipMatchIndex].index
            val skipRegister = fingerprint.method.getInstruction<OneRegisterInstruction>(skipIndex).registerA

            fingerprint.method.addInstructions(
                skipIndex,
                """
                    invoke-static { v$skipRegister, p0 }, $EXTENSION_CLASS->skipCurrentPageListeners(ZLjava/lang/Object;)Z
                    move-result v$skipRegister
                """
            )
        }

        // When a page resumes, it gives the container of the pages the background color the server sends
        // for it, such as the gray of Home with the light theme, after its page style set the background
        // of the theme. A page shown again was not paused, so it sets the color again after its page style.
        if (is_21_44_or_greater) {
            buildList {
                add(BrowsePageServerBackgroundColorFingerprint)
                if (is_21_49_or_greater) add(SearchResultsServerBackgroundColorFingerprint)
            }.forEach { fingerprint ->
                fingerprint.classDef.addPatchInterface(
                    EXTENSION_SERVER_BACKGROUND_COLOR_PAGE_INTERFACE,
                    "patch_setServerBackgroundColor",
                    fingerprint.method
                )
            }
        }

        // Search results stopping, such as hidden search results removed under the page opened from
        // other search results, clear the search query of the search button of the toolbar.
        // Search results shown again were not stopped, so they give it their search query again.
        SearchResultsOnStartFingerprint.let {
            val searchButtonField = it.instructionMatches[0].fieldReference
            val searchQueryField = it.instructionMatches[1].fieldReference
            val setSearchQueryMethod = it.instructionMatches[2].methodReference

            it.classDef.addPatchInterface(
                EXTENSION_SEARCH_QUERY_PAGE_INTERFACE,
                "patch_setSearchQuery",
                """
                    iget-object v0, p0, $searchButtonField
                    if-eqz v0, :done
                    iget-object v1, p0, $searchQueryField
                    invoke-virtual { v0, v1 }, $setSearchQueryMethod
                    :done
                    return-void
                """
            )
        }

        ShortsPaneFragmentOnCreateViewFingerprint.classDef.interfaces.add(
            EXTENSION_SHORTS_PANE_FRAGMENT_INTERFACE
        )

        // The inline playback of the feeds plays above the pages, and it stops when its page is removed.
        // A page hidden under the page opened from it stops the inline playback instead,
        // so the video of the feed and its buttons do not stay above the page opened.
        // The feed can start another inline playback while it is hidden, which is not started under the Shorts player.
        val inlinePlaybackMatches = InlinePlaybackLifecycleControllerFingerprint.matchAll()
        inlinePlaybackMatches.forEach { match ->
            match.method.addInstructionsWithLabels(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->allowInlinePlayback()Z
                    move-result v0
                    if-nez v0, :start
                    new-instance v0, Ljava/lang/IllegalStateException;
                    invoke-direct { v0 }, Ljava/lang/IllegalStateException;-><init>()V
                    invoke-static { v0 }, ${match.instructionMatches[1].methodReference}
                    move-result-object v0
                    return-object v0
                    :start
                    nop
                """
            )
        }
        inlinePlaybackMatches.map { it.classDef.type }.distinct()
            .forEach { controllerType ->
                mutableClassDefBy(controllerType).apply {
                    // A match is cached, so clear it before matching in the next controller class.
                    InlinePlaybackStopFingerprint.clearMatch()
                    InlinePlaybackLifecycleControllerConstructorFingerprint.clearMatch()

                    val stopMethod = InlinePlaybackStopFingerprint.match(this).method
                    addPatchInterface(
                        EXTENSION_INLINE_PLAYBACK_CONTROLLER_INTERFACE,
                        "patch_stopInlinePlayback",
                        """
                            invoke-virtual { p0 }, $stopMethod
                            return-void
                        """
                    )
                    InlinePlaybackLifecycleControllerConstructorFingerprint.match(this).method.apply {
                        addInstruction(
                            indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                            "invoke-static { p0 }, $EXTENSION_CLASS->" +
                                    "setInlinePlaybackController($EXTENSION_INLINE_PLAYBACK_CONTROLLER_INTERFACE)V"
                        )
                    }
                }
            }

        if (showPageMatch != null) {
            val navigatorType = showPageMatch.classDef.type

            mutableClassDefBy(navigatorType).apply {
                addPatchInterface(
                    EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE,
                    "patch_getBackStack",
                    FragmentNavigatorBackStackFingerprint.instructionMatches[1].fieldReference
                )
                addPatchInterface(
                    EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE,
                    "patch_getSavedBackStacks",
                    FragmentNavigatorSavedBackStacksFingerprint.instructionMatches[0].fieldReference
                )
            }

            showPageMatch.method.apply {
                findInstructionIndicesReversedOrThrow(fragmentTransactionReplaceCall()).forEach { index ->
                    val call = getInstruction<FiveRegisterInstruction>(index)
                    val navigatorRegister = getInstruction<TwoRegisterInstruction>(
                        indexOfFirstInstructionReversedOrThrow(
                            index,
                            fieldAccess(opcode = Opcode.IGET_OBJECT, type = navigatorType)
                        )
                    ).registerA
                    val pageRegister = call.registerE

                    replaceInstruction(
                        index,
                        "invoke-static { v${call.registerC}, v${call.registerD}, v$pageRegister, " +
                                "v${call.registerF}, v$navigatorRegister }, $EXTENSION_CLASS->showPage(" +
                                "Ljava/lang/Object;ILjava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/Object;"
                    )
                    addInstructions(
                        index + 1,
                        """
                            move-result-object v$pageRegister
                            check-cast v$pageRegister, $fragmentType
                        """
                    )
                }
            }
        }

        if (legacyShowPageMatch != null) {
            // The fragment manager of the transaction is taken from the navigator.
            val navigatorCall = legacyShowPageMatch.instructionMatches[0]
            val navigatorType = navigatorCall.methodReference.definingClass
            val replaceWithoutTag = legacyShowPageMatch.instructionMatches[1].methodReference

            mutableClassDefBy(navigatorType).apply {
                addPatchInterface(
                    EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE,
                    "patch_getBackStack",
                    FragmentNavigatorBackStackLegacyFingerprint.match(legacyShowPageMatch.method)
                        .instructionMatches[1].fieldReference
                )
                addPatchInterface(
                    EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE,
                    "patch_getSavedBackStacks",
                    FragmentNavigatorSavedBackStacksFingerprint.instructionMatches[0].fieldReference
                )
            }

            legacyShowPageMatch.method.apply {
                findInstructionIndicesReversedOrThrow(
                    methodCall(
                        definingClass = replaceWithoutTag.definingClass,
                        name = replaceWithoutTag.name,
                        parameters = listOf("I", fragmentType),
                        returnType = "V"
                    )
                ).forEach { index ->
                    val call = getInstruction<FiveRegisterInstruction>(index)
                    val pageRegister = call.registerE

                    replaceInstruction(
                        index,
                        "invoke-static { v${call.registerC}, v${call.registerD}, v$pageRegister }, " +
                                "$EXTENSION_CLASS->showPage(Ljava/lang/Object;ILjava/lang/Object;)Ljava/lang/Object;"
                    )
                    addInstructions(
                        index + 1,
                        """
                            move-result-object v$pageRegister
                            check-cast v$pageRegister, $fragmentType
                        """
                    )
                }

                // The register of the navigator is used for other values before the replace call.
                val navigatorRegister = navigatorCall.getInstruction<FiveRegisterInstruction>().registerC
                addInstruction(
                    navigatorCall.index,
                    "invoke-static { v$navigatorRegister }, $EXTENSION_CLASS->setNavigator(Ljava/lang/Object;)V"
                )
            }
        }

        if (paneNavigatorShowPaneMatch == null) return@execute

        // The pane navigator has a back stack for each tab. The page shown by a tab and the first page
        // of the tab are not in the back stack.
        paneNavigatorShowPaneMatch.classDef.apply {
            addPatchInterface(
                EXTENSION_PANE_NAVIGATOR_INTERFACE,
                "patch_getTabs",
                fields.single { it.type == "Landroid/util/SparseArray;" }
            )
        }
        PaneNavigatorBackStackFingerprint.let {
            val paneEntryType = paneNavigatorShowPaneMatch.method.parameterTypes.first().toString()
            val backStackField = it.instructionMatches[0].fieldReference
            val backStackEntriesField = it.instructionMatches[1].fieldReference
            val backStackEntryType = it.instructionMatches[3].methodReference.definingClass

            mutableClassDefBy(backStackField.definingClass).apply {
                val (firstField, secondField) = fields.filter { field -> field.type == paneEntryType }

                addPatchInterface(EXTENSION_PANE_NAVIGATOR_TAB_INTERFACE, "patch_getPageEntry", firstField)
                addPatchInterface(EXTENSION_PANE_NAVIGATOR_TAB_INTERFACE, "patch_getOtherPageEntry", secondField)
                addPatchInterface(
                    EXTENSION_PANE_NAVIGATOR_TAB_INTERFACE,
                    "patch_getBackStack",
                    """
                        iget-object v0, p0, $backStackField
                        iget-object v0, v0, $backStackEntriesField
                        return-object v0
                    """
                )
            }
            mutableClassDefBy(backStackEntryType).apply {
                addPatchInterface(
                    EXTENSION_PANE_BACK_STACK_ENTRY_INTERFACE,
                    "patch_getPageEntry",
                    fields.single { field -> field.type == paneEntryType }
                )
            }
        }

        listOf(
            paneNavigatorShowPaneMatch,
            PaneNavigatorShowPaneWithEndpointFingerprint.match()
        ).forEach { match ->
            val replaceIndex = match.instructionMatches.last().index
            match.method.apply {
                val call = getInstruction<FiveRegisterInstruction>(replaceIndex)
                val pageRegister = call.registerE
                // The page keeps the type the method gives it, as the method can use it after the call.
                val pageType = getInstruction<ReferenceInstruction>(
                    indexOfFirstInstructionReversedOrThrow(replaceIndex) {
                        opcode == Opcode.CHECK_CAST && (this as OneRegisterInstruction).registerA == pageRegister
                    }
                ).reference

                replaceInstruction(
                    replaceIndex,
                    "invoke-static { v${call.registerC}, v${call.registerD}, v$pageRegister, v${call.registerF} }, " +
                            "$EXTENSION_CLASS->showPane(Ljava/lang/Object;ILjava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;"
                )
                addInstructions(
                    replaceIndex + 1,
                    """
                        move-result-object v$pageRegister
                        check-cast v$pageRegister, $pageType
                    """
                )
                // The first parameter is the descriptor of the page. It is read at the start,
                // as the method can reuse its register.
                addInstruction(
                    0,
                    "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->" +
                            "setPaneEntry(${EXTENSION_PANE_NAVIGATOR_INTERFACE}Ljava/lang/Object;)V"
                )
            }
        }
    }
}

val disableAutoFeedRefreshPatch = patch(
    name = "Disable auto feed refresh",
    description = "Adds options to stop the Home and Subscriptions feeds and the playlists from refreshing automatically after they become outdated, " +
            "and to stop the Home feed from refreshing when the Home button is tapped."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        browseIdHookPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_disable_auto_feed_refresh", summary = true)
        )

        FeedExpirationFingerprint.let {
            it.method.apply {
                // Later field first, so the earlier match index stays valid.
                listOf(5, 3).forEach { matchIndex ->
                    val match = it.instructionMatches[matchIndex]
                    val fieldInstruction = match.getInstruction<TwoRegisterInstruction>()
                    val timeRegister = fieldInstruction.registerA
                    // The browse fragment of the page, which gives its browse id.
                    val pageRegister = fieldInstruction.registerB

                    addInstructions(
                        match.index,
                        """
                            invoke-static { v$timeRegister, v${timeRegister + 1}, v$pageRegister }, $EXTENSION_CLASS->getFeedExpirationTime(JLjava/lang/Object;)J
                            move-result-wide v$timeRegister
                        """
                    )
                }
            }
        }

        if (is_21_44_or_greater) {
            PreferenceScreen.FEED.addPreferences(
                SwitchPreference("morphe_disable_home_button_feed_refresh", summary = true)
            )

            HomeButtonRefreshFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->refreshFeedWithHomeButton(Z)Z"
                )
            }
        }
    }
}

/**
 * Updates the page style with the page style provider, if the page does so when it starts.
 * 21.48 and older, where the page asks a method of its own if it updates the page style.
 *
 * @param firstIndex Index of the match of the method that tells if the page updates the page style.
 */
private fun updatePageStyle(instructionMatches: List<Match.InstructionMatch>, firstIndex: Int): String {
    val updatesPageStyleCall = instructionMatches[firstIndex]
    val providerField = instructionMatches[firstIndex + 3].fieldReference
    val providerMethod = instructionMatches[firstIndex + 4].methodReference
    val pageStyleType = instructionMatches[firstIndex + 6].getInstruction<ReferenceInstruction>().reference
    val pageStyleMethod = instructionMatches[firstIndex + 7].methodReference

    return """
        ${updatesPageStyleCall.instruction.opcode.name} { p0 }, ${updatesPageStyleCall.methodReference}
        move-result v0
        if-eqz v0, :done
        iget-object v0, p0, $providerField
        invoke-interface { v0 }, $providerMethod
        move-result-object v0
        check-cast v0, $pageStyleType
        invoke-interface { v0, p0 }, $pageStyleMethod
        :done
    """
}
