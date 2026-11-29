/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsactionbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.util.logging.Logger

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch;"

@Suppress("unused")
val shortsActionButtonsPatch = patch(
    name = "Shorts action buttons",
    description = "Adds clear screen and download buttons to the Shorts player, " +
        "and an option to hide the labels of the Shorts action buttons.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
        textComponentPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.addShortsPlayerPreferences(
            SwitchPreference("morphe_shorts_clear_screen_button", summary = true),
            SwitchPreference("morphe_shorts_download_action_button", summary = true),
            SwitchPreference("morphe_shorts_hide_action_button_labels"),
        )

        // Hides the labels of the action buttons.
        hookLithoSpannableString(EXTENSION_CLASS)

        // The buttons are placed over the overlays of the Shorts in the view of the Shorts fragment.
        ShortsFragmentViewCreatedFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->onShortsViewCreated(Landroid/view/View;)V"
        )

        // region Clear screen.

        // The clear screen is not in every app version, and the download button works without it.
        runCatching {
            val controllerType = ClearScreenControllerFingerprint.originalClassDef.type
            val stateType = ClearScreenStateEnumFingerprint.originalClassDef.type
            val activeStateField = ClearScreenStateEnumFingerprint.instructionMatches.last().fieldReference

            setClearScreenStateFingerprint(controllerType, stateType).let {
                val fragmentType = it.originalClassDef.type
                val setStateMethod = it.method

                // Turns the clear screen on the same way as the command of its item in the Shorts player menu.
                val enterClearScreenMethod = ImmutableMethod(
                    fragmentType,
                    "patch_enterClearScreen",
                    listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
                    "V",
                    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                    null,
                    null,
                    MutableMethodImplementation(2),
                ).toMutable().apply {
                    addInstructionsWithLabels(
                        0,
                        """
                            instance-of v0, p0, $fragmentType
                            if-eqz v0, :not_fragment
                            check-cast p0, $fragmentType
                            sget-object v0, $activeStateField
                            invoke-virtual { p0, v0 }, $setStateMethod
                            :not_fragment
                            return-void
                        """
                    )
                }
                it.classDef.methods.add(enterClearScreenMethod)

                EnterClearScreenFingerprint.method.addInstructions(
                    0,
                    """
                        invoke-static { p0 }, $fragmentType->patch_enterClearScreen(Ljava/lang/Object;)V
                        return-void
                    """
                )
            }

            ReelWatchFragmentStartPlaybackFingerprint.method.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setReelWatchFragment(Ljava/lang/Object;)V"
            )

            IsClearScreenIncludedFingerprint.method.returnEarly(true)
        }.onFailure {
            Logger.getLogger(this::class.java.name).warning(
                "Shorts clear screen not found, the clear screen button is not added: ${it.message}"
            )
        }

        // endregion
    }
}
