/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

@file:Suppress("SpellCheckingInspection")

package app.morphe.patches.youtube.layout.miniplayer

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.shared.misc.videoformat.hookAdaptiveFormat
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_37_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_17_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_32_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_39_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_43_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.SeekbarOnDrawFingerprint
import app.morphe.patches.youtube.shared.hookVideoIntentInterceptor
import app.morphe.patches.youtube.shared.openVideoIntentPatch
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.format.videoFormatPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.indexOfFirstLiteralInstructionOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/MiniplayerPatch;"
internal const val MINIMAL_EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/MinimalMiniplayerPatch;"
private const val CORNER_CONTROLLER_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/MiniplayerPatch$MiniplayerCornerController;"
internal const val MINIMAL_BOUNDS_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/MinimalMiniplayerPatch$MiniplayerBoundsController;"

val miniplayerPatch = patch(
    name = "Miniplayer",
    description = "Adds options to change the in-app minimized player. " +
            "Patching 21.28.208 and lower has more miniplayer types to choose from."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTypeHookPatch,
        startVideoInformerPatch,
        versionCheckPatch,
        playerOverlayButtonsHookPatch,
        videoFormatPatch,
        openVideoIntentPatch,
        commandRouterHookPatch,
        videoInformationPatch,
        fixProtoLibraryPatch,
        mediaSessionHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        val preferences = mutableSetOf<BasePreference>()

        if (is_20_37_or_greater) {
            // 21.29 removed all modern miniplayers except modern 4
            if (!is_21_29_or_greater) {
                preferences += ListPreference("morphe_miniplayer_type")
            } else {
                // Only modern 4 is left, plus the minimal bar and modern 3 rebuilt on top of it.
                preferences += ListPreference(
                    key = "morphe_miniplayer_type",
                    entriesKey = "morphe_miniplayer_type_21_29_entries",
                    entryValuesKey = "morphe_miniplayer_type_21_29_entry_values"
                )
                preferences += SwitchPreference("morphe_miniplayer_footer", summary = true)
                preferences += TextPreference(
                    "morphe_miniplayer_footer_width",
                    tag = "app.morphe.extension.youtube.settings.preference.MiniplayerFooterWidthPreference",
                    inputType = InputType.NUMBER
                )
                preferences += SwitchPreference("morphe_miniplayer_drag_corners", summary = true)
                // TODO: Eventually remove this.
                //       Tell stable users upgrading from 21.23 where the other miniplayers went.
                if (!is_21_31_or_greater) {
                    preferences += NonInteractivePreference(
                        key = "morphe_miniplayer_not_available",
                        selectable = false
                    )
                }
            }
        } else {
            preferences += ListPreference(
                key = "morphe_miniplayer_type",
                entriesKey = "morphe_miniplayer_type_legacy_20_03_entries",
                entryValuesKey = "morphe_miniplayer_type_legacy_20_03_entry_values"
            )
        }

        if (is_21_30_or_greater) {
            installPlaybackSessionHooks()
            copyResources("miniplayer", ResourceGroup("drawable", "morphe_miniplayer_restore_badge.xml"))
            preferences += SwitchPreference("morphe_miniplayer_restore_session", summary = true)
        }
        preferences += SwitchPreference("morphe_miniplayer_disable_resuming", summary = true)
        preferences += SwitchPreference("morphe_miniplayer_hide_title")
        preferences += SwitchPreference("morphe_miniplayer_swipe_up_expand", summary = true)
        preferences += SwitchPreference("morphe_miniplayer_docked", summary = true)
        preferences += SwitchPreference("morphe_miniplayer_disable_rounded_corners")
        preferences += SwitchPreference("morphe_miniplayer_hide_overlay_buttons")
        if (!is_21_32_or_greater) {
            preferences += TextPreference("morphe_miniplayer_width_dip", inputType = InputType.NUMBER)
        }
        if (!is_21_29_or_greater) {
            preferences += seekBarPreference("morphe_miniplayer_opacity", summaryKey = "morphe_opacity_summary")
        }
        if (is_21_29_or_greater) {
            preferences += PreferenceCategory(
                key = "morphe_miniplayer_classic_category",
                titleKey = "morphe_miniplayer_type_classic",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_miniplayer_classic_next"),
                    ListPreference(
                        key = "morphe_miniplayer_classic_next_position",
                        entriesKey = "morphe_miniplayer_classic_position_entries",
                        entryValuesKey = "morphe_miniplayer_classic_position_entry_values"
                    ),
                    SwitchPreference("morphe_miniplayer_classic_previous"),
                    ListPreference(
                        key = "morphe_miniplayer_classic_previous_position",
                        entriesKey = "morphe_miniplayer_classic_position_entries",
                        entryValuesKey = "morphe_miniplayer_classic_position_entry_values"
                    ),
                    SwitchPreference("morphe_miniplayer_classic_close"),
                    ListPreference(
                        key = "morphe_miniplayer_classic_close_position",
                        entriesKey = "morphe_miniplayer_classic_position_entries",
                        entryValuesKey = "morphe_miniplayer_classic_position_entry_values"
                    ),
                    ListPreference(
                        key = "morphe_miniplayer_classic_play_position",
                        entriesKey = "morphe_miniplayer_classic_position_entries",
                        entryValuesKey = "morphe_miniplayer_classic_position_entry_values",
                        tag = EXPLAINED_LIST_PREFERENCE
                    ),
                    SwitchPreference("morphe_miniplayer_classic_progress"),
                    seekBarPreference("morphe_miniplayer_classic_opacity", summaryKey = "morphe_opacity_summary")
                )
            )
        }
        preferences += PreferenceCategory(
            key = "morphe_miniplayer_dragging_category",
            sorting = PreferenceScreenPreference.Sorting.UNSORTED,
            preferences = setOf(
                SwitchPreference("morphe_miniplayer_disable_drag_and_drop", summary = true),
                SwitchPreference("morphe_miniplayer_snap_to_sides", summary = true),
                SwitchPreference("morphe_miniplayer_disable_auto_move_on_scroll", summary = true),
                SwitchPreference("morphe_miniplayer_disable_horizontal_drag", summary = true),
                SwitchPreference("morphe_miniplayer_disable_horizontal_drag_playback", summary = true),
                SwitchPreference("morphe_miniplayer_disable_horizontal_reposition", summary = true)
            )
        )

        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_miniplayer_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = preferences
            )
        )
        PreferenceScreen.GLASS_PLACES.addPreferences(
            SwitchPreference("morphe_miniplayer_glass", titleKey = "morphe_miniplayer_screen_title", summary = true),
            SwitchPreference("morphe_miniplayer_tab_glass", summary = true)
        )

        fun MutableMethod.insertMiniplayerBooleanOverride(index: Int, methodName: String) {
            val register = getInstruction<OneRegisterInstruction>(index).registerA
            addInstructions(
                index,
                """
                    invoke-static {v$register}, $EXTENSION_CLASS->$methodName(Z)Z
                    move-result v$register
                """
            )
        }

        fun Method.findReturnIndicesReversed() = findInstructionIndicesReversedOrThrow(Opcode.RETURN)

        /**
         * Adds an override to force legacy tablet miniplayer to be used or not used.
         */
        fun MutableMethod.insertLegacyTabletMiniplayerOverride(index: Int) {
            insertMiniplayerBooleanOverride(index, "getLegacyTabletMiniplayerOverride")
        }

        fun Fingerprint.insertMiniplayerFeatureFlagBooleanOverride(
            literal: Long,
            extensionMethod: String,
        ) = method.insertLiteralOverride(
            literal,
            "$EXTENSION_CLASS->$extensionMethod(Z)Z"
        )

        // region Open videos after the player is dismissed.

        // Without this the screen stays covered by the scrim of the dismissed player, which takes all the touches.
        hookVideoIntentInterceptor("Lapp/morphe/extension/youtube/patches/LoadVideoPatch;", "openVideoAfterDismiss")

        // endregion

        // region Disable resuming miniplayer (Continue watching)

        // Only skip the resume branch of the command. Other show miniplayer commands,
        // such as "Play next in queue" from the feed when no video is open, still work.
        (if (is_21_43_or_greater) {
            ShowMiniplayerCommandFingerprint to 2
        } else if (is_21_42_or_greater) {
            ShowMiniplayerCommandLegacy2142Fingerprint to 1
        } else {
            ShowMiniplayerCommandLegacyFingerprint to 3
        }).let { (fingerprint, matchIndex) ->
            fingerprint.method.apply {
                val index = fingerprint.instructionMatches[matchIndex].index + 1

                addInstructions(
                    index,
                    """
                        invoke-static {}, $EXTENSION_CLASS->disableResumingStartupMiniPlayer()Z
                        move-result t0
                        if-eqz t0, :show_resuming_miniplayer
                        return-void
                        :show_resuming_miniplayer
                        nop
                    """
                )
            }
        }

        // endregion

        // Fix the fullscreen button tint when the minimal miniplayer type is selected.
        // The minimal type forces a theme where ytOverlayButtonPrimary resolves to gray
        // instead of white, making the fullscreen button appear gray instead of white.
        if (!is_21_29_or_greater) {
            addPlayerBottomButton(
                extensionClass = EXTENSION_CLASS,
                extensionMethod = "fixMinimalMiniplayerFullscreenButtonTint"
            )
        }

        // region Enable tablet miniplayer.
        // Parts of the YT code is removed in 20.37+ and the legacy player no longer works.

        if (!is_20_37_or_greater) {
            MiniplayerOverrideNoContextFingerprint.method.apply {
                findReturnIndicesReversed().forEach { index ->
                    insertLegacyTabletMiniplayerOverride(
                        index
                    )
                }
            }

            // endregion

            // region Legacy tablet miniplayer hooks.
            MiniplayerOverrideFingerprint.instructionMatches.last().getMethodCalled().apply {
                findReturnIndicesReversed().forEach { index ->
                    insertLegacyTabletMiniplayerOverride(index)
                }
            }

            MiniplayerResponseModelSizeCheckFingerprint.let {
                it.method.insertLegacyTabletMiniplayerOverride(it.instructionMatches.last().index)
            }
        }

        // endregion

        // region Enable modern miniplayer.

        if (!is_21_29_or_greater) {
            MiniplayerModernConstructorFingerprint.classDef.methods.forEach {
                it.apply {
                    if (AccessFlags.CONSTRUCTOR.isSet(accessFlags)) {
                        val iPutIndex = indexOfFirstInstructionOrThrow(
                            fieldAccess(
                                opcode = Opcode.IPUT,
                                type = "I"
                            )
                        )

                        val register = getInstruction<TwoRegisterInstruction>(iPutIndex).registerA
                        addInstructionsAtControlFlowLabel(
                            iPutIndex,
                            """
                                invoke-static { v$register }, $EXTENSION_CLASS->getModernMiniplayerOverrideType(I)I
                                move-result v$register
                            """
                        )
                    } else {
                        findReturnIndicesReversed().forEach { index ->
                            insertMiniplayerBooleanOverride(index, "getModernMiniplayerOverride")
                        }
                    }
                }
            }

            MiniplayerModernConstructorFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    MINIPLAYER_MODERN_FEATURE_LEGACY_KEY,
                    "$EXTENSION_CLASS->getModernMiniplayerOverride(Z)Z"
                )
            }

            MiniplayerModernConstructorFingerprint.insertMiniplayerFeatureFlagBooleanOverride(
                MINIPLAYER_DOUBLE_TAP_FEATURE_KEY,
                "getMiniplayerDoubleTapAction",
            )
        }

        if (!is_21_30_or_greater) {
            MiniplayerModernConstructorFingerprint.insertMiniplayerFeatureFlagBooleanOverride(
                MINIPLAYER_DRAG_DROP_FEATURE_KEY,
                "getMiniplayerDragAndDrop",
            )
        } else {
            MiniplayerDragAndDropFingerprint.let {
                it.method.apply {
                    val instructionIndex = it.instructionMatches.last().index
                    val instructionRegister = getInstruction<OneRegisterInstruction>(
                        instructionIndex
                    ).registerA

                    addInstructionsAtControlFlowLabel(
                        instructionIndex + 1,
                        """
                            invoke-static { v$instructionRegister }, $EXTENSION_CLASS->getMiniplayerDragAndDrop(I)Z
                            move-result t0
                            if-eqz t0, :get_drag_and_drop
                            const/4 t0, 0
                            return t0
                            :get_drag_and_drop
                            nop
                        """
                    )
                }
            }
        }

        MiniplayerModernFeatureFingerprint.insertMiniplayerFeatureFlagBooleanOverride(
            MINIPLAYER_MODERN_FEATURE_KEY,
            "getModernFeatureFlagsActiveOverride",
        )

        if (!is_21_32_or_greater) {
            MiniplayerModernConstructorFingerprint.method.apply {
                val literalIndex = indexOfFirstLiteralInstructionOrThrow(
                    MINIPLAYER_INITIAL_SIZE_FEATURE_KEY
                )
                val targetIndex = indexOfFirstInstructionOrThrow(
                    literalIndex, Opcode.LONG_TO_INT
                )
                val register = getInstruction<OneRegisterInstruction>(targetIndex).registerA

                addInstructions(
                    targetIndex + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getMiniplayerDefaultSize(I)I
                        move-result v$register
                    """
                )
            }

            // Override a minimum size constant.
            MiniplayerMinimumSizeFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[1].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    // Smaller sizes can be used, but the miniplayer will always start in size 170 if set any smaller.
                    // The 170 initial limit probably could be patched to allow even smaller initial sizes,
                    // but 170 is already half the horizontal space and smaller does not seem useful.
                    replaceInstruction(index, "const/16 v$register, 170")
                }
            }
        }

        if (!is_21_30_or_greater) {
            MiniplayerModernConstructorFingerprint.insertMiniplayerFeatureFlagBooleanOverride(
                MINIPLAYER_ROUNDED_CORNERS_FEATURE_KEY,
                "getRoundedCorners",
            )
        } else {
            (if (is_21_45_or_greater) {
                MiniplayerRoundedCornersFingerprint
            } else if (is_21_44_or_greater) {
                MiniplayerRoundedCorners2144Fingerprint
            } else {
                MiniplayerRoundedCornersLegacyFingerprint
            }).let {
                it.method.apply {
                    val index = it.instructionMatches.last().index

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static {}, $EXTENSION_CLASS->getRoundedCorners()Z
                            move-result t0
                            if-nez t0, :get_rounded_corners
                        """,
                        ExternalLabel("get_rounded_corners", getInstruction(index + 1))
                    )
                }

            }
        }

        //$EXTENSION_CLASS

        MiniplayerOnCloseHandlerFingerprint.matchAll().forEach {
            // 21.30+ inlines the flag lookup and must patch ~2 places.
            it.method.insertLiteralOverride(
                MINIPLAYER_DISABLED_FEATURE_KEY,
                "$EXTENSION_CLASS->getMiniplayerOnCloseHandler(Z)Z"
            )
        }

        // The search results page uses its own flag, so going back to it shows the miniplayer.
        SearchMiniplayerOnCloseHandlerFingerprint.matchAll().forEach {
            it.method.insertLiteralOverride(
                MINIPLAYER_DISABLED_SEARCH_FEATURE_KEY,
                "$EXTENSION_CLASS->getMiniplayerOnCloseHandler(Z)Z"
            )
        }

        // region Horizontal drag
        if (!is_21_30_or_greater) {
            MiniplayerModernConstructorFingerprint.insertMiniplayerFeatureFlagBooleanOverride(
                MINIPLAYER_HORIZONTAL_DRAG_FEATURE_KEY,
                "getHorizontalDrag",
            )
        } else {
            MiniplayerOffscreenRectValidatorFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->getHorizontalDrag()Z
                    move-result v0
                    if-eqz v0, :disable_offscreen_miniplayer
                    const/4 v0, 0x0
                    return v0
                    :disable_offscreen_miniplayer
                    nop
                """
            )
        }

        MiniplayerOffscreenHandlerFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index

                addInstructions(
                    index + 1,
                    """
                        invoke-static { }, $EXTENSION_CLASS->getHorizontalDrag()Z
                        move-result t0
                        if-eqz t0, :disable_offscreen_handler
                        return-void
                        :disable_offscreen_handler
                        nop
                    """
                )
            }
        }

        // endregion

        // region Snap to sides and keep the position when scrolling.

        val snapToCornerFingerprint = if (is_21_46_or_greater) {
            MiniplayerSnapToCornerFingerprint
        } else {
            MiniplayerSnapToCornerLegacyFingerprint
        }

        MiniplayerOffscreenHandlerFingerprint.classDef.apply {
            val miniplayerRectField = MiniplayerOffscreenHandlerFingerprint.instructionMatches.first().fieldReference
            addPatchInterface(
                CORNER_CONTROLLER_INTERFACE,
                "patch_getMiniplayerRect",
                miniplayerRectField
            )

            // The end of the running animation, or the rect the miniplayer has now.
            val destinationField = MiniplayerAnimateToFingerprint.instructionMatches[0].fieldReference
            val animatorField = MiniplayerAnimateToFingerprint.instructionMatches[2].fieldReference
            addPatchInterface(
                CORNER_CONTROLLER_INTERFACE,
                "patch_getMiniplayerDestinationRect",
                """
                    iget-object v0, p0, $animatorField
                    invoke-virtual { v0 }, Landroid/animation/ValueAnimator;->isRunning()Z
                    move-result v0
                    if-eqz v0, :not_animating
                    iget-object v0, p0, $destinationField
                    return-object v0
                    :not_animating
                    iget-object v0, p0, $miniplayerRectField
                    return-object v0
                """
            )

            // The corner index is the ordinal of the corner enum.
            val cornerRectMethod = snapToCornerFingerprint.instructionMatches.first().methodReference
            val cornerType = cornerRectMethod.parameterTypes.single()
            addPatchInterface(
                CORNER_CONTROLLER_INTERFACE,
                "patch_getCornerRect",
                """
                    invoke-static { }, $cornerType->values()[$cornerType
                    move-result-object v0
                    aget-object v0, v0, p1
                    invoke-virtual { p0, v0 }, $cornerRectMethod
                    move-result-object v0
                    return-object v0
                """
            )
        }

        fun Fingerprint.addCornerControllerHook(rectMatchIndex: Int, extensionMethod: String) {
            method.apply {
                val index = instructionMatches[rectMatchIndex].index
                val rectRegister = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { p0, v$rectRegister }, $EXTENSION_CLASS->" +
                            "$extensionMethod($CORNER_CONTROLLER_INTERFACE Landroid/graphics/Rect;)V"
                )
            }
        }

        snapToCornerFingerprint.addCornerControllerHook(1, "snapToSide")
        MiniplayerLayoutFingerprint.addCornerControllerHook(1, "keepPositionOnLayout")
        MiniplayerBottomBarChangeFingerprint.addCornerControllerHook(1, "keepPositionOnBottomBarChange")

        // Fling velocity, to snap to where a fling is going.
        MiniplayerFlingFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow {
                opcode == Opcode.RETURN || opcode == Opcode.RETURN_VOID
            }.forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { }, $EXTENSION_CLASS->clearFlingVelocity()V"
                )
            }

            val velocityYParameter = parameterTypes.size
            addInstruction(
                0,
                "invoke-static/range { p${velocityYParameter - 1} .. p$velocityYParameter }, " +
                        "$EXTENSION_CLASS->setFlingVelocity(FF)V"
            )
        }

        // endregion

        // region Width after the window gets larger.

        // The miniplayer gets smaller if it does not fit in the window, such as a floating window or
        // split screen, but it stays small after the window gets larger again.
        MiniplayerLayoutWidthFingerprint.let {
            it.instructionMatches[3].getMethodCalled().apply {
                findReturnIndicesReversed().forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-static { v$register }, $EXTENSION_CLASS->onDefaultWidthCalculated(I)V"
                    )
                }
            }

            it.method.apply {
                val widthIndex = it.instructionMatches.first().index
                val widthRegister = getInstruction<TwoRegisterInstruction>(widthIndex).registerA

                addInstructions(
                    widthIndex + 1,
                    """
                        invoke-static { v$widthRegister }, $EXTENSION_CLASS->getMiniplayerWidthToFit(I)I
                        move-result v$widthRegister
                    """
                )

                addInstruction(
                    0,
                    "invoke-static { p1, p2 }, $EXTENSION_CLASS->onMiniplayerLayout(II)V"
                )
            }
        }

        // endregion

        // region List rebuilt after exiting fullscreen.

        // After an orientation change a list is detached and attached again the next time its
        // size changes, and it is empty for a frame. Exiting fullscreen brings the list back
        // unchanged, and the rebuild otherwise happens later, such as when scrolling the watch
        // page or when the home is laid out again after minimizing the player.
        ListLayoutChangeFingerprint.let {
            val pendingField = it.instructionMatches[8].fieldReference

            // Orientation the last size of the list was laid out in.
            val sizeOrientationField = ImmutableField(
                it.classDef.type,
                "patch_sizeOrientation",
                "I",
                AccessFlags.PUBLIC.value,
                null,
                null,
                null
            ).toMutable()
            it.classDef.fields.add(sizeOrientationField)

            it.method.apply {
                // New size, kept as the last width and height.
                val sizeKeptIndex = it.instructionMatches[7].index + 1

                addInstructions(
                    sizeKeptIndex,
                    """
                        invoke-static { p1 }, $EXTENSION_CLASS->getListOrientation(Landroid/view/View;)I
                        move-result t0
                        iput t0, p0, $sizeOrientationField
                    """
                )

                // Same size, before the list is attached. The controller register is reused there.
                val sameSizeIndex = indexOfFirstInstructionReversedOrThrow(
                    it.instructionMatches[5].index,
                    Opcode.IGET_OBJECT
                )

                addInstructionsAtControlFlowLabel(
                    sameSizeIndex,
                    """
                        iget-boolean t0, p0, $pendingField
                        iget t1, p0, $sizeOrientationField
                        invoke-static { p1, t0, t1 }, $EXTENSION_CLASS->getListRebuildPending(Landroid/view/View;ZI)Z
                        move-result t0
                        iput-boolean t0, p0, $pendingField
                    """
                )
            }
        }

        // endregion

        if (!is_21_30_or_greater) {
            MiniplayerModernConstructorFingerprint.insertMiniplayerFeatureFlagBooleanOverride(
                MINIPLAYER_ANIMATED_EXPAND_FEATURE_KEY,
                "getMaximizeAnimation",
            )
        } else {
            MiniplayerAnimatedExpandFingerprint.let {
                it.method.apply {
                    val insertIndex = it.instructionMatches.first().index
                    val labelIndex = it.instructionMatches.last().index

                    addInstructionsAtControlFlowLabel(
                        insertIndex,
                        """
                            invoke-static { }, $EXTENSION_CLASS->getMaximizeAnimation()Z
                            move-result t0
                            if-eqz t0, :get_maximize_animation
                        """,
                        ExternalLabel("get_maximize_animation", getInstruction(labelIndex))
                    )
                }
            }
        }

        if (is_21_42_or_greater) {
            // All the ways to leave the miniplayer off screen end here, also those of the second controller.
            MiniplayerOffscreenPlaybackFingerprint.method.addInstructions(
                0,
                """
                    if-eqz p1, :pause_playback_with_horizontal_drag
                    invoke-static { }, $EXTENSION_CLASS->pausePlaybackWithHorizontalDrag()Z
                    move-result v0
                    if-eqz v0, :pause_playback_with_horizontal_drag
                    return-void
                    :pause_playback_with_horizontal_drag
                    nop
                """
            )
        } else {
            // After the corner is updated, or snapping uses the corner from before the drag.
            MiniplayerHorizontalDragAnimationEndFingerprint.let {
                val insertIndex = it.instructionMatches.first().index + 1

                it.method.addInstructions(
                    insertIndex,
                    """
                        invoke-static { }, $EXTENSION_CLASS->pausePlaybackWithHorizontalDrag()Z
                        move-result t0
                        if-eqz t0, :pause_playback_with_horizontal_drag
                        return-void
                        :pause_playback_with_horizontal_drag
                        nop
                    """
                )
            }
        }

        MiniplayerHorizontalRepositionFingerprint.method.apply {
            val previousRectParamFieldAccess = MiniplayerRectDragFieldsNameFingerprint.instructionMatches[1]
                .getInstruction<ReferenceInstruction>().reference

            addInstructions(
                0,
                """
                    iget-object v0, p0, $previousRectParamFieldAccess
                    invoke-static { p1, v0 }, $EXTENSION_CLASS->blockOffscreenMiniplayerHorizontalReposition(Landroid/graphics/Rect;Landroid/graphics/Rect;)Landroid/graphics/Rect;
                    move-result-object p1
                """
            )
        }

        NextGenWatchLayoutOnInterceptTouchEventFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->" +
                    "enableOffScreenMiniplayerButtonPressed(Landroid/view/MotionEvent;)V"
        )

        NextGenWatchLayoutOnLayoutFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, Lapp/morphe/extension/youtube/patches/MiniplayerTabGlassPatch;->" +
                    "onWatchLayout(Landroid/view/ViewGroup;)V"
        )

        // endregion

        // region fix minimal miniplayer using the wrong pause/play bold icons.

        if (is_20_31_or_greater && !is_21_29_or_greater) {
            if (is_21_17_or_greater) {
                // 21.17+ removed the code to set the non-bold miniplayer pause/play icon,
                // and removed the non bold yt_fill_pause_white_36 icons.
                MiniplayerSetIconsFingerprint.let {
                    it.method.apply {
                        val setImageDrawableIndex = it.instructionMatches.first().index

                        addInstruction(
                            setImageDrawableIndex + 1,
                            "invoke-static { p0, p2 }, $EXTENSION_CLASS->" +
                                    "overrideMiniplayerActionButtonDrawable(Landroid/widget/ImageView;I)V",
                        )
                    }
                }
            } else {
                // Fix bold icons always shown for 20.31 to 21.16
                MiniplayerSetIconsLegacyFingerprint.method.apply {
                    findInstructionIndicesReversedOrThrow(
                        methodCall(
                            opcode = Opcode.INVOKE_INTERFACE,
                            returnType = "Z",
                            parameters = listOf()
                        )
                    ).forEach { index ->
                        val register = getInstruction<OneRegisterInstruction>(index + 1).registerA

                        addInstructions(
                            index + 2,
                            """
                                invoke-static { v$register }, $EXTENSION_CLASS->allowBoldIcons(Z)Z
                                move-result v$register
                            """
                        )
                    }
                }
            }
        }

        // endregion

        // region Add hooks to hide modern miniplayer buttons.

        val fingerprints = mutableListOf(
            MiniplayerModernExpandButtonFingerprint to "hideMiniplayerExpandClose",
            MiniplayerModernCloseButtonFingerprint to "hideMiniplayerExpandClose",
            MiniplayerModernActionButtonFingerprint to "hideMiniplayerActionButton",
        )
        if (!is_21_29_or_greater) {
            fingerprints += MiniplayerModernOverlayViewFingerprint to "adjustMiniplayerOpacity"
        }
        fingerprints.forEach { (fingerprint, methodName) ->
            fingerprint.method.apply {
                val index = fingerprint.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->$methodName(Landroid/view/View;)V",
                )
            }
        }

        // endregion

        // region Minimal miniplayer.

        MiniplayerControlsFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $MINIMAL_EXTENSION_CLASS->" +
                            "setLegacyControls(Landroid/view/ViewGroup;)V"
                )
            }
        }

        if (is_21_44_or_greater) {
            MiniplayerControlsCreationFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[1].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $MINIMAL_EXTENSION_CLASS->skipLegacyControls(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        MiniplayerControlsVisibilityFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[1].index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $MINIMAL_EXTENSION_CLASS->getLegacyControlsVisibility(I)I
                        move-result v$register
                    """
                )
            }
        }

        // The glass is drawn in the bar container while the player slides, which YouTube hides once it has faded it out.
        if (is_21_39_or_greater) {
            MiniplayerContainerVisibilityFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.last().index
                    val instruction = getInstruction<FiveRegisterInstruction>(index)

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v${instruction.registerC}, v${instruction.registerD} }, $MINIMAL_EXTENSION_CLASS->showBarContainer(Landroid/view/View;Z)Z
                            move-result v${instruction.registerD}
                        """
                    )
                }
            }
        }

        // The progress bar under the glass bar is cut to the straight bottom edge of the glass.
        SeekbarOnDrawFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1 }, $MINIMAL_EXTENSION_CLASS->" +
                    "clipSeekbar(Landroid/view/View;Landroid/graphics/Canvas;)V"
        )

        // The bar is moved up by the same height as YouTube's own miniplayer.
        BottomUiContainerReportHeightFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { p1 }, $MINIMAL_EXTENSION_CLASS->setBottomUiHeight(I)V"
            )
        }

        // YouTube puts the children of the watch layout back in its own order, with the player
        // in front of the bar of type 2, which then has to be moved in front again.
        WatchLayoutChildrenOrderFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { }, $MINIMAL_EXTENSION_CLASS->onWatchLayoutChildrenOrdered()V"
                )
            }
        }

        // Exposed so the bar shape can be applied on demand. Only this setter runs the
        // pass that lays the player out, the plain one records the rect and nothing redraws.
        MiniplayerHorizontalRepositionFingerprint.let { fingerprint ->
            fingerprint.classDef.apply {
                addPatchInterface(MINIMAL_BOUNDS_INTERFACE, "patch_setBounds", fingerprint.method)
            }

            fingerprint.method.addInstruction(
                0,
                "invoke-static { p0 }, $MINIMAL_EXTENSION_CLASS->" +
                        "setBoundsController($MINIMAL_BOUNDS_INTERFACE)V"
            )
        }

        // YouTube sets the action button icon together with its content description, which
        // is the exact playback state at the moment it changes.
        MiniplayerSetIconsFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p2 }, $MINIMAL_EXTENSION_CLASS->setPlaybackIcon(I)V"
            )
        }

        // Only this method recalculates the rect the video is laid out with. Insert after
        // the early return, so the unchanged rect is what gets compared.
        MiniplayerHorizontalRepositionFingerprint.let {
            it.method.apply {
                addInstructionsAtControlFlowLabel(
                    it.instructionMatches.first().index,
                    """
                        invoke-static { p1 }, $MINIMAL_EXTENSION_CLASS->getMinimalBarBounds(Landroid/graphics/Rect;)Landroid/graphics/Rect;
                        move-result-object p1
                    """
                )
            }
        }

        // Written on the rect itself rather than through its getter, because the field is
        // also read directly, including while animating.
        MiniplayerHorizontalRepositionFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(
                methodCall(
                    opcode = Opcode.INVOKE_STATIC,
                    parameters = listOf("F", "Landroid/graphics/Rect;", "Landroid/graphics/Rect;"),
                    returnType = "V"
                )
            ).forEach { index ->
                val videoRect = getInstruction<FiveRegisterInstruction>(index).registerE

                addInstruction(
                    index + 1,
                    "invoke-static { v$videoRect }, $MINIMAL_EXTENSION_CLASS->" +
                            "applyVideoRect(Landroid/graphics/Rect;)V"
                )
            }
        }

        // The second controller has a single method for the position of the player and of the video.
        if (is_21_44_or_greater) {
            MiniplayerSecondControllerBoundsFingerprint.let {
                it.classDef.addPatchInterface(MINIMAL_BOUNDS_INTERFACE, "patch_setBounds", it.method)

                it.method.apply {
                    val videoRectField = it.instructionMatches[2].fieldReference

                    addInstructionsAtControlFlowLabel(
                        it.instructionMatches[6].index,
                        """
                            iget-object t0, p0, $videoRectField
                            invoke-static { t0 }, $MINIMAL_EXTENSION_CLASS->applyVideoRect(Landroid/graphics/Rect;)V
                        """
                    )

                    addInstructions(
                        0,
                        """
                            invoke-static { p0 }, $MINIMAL_EXTENSION_CLASS->setBoundsController($MINIMAL_BOUNDS_INTERFACE)V
                            invoke-static { p1 }, $MINIMAL_EXTENSION_CLASS->getMinimalBarBounds(Landroid/graphics/Rect;)Landroid/graphics/Rect;
                            move-result-object p1
                        """
                    )
                }
            }
        }

        // Must run after the offscreen handler hook above, which patches the same method
        // and uses instruction indexes that inserting here would shift.
        MiniplayerOffscreenHandlerFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1, p2, p3, p4 }, $MINIMAL_EXTENSION_CLASS->getMiniplayerBounds(IIII)Landroid/graphics/Rect;
                move-result-object v0
                iget p1, v0, Landroid/graphics/Rect;->left:I
                iget p2, v0, Landroid/graphics/Rect;->top:I
                iget p3, v0, Landroid/graphics/Rect;->right:I
                iget p4, v0, Landroid/graphics/Rect;->bottom:I
            """
        )

        // endregion

        hookAdaptiveFormat("$MINIMAL_EXTENSION_CLASS->setVideoAspectRatio")
    }
}
