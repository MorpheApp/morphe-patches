/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

@file:Suppress("SpellCheckingInspection")

package app.morphe.patches.youtube.layout.miniplayer

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.matchSingle
import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.videoformat.hookAdaptiveFormat
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.QueuePlayerCloseFlingLegacyFingerprint
import app.morphe.patches.youtube.interaction.nativeplaylistqueue.QueuePlayerControllerFlingFingerprint
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_37_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_17_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_32_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_43_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.SeekbarOnDrawFingerprint
import app.morphe.patches.youtube.shared.openVideoIntentPatch
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.format.videoFormatPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.addInstructionsAtControlFlowLabel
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
        videoInformationPatch,
        fixProtoLibraryPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        val preferences = mutableSetOf<BasePreference>()

        val snapMatch = MiniplayerSideSnapFingerprint.matchAllOrNull()?.singleOrNull()
            ?: MiniplayerSideSnapLegacyFingerprint.matchAllOrNull()?.singleOrNull()
        val scrollLayoutMatch = snapMatch?.classDef?.type?.let {
            miniplayerLayoutResizeFingerprint(it).matchAllOrNull()?.singleOrNull()
        }
        val scrollBottomUiMatch = snapMatch?.classDef?.type?.let {
            miniplayerBottomUiUpdateFingerprint(it).matchAllOrNull()?.singleOrNull()
        }

        if (is_20_37_or_greater) {
            // 21.29 removed all modern miniplayers except modern 4
            if (!is_21_29_or_greater) {
                preferences += ListPreference("morphe_miniplayer_type")
            } else {
                // Only modern 4 is left, plus the minimal bar rebuilt on top of it.
                preferences += ListPreference(
                    key = "morphe_miniplayer_type",
                    entriesKey = "morphe_miniplayer_type_21_29_entries",
                    entryValuesKey = "morphe_miniplayer_type_21_29_entry_values"
                )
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
        preferences += SwitchPreference("morphe_miniplayer_glass", summary = true)
        preferences += SwitchPreference("morphe_miniplayer_disable_rounded_corners")
        preferences += SwitchPreference("morphe_miniplayer_disable_drag_and_drop", summary = true)
        if (snapMatch != null) {
            preferences += SwitchPreference("morphe_miniplayer_snap_to_sides", summary = true)
        }
        if (scrollLayoutMatch != null && scrollBottomUiMatch != null) {
            preferences += SwitchPreference("morphe_miniplayer_disable_auto_move_on_scroll", summary = true)
        }
        preferences += SwitchPreference("morphe_miniplayer_disable_horizontal_drag", summary = true)
        if (!is_21_29_or_greater) {
            preferences += SwitchPreference("morphe_miniplayer_hide_overlay_buttons")
        }
        if (!is_21_32_or_greater) {
            preferences += TextPreference("morphe_miniplayer_width_dip", inputType = InputType.NUMBER)
        }
        if (!is_21_29_or_greater) {
            preferences += NonInteractivePreference(
                key = "morphe_miniplayer_opacity",
                summaryKey = "morphe_opacity_summary",
                tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference"
            )
        }
        preferences += SwitchPreference("morphe_miniplayer_disable_horizontal_drag_playback", summary = true)
        preferences += SwitchPreference("morphe_miniplayer_disable_horizontal_reposition", summary = true)

        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_miniplayer_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = preferences
            )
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

        fun Method.findReturnIndicesReversed(opcode: Opcode = Opcode.RETURN) =
            findInstructionIndicesReversedOrThrow(opcode)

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
                val free = findFreeRegister(index)

                addInstructionsWithLabels(
                    index,
                    """
                        invoke-static {}, $EXTENSION_CLASS->disableResumingStartupMiniPlayer()Z
                        move-result v$free
                        if-eqz v$free, :show_resuming_miniplayer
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
                it.method.cloneParameters().apply {
                    val instructionIndex = it.instructionMatches.last().index + numberOfParameterRegisters
                    val instructionRegister = getInstruction<OneRegisterInstruction>(
                        instructionIndex
                    ).registerA

                    addInstructionsAtControlFlowLabel(
                        instructionIndex + 1,
                        """
                            invoke-static { v$instructionRegister }, $EXTENSION_CLASS->getMiniplayerDragAndDrop(I)Z
                            move-result p0
                            if-eqz p0, :get_drag_and_drop
                            const/4 p0, 0
                            return p0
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
                    val free = findFreeRegister(index)

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static {}, $EXTENSION_CLASS->getRoundedCorners()Z
                            move-result v$free
                            if-nez v$free, :get_rounded_corners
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
                val free = findFreeRegister(index + 1)

                addInstructionsWithLabels(
                    index + 1,
                    """
                        invoke-static { }, $EXTENSION_CLASS->getHorizontalDrag()Z
                        move-result v$free
                        if-eqz v$free, :disable_offscreen_handler
                        return-void
                        :disable_offscreen_handler
                        nop
                    """
                )
            }
        }

        // endregion

        // region Snap to nearest side and keep position on scroll
        if (snapMatch != null) {
            val cornerMethod = snapMatch.instructionMatches.first().methodReference
            val enumType = cornerMethod.parameterTypes.single()
            val controllerType = snapMatch.classDef.type
            val currentRectField =
                MiniplayerOffscreenHandlerFingerprint.instructionMatches.first().fieldReference

            fun MutableClass.addCornerTargetBridge(
                name: String,
                targetMethod: String,
                preserveHorizontalSide: Boolean? = null
            ) {
                val extraConst = preserveHorizontalSide?.let {
                    "const/4 v6, ${if (it) "0x1" else "0x0"}"
                } ?: ""
                val rangeEnd = if (preserveHorizontalSide != null) "v6" else "v5"
                val extraParam = if (preserveHorizontalSide != null) "Z" else ""

                addMethod(
                    name = name,
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                    returnType = "V",
                    parameters = listOf("Landroid/graphics/Rect;"),
                    smali = """
                        invoke-static { }, $enumType->values()[$enumType
                        move-result-object v0

                        const/4 v1, 0x0
                        aget-object v1, v0, v1
                        invoke-virtual { p0, v1 }, $controllerType->${cornerMethod.name}($enumType)Landroid/graphics/Rect;
                        move-result-object v2

                        const/4 v1, 0x1
                        aget-object v1, v0, v1
                        invoke-virtual { p0, v1 }, $controllerType->${cornerMethod.name}($enumType)Landroid/graphics/Rect;
                        move-result-object v3

                        const/4 v1, 0x2
                        aget-object v1, v0, v1
                        invoke-virtual { p0, v1 }, $controllerType->${cornerMethod.name}($enumType)Landroid/graphics/Rect;
                        move-result-object v4

                        const/4 v1, 0x3
                        aget-object v1, v0, v1
                        invoke-virtual { p0, v1 }, $controllerType->${cornerMethod.name}($enumType)Landroid/graphics/Rect;
                        move-result-object v5

                        iget-object v1, p0, $currentRectField
                        move-object v0, p1
                        $extraConst
                        invoke-static/range { v0 .. $rangeEnd }, $EXTENSION_CLASS->$targetMethod(Landroid/graphics/Rect;Landroid/graphics/Rect;Landroid/graphics/Rect;Landroid/graphics/Rect;Landroid/graphics/Rect;Landroid/graphics/Rect;$extraParam)V
                        return-void
                    """
                )
            }

            snapMatch.classDef.addCornerTargetBridge(
                name = "patch_adjustSideSnap",
                targetMethod = "adjustSideSnapTarget"
            )

            val cornerCallIndex = snapMatch.instructionMatches.first().index
            val rectRegister = snapMatch.method
                .getInstruction<OneRegisterInstruction>(cornerCallIndex + 1)
                .registerA

            snapMatch.method.addInstruction(
                cornerCallIndex + 2,
                "invoke-virtual { p0, v$rectRegister }, " +
                    "$controllerType->patch_adjustSideSnap(Landroid/graphics/Rect;)V"
            )

            if (scrollLayoutMatch != null && scrollBottomUiMatch != null) {
                snapMatch.classDef.addCornerTargetBridge(
                    name = "patch_keepPositionOnResize",
                    targetMethod = "keepMiniplayerPositionOnResize",
                    preserveHorizontalSide = false
                )
                snapMatch.classDef.addCornerTargetBridge(
                    name = "patch_keepPositionOnBottomUi",
                    targetMethod = "keepMiniplayerPositionOnResize",
                    preserveHorizontalSide = true
                )

                val setBoundsMatch = scrollLayoutMatch.instructionMatches.last()
                val layoutRectRegister = scrollLayoutMatch.method
                    .getInstruction<FiveRegisterInstruction>(setBoundsMatch.index)
                    .registerD
                scrollLayoutMatch.method.addInstruction(
                    setBoundsMatch.index,
                    "invoke-virtual { p0, v$layoutRectRegister }, " +
                        "$controllerType->patch_keepPositionOnResize(Landroid/graphics/Rect;)V"
                )

                scrollBottomUiMatch.method.apply {
                    findInstructionIndicesReversedOrThrow(
                        checkCast("Landroid/graphics/Rect;")
                    ).forEach { index ->
                        val rectReg = getInstruction<OneRegisterInstruction>(index).registerA
                        addInstruction(
                            index + 1,
                            "invoke-virtual { p0, v$rectReg }, " +
                                "$controllerType->patch_keepPositionOnBottomUi(Landroid/graphics/Rect;)V"
                        )
                    }
                }
            }

            if (is_21_44_or_greater) {
                QueuePlayerControllerFlingFingerprint.matchSingle().method.apply {
                    findReturnIndicesReversed(Opcode.RETURN_VOID).forEach { index ->
                        addInstructionsAtControlFlowLabel(
                            index,
                            "invoke-static {}, $EXTENSION_CLASS->clearSideSnapFlingVelocity()V"
                        )
                    }

                    addInstruction(
                        0,
                        "invoke-static/range { p2 .. p3 }, " +
                            "$EXTENSION_CLASS->setSideSnapFlingVelocity(FF)V"
                    )
                }
                QueuePlayerControllerFlingFingerprint.clearMatch()
            } else if (is_21_30_or_greater) {
                // 21.30-21.43 handle the fling in GestureDetector.OnFlingListener.
                QueuePlayerCloseFlingLegacyFingerprint.matchSingle().method.apply {
                    findReturnIndicesReversed(Opcode.RETURN).forEach { index ->
                        addInstructionsAtControlFlowLabel(
                            index,
                            "invoke-static {}, $EXTENSION_CLASS->clearSideSnapFlingVelocity()V"
                        )
                    }

                    addInstruction(
                        0,
                        "invoke-static/range { p3 .. p4 }, " +
                            "$EXTENSION_CLASS->setSideSnapFlingVelocity(FF)V"
                    )
                }
                QueuePlayerCloseFlingLegacyFingerprint.clearMatch()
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
                val orientationRegister = findFreeRegister(sizeKeptIndex)

                addInstructions(
                    sizeKeptIndex,
                    """
                        invoke-static { p1 }, $EXTENSION_CLASS->getListOrientation(Landroid/view/View;)I
                        move-result v$orientationRegister
                        iput v$orientationRegister, p0, $sizeOrientationField
                    """
                )

                // Same size, before the list is attached. The controller register is reused there.
                val sameSizeIndex = indexOfFirstInstructionReversedOrThrow(
                    it.instructionMatches[5].index,
                    Opcode.IGET_OBJECT
                )
                val pendingRegister = findFreeRegister(sameSizeIndex)
                val sizeOrientationRegister = findFreeRegister(sameSizeIndex, pendingRegister)

                addInstructionsAtControlFlowLabel(
                    sameSizeIndex,
                    """
                        iget-boolean v$pendingRegister, p0, $pendingField
                        iget v$sizeOrientationRegister, p0, $sizeOrientationField
                        invoke-static { p1, v$pendingRegister, v$sizeOrientationRegister }, $EXTENSION_CLASS->getListRebuildPending(Landroid/view/View;ZI)Z
                        move-result v$pendingRegister
                        iput-boolean v$pendingRegister, p0, $pendingField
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
                    val free = findFreeRegister(insertIndex)

                    addInstructionsAtControlFlowLabel(
                        insertIndex,
                        """
                            invoke-static { }, $EXTENSION_CLASS->getMaximizeAnimation()Z
                            move-result v$free
                            if-eqz v$free, :get_maximize_animation
                        """,
                        ExternalLabel("get_maximize_animation", getInstruction(labelIndex))
                    )
                }
            }
        }

        val controllerType = MiniplayerHorizontalDragPlaybackFingerprint.originalMethod.definingClass
        // Keep YouTube's leading corner-sync call (controller.Q/T/n) intact so snap and fling
        // animations update the active corner even when offscreen playback pause is suppressed.
        MiniplayerHorizontalDragAnimationEndFingerprint.method.apply {
            val cornerSyncIndex = indexOfFirstInstructionOrThrow(
                methodCall(
                    opcode = Opcode.INVOKE_VIRTUAL,
                    definingClass = controllerType,
                    parameters = emptyList(),
                    returnType = "V"
                )
            )
            val insertIndex = cornerSyncIndex + 1
            val free = findFreeRegister(insertIndex)

            addInstructionsWithLabels(
                insertIndex,
                """
                    invoke-static { }, $EXTENSION_CLASS->pausePlaybackWithHorizontalDrag()Z
                    move-result v$free
                    if-eqz v$free, :pause_playback_with_horizontal_drag
                    return-void
                    :pause_playback_with_horizontal_drag
                    nop
                """
            )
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

        // The progress bar under the glass bar is cut to the straight bottom edge of the glass.
        SeekbarOnDrawFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $MINIMAL_EXTENSION_CLASS->" +
                    "clipSeekbar(Landroid/view/View;Landroid/graphics/Canvas;)V"
        )

        // The bar is moved up by the same height as YouTube's own miniplayer.
        BottomUiContainerReportHeightFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { p1 }, $MINIMAL_EXTENSION_CLASS->setBottomUiHeight(I)V"
            )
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
