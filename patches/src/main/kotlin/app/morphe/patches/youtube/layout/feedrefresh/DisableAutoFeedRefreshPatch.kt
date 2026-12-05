/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3387
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedrefresh

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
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

private const val EXTENSION_PANE_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$PaneFragment;"

private const val EXTENSION_SHORTS_PANE_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$ShortsPaneFragment;"

private const val EXTENSION_SEARCH_RESULTS_PANE_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/DisableAutoFeedRefreshPatch$SearchResultsPaneFragment;"

/**
 * Keeps a page that a page is opened from, so going back shows it as it was left.
 */
internal val keepPagesPatch = patch(
    description = "Keeps Home, Subscriptions, the search results and the watch history under the page opened from them."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        browseIdHookPatch
    )

    execute {
        // Home, Subscriptions and the search results are only hidden under the page opened from them,
        // and the watch history under the Shorts player, so going back shows them as they were left,
        // without rebuilding them.
        val hideMethod = FragmentTransactionHideFingerprint.method
        val fragmentType = hideMethod.parameterTypes.first().toString()
        val fragmentManagerField = FragmentTransactionHideFingerprint.instructionMatches[0].fieldReference
        val transactionManagerField = FragmentTransactionHideFingerprint.instructionMatches[2].fieldReference
        val commitRunnablesField = fragmentManagerCommitRunnablesFingerprint(fragmentManagerField.type)
            .instructionMatches.first().fieldReference

        // The pane navigator shows the pages in place of the fragment navigator on some app versions,
        // such as 21.30, and it shows all the pages on 20.26.
        val paneNavigatorShowPaneMatch = paneNavigatorShowPaneFingerprint(fragmentType).match()
        val showPageMatch = if (is_21_30_or_greater) {
            fragmentNavigatorShowPageFingerprint(fragmentType).match()
        } else {
            null
        }
        // Before 21.30, the fragment navigator shows the pages with a replace call without a tag.
        val legacyShowPageMatch = if (is_20_51_or_greater && !is_21_30_or_greater) {
            fragmentNavigatorShowPageLegacyFingerprint(fragmentManagerField.type, fragmentType).match()
        } else {
            null
        }
        val replaceMethod = showPageMatch?.instructionMatches?.first()?.methodReference
            ?: paneNavigatorShowPaneMatch.instructionMatches.last().methodReference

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
        if (is_21_49_or_greater) {
            paneFragmentOnStartFingerprint(paneFragmentType).let {
                val pageStyleProviderField = it.instructionMatches[0].fieldReference
                val pageStyleProviderMethod = it.instructionMatches[2].methodReference
                val pageStyleType = it.instructionMatches[4].getInstruction<ReferenceInstruction>().reference
                val pageStyleMethod = it.instructionMatches[5].methodReference
                val currentPageListenerField = it.instructionMatches[6].fieldReference
                val currentPageListenerMethod = it.instructionMatches[7].methodReference

                mutableClassDefBy(paneFragmentType).addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    "patch_onShown",
                    """
                        iget-object v0, p0, $currentPageListenerField
                        invoke-interface { v0, p0 }, $currentPageListenerMethod
                        iget-object v0, p0, $pageStyleProviderField
                        if-eqz v0, :done
                        invoke-interface { v0 }, $pageStyleProviderMethod
                        move-result-object v0
                        check-cast v0, $pageStyleType
                        invoke-interface { v0, p0 }, $pageStyleMethod
                        :done
                        return-void
                    """
                )
            }
        } else if (is_20_51_or_greater) {
            paneFragmentOnStartLegacyFingerprint(paneFragmentType).let {
                val currentPageListenerField = it.instructionMatches[0].fieldReference
                val currentPageListenerMethod = it.instructionMatches[1].methodReference
                val updatesPageStyleCall = it.instructionMatches[2]
                val pageStyleProviderField = it.instructionMatches[5].fieldReference
                val pageStyleProviderMethod = it.instructionMatches[6].methodReference
                val pageStyleType = it.instructionMatches[8].getInstruction<ReferenceInstruction>().reference
                val pageStyleMethod = it.instructionMatches[9].methodReference

                mutableClassDefBy(paneFragmentType).addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    "patch_onShown",
                    """
                        iget-object v0, p0, $currentPageListenerField
                        invoke-interface { v0, p0 }, $currentPageListenerMethod
                        ${updatesPageStyleCall.instruction.opcode.name} { p0 }, ${updatesPageStyleCall.methodReference}
                        move-result v0
                        if-eqz v0, :done
                        iget-object v0, p0, $pageStyleProviderField
                        invoke-interface { v0 }, $pageStyleProviderMethod
                        move-result-object v0
                        check-cast v0, $pageStyleType
                        invoke-interface { v0, p0 }, $pageStyleMethod
                        :done
                        return-void
                    """
                )
            }
        } else {
            val onResumeMatch = paneFragmentOnResumeBefore2051Fingerprint(paneFragmentType).match()
            val navigatorField = onResumeMatch.instructionMatches[1].fieldReference
            val currentPageListenersField = onResumeMatch.instructionMatches[2].fieldReference
            val currentPageListenersMethod = onResumeMatch.instructionMatches[3].methodReference
            val currentPageObserversField = onResumeMatch.instructionMatches[4].fieldReference
            val currentPageObserversMethod = onResumeMatch.instructionMatches[5].methodReference

            paneFragmentOnStartBefore2051Fingerprint(paneFragmentType).let {
                val updatesPageStyleCall = it.instructionMatches[0]
                val pageStyleProviderField = it.instructionMatches[3].fieldReference
                val pageStyleProviderMethod = it.instructionMatches[4].methodReference
                val lifecycleOwnerMethod = it.instructionMatches[6].methodReference
                val pageStyleMethod = it.instructionMatches[8].methodReference

                mutableClassDefBy(paneFragmentType).addPatchInterface(
                    EXTENSION_PANE_FRAGMENT_INTERFACE,
                    "patch_onShown",
                    """
                        iget-object v0, p0, $navigatorField
                        iget-object v1, v0, $currentPageListenersField
                        invoke-virtual { v1, p0 }, $currentPageListenersMethod
                        iget-object v1, v0, $currentPageObserversField
                        invoke-virtual { v1, p0 }, $currentPageObserversMethod
                        ${updatesPageStyleCall.instruction.opcode.name} { p0 }, ${updatesPageStyleCall.methodReference}
                        move-result v0
                        if-eqz v0, :done
                        iget-object v0, p0, $pageStyleProviderField
                        invoke-interface { v0 }, $pageStyleProviderMethod
                        move-result-object v0
                        invoke-virtual { p0 }, $lifecycleOwnerMethod
                        move-result-object v1
                        invoke-interface { v0, v1 }, $pageStyleMethod
                        :done
                        return-void
                    """
                )
            }
        }

        ShortsPaneFragmentOnCreateViewFingerprint.classDef.interfaces.add(
            EXTENSION_SHORTS_PANE_FRAGMENT_INTERFACE
        )
        SearchResultsPaneFragmentOnCreateViewFingerprint.classDef.interfaces.add(
            EXTENSION_SEARCH_RESULTS_PANE_FRAGMENT_INTERFACE
        )

        if (showPageMatch != null) {
            val navigatorType = showPageMatch.classDef.type

            mutableClassDefBy(navigatorType).addPatchInterface(
                EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE,
                "patch_getBackStack",
                fragmentNavigatorBackStackFingerprint(navigatorType, fragmentType)
                    .instructionMatches[1].fieldReference
            )

            showPageMatch.method.apply {
                findInstructionIndicesReversedOrThrow(fragmentTransactionReplaceCall(fragmentType)).forEach { index ->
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

            mutableClassDefBy(navigatorType).addPatchInterface(
                EXTENSION_FRAGMENT_NAVIGATOR_INTERFACE,
                "patch_getBackStack",
                fragmentNavigatorBackStackLegacyFingerprint(
                    legacyShowPageMatch.classDef.type,
                    legacyShowPageMatch.method.name,
                    navigatorType
                ).instructionMatches[1].fieldReference
            )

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

        listOf(
            paneNavigatorShowPaneMatch,
            paneNavigatorShowPaneWithEndpointFingerprint(fragmentType).match()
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
                // as the method can reuse its register, that can also be above v15.
                addInstructions(
                    0,
                    "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->setPaneEntry(Ljava/lang/Object;)V"
                )
            }
        }
    }
}

val disableAutoFeedRefreshPatch = patch(
    name = "Disable auto feed refresh",
    description = "Adds options to stop the Home and Subscriptions feeds from refreshing automatically after they become outdated, " +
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
