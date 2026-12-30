/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3337
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.statusbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.layout.buttons.navigation.translucentNavigationBarFeatureFlagsPatch
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.insertLiteralOverride
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/HideStatusBarPatch;"

val hideStatusBarPatch = patch(
    name = "Hide status bar",
    description = "Adds options to hide the system status bar, always or only in the tabletop mode of foldable devices. Swipe down from the top edge to show it for a moment.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTypeHookPatch,
        engagementPanelHookPatch,
        versionCheckPatch,
        // The flags of the translucent navigation bar must be turned off with the edge to edge
        // top bar, also if the Navigation bar patch is not included.
        translucentNavigationBarFeatureFlagsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.APPEARANCE.addPreferences(
            noTitleUnsortedPreferenceCategory(
                ListPreference(
                    "morphe_hide_status_bar_mode",
                    titleKey = "morphe_hide_status_bar_title",
                    tag = EXPLAINED_LIST_PREFERENCE
                ),
                SwitchPreference("morphe_hide_status_bar_avoid_cutout", summary = true)
            )
        )

        // https://github.com/MorpheApp/morphe-patches/issues/2969
        // The flag is read by many classes, and on some devices they do not end up with the same value.
        // The window is then drawn behind the status bar, but the top bars are not given the status bar inset,
        // so the status bar and its background view cover them. Every class uses the first value read,
        // instead of always turning the flag off: the edge to edge layout is the stock layout of most accounts
        // (transparent status bar over Shorts and the player). The flag is turned off only when the
        // status bar is hidden, as it then leaves an empty bar above the player, and when the window
        // is laid out below the status bar, as the room left for the status bar then covers the top bars.
        // 21.49+ always uses the edge to edge top bar.
        if (!is_21_49_or_greater) {
            EdgeToEdgeTopBarFeatureFlagFingerprint.matchAll().forEach {
                // Overrides every read of the flag in the method.
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->useEdgeToEdgeTopBar(Z)Z"
                )
            }

            if (is_21_35_or_greater) {
                // The pages have their own flag to be laid out edge to edge. Read before the edge to edge
                // top bar flag, with the same call, so the extension knows if the account has only one of them.
                EdgeToEdgeTopBarFeatureFlagFingerprint.matchAll().forEach { match ->
                    match.method.apply {
                        findInstructionIndicesReversedOrThrow {
                            (this as? WideLiteralInstruction)?.wideLiteral == EDGE_TO_EDGE_TOP_BAR_FEATURE_FLAG
                        }.forEach { literalIndex ->
                            val flagRegister = getInstruction<OneRegisterInstruction>(literalIndex).registerA
                            // A few methods load the flag far from the call. They are skipped, other methods read it as well.
                            val callIndex = (literalIndex + 1..literalIndex + 2).firstOrNull { index ->
                                val call = getInstruction(index)
                                call.opcode == Opcode.INVOKE_VIRTUAL
                                        && (call as FiveRegisterInstruction).registerD == flagRegister
                            } ?: return@forEach

                            val call = getInstruction<FiveRegisterInstruction>(callIndex)
                            val callMethod = getInstruction<ReferenceInstruction>(callIndex).reference
                            addInstructions(
                                callIndex,
                                """
                                    const-wide/32 v$flagRegister, $EDGE_TO_EDGE_PAGES_FEATURE_FLAG
                                    invoke-virtual { v${call.registerC}, v${call.registerD}, v${call.registerE}, v${call.registerF} }, $callMethod
                                    move-result v$flagRegister
                                    invoke-static { v$flagRegister }, $EXTENSION_CLASS->setEdgeToEdgePages(Z)V
                                    const-wide/32 v$flagRegister, $EDGE_TO_EDGE_TOP_BAR_FEATURE_FLAG
                                """
                            )
                        }
                    }
                }

                // The status bar color that follows the scrolling top bar needs the edge to edge top bar.
                // The same flag makes the top bar transparent, which the gradient at the top of the 'You' tab
                // goes on below, so it is left on where the edge to edge top bar can't be turned off.
                StatusBarScrollColorFeatureFlagFingerprint.matchAll().forEach {
                    it.method.insertLiteralOverride(
                        it.instructionMatches.first().index,
                        "$EXTENSION_CLASS->useStatusBarScrollColor(Z)Z"
                    )
                }
            }
        } else {
            // The flag is gone and the window laid out below the status bar can't turn it off.
            // The top inset of the views is instead kept within the part of the status bar over the window.
            WindowInsetsConstructorFingerprint.method.addInstruction(
                0,
                "invoke-static { p1, p4 }, $EXTENSION_CLASS->setWindowInsetsTop(Landroid/graphics/Rect;Landroid/graphics/Rect;)V"
            )
            // The top bars also make room for the display cutout.
            DisplayCutoutConstructorFingerprint.method.addInstruction(
                0,
                "invoke-static { p1 }, $EXTENSION_CLASS->setDisplayCutoutInsetTop(Landroid/graphics/Rect;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->initialize(Landroid/app/Activity;)V",
        )

        // The status bar background view keeps the height of the hidden status bar
        // and is drawn over the top bars, making them invisible or clipped.
        StatusBarBackgroundShowFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val viewRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstruction(
                    index + 1,
                    "invoke-static { v$viewRegister }, $EXTENSION_CLASS->hideStatusBarBackground(Landroid/view/View;)V"
                )
            }
        }

        // The live chat input field is a dialog with its own window, which is too short
        // when the status bar is hidden, and the field then ends behind the keyboard.
        LiveChatInputDialogShowFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val dialogRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstruction(
                    index,
                    "invoke-static { v$dialogRegister }, $EXTENSION_CLASS->setLiveChatInputLayout(Landroid/app/Dialog;)V"
                )
            }
        }

        // Without the edge to edge top bar, the player can keep the top inset of the window
        // and is laid out below the status bar twice.
        PlayerStableInsetsFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches[1].index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getPlayerStableInsets(Landroid/graphics/Rect;)Landroid/graphics/Rect;
                        move-result-object v$register
                    """
                )
            }
        }

        // The player overlays in fullscreen make room for insets that can keep the height
        // of the hidden status bar, or that were read before the screen was rotated.
        PlayerOverlaysInsetsFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getPlayerOverlaysInsets(Landroid/graphics/Rect;)Landroid/graphics/Rect;
                        move-result-object v$register
                    """
                )
            }
        }

        // Without the edge to edge top bar, the layout of the window consumes the window insets,
        // so the views of the player are not given new insets, and the player overlays keep
        // the insets read when the player was created. The overlays then use the insets
        // of the layout of the window, the same as 20.26 does without the edge to edge top bar.
        if (is_20_51_or_greater && !is_21_49_or_greater) {
            val windowLayoutInsetsField = SystemWindowInsetsChangedFingerprint.instructionMatches[2]
                .getInstruction<ReferenceInstruction>().reference

            PlayerOverlaysInsetsConstructorFingerprint.let {
                it.method.apply {
                    val ownerIndex = it.instructionMatches[3].index

                    listOf(it.instructionMatches[5], it.instructionMatches[1]).forEach { match ->
                        // Read each time, because the temporary registers can move the parameter registers.
                        val ownerRegister = getInstruction<TwoRegisterInstruction>(ownerIndex).registerB
                        val insetsRegister = getInstruction<OneRegisterInstruction>(match.index).registerA

                        addInstructions(
                            match.index + 1,
                            """
                                iget-object t0, v$ownerRegister, $windowLayoutInsetsField
                                invoke-static { v$insetsRegister, t0 }, $EXTENSION_CLASS->getPlayerOverlaysInsetsSource(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                                move-result-object v$insetsRegister
                            """
                        )
                    }
                }
            }
        }

        // Without the edge to edge top bar, the views laid out with the window insets are not told
        // when the system UI changes, and they are laid out again only if the window insets change.
        // The views are told the same as with the edge to edge top bar, by sending a value to the subject
        // they observe. The value is not read, and the subject is sent the false it already holds.
        SystemUiVisibilityChangedFingerprint.let {
            it.method.apply {
                val subjectField = it.instructionMatches[2].getInstruction<ReferenceInstruction>().reference
                val notifyMethod = it.instructionMatches[3].getInstruction<ReferenceInstruction>().reference
                val index = it.instructionMatches[4].index
                val ownerRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstructions(
                    index + 1,
                    """
                        invoke-static { }, $EXTENSION_CLASS->notifySystemUiChanged()Z
                        move-result t0
                        if-eqz t0, :skip
                        iget-object t0, v$ownerRegister, $subjectField
                        sget-object t1, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
                        invoke-virtual { t0, t1 }, $notifyMethod
                        :skip
                        nop
                    """
                )
            }
        }

        // Without the edge to edge top bar, the top bars are laid out with the stable insets,
        // which keep the height of the hidden status bar.
        SystemWindowInsetsChangedFingerprint.let {
            it.method.apply {
                val insetsRegister = it.instructionMatches.first()
                    .getInstruction<FiveRegisterInstruction>().registerC
                val viewIndex = it.instructionMatches[1].index
                val viewRegister = getInstruction<TwoRegisterInstruction>(viewIndex).registerA

                addInstruction(
                    viewIndex + 1,
                    "invoke-static { v$insetsRegister, v$viewRegister }, " +
                            "$EXTENSION_CLASS->setSystemWindowInsetTop(Landroid/graphics/Rect;Landroid/view/View;)V"
                )
            }
        }

        // Without the edge to edge top bar, Shorts pads its player with the top inset of the window,
        // but the window is already laid out below that inset. With the status bar hidden and the player
        // kept below the display cutout, the Shorts player is then laid out below the cutout twice.
        ShortsPlayerTopInsetPaddingFingerprint.let {
            it.method.apply {
                listOf(it.instructionMatches.first(), it.instructionMatches.last()).forEach { match ->
                    val instruction = match.getInstruction<FiveRegisterInstruction>()

                    replaceInstruction(
                        match.index,
                        "invoke-static { v${instruction.registerC}, v${instruction.registerD}, " +
                                "v${instruction.registerE}, v${instruction.registerF}, v${instruction.registerG} }, " +
                                "$EXTENSION_CLASS->setShortsPlayerPadding(Landroid/view/View;IIII)V"
                    )
                }
            }
        }
    }
}
