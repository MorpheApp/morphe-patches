/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.buttons.overlay

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.hosts.lithoHostsPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.layout.buttons.action.addQuickActionsContainerHook
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.findInstructionIndicesReversed
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/GlassPlayerControlsPatch;"

@Suppress("unused")
val glassPlayerControlButtonsPatch = patch(
    name = "Glass player control buttons",
    description = "Adds an option to draw the background of the player control buttons, of the video time, " +
            "of the fullscreen quick actions, of the SponsorBlock skip buttons and of the swipe controls overlay, " +
            "and the heatmap shown while seeking, as frosted glass.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        playerOverlayButtonsSettingsPatch,
        // Styles the backgrounds of the control buttons. The glass is drawn by the extension.
        hidePlayerOverlayButtonsPatch,
        // Finds the pills of the quick actions that Litho draws.
        lithoHostsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        addPlayerOverlayPreferences(
            PreferenceCategory(
                key = "morphe_glass_player_control_buttons_category",
                titleKey = "morphe_glass_category_title",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_glass_player_control_buttons", summary = true),
                    SwitchPreference("morphe_glass_player_controls_player_buttons", summary = true),
                    SwitchPreference("morphe_glass_player_controls_miniplayer_buttons", summary = true),
                    SwitchPreference("morphe_glass_player_controls_quick_actions", summary = true),
                    SwitchPreference("morphe_glass_player_controls_skip_buttons", summary = true),
                    SwitchPreference("morphe_glass_player_controls_swipe_overlay", summary = true),
                    SwitchPreference("morphe_glass_player_controls_heatmap", summary = true),
                    SwitchPreference("morphe_glass_player_control_buttons_edge", summary = true),
                    ListPreference(
                        key = "morphe_glass_player_control_buttons_tint",
                        tag = "app.morphe.extension.youtube.settings.preference.GlassTintPreference",
                    ),
                    seekBarPreference("morphe_glass_player_control_buttons_tint_intensity"),
                )
            )
        )

        addQuickActionsContainerHook("$EXTENSION_CLASS->onQuickActionsContainer(Landroid/view/ViewGroup;)V")

        // The glass shows the thumbnail while it covers the video, and not the last frame of the video.
        VideoCoverFingerprint.let {
            val scaleTypeCall = it.instructionMatches.last()
            val coverRegister = scaleTypeCall.getInstruction<FiveRegisterInstruction>().registerC

            it.method.addInstruction(
                scaleTypeCall.index + 1,
                "invoke-static { v$coverRegister }, " +
                        "$EXTENSION_CLASS->onVideoCoverCreated(Landroid/widget/ImageView;)V"
            )
        }

        MiniplayerEndScreenFingerprint.let {
            val castToImageView = it.instructionMatches.last()
            val coverRegister = castToImageView.getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstruction(
                castToImageView.index + 1,
                "invoke-static { v$coverRegister }, " +
                        "$EXTENSION_CLASS->onVideoCoverCreated(Landroid/widget/ImageView;)V"
            )
        }

        // The app draws the heatmap with one of several styles, and every style draws its shapes as paths.
        HeatmapDrawFingerprint.let {
            it.classDef.methods.forEach { method ->
                method.findInstructionIndicesReversed(HeatmapDrawFingerprint.filters!!.first()).forEach { index ->
                    val drawPath = method.getInstruction<FiveRegisterInstruction>(index)
                    method.replaceInstruction(
                        index,
                        "invoke-static { v${drawPath.registerC}, v${drawPath.registerD}, v${drawPath.registerE} }, " +
                                "$EXTENSION_CLASS->drawHeatmapShape(Landroid/graphics/Canvas;Landroid/graphics/Path;Landroid/graphics/Paint;)V"
                    )
                }
            }

            it.method.apply {
                val drawRect = it.instructionMatches.last()
                val registers = drawRect.getInstruction<RegisterRangeInstruction>()
                val firstRegister = registers.startRegister
                replaceInstruction(
                    drawRect.index,
                    "invoke-static/range { v$firstRegister .. v${firstRegister + registers.registerCount - 1} }, " +
                            "$EXTENSION_CLASS->drawHeatmapBase(Landroid/graphics/Canvas;FFFFLandroid/graphics/Paint;)V"
                )
            }

            it.method.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onDrawHeatmap(Landroid/view/View;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
