/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.buttons.action

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.shared.misc.settings.preference.switchesDialogPreference
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.feedcards.FeedCardComponentHostLayoutFingerprint
import app.morphe.patches.youtube.misc.fix.videoactionbar.restoreOldVideoActionBarPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextLayout
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextSpannableString
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode

private const val PORTRAIT_BUTTONS =
    "Lapp/morphe/extension/youtube/patches/PortraitActionButtonsPatch;"
private const val VIDEO_ACTION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/VideoActionButtonsFilter;"
private const val QUICK_ACTIONS_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/QuickActionButtonsFilter;"

val hideVideoActionButtonsPatch = patch(
    name = "Hide video action buttons",
    description = "Adds options to customize portrait action buttons and hide buttons in portrait and fullscreen modes."
) {
    dependsOn(
        settingsPatch,
        sharedExtensionPatch,
        lithoFilterPatch,
        elementProtoParserHookPatch,
        fixProtoLibraryPatch,
        quickActionsMarginPatch,
        restoreOldVideoActionBarPatch,
        videoInformationPatch,
        lithoSpannableStringPatch,
        renderNextHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_action_buttons_screen",
                preferences = setOf(
                    PreferenceCategory(
                        titleKey = "morphe_portrait_buttons",
                        preferences = setOf(
                            SwitchPreference("morphe_customize_portrait_buttons"),
                            SwitchPreference("morphe_show_action_bar_subscribers", summary = true),
                            SwitchPreference("morphe_portrait_subscribers_suffix", summary = true),
                            SwitchPreference("morphe_portrait_single_row", summary = true),
                            SwitchPreference("morphe_compact_portrait_single_row", summary = true),
                            ListPreference("morphe_portrait_subscriber_count_position"),
                            ListPreference("morphe_portrait_rating_shape"),
                            ListPreference("morphe_portrait_subscribe_shape"),
                            SwitchPreference("morphe_compact_portrait_bell", summary = true),
                            SwitchPreference("morphe_compact_action_button_spacing", summary = true),
                            SwitchPreference("morphe_hide_action_button_labels", summary = true),
                            ListPreference("morphe_portrait_button_shape"),
                            SwitchPreference("morphe_disable_like_subscribe_glow", summary = true),
                            SwitchPreference("morphe_hide_action_bar"),
                            SwitchPreference("morphe_hide_ask_button"),
                            SwitchPreference("morphe_hide_channel_profile_button", summary = true),
                            SwitchPreference(
                                "morphe_hide_channel_profile_subscribe_button",
                                titleKey = "morphe_hide_subscribe_button_title",
                                summary = true
                            ),
                            SwitchPreference("morphe_hide_clip_button", summary = true),
                            SwitchPreference("morphe_hide_comments_button"),
                            SwitchPreference("morphe_hide_connect_button"),
                            SwitchPreference("morphe_hide_disabled_comments_button", summary = true),
                            SwitchPreference("morphe_hide_download_button"),
                            SwitchPreference("morphe_hide_hype_button"),
                            SwitchPreference("morphe_hide_like_count", summary = true),
                            SwitchPreference("morphe_hide_like_dislike_button"),
                            SwitchPreference("morphe_hide_more_button"),
                            SwitchPreference("morphe_hide_promote_button"),
                            SwitchPreference("morphe_hide_remix_button"),
                            SwitchPreference("morphe_hide_report_button"),
                            SwitchPreference("morphe_hide_save_button"),
                            SwitchPreference("morphe_hide_share_button"),
                            SwitchPreference("morphe_hide_shop_button"),
                            SwitchPreference("morphe_hide_stop_ads_button"),
                            SwitchPreference("morphe_hide_thanks_button")
                        )
                    ),
                    PreferenceCategory(
                        titleKey = "morphe_fullscreen_buttons",
                        preferences = setOf(
                            SwitchPreference("morphe_hide_quick_actions", titleKey = "morphe_hide_action_bar_title"),
                            switchesDialogPreference(
                                key = "morphe_hide_quick_actions_buttons",
                                titleKey = "morphe_buttons_category_title",
                                preferences = setOf(
                                    SwitchPreference("morphe_hide_quick_actions_ask_button", titleKey = "morphe_hide_ask_button_title"),
                                    SwitchPreference("morphe_hide_quick_actions_comments_button", titleKey = "morphe_hide_comments_button_title"),
                                    SwitchPreference("morphe_hide_quick_actions_dislike_button", titleKey = "morphe_hide_dislike_button_title"),
                                    SwitchPreference("morphe_hide_quick_actions_like_button", titleKey = "morphe_hide_like_button_title"),
                                    SwitchPreference("morphe_hide_quick_actions_live_chat_button"),
                                    SwitchPreference("morphe_hide_quick_actions_mix_button"),
                                    SwitchPreference("morphe_hide_quick_actions_more_button", titleKey = "morphe_hide_more_button_title"),
                                    SwitchPreference("morphe_hide_quick_actions_more_videos_button"),
                                    SwitchPreference("morphe_hide_quick_actions_playlist_button"),
                                    SwitchPreference("morphe_hide_quick_actions_save_button", titleKey = "morphe_hide_save_button_title"),
                                    SwitchPreference("morphe_hide_quick_actions_share_button", titleKey = "morphe_hide_share_button_title")
                                )
                            ),
                            seekBarPreference("morphe_quick_actions_top_margin")
                        )
                    )
                )
            )
        )

        addLithoFilter(VIDEO_ACTION_FILTER)
        addLithoFilter(QUICK_ACTIONS_FILTER)

        // The hidden buttons are removed from the element of the action bar, for every layout of the action bar.
        hookElement("$VIDEO_ACTION_FILTER->hideActionButtons")
        // Before 'Hide view count', which adds a space only if the line below the title has a like count.
        hookElement("$VIDEO_ACTION_FILTER->hideSubtitleLikeCount", beforeOtherHooks = true)

        setExtensionIsPatchIncluded(PORTRAIT_BUTTONS)
        hookLithoSpannableString(PORTRAIT_BUTTONS)
        hookRenderNextSpannableString(PORTRAIT_BUTTONS)
        val layoutHook = "$PORTRAIT_BUTTONS->onLayout(Landroid/view/ViewGroup;)V"
        FeedCardComponentHostLayoutFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstruction(index, "invoke-static { p0 }, $layoutHook")
            }
        }
        hookRenderNextLayout(layoutHook)
    }
}

