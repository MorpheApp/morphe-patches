/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3516
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.mediaviewer

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_32_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_38_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.removeFlags
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideMediaViewerComponentsPatch;"

@Suppress("unused")
val hideMediaViewerComponentsPatch = patch(
    name = "Hide media viewer components",
    description = "Adds options to hide the \"See the conversation\" button, the title, buttons and video controls " +
            "of the media viewer, and the status bar with them. Hiding the title, buttons and video controls " +
            "requires Reddit 2026.38.0 or newer, and hiding the status bar requires Reddit 2026.40.0 or newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_24_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Hide media viewer components' requires Reddit 2026.24.0+"
            )
        }

        if (is_2026_32_0_or_greater) {
            // Don't show the dock. Its button is then not drawn, and the media is not padded for it,
            // like when the comments sheet is open.
            JoinConversationDockFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[2].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA
                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->showJoinConversationButton(Z)Z
                            move-result v$register
                        """
                    )
                }
            }

            // Without the dock, the media is centered between the top of the screen and the
            // navigation bar, so it is too high. Also pad images and videos for the status bar,
            // so the media is centered between the system bars.
            MediaViewerPageFingerprint.let {
                it.method.apply {
                    // Images and videos skip the padding.
                    val skipIndex = it.instructionMatches[3].index
                    val skipInstruction = getInstruction<BuilderInstruction21t>(skipIndex)
                    val register = skipInstruction.registerA
                    val skipTarget = skipInstruction.target.location.instruction!!

                    // Replace the branch, so branches to it still run the check.
                    replaceInstruction(
                        skipIndex,
                        "invoke-static { v$register }, $EXTENSION_CLASS->skipStatusBarPadding(Z)Z"
                    )
                    addInstructions(
                        skipIndex + 1,
                        """
                            move-result v$register
                            if-nez v$register, :skip_padding
                        """,
                        ExternalLabel("skip_padding", skipTarget)
                    )
                }
            }
        } else {
            // Older versions show the button below the video controls, without a dock.
            JoinConversationButtonLegacyFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches[1].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA
                    addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->showJoinConversationButton(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // Older versions hide the overlay from the video player instead of the chrome state.
        if (!is_2026_38_0_or_greater) {
            Logger.getLogger(this::class.java.name).warning(
                "Hiding the media viewer overlay requires Reddit 2026.38.0+"
            )
        } else {
            // The chrome state 'isVisible' field is toggled when tapping the media.
            val visibleField = FullBleedChromeStateToStringFingerprint.instructionMatches.last()
                .getFieldAccessed().apply {
                    // The field is final, and is written from another class.
                    removeFlags(AccessFlags.FINAL)
                }

            // Hide the overlay of each newly created chrome state.
            CreateFullBleedChromeStateFingerprint.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                    val stateRegister = getInstruction<OneRegisterInstruction>(index).registerA
                    addInstructions(
                        index,
                        """
                            invoke-static { }, $EXTENSION_CLASS->hideOverlay()Z
                            move-result t0
                            if-eqz t0, :show_overlay
                            const/4 t0, 0x0
                            iput-boolean t0, v$stateRegister, $visibleField
                            :show_overlay
                            nop
                        """
                    )
                }
            }

            IsHideOverlayIncludedFingerprint.method.returnEarly(true)

            if (!is_2026_40_0_or_greater) {
                Logger.getLogger(this::class.java.name).warning(
                    "Hiding the media viewer status bar requires Reddit 2026.40.0+"
                )
            } else {
                MediaViewerOnResumeFingerprint.method.addInstruction(
                    0,
                    "invoke-static { p0 }, $EXTENSION_CLASS->onMediaViewerResumed(Landroid/app/Activity;)V"
                )

                // Reddit ignores Back while another transition is running.
                MediaViewerFinishAfterTransitionFingerprint.let {
                    it.method.addInstruction(
                        it.instructionMatches.first().index,
                        "invoke-static { p0 }, $EXTENSION_CLASS->onMediaViewerClosing(Landroid/app/Activity;)V"
                    )
                }

                // Show and hide the status bar with the overlay of the current post.
                ActiveMediaViewerChromeFingerprint.let {
                    val visibleMatch = it.instructionMatches[2]
                    val register = visibleMatch.getInstruction<OneRegisterInstruction>().registerA
                    it.method.addInstruction(
                        visibleMatch.index + 1,
                        "invoke-static { v$register }, $EXTENSION_CLASS->onOverlayVisibilityChanged(Z)V"
                    )
                }

                IsHideStatusBarIncludedFingerprint.method.returnEarly(true)
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
