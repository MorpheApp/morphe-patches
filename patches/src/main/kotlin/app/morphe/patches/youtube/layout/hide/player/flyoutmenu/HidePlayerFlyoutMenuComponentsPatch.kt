/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.player.flyoutmenu

import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.litho.node.hookTreeNodeResult
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.litho.node.treeNodeElementHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.fiveRegisters

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/HidePlayerFlyoutMenuPatch;"
private const val EXTENSION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/PlayerFlyoutMenuComponentsFilter;"

private val playerFlyoutMenuGroup = mutableSetOf<BasePreference>()

internal fun addPlayerFlyoutMenuPreferences(vararg preferences: BasePreference) {
    playerFlyoutMenuGroup += preferences
}

internal val playerFlyoutPreferences = patch {
    finalize {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_hide_player_flyout",
                titleKey = "morphe_flyout_menu_screen_title",
                preferences = playerFlyoutMenuGroup
            )
        )
    }
}

@Suppress("unused")
val hidePlayerFlyoutMenuComponentsPatch = patch(
    name = "Hide player flyout menu components",
    description = "Adds options to hide menu components that appear when pressing the gear icon in the video player."
) {
    dependsOn(
        playerFlyoutPreferences,
        lithoFilterPatch,
        playerTypeHookPatch,
        settingsPatch,
        elementProtoParserHookPatch,
        fixProtoLibraryPatch,
        treeNodeElementHookPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        addPlayerFlyoutMenuPreferences(
            SwitchPreference("morphe_hide_player_flyout_additional_settings"),
            SwitchPreference("morphe_hide_player_flyout_ambient_mode"),
            SwitchPreference(
                key = "morphe_hide_player_flyout_audio_track",
                tag = "app.morphe.extension.youtube.settings.preference.HideAudioFlyoutMenuPreference"
            ),
            SwitchPreference("morphe_hide_player_flyout_captions"),
            SwitchPreference("morphe_hide_player_flyout_help"),
            SwitchPreference("morphe_hide_player_flyout_listen_with_youtube_music"),
            SwitchPreference("morphe_hide_player_flyout_lock_screen"),
            SwitchPreference("morphe_hide_player_flyout_loop_video"),
            SwitchPreference("morphe_hide_player_flyout_on_the_go"),
            SwitchPreference("morphe_hide_player_flyout_quality"),
            SwitchPreference("morphe_hide_player_flyout_sleep_timer"),
            SwitchPreference("morphe_hide_player_flyout_speed"),
            SwitchPreference("morphe_hide_player_flyout_stable_volume"),
            SwitchPreference("morphe_hide_player_flyout_watch_in_vr"),
            PreferenceCategory(
                key = "morphe_hide_player_flyout_headers_footers_category",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_hide_player_flyout_quality_header"),
                    SwitchPreference("morphe_hide_player_flyout_quality_footer"),
                    SwitchPreference("morphe_hide_player_flyout_captions_header"),
                    SwitchPreference("morphe_hide_player_flyout_captions_footer"),
                    SwitchPreference(
                        key = "morphe_hide_player_flyout_audio_track_footer",
                        tag = "app.morphe.extension.youtube.settings.preference.HideAudioFlyoutMenuPreference"
                    )
                )
            )
        )

        PreferenceScreen.SHORTS_MENU.addPreferences(
            SwitchPreference(
                key = "morphe_hide_shorts_flyout_audio_track",
                titleKey = "morphe_hide_player_flyout_audio_track_title",
                tag = "app.morphe.extension.youtube.settings.preference.HideAudioFlyoutMenuPreference"
            ),
            SwitchPreference(
                "morphe_hide_shorts_flyout_captions",
                titleKey = "morphe_hide_player_flyout_captions_title"
            )
        )

        addLithoFilter(EXTENSION_FILTER)
        hookElement("$EXTENSION_CLASS->hideNativeBottomSheetHeader")
        hookElement("$EXTENSION_CLASS->hideOnTheGoItem")
        hookTreeNodeResult(
            descriptor = "$EXTENSION_CLASS->hideNativeBottomSheetFooter",
            isLazilyConvertedElement = false
        )

        // region Patch for the Shorts flyout

        fun Match.hideCaptionsOldBottomSheetFooter() = method.apply {
            val footerViewIndex = instructionMatches.last().index
            val footerViewArgs = fiveRegisters(footerViewIndex)

            replaceInstruction(
                footerViewIndex,
                "invoke-static { $footerViewArgs }, $EXTENSION_CLASS->" +
                        "hideCaptionsOldBottomSheetFooter(Landroid/widget/ListView;Landroid/view/View;Ljava/lang/Object;Z)V"
            )
        }

        fun Match.hideCaptionsOldBottomSheetHeader() = method.apply {
            val headerViewIndex = instructionMatches[1].index
            val headerViewArgs = fiveRegisters(headerViewIndex)

            replaceInstruction(
                headerViewIndex,
                "invoke-static { $headerViewArgs }, $EXTENSION_CLASS->" +
                        "hideCaptionsOldBottomSheetHeader(Landroid/view/View;I)Landroid/view/View;"
            )
        }

        if (is_21_44_or_greater) {
            CaptionsOldBottomSheetFooterFingerprint.matchAll(1 .. 2).forEach { it.hideCaptionsOldBottomSheetFooter() }
            CaptionsOldBottomSheetHeaderFingerprint.match().hideCaptionsOldBottomSheetHeader()
        } else {
            CaptionsOldBottomSheetLayoutInflaterFingerprint.matchAll(1 .. 2).forEach {
                it.hideCaptionsOldBottomSheetFooter()
                it.hideCaptionsOldBottomSheetHeader()
            }
        }

        QualityOldBottomSheetLayoutInflaterFingerprint.matchAll(2 .. 3).forEach { match ->
            match.let {
                it.method.apply {
                    val footerViewIndex = it.instructionMatches.last().index
                    val footerViewArgs = fiveRegisters(footerViewIndex)

                    replaceInstruction(
                        footerViewIndex,
                        "invoke-static { $footerViewArgs }, $EXTENSION_CLASS->" +
                                "hideQualityOldBottomSheetFooter(Landroid/widget/ListView;Landroid/view/View;Ljava/lang/Object;Z)V"
                    )

                    val headerViewIndex = it.instructionMatches[1].index
                    val headerViewArgs = fiveRegisters(headerViewIndex)

                    replaceInstruction(
                        headerViewIndex,
                        "invoke-static { $headerViewArgs }, $EXTENSION_CLASS->" +
                                "hideQualityOldBottomSheetHeader(Landroid/widget/ListView;Landroid/view/View;Ljava/lang/Object;Z)V"
                    )
                }
            }
        }

        // endregion

    }
}
