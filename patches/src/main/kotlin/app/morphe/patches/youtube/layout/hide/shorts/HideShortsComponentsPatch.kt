/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/654
 * https://github.com/MorpheApp/morphe-patches/pull/1275
 * https://github.com/MorpheApp/morphe-patches/pull/4696
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 * https://github.com/MorpheApp/morphe-patches/pull/6164
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.shorts

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseProtoWithRegistry
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.switchesDialogPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.layout.shortsactionbuttons.shortsActionButtonsLayoutPatch
import app.morphe.patches.youtube.misc.commandrouter.CommandRouterExecuteCommandFingerprint
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.litho.observer.layoutReloadObserverPatch
import app.morphe.patches.youtube.misc.navigation.addBottomBarContainerHook
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_02_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_05_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_17_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_19_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.PushNotificationReceivedFingerprint
import app.morphe.util.indexOfFirstInstruction
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal val hideShortsAppShortcutOption = booleanOption(
    key = "hideShortsAppShortcut",
    default = false,
    title = "Hide Shorts app shortcut",
    description = "Permanently hides the shortcut to open Shorts when long pressing the app icon in your launcher."
)

internal val hideShortsWidgetOption = booleanOption(
    key = "hideShortsWidget",
    default = false,
    title = "Hide Shorts widget",
    description = "Permanently hides the launcher widget Shorts button."
)

private val hideShortsComponentsResourcePatch = patch {
    dependsOn(
        settingsPatch,
        versionCheckPatch
    )

    execute {
        val hideShortsAppShortcut by hideShortsAppShortcutOption
        val hideShortsWidget by hideShortsWidgetOption

        PreferenceScreen.SHORTS.addPreferences(
            PreferenceCategory(
                titleKey = "morphe_shorts_feed_category_title",
                preferences = buildSet {
                    // 20.26 has no horizontal carousels of Shorts.
                    if (is_20_51_or_greater) {
                        add(
                            switchesDialogPreference(
                                key = "morphe_disable_shorts_swiping",
                                preferences = setOf(
                                    SwitchPreference("morphe_disable_shorts_horizontal_swiping"),
                                    SwitchPreference("morphe_disable_shorts_vertical_swiping")
                                )
                            )
                        )
                    } else {
                        add(SwitchPreference("morphe_disable_shorts_vertical_swiping"))
                    }
                    add(SwitchPreference("morphe_hide_shorts_live_streams", titleKey = "morphe_hide_live_streams_title"))
                    // 20.26 receives no content type, so posts cannot be found.
                    if (is_20_51_or_greater) {
                        add(SwitchPreference("morphe_hide_shorts_posts"))
                    }
                }
            )
        )

        // Each category is ordered like the player shows its components.
        PreferenceScreen.SHORTS_PLAYER_BUTTONS.addPreferences(
            // Like fountain may no longer be used by YT anymore.
            //SwitchPreference("morphe_hide_shorts_like_fountain"),
            SwitchPreference("morphe_disable_shorts_double_tap_to_like"),
            SwitchPreference("morphe_hide_shorts_action_button_labels"),
            SwitchPreference("morphe_hide_shorts_like_button", titleKey = "morphe_hide_like_button_title"),
            SwitchPreference("morphe_hide_shorts_comments_button", titleKey = "morphe_hide_comments_button_title"),
            SwitchPreference("morphe_hide_shorts_save_button", titleKey = "morphe_hide_save_button_title"),
            SwitchPreference("morphe_hide_shorts_share_button", titleKey = "morphe_hide_share_button_title"),
            SwitchPreference("morphe_hide_shorts_remix_button", titleKey = "morphe_hide_remix_button_title"),
            SwitchPreference("morphe_hide_shorts_sound_button")
        )

        PreferenceScreen.SHORTS_PLAYER_OVERLAY.addPreferences(
            SwitchPreference("morphe_hide_shorts_gesture_hints"),
            SwitchPreference("morphe_hide_shorts_paused_overlay_buttons"),
            SwitchPreference("morphe_hide_shorts_navigation_bar", titleKey = "morphe_hide_navigation_bar_title")
        )

        PreferenceScreen.SHORTS_PLAYER_SUGGESTED_ACTIONS.addPreferences(
            SwitchPreference("morphe_hide_shorts_preview_comment", titleKey = "morphe_hide_comments_preview_comment_title"),
            SwitchPreference("morphe_hide_shorts_save_sound_button"),
            SwitchPreference("morphe_hide_shorts_use_sound_button"),
            SwitchPreference("morphe_hide_shorts_use_template_button"),
            SwitchPreference("morphe_hide_shorts_upcoming_button"),
            SwitchPreference("morphe_hide_shorts_effect_button"),
            SwitchPreference("morphe_hide_shorts_green_screen_button"),
            SwitchPreference("morphe_hide_shorts_hashtag_button"),
            SwitchPreference("morphe_hide_shorts_new_posts_button"),
            SwitchPreference("morphe_hide_shorts_shop_button", titleKey = "morphe_hide_shop_button_title"),
            SwitchPreference("morphe_hide_shorts_tagged_products"),
            SwitchPreference("morphe_hide_shorts_search_suggestions"),
            SwitchPreference("morphe_hide_shorts_super_thanks_button")
        )

        PreferenceScreen.SHORTS_PLAYER_VIDEO_DETAILS.addPreferences(
            SwitchPreference("morphe_hide_shorts_header", summary = true)
        )
        // Older versions receive the top bar as toolbar buttons, which are only Search and More.
        if (is_21_19_or_greater) {
            PreferenceScreen.SHORTS_PLAYER_VIDEO_DETAILS.addPreferences(
                SwitchPreference("morphe_hide_shorts_gemini_button"),
                SwitchPreference("morphe_hide_shorts_chat_button", titleKey = "morphe_hide_toolbar_chat_button_title")
            )
        }
        PreferenceScreen.SHORTS_PLAYER_VIDEO_DETAILS.addPreferences(
            SwitchPreference("morphe_hide_shorts_join_button", titleKey = "morphe_hide_join_button_title"),
            SwitchPreference("morphe_hide_shorts_subscribe_button", titleKey = "morphe_hide_subscribe_button_title"),
            SwitchPreference("morphe_hide_shorts_ai_button"),
            SwitchPreference("morphe_hide_shorts_auto_dubbed_label"),
            SwitchPreference("morphe_hide_shorts_new_label"),
            SwitchPreference("morphe_hide_shorts_trending_label"),
            SwitchPreference("morphe_hide_shorts_commission_label"),
            SwitchPreference("morphe_hide_shorts_location_label"),
            SwitchPreference("morphe_hide_shorts_channel_bar", titleKey = "morphe_hide_channel_bar_title"),
            SwitchPreference("morphe_hide_shorts_info_panel"),
            SwitchPreference("morphe_hide_shorts_full_video_link_label"),
            SwitchPreference("morphe_hide_shorts_video_title", titleKey = "morphe_hide_video_title_title"),
            SwitchPreference("morphe_hide_shorts_sound_metadata_label")
        )

        PreferenceScreen.SHORTS.addPreferences(
            switchesDialogPreference(
                key = "morphe_hide_shorts_where",
                titleKey = "morphe_hide_shorts_category_title",
                preferences = setOf(
                    SwitchPreference("morphe_hide_shorts_channel", titleKey = "morphe_hide_in_channel_page_title"),
                    SwitchPreference("morphe_hide_shorts_home"),
                    SwitchPreference("morphe_hide_shorts_notifications"),
                    SwitchPreference("morphe_hide_shorts_search", titleKey = "morphe_hide_in_search_results_title"),
                    SwitchPreference("morphe_hide_shorts_subscriptions"),
                    SwitchPreference("morphe_hide_shorts_video_description"),
                    SwitchPreference("morphe_hide_shorts_history", titleKey = "morphe_hide_in_watch_history_title")
                )
            ),

        )

        // Verify the file has the expected node, even if the patch option is off.
        resourceXml("res/xml/main_shortcuts.xml").use { shortcuts ->
            val shortsItem = shortcuts.elementByAttribute("android:shortcutId", "shorts-shortcut")

            if (hideShortsAppShortcut == true) {
                shortsItem.remove()
            }
        }

        resourceXml("res/layout/appwidget_two_rows.xml").use { widget ->
            val shortsItem = widget.elementByAttribute("android:id", "@id/button_shorts_container")

            if (hideShortsWidget == true) {
                shortsItem.remove()
            }
        }
    }
}

private const val EXTENSION_FILTER = "Lapp/morphe/extension/youtube/patches/components/ShortsFilter;"

val hideShortsComponentsPatch = patch(
    name = "Hide Shorts components",
    description = "Adds options to hide components related to Shorts."
) {
    dependsOn(
        commandRouterHookPatch,
        elementProtoParserHookPatch,
        engagementPanelHookPatch,
        fixProtoLibraryPatch,
        hideShortsComponentsResourcePatch,
        layoutReloadObserverPatch,
        lithoFilterPatch,
        lithoSpannableStringPatch,
        navigationBarHookPatch,
        shortsActionButtonsLayoutPatch,
        sharedExtensionPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    hideShortsAppShortcutOption()
    hideShortsWidgetOption()

    execute {
        addLithoFilter(EXTENSION_FILTER)
        setExtensionIsPatchIncluded(EXTENSION_FILTER)

        // The Shorts of a playlist use the same element as the Shorts of a channel.
        addBrowseIdHook("$EXTENSION_FILTER->setBrowseId(Ljava/lang/String;)V")

        // region Hide the Shorts header.

        // The header is hidden in the layout, and the app shows it after looking it up.
        ShortsStaticHeaderFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[2].index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_FILTER->hideShortsHeader(Landroid/view/View;)Landroid/view/View;
                        move-result-object v$register
                    """
                )
            }
        }

        // The header can also be an element, which the app adds to its own container.
        ShortsHeaderElementContainerFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_FILTER->hideShortsHeaderElement(Landroid/view/View;)V"
                )
            }
        }

        // endregion

        // region Hide the buttons of the top bar.

        if (is_21_19_or_greater) {
            hookElement("$EXTENSION_FILTER->hideTopBarButtons")
        }

        // endregion

        // region Hide the empty bar below a Short.

        // The container of the bar below a Short keeps its height when the filter hides the bar,
        // such as the comment bar, so the Short is shown above an empty black bar.
        if (is_20_51_or_greater) {
            resourceLiteral(
                ResourceType.ID, "reel_bottom_action_bar_container"
            ).matchAllMethodIndicesForEach { literalInstructionIndex ->
                val viewIndex = indexOfFirstInstruction(
                    literalInstructionIndex,
                    methodCall(name = "findViewById")
                ) + 1
                if (viewIndex <= 0 || getInstruction(viewIndex).opcode != Opcode.MOVE_RESULT_OBJECT) {
                    return@matchAllMethodIndicesForEach
                }
                val viewRegister = getInstruction<OneRegisterInstruction>(viewIndex).registerA

                addInstruction(
                    viewIndex + 1,
                    "invoke-static { v$viewRegister }, $EXTENSION_FILTER->hideEmptyBottomActionBar(Landroid/view/View;)V"
                )
            }
        }

        // endregion

        // region Show the navigation bar below the Shorts that show the comment bar instead of it.

        // The Shorts opened from a channel show the comment bar below them instead of the
        // navigation bar. When "Hide preview comment" hides the comment bar, nothing is shown
        // in place of the navigation bar. The navigation bar is kept for these Shorts.
        ShortsNavigationBarModeFingerprint.let {
            // Every read of the mode, such as by the Shorts pager and by the page of the Short.
            ShortsNavigationBarModeReadFingerprint.matchAll().forEach { match ->
                match.method.apply {
                    val modeIndex = match.instructionMatches.last().index
                    val modeRegister = getInstruction<TwoRegisterInstruction>(modeIndex).registerA

                    addInstructions(
                        modeIndex + 1,
                        """
                            invoke-static { v$modeRegister }, $EXTENSION_FILTER->getNavigationBarMode(I)I
                            move-result v$modeRegister
                        """
                    )

                    val configIndex = match.instructionMatches.first().index
                    val configRegister = getInstruction<TwoRegisterInstruction>(configIndex).registerB

                    addInstructionsAtControlFlowLabel(
                        configIndex,
                        "invoke-static { v$configRegister }, $EXTENSION_FILTER->setReelWatchConfig(Lcom/google/protobuf/MessageLite;)V"
                    )
                }
            }
        }

        // endregion

        // region Hide sound button.

        if (!is_21_05_or_greater) {
            resourceLiteral(
                ResourceType.DIMEN, "reel_player_right_pivot_v2_size"
            ).matchAllMethodIndicesForEach { literalInstructionIndex ->
                val targetIndex = indexOfFirstInstructionOrThrow(
                    literalInstructionIndex,
                    methodCall(name = "getDimensionPixelSize")
                ) + 1

                val sizeRegister = getInstruction<OneRegisterInstruction>(targetIndex).registerA

                addInstructions(
                    targetIndex + 1,
                    """
                        invoke-static { v$sizeRegister }, $EXTENSION_FILTER->getSoundButtonSize(I)I
                        move-result v$sizeRegister
                    """
                )
            }
        }

        // endregion

        // region Hide the navigation bar.

        // Set the bottom bar container view.
        addBottomBarContainerHook(
            descriptor = "$EXTENSION_FILTER->setBottomBarContainer(Landroid/view/View;)V",
            highPriority = true
        )

        // Set the pivotBar view.
        if (is_21_02_or_greater) {
            SetPivotBarVisibilityFingerprint
        } else {
            SetPivotBarVisibilityLegacyFingerprint
        }.let { result ->
            result.method.apply {
                val index = result.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_FILTER->" +
                            "setPivotBar(Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;)V",
                )
            }
        }

        // Hook to hide the pivotBar when the Shorts player is opened.
        ReelWatchFragmentInitPlaybackFingerprint.instructionMatches.last().getMethodCalled()
            .addInstruction(
                0,
                "invoke-static { p1 }, $EXTENSION_FILTER->hidePivotBar(Ljava/lang/String;)V",
            )

        // Hide the bottom bar container of the Shorts player.
        (if (is_21_49_or_greater) {
            ShortsBottomBarContainerHeightFingerprint
        } else {
            ShortsBottomBarContainerFingerprint
        }).let {
            it.method.apply {
                val targetIndex = it.instructionMatches.last().index
                val heightRegister = getInstruction<OneRegisterInstruction>(targetIndex).registerA

                addInstructions(
                    targetIndex + 1,
                    """
                        invoke-static { v$heightRegister }, $EXTENSION_FILTER->getNavigationBarHeight(I)I
                        move-result v$heightRegister
                    """
                )
            }
        }

        // endregion

        // region Disable double-tap to like.

        if (is_21_51_or_greater) {
            // Forget the first tap, so the second tap is the first tap of another double tap.
            DoubleTapToLikeLogicFingerprint.let {
                it.method.addInstructions(
                    it.instructionMatches[3].index,
                    """
                        const/4 t0, 0x1
                        invoke-static { t0 }, $EXTENSION_FILTER->allowDoubleTapToLike(Z)Z
                        move-result t0
                        if-nez t0, :allow_double_tap
                        const/4 t0, 0x0
                        iput-object t0, p0, ${it.instructionMatches[4].fieldReference}
                        iput-boolean t0, p0, ${it.instructionMatches[6].fieldReference}
                        :allow_double_tap
                        nop
                    """
                )
            }
        } else {
            DoubleTapToLikeLogicLegacyFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.last().index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_FILTER->allowDoubleTapToLike(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // endregion

        // region Double tap on the sound of a Short likes it instead of opening the page of the sound.

        ShortsPlayerTouchEventFingerprint.matchAll().forEach {
            it.classDef.apply {
                addMethod(
                    name = "dispatchTouchEvent",
                    returnType = "Z",
                    parameters = listOf("Landroid/view/MotionEvent;"),
                    smali = """
                        invoke-static { p0, p1 }, $EXTENSION_FILTER->onPlayerTouch(Landroid/view/View;Landroid/view/MotionEvent;)Z
                        move-result v0
                        if-nez v0, :handled
                        invoke-super { p0, p1 }, $superclass->dispatchTouchEvent(Landroid/view/MotionEvent;)Z
                        move-result v0
                        :handled
                        return v0
                    """
                )
            }
        }

        // Commands of Elements components, such as of the sound label, are run by the command router.
        CommandRouterExecuteCommandFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1, p2 }, $EXTENSION_FILTER->delaySoundPage(Lcom/google/protobuf/MessageLite;Ljava/util/Map;)Z
                move-result t0
                if-eqz t0, :run_command
                return-void
                :run_command
                nop
            """
        )

        // endregion

        // region Disable vertical swiping.

        // Only touches and mouse wheels see a pager that cannot scroll vertically. Scrolls that the app starts,
        // such as autoplay going to the next Short, check the layout manager as well and still work.
        arrayOf(
            RecyclerViewOnInterceptTouchEventFingerprint,
            RecyclerViewOnTouchEventFingerprint,
            RecyclerViewOnGenericMotionEventFingerprint
        ).forEach { fingerprint ->
            fingerprint.method.apply {
                val recyclerViewRegister = getInstruction<TwoRegisterInstruction>(
                    fingerprint.instructionMatches[2].index
                ).registerB
                val moveResultIndex = fingerprint.instructionMatches[4].index
                val canScrollVerticallyRegister =
                    getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

                addInstructions(
                    moveResultIndex + 1,
                    """
                        instance-of t0, v$recyclerViewRegister, $REEL_RECYCLER_VIEW_CLASS
                        if-eqz t0, :not_shorts_pager
                        invoke-static { v$canScrollVerticallyRegister }, $EXTENSION_FILTER->allowVerticalSwiping(Z)Z
                        move-result v$canScrollVerticallyRegister
                        :not_shorts_pager
                        nop
                    """
                )
            }
        }

        SwipeRefreshLayoutCanChildScrollUpFingerprint.let {
            val childField = it.instructionMatches.first().fieldReference

            it.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_FILTER->disablePullToRefresh()Z
                    move-result v0
                    if-eqz v0, :pull_to_refresh_allowed
                    iget-object v0, p0, $childField
                    instance-of v0, v0, $REEL_RECYCLER_VIEW_CLASS
                    if-eqz v0, :pull_to_refresh_allowed
                    const/4 v0, 0x1
                    return v0
                    :pull_to_refresh_allowed
                    nop
                """
            )
        }

        // endregion

        // region Filter the Shorts sequence.

        // The live streams, posts and surveys are removed from the sequence responses,
        // because hiding their components would leave empty pages.
        // Some Shorts of the Shorts sequence are the first page of a carousel of Shorts
        // that are swiped horizontally. The params of the carousel are removed,
        // so these Shorts are regular Shorts.
        val reelSequenceResponseFingerprint = if (is_21_23_or_greater) ReelSequenceResponseFingerprint
            else ReelSequenceResponseLegacyFingerprint

        reelSequenceResponseFingerprint.method.apply {
            val responseType = parameterTypes.first().toString()

            // The registry is needed to parse the endpoint extensions of the commands.
            val filterSequenceResponseMethod = reelSequenceResponseFingerprint.classDef.addMethod(
                name = "patch_filterSequenceResponse",
                accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                parameters = listOf(responseType),
                returnType = responseType,
                smali = """
                    invoke-static { p0 }, $EXTENSION_FILTER->filterSequenceResponse(Lcom/google/protobuf/MessageLite;)[B
                    move-result-object v0
                    if-eqz v0, :keep_response
                    ${parseProtoWithRegistry(responseType, "v0", "v1", "v2")}
                    check-cast v0, $responseType
                    return-object v0
                    :keep_response
                    return-object p0
                """
            )

            addInstructions(
                0,
                """
                    invoke-static { p1 }, $filterSequenceResponseMethod
                    move-result-object p1
                """
            )
        }

        // endregion

        // region Hide Shorts gesture hints.

        if (is_21_17_or_greater) {
            listOf(
                ReelSpeedmasterEduContainerFingerprint,
                SpeedmasterIndicatorChipFingerprint
            ).forEach { fingerprint ->
                fingerprint.let { match ->
                    match.method.apply {
                        val invokeIndex = match.instructionMatches.last().index
                        val viewStubRegister = getInstruction<FiveRegisterInstruction>(invokeIndex).registerC

                        addInstruction(
                            invokeIndex + 1,
                            "invoke-static { v$viewStubRegister }, $EXTENSION_FILTER->hideGestureHints(Landroid/view/View;)V"
                        )
                    }
                }
            }
        }

        // endregion

        // region Hide Shorts push notifications.

        PushNotificationReceivedFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p2 }, $EXTENSION_FILTER->hideShortsNotification(Lcom/google/protobuf/MessageLite;)Z
                move-result v0
                if-eqz v0, :show
                return-void
                :show
                nop
            """
        )

        // The notification library of Google shows most of the notifications, without calling the method above.
        // It does not show a notification that has no notification channel.
        val payloadField = NotificationThreadToStringFingerprint.instructionMatches.last()
            .instruction.getReference<FieldReference>()!!

        NotificationThreadChannelFingerprint.let {
            it.method.apply {
                val channelIndex = it.instructionMatches[1].index
                val channelRegister = getInstruction<OneRegisterInstruction>(channelIndex).registerA
                val threadRegister = getInstruction<FiveRegisterInstruction>(channelIndex - 1).registerD
                val payloadRegister = findFreeRegister(channelIndex + 1, channelRegister, threadRegister)

                addInstructions(
                    channelIndex + 1,
                    """
                        iget-object v$payloadRegister, v$threadRegister, $payloadField
                        invoke-static { v$channelRegister, v$payloadRegister }, $EXTENSION_FILTER->hideShortsNotificationThread(Ljava/lang/String;Lcom/google/protobuf/MessageLite;)Ljava/lang/String;
                        move-result-object v$channelRegister
                    """
                )
            }
        }

        // endregion

        // region Hide the components of the player overlay drawn with RenderNext.

        hookElement("$EXTENSION_FILTER->hidePlayerOverlayComponents")

        // endregion

        // region Hide action button labels.

        // The action buttons are then moved closer together by shortsActionButtonsLayoutPatch.
        hookLithoSpannableString(EXTENSION_FILTER)

        // endregion
    }
}
