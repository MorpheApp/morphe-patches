/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.hide.general

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.layout.comments.hookCommentsInfoButton
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.litho.context.EXTENSION_CONTEXT_INTERFACE
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.litho.node.hookTreeNodeResult
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.bulletPointPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.shared.misc.settings.preference.switchesDialogPreference
import app.morphe.patches.shared.misc.spans.addSpanFilter
import app.morphe.patches.shared.misc.spans.inclusiveSpanPatch
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.hookSpannableStringResult
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.ad.injectHideViewCall
import app.morphe.patches.youtube.layout.hide.shelves.hideHorizontalShelvesPatch
import app.morphe.patches.youtube.layout.hide.updatescreen.hideUpdateScreenPatch
import app.morphe.patches.youtube.layout.originaltitles.hookCompactVideoTitle
import app.morphe.patches.youtube.layout.originaltitles.hookPlaylistPanelVideoTitle
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextSpannableString
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextTouch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.litho.node.treeNodeElementHookPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addBrowseResponseTabsHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_11_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_13_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_20_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_25_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.proto.entityPayloadHookPatch
import app.morphe.patches.youtube.misc.proto.hookEntityPayload
import app.morphe.patches.youtube.misc.sectionlist.sectionListHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.toolbar.hookToolBar
import app.morphe.patches.youtube.misc.toolbar.toolBarHookPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.overrideRelatedVideoOverlay
import app.morphe.patches.youtube.video.speed.custom.TapAndHoldSpeedFingerprint
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.fiveRegisters
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import app.morphe.patches.shared.misc.litho.filter.EXTENSION_CLASS as LITHO_FILTER_EXTENSION_CLASS

private const val LAYOUT_COMPONENTS_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/LayoutComponentsFilter;"
private const val EXTENSION_FLYOUT_MENU_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/components/LayoutComponentsFilter$FlyoutMenuItem;"
private const val EXTENSION_TOOLBAR_MENU_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/components/LayoutComponentsFilter$ToolbarMenuItem;"
private const val DESCRIPTION_COMPONENTS_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/DescriptionComponentsFilter;"
private const val EXPLORE_MENU_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/ExploreMenuFilter;"
private const val COMMENTS_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/CommentsFilter;"
private const val VIEW_COUNT_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/ViewCountFilter;"
private const val VIDEO_DURATION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/VideoDurationFilter;"
private const val FEED_TITLE_CLASS =
    "Lapp/morphe/extension/youtube/patches/components/FeedTitlePatch;"
private const val WATCHED_VIDEO_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/WatchedVideoFilter;"
private const val UNWATCHED_VIDEOS_BUTTON =
    "Lapp/morphe/extension/youtube/patches/UnwatchedVideosButton;"
private const val UNWATCHED_CHANNEL_BUTTON =
    "Lapp/morphe/extension/youtube/patches/UnwatchedChannelButton;"
private const val CUSTOM_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/CustomFilter;"
private const val KEYWORD_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/KeywordContentFilter;"
private const val SANITIZE_VIDEO_SUBTITLE_FILTER =
    "Lapp/morphe/extension/youtube/patches/spans/SanitizeVideoSubtitleFilter;"
private const val SEARCH_LINKS_FILTER =
    "Lapp/morphe/extension/youtube/patches/spans/SearchLinksFilter;"

/**
 * The method of [ChannelTabBuilderFingerprint] or [ChannelTabBuilderLegacyFingerprint], to find the calls to it.
 * Some versions have it in more than one tabs bar. They all implement the same interface method,
 * so the call is the same for all of them.
 */
private fun Fingerprint.channelTabBuilderMethod(): Method =
    matchAll().map { it.originalMethod }
        .distinctBy { method -> method.returnType to method.parameterTypes.map { it.toString() } }
        .single()

private val channelTabBuilderLegacyMethod: Method
    get() = ChannelTabBuilderLegacyFingerprint.channelTabBuilderMethod()

val hideLayoutComponentsPatch = patch(
    name = "Hide layout components",
    description = "Adds options to hide general layout components."
) {
    dependsOn(
        lithoFilterPatch,
        settingsPatch,
        engagementPanelHookPatch,
        navigationBarHookPatch,
        browseIdHookPatch,
        sectionListHookPatch,
        toolBarHookPatch,
        versionCheckPatch,
        hideHorizontalShelvesPatch,
        hideUpdateScreenPatch,
        elementProtoParserHookPatch,
        entityPayloadHookPatch,
        fixProtoLibraryPatch,
        treeNodeElementHookPatch,
        inclusiveSpanPatch,
        lithoSpannableStringPatch,
        renderNextHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        copyResources(
            "unwatchedvideos",
            ResourceGroup("drawable", "morphe_unwatched_videos_button.xml")
        )

        setExtensionIsPatchIncluded(LAYOUT_COMPONENTS_FILTER)

        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_hide_description_components_screen",
                preferences = setOf(
                    SwitchPreference("morphe_hide_ai_generated_video_summary_section"),
                    SwitchPreference("morphe_hide_ask_section"),
                    SwitchPreference("morphe_hide_attributes_section", summary = true),
                    SwitchPreference("morphe_hide_chapters_section"),
                    SwitchPreference("morphe_hide_corrections_section"),
                    SwitchPreference("morphe_hide_explore_section", summary = true),
                    SwitchPreference("morphe_hide_explore_podcast_section"),
                    SwitchPreference("morphe_hide_hashtag_section"),
                    SwitchPreference("morphe_hide_how_this_was_made_section"),
                    SwitchPreference("morphe_hide_hype_points"),
                    SwitchPreference("morphe_hide_info_cards_section"),
                    SwitchPreference("morphe_hide_search_inside_this_video_section"),
                    SwitchPreference("morphe_hide_subscribe_button"),
                    SwitchPreference("morphe_hide_transcript_section"),
                    SwitchPreference("morphe_hide_video_details_section"),
                    switchesDialogPreference(
                        key = "morphe_hide_description_featured_category",
                        preferences = setOf(
                            SwitchPreference("morphe_hide_featured_videos_section"),
                            SwitchPreference("morphe_hide_featured_playlists_section"),
                            SwitchPreference("morphe_hide_featured_channels_section"),
                            SwitchPreference("morphe_hide_featured_links_section"),
                            SwitchPreference("morphe_hide_channel_links_section")
                        )
                    ),
                    switchesDialogPreference(
                        key = "morphe_hide_description_learning_category",
                        preferences = setOf(
                            SwitchPreference("morphe_hide_course_progress_section"),
                            SwitchPreference("morphe_hide_explore_course_section"),
                            SwitchPreference("morphe_hide_key_concepts_section"),
                            SwitchPreference("morphe_hide_quizzes_section")
                        )
                    )
                )
            )
        )

        PreferenceScreen.COMMENTS_SECTION.addPreferences(
            SwitchPreference("morphe_hide_comments_channel_guidelines"),
            SwitchPreference("morphe_hide_comments_by_members_header"),
            switchesDialogPreference(
                key = "morphe_hide_comments_section_where",
                titleKey = "morphe_hide_comments_section_title",
                preferences = setOf(
                    SwitchPreference("morphe_hide_comments_section", titleKey = "morphe_hide_comments_section_in_player_title"),
                    SwitchPreference("morphe_hide_comments_section_in_home_feed")
                )
            ),
            SwitchPreference("morphe_hide_comments_community_guidelines"),
            SwitchPreference("morphe_hide_comments_contexts"),
            SwitchPreference("morphe_hide_comments_filter_bar_options", summary = true),
            SwitchPreference("morphe_hide_comments_gifs_and_images", summary = true),
            SwitchPreference("morphe_hide_comments_none_yet"),
            SwitchPreference("morphe_hide_comments_preview_comment", summary = true),
            SwitchPreference("morphe_hide_comments_preview_comment_cards", summary = true),
            SwitchPreference("morphe_hide_comments_topics", summary = true),
            SwitchPreference("morphe_hide_comments_visit_the_community_section")
        )

        PreferenceScreen.COMMENTS_BUTTONS.addPreferences(
            SwitchPreference("morphe_hide_comments_create_a_short_button"),
            SwitchPreference("morphe_hide_comments_dislike_button", titleKey = "morphe_hide_dislike_button_title"),
            SwitchPreference("morphe_hide_comments_emoji_button"),
            SwitchPreference("morphe_hide_comments_gif_button"),
            SwitchPreference("morphe_hide_comments_info_button"),
            SwitchPreference("morphe_hide_comments_menu_button", summary = true),
            SwitchPreference("morphe_hide_comments_thanks_button", titleKey = "morphe_hide_thanks_button_title"),
            SwitchPreference("morphe_hide_comments_timestamp_button"),
            SwitchPreference("morphe_hide_comments_translate_button", titleKey = "morphe_hide_translate_button_title")
        )

        PreferenceScreen.COMMENTS.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference(
                    "morphe_hide_comments_carousel",
                    summary = true,
                    tag = "app.morphe.extension.shared.settings.preference.BulletPointSwitchPreference"
                ),
                NonInteractivePreference(
                    "morphe_hide_comments_carousel_filter_strings",
                    summaryKey = null,
                    tag = "app.morphe.extension.youtube.settings.preference.FilterPartialNamesPreference",
                    selectable = true
                )
            ),
            SwitchPreference("morphe_disable_comment_replies_collapse", summary = true),
            SwitchPreference("morphe_sanitize_comments_highlighted_search_links", summary = true),
            SwitchPreference("morphe_show_comments_menu_reply", summary = true),
            PreferenceScreenPreference(
                "morphe_live_chat_screen",
                preferences = setOf(
                    SwitchPreference("morphe_hide_live_chat_ai_chat_summary"),
                    SwitchPreference("morphe_hide_live_chat_donators_bar"),
                    SwitchPreference("morphe_hide_live_chat_emoji_button", titleKey = "morphe_hide_comments_emoji_button_title"),
                    SwitchPreference("morphe_hide_live_chat_gift_animation_and_cards"),
                    SwitchPreference("morphe_hide_live_chat_gift_button"),
                    SwitchPreference("morphe_hide_live_chat_scroll_to_bottom_button"),
                    SwitchPreference("morphe_hide_live_chat_shop_button", titleKey = "morphe_hide_shop_button_title"),
                    SwitchPreference("morphe_hide_live_chat_thanks_button", titleKey = "morphe_hide_thanks_button_title"),
                    SwitchPreference("morphe_hide_live_chat_timed_reactions", summary = true),
                    SwitchPreference("morphe_hide_live_chat_tooltips", summary = true),
                    SwitchPreference("morphe_hide_live_chat_top_fans_button"),
                    SwitchPreference("morphe_show_live_chat_all_messages", summary = true)
                )
            )
        )

        PreferenceScreen.PLAYER_COMPONENTS.addPreferences(
            SwitchPreference("morphe_hide_ask_gemini_button", summary = true),
            SwitchPreference("morphe_hide_auto_generated_chapters"),
            SwitchPreference("morphe_hide_channel_bar"),
            SwitchPreference("morphe_hide_channel_watermark"),
            SwitchPreference("morphe_hide_chapters_button"),
            SwitchPreference("morphe_hide_in_this_video_button"),
            SwitchPreference("morphe_hide_join_membership_button", titleKey = "morphe_hide_join_button_title"),
            SwitchPreference("morphe_hide_live_chat_replay_button", summary = true),
            SwitchPreference("morphe_hide_player_gesture_hints", summary = true),
            SwitchPreference("morphe_hide_sync_button"),
            SwitchPreference("morphe_hide_tap_and_hold_gradient", summary = true),
            SwitchPreference("morphe_hide_video_title", summary = true),
            SwitchPreference("morphe_sanitize_video_subtitle", summary = true)
        )

        PreferenceScreen.PLAYER_PANELS.addPreferences(
            SwitchPreference("morphe_hide_crowdfunding_box"),
            SwitchPreference("morphe_hide_emergency_box"),
            SwitchPreference("morphe_hide_info_panels", summary = true),
            SwitchPreference("morphe_hide_medical_panels"),
            SwitchPreference("morphe_hide_subscribers_community_guidelines")
        )

        if (is_20_31_or_greater) {
            PreferenceScreen.FEED.addPreferences(
                PreferenceScreenPreference(
                    key = "morphe_explore_menu_screen",
                    sorting = Sorting.UNSORTED,
                    preferences = setOf(
                        SwitchPreference("morphe_hide_explore_button"),
                        SwitchPreference("morphe_hide_privacy_tos_footer"),
                        switchesDialogPreference(
                            key = "morphe_explore_menu_sections_category",
                            preferences = setOf(
                                SwitchPreference("morphe_hide_shopping_menu"),
                                SwitchPreference("morphe_hide_music_menu"),
                                SwitchPreference("morphe_hide_movies_menu"),
                                SwitchPreference("morphe_hide_hype_menu"),
                                SwitchPreference("morphe_hide_live_menu"),
                                SwitchPreference("morphe_hide_gaming_menu"),
                                SwitchPreference("morphe_hide_news_menu"),
                                SwitchPreference("morphe_hide_sports_menu"),
                                SwitchPreference("morphe_hide_courses_menu"),
                                SwitchPreference("morphe_hide_learning_menu"),
                                SwitchPreference("morphe_hide_fashion_menu"),
                                SwitchPreference("morphe_hide_podcasts_menu"),
                                SwitchPreference("morphe_hide_posts_menu"),
                                SwitchPreference("morphe_hide_playables_menu"),
                                SwitchPreference("morphe_hide_memberships_menu")
                            )
                        ),
                        switchesDialogPreference(
                            key = "morphe_explore_menu_apps_category",
                            preferences = setOf(
                                SwitchPreference("morphe_hide_youtube_premium_menu"),
                                SwitchPreference("morphe_hide_youtube_studio_menu"),
                                SwitchPreference("morphe_hide_youtube_music_menu"),
                                SwitchPreference("morphe_hide_youtube_kids_menu"),
                                SwitchPreference("morphe_hide_youtube_create_menu"),
                                SwitchPreference("morphe_hide_youtube_works_menu")
                            )
                        )
                    )
                )
            )
        }

        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_show_full_feed_titles", summary = true),
            PreferenceScreenPreference(
                key = "morphe_unwatched_videos_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_hide_watched_videos", summary = true),
                    seekBarPreference("morphe_watched_video_percentage", selectable = true),
                    SwitchPreference("morphe_unwatched_videos_button", summary = true),
                    switchesDialogPreference(
                        key = "morphe_unwatched_videos_screens",
                        preferences = setOf(
                            SwitchPreference("morphe_unwatched_videos_home"),
                            SwitchPreference("morphe_unwatched_videos_subscriptions"),
                            SwitchPreference("morphe_unwatched_videos_search"),
                            SwitchPreference("morphe_unwatched_videos_channels"),
                            SwitchPreference("morphe_unwatched_videos_related")
                        )
                    ),
                    screenInfoPreferenceCategory(
                        key = "morphe_unwatched_videos_about_category",
                        preferences = setOf(
                            bulletPointPreference("morphe_unwatched_videos_about")
                        )
                    )
                )
            ),
            PreferenceScreenPreference(
                key = "morphe_hide_keyword_content_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    switchesDialogPreference(
                        key = "morphe_hide_keyword_content_where",
                        titleKey = "morphe_hide_where_title",
                        preferences = setOf(
                            SwitchPreference("morphe_hide_keyword_content_home"),
                            SwitchPreference("morphe_hide_keyword_content_subscriptions"),
                            SwitchPreference("morphe_hide_keyword_content_search"),
                            SwitchPreference("morphe_hide_keyword_content_comments"),
                            SwitchPreference("morphe_hide_keyword_content_posts"),
                        )
                    ),
                    TextPreference("morphe_hide_keyword_content_phrases", inputType = InputType.TEXT_MULTI_LINE),
                    PreferenceCategory(
                        key = "morphe_hide_keyword_content_stats_category",
                        titleKey = "morphe_hide_stats_category_title",
                        sorting = Sorting.UNSORTED,
                        preferences = emptySet(),
                        tag = "app.morphe.extension.youtube.settings.preference.KeywordContentStatsPreferenceCategory"
                    ),
                    screenInfoPreferenceCategory(
                        key = "morphe_hide_keyword_content_about_category",
                        preferences = setOf(
                            bulletPointPreference("morphe_hide_keyword_content_about"),
                            NonInteractivePreference(
                                key = "morphe_hide_keyword_content_about_whole_words",
                                tag = "app.morphe.extension.youtube.settings.preference.HTMLPreference"
                            )
                        )
                    )
                )
            ),
            PreferenceScreenPreference(
                key = "morphe_hide_videos_by_views_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    switchesDialogPreference(
                        key = "morphe_hide_videos_by_views_where",
                        titleKey = "morphe_hide_where_title",
                        preferences = setOf(
                            SwitchPreference("morphe_hide_videos_by_views_home"),
                            SwitchPreference("morphe_hide_videos_by_views_search"),
                            SwitchPreference("morphe_hide_videos_by_views_subscriptions"),
                        )
                    ),
                    TextPreference("morphe_hide_videos_by_views_minimum", inputType = InputType.NUMBER),
                    TextPreference("morphe_hide_videos_by_views_maximum", inputType = InputType.NUMBER),
                    screenInfoPreferenceCategory(
                        key = "morphe_hide_videos_by_views_about_category",
                        preferences = setOf(
                            bulletPointPreference("morphe_hide_videos_by_views_about")
                        )
                    )
                )
            ),
            PreferenceScreenPreference(
                key = "morphe_hide_videos_by_duration_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    switchesDialogPreference(
                        key = "morphe_hide_videos_by_duration_where",
                        titleKey = "morphe_hide_where_title",
                        preferences = setOf(
                            SwitchPreference("morphe_hide_videos_by_duration_home"),
                            SwitchPreference("morphe_hide_videos_by_duration_search"),
                            SwitchPreference("morphe_hide_videos_by_duration_subscriptions"),
                        )
                    ),
                    TextPreference("morphe_hide_videos_by_duration_minimum", inputType = InputType.NUMBER),
                    TextPreference("morphe_hide_videos_by_duration_maximum", inputType = InputType.NUMBER),
                    screenInfoPreferenceCategory(
                        key = "morphe_hide_videos_by_duration_about_category",
                        preferences = setOf(
                            bulletPointPreference("morphe_hide_videos_by_duration_about")
                        )
                    )
                )
            ),
            switchesDialogPreference(
                key = "morphe_hide_filter_bar_screen",
                preferences = setOf(
                    SwitchPreference("morphe_hide_filter_bar_in_channel_page", titleKey = "morphe_hide_in_channel_page_title"),
                    SwitchPreference("morphe_hide_filter_bar_in_comments"),
                    SwitchPreference("morphe_hide_filter_bar_in_feed"),
                    SwitchPreference("morphe_hide_filter_bar_in_related_videos"),
                    SwitchPreference("morphe_hide_filter_bar_in_search", titleKey = "morphe_hide_in_search_results_title"),
                    SwitchPreference("morphe_hide_filter_bar_in_history", titleKey = "morphe_hide_in_watch_history_title")
                )
            ),
            PreferenceScreenPreference(
                key = "morphe_channel_screen",
                preferences = setOf(
                    noTitleUnsortedPreferenceCategory(
                        SwitchPreference("morphe_hide_channel_tab"),
                        NonInteractivePreference(
                            "morphe_hide_channel_tab_filter_strings",
                            summaryKey = null,
                            tag = "app.morphe.extension.youtube.settings.preference.FilterNamesPreference",
                            selectable = true
                        )
                    ),
                    SwitchPreference("morphe_hide_community_button"),
                    SwitchPreference("morphe_hide_join_button"),
                    SwitchPreference("morphe_hide_links_preview", summary = true),
                    SwitchPreference("morphe_hide_members_shelf", summary = true),
                    SwitchPreference("morphe_hide_posts_shelf"),
                    SwitchPreference("morphe_hide_store_button"),
                    SwitchPreference(
                        "morphe_hide_subscribe_button_in_channel_page",
                        titleKey = "morphe_hide_subscribe_button_title"
                    )
                )
            ),
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_hide_account_menu"),
                NonInteractivePreference(
                    "morphe_hide_account_menu_filter_strings",
                    summaryKey = null,
                    tag = "app.morphe.extension.youtube.settings.preference.FilterPartialNamesPreference",
                    selectable = true
                ),
                switchesDialogPreference(
                    key = "morphe_hide_account_menu_items",
                    preferences = setOf(
                        SwitchPreference("morphe_hide_account_menu_badges"),
                        SwitchPreference("morphe_hide_account_menu_downloads"),
                        SwitchPreference("morphe_hide_account_menu_liked_videos"),
                        SwitchPreference("morphe_hide_account_menu_watch_later"),
                        SwitchPreference("morphe_hide_account_menu_your_videos"),
                        SwitchPreference("morphe_hide_account_menu_privacy_tos_footer")
                    )
                )
            )
        )

        PreferenceScreen.FEED_SHELVES.addPreferences(
            SwitchPreference("morphe_hide_album_cards", summary = true),
            SwitchPreference("morphe_hide_artist_cards", summary = true),
            SwitchPreference("morphe_hide_course_cards"),
            SwitchPreference("morphe_hide_history_shelf"),
            SwitchPreference("morphe_hide_horizontal_shelves", summary = true),
            SwitchPreference("morphe_hide_image_shelf", summary = true),
            SwitchPreference("morphe_hide_live_streams", summary = true),
            SwitchPreference("morphe_hide_members_only_videos", summary = true),
            SwitchPreference("morphe_hide_mix_playlists"),
            SwitchPreference("morphe_hide_movies_section"),
            SwitchPreference("morphe_hide_playables", summary = true),
            SwitchPreference("morphe_hide_playlist_cards"),
            SwitchPreference("morphe_hide_podcast_cards"),
            SwitchPreference("morphe_hide_search_term_thumbnails", summary = true),
            SwitchPreference("morphe_hide_ticket_shelf"),
            SwitchPreference("morphe_hide_web_search_results", summary = true),
            SwitchPreference("morphe_hide_you_may_like_section")
        )

        PreferenceScreen.FEED_CHANNELS.addPreferences(
            SwitchPreference("morphe_hide_channel_buttons", summary = true),
            SwitchPreference("morphe_hide_compact_banner", summary = true),
            ListPreference("morphe_hide_expandable_card"),
            SwitchPreference("morphe_hide_handle", summary = true),
            SwitchPreference("morphe_hide_latest_videos_button", summary = true),
            SwitchPreference("morphe_hide_notify_me_button", summary = true),
            SwitchPreference("morphe_hide_show_more_button", summary = true),
            ListPreference("morphe_subscribed_channels_bar"),
            SwitchPreference("morphe_hide_view_channel_button"),
            SwitchPreference("morphe_hide_visit_channel_button"),
            SwitchPreference("morphe_hide_visit_community_button")
        )

        PreferenceScreen.FEED_BANNERS.addPreferences(
            SwitchPreference("morphe_hide_floating_microphone_button", summary = true),
            SwitchPreference("morphe_hide_get_premium_button"),
            SwitchPreference(
                "morphe_hide_help_feedback_menu",
                titleKey = "morphe_hide_player_flyout_help_title",
                summary = true
            ),
            SwitchPreference("morphe_hide_invite_to_message_card", summary = true),
            SwitchPreference("morphe_hide_notifications_menu_header", summary = true),
            SwitchPreference("morphe_hide_surveys", summary = true),
            SwitchPreference("morphe_hide_unavailable_videos_hidden_banner", summary = true)
        )

        PreferenceScreen.APPEARANCE.addPreferences(
            SwitchPreference("morphe_hide_youtube_doodles", summary = true)
        )

        PreferenceScreen.FEED_THUMBNAILS.addPreferences(
            SwitchPreference(
                "morphe_hide_upload_time",
                summary = true,
                tag = "app.morphe.extension.shared.settings.preference.BulletPointSwitchPreference"
            ),
            SwitchPreference("morphe_hide_video_thumbnail"),
            SwitchPreference("morphe_hide_video_labels", summary = true),
            SwitchPreference(
                "morphe_hide_view_count",
                summary = true,
                tag = "app.morphe.extension.shared.settings.preference.BulletPointSwitchPreference"
            )
        )

        PreferenceScreen.FEED_POSTS.addPreferences(
            switchesDialogPreference(
                key = "morphe_hide_community_posts_screen",
                titleKey = "morphe_hide_community_posts_title",
                preferences = setOf(
                    SwitchPreference("morphe_hide_community_posts_channel", titleKey = "morphe_hide_in_channel_page_title"),
                    SwitchPreference("morphe_hide_community_posts_home", titleKey = "morphe_hide_shorts_home_title"),
                    SwitchPreference("morphe_hide_community_posts_subscriptions", titleKey = "morphe_hide_shorts_subscriptions_title")
                )
            ),
            PreferenceScreenPreference(
                key = "morphe_post_buttons_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    ListPreference("morphe_post_buttons_layout"),
                    ListPreference("morphe_post_like_dislike_buttons", tag = EXPLAINED_LIST_PREFERENCE),
                    SwitchPreference("morphe_hide_post_comment_button"),
                    SwitchPreference("morphe_hide_post_comments_preview", summary = true),
                    SwitchPreference("morphe_hide_post_share_button", titleKey = "morphe_hide_share_button_title", summary = true)
                )
            )
        )

        PreferenceScreen.FEED_VIDEO_MENU.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_hide_feed_flyout_menu"),
                NonInteractivePreference(
                    "morphe_hide_feed_flyout_menu_filter_strings",
                    summaryKey = null,
                    tag = "app.morphe.extension.youtube.settings.preference.FilterNamesPreference",
                    selectable = true
                )
            )
        )

        PreferenceScreen.MISC.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_custom_filter_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_custom_filter"),
                    TextPreference(
                        "morphe_custom_filter_strings",
                        titleKey = "morphe_custom_filter_screen_title",
                        inputType = InputType.TEXT_MULTI_LINE
                    )
                )
            )
        )

        addLithoFilter(LAYOUT_COMPONENTS_FILTER)
        addLithoFilter(DESCRIPTION_COMPONENTS_FILTER)

        // The community posts are not hidden on the community page of a channel.
        addBrowseIdHook("$LAYOUT_COMPONENTS_FILTER->setBrowseId(Ljava/lang/String;)V")
        addSearchResultsHook("$LAYOUT_COMPONENTS_FILTER->clearBrowseId()V")

        if (is_20_31_or_greater) {
            addLithoFilter(EXPLORE_MENU_FILTER)
        }
        if (is_21_35_or_greater) {
            // The A/B layout with tabs at the top of Home shows some items of the explore menu as tabs.
            addBrowseResponseTabsHook("$EXPLORE_MENU_FILTER->filterBrowseTabs(Ljava/util/List;)Ljava/util/List;")
        }
        addLithoFilter(COMMENTS_FILTER)
        addLithoFilter(KEYWORD_FILTER)
        addLithoFilter(VIEW_COUNT_FILTER)
        addLithoFilter(VIDEO_DURATION_FILTER)
        hookElement("$FEED_TITLE_CLASS->onElementLoaded")
        hookSpannableStringResult(FEED_TITLE_CLASS)
        hookLithoSpannableString(FEED_TITLE_CLASS)
        hookRenderNextSpannableString(FEED_TITLE_CLASS)
        hookCompactVideoTitle("$FEED_TITLE_CLASS->onVideoTitleBound")
        hookPlaylistPanelVideoTitle("$FEED_TITLE_CLASS->onVideoTitleBound")

        // Change the line limit before measurement, so the card reserves space for the extra lines.
        LithoTextLayoutFingerprint.let {
            val obtain = it.instructionMatches.first()
            val textRegister = obtain.instruction.registersUsed.first()
            val maxLinesRegister = it.instructionMatches[1].instruction.registersUsed[1]

            it.method.addInstructionsAtControlFlowLabel(
                obtain.index,
                """
                    invoke-static { v$textRegister, v$maxLinesRegister }, $FEED_TITLE_CLASS->getMaxLines(Ljava/lang/CharSequence;I)I
                    move-result v$maxLinesRegister
                """
            )
        }

        // The element of a RenderNext text, and with it the title mark, is known only from 21.13.
        if (is_21_13_or_greater) {
            RenderNextParagraphLayoutFingerprint.matchAll().forEach {
                // Change the parameters before the method chooses a single-line BoringLayout.
                it.method.addInstructions(
                    0,
                    $$"""
                        invoke-static { p0, p7 }, $$FEED_TITLE_CLASS->getEllipsize(Ljava/lang/CharSequence;Landroid/text/TextUtils$TruncateAt;)Landroid/text/TextUtils$TruncateAt;
                        move-result-object p7
                        invoke-static { p0, p8 }, $$FEED_TITLE_CLASS->getMaxLines(Ljava/lang/CharSequence;I)I
                        move-result p8
                    """
                )
            }
        }

        addLithoFilter(WATCHED_VIDEO_FILTER)
        // The rows of the channel pages have no video in the buffer of their path.
        hookElement("$WATCHED_VIDEO_FILTER->filterElement")
        hookToolBar("$UNWATCHED_VIDEOS_BUTTON->onToolbarIcon")
        hookElement("$UNWATCHED_CHANNEL_BUTTON->onElementLoaded")
        addLithoFilter(CUSTOM_FILTER)
        addSpanFilter(SANITIZE_VIDEO_SUBTITLE_FILTER)
        addSpanFilter(SEARCH_LINKS_FILTER)
        hookElement("$KEYWORD_FILTER->onElementLoaded")
        hookElement("$VIEW_COUNT_FILTER->onElementLoaded")
        // The labels of the elements that RenderNext draws are not parts of their own.
        hookElement("$LAYOUT_COMPONENTS_FILTER->hideVideoLabels")
        hookElement("$LAYOUT_COMPONENTS_FILTER->hideChannelCardButtons")
        hookTreeNodeResult("$COMMENTS_FILTER->hideCommentsFilterBarOptions")

        // RenderNext can draw the videos without calling the filter. The videos are hidden before
        // the Feed card layout patch converts them.
        hookElement("$LAYOUT_COMPONENTS_FILTER->hideMembersOnlyVideo", beforeOtherHooks = true)

        // region hide mix playlists

        // The mixes of the card layout have no url of the mix, and are hidden by their element,
        // like the playlists, courses and podcasts of the card layout. The cards are hidden before
        // the Feed card layout patch converts them to the classic layout, which has no content type.
        hookElement("$LAYOUT_COMPONENTS_FILTER->hidePlaylistCards", beforeOtherHooks = true)

        ParseElementFromBufferFingerprint.let {
            // The conversion context parameter is reused before the filter is called.
            it.method.cloneParameters().apply {
                // Cloning adds move instructions to the start of the method.
                val insertIndex = it.instructionMatches.first().index + numberOfParameterRegistersLogical

                val returnEmptyComponentIndex = it.instructionMatches[4].index + numberOfParameterRegistersLogical
                val returnEmptyComponentInstruction = getInstruction(returnEmptyComponentIndex)
                val returnEmptyComponentRegister = (returnEmptyComponentInstruction as FiveRegisterInstruction).registerC

                // p2 is the conversion context and p3 is the byte array.
                addInstructionsAtControlFlowLabel(
                    insertIndex,
                    """
                        invoke-static { p3 }, $LAYOUT_COMPONENTS_FILTER->filterMixPlaylists([B)Z
                        move-result t0
                        if-eqz t0, :show
                        invoke-static { p2 }, $LITHO_FILTER_EXTENSION_CLASS->removeFilteredElementListItem($EXTENSION_CONTEXT_INTERFACE)V
                        move-object/from16 v$returnEmptyComponentRegister, p1   # Required for 19.47
                        goto :return_empty_component
                        :show
                        nop
                    """,
                    ExternalLabel("return_empty_component", returnEmptyComponentInstruction),
                )
            }
        }

        // endregion

        // region hide watermark (legacy code for old versions of YouTube)

        ShowWatermarkFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                removeInstruction(index)
                addInstructions(
                    index,
                    """
                        invoke-static {}, $LAYOUT_COMPONENTS_FILTER->showWatermark()Z
                        move-result v$register
                    """
                )
            }
        }

        // endregion

        // region hide show more button

        val (textViewField, buttonContainerField) = with (HideShowMoreButtonSetViewFingerprint) {
            val textViewIndex = instructionMatches[1].index
            val buttonContainerIndex = instructionMatches[3].index

            Pair(
                method.getInstruction<ReferenceInstruction>(textViewIndex).reference,
                method.getInstruction<ReferenceInstruction>(buttonContainerIndex).reference
            )
        }

        val parentViewMethod = HideShowMoreButtonGetParentViewFingerprint.method

        HideShowMoreButtonFingerprint.clearMatch()
        HideShowMoreButtonFingerprint.let {
            it.method.apply {
                val helperMethod = it.classDef.addMethod(
                    name = "patch_hideShowMoreButton",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                    smali = """
                        move-object/from16 v0, p0
                        invoke-virtual { v0 }, $parentViewMethod
                        move-result-object v1
                        iget-object v2, v0, $buttonContainerField
                        iget-object v3, v0, $textViewField
                        invoke-static { v1, v2, v3 }, $LAYOUT_COMPONENTS_FILTER->hideShowMoreButton(Landroid/view/View;Landroid/view/View;Landroid/widget/TextView;)V
                        return-void
                    """
                )

                // Some app targets jump directly to the return. Insert at the
                // control flow label so the branches run the helper as well.
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-direct { p0 }, $helperMethod"
                    )
                }
            }
        }

        // endregion

        // region hide subscribed channels bar

        // Tablet
        val constructorFingerprint = HideSubscribedChannelsBarConstructorFingerprint

        constructorFingerprint.let {
            it.method.injectHideViewCall(
                it.instructionMatches[1].index,
                LAYOUT_COMPONENTS_FILTER,
                "hideSubscribedChannelsBar"
            )
        }

        // Phone (landscape mode)
        HideSubscribedChannelsBarLandscapeFingerprint.match(
            constructorFingerprint.originalClassDef
        ).let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $LAYOUT_COMPONENTS_FILTER->hideSubscribedChannelsBar(I)I
                        move-result v$register
                    """
                )
            }
        }

        // endregion

        // region hide album cards

        AlbumCardsFingerprint.let {
            it.method.injectHideViewCall(
                it.instructionMatches.last().index,
                LAYOUT_COMPONENTS_FILTER,
                "hideAlbumCard"
            )
        }

        // endregion

        // region hide page header buttons

        hookElement("$LAYOUT_COMPONENTS_FILTER->hidePageHeaderButtons")

        // endregion

        // region hide Join button below the player

        hookElement("$LAYOUT_COMPONENTS_FILTER->hideWatchPageJoinButton")

        // endregion

        // region hide Subscriptions section header buttons

        hookElement("$LAYOUT_COMPONENTS_FILTER->hideSubscriptionsHeaderButtons")

        // endregion

        // region hide 'Members only' chip

        hookElement("$LAYOUT_COMPONENTS_FILTER->hideMembersOnlyChip")

        // endregion

        // region hide expandable card of the videos

        hookElement("$LAYOUT_COMPONENTS_FILTER->hideVideoExpandableCard")

        // endregion

        // region hide view count and upload time of the cards

        // The cards show the view count and the upload time in parts of their own, which are removed from the element.
        hookElement("$LAYOUT_COMPONENTS_FILTER->hideCardMetadataParts")

        // The RenderNext cards show them in the text below the title.
        hookRenderNextSpannableString(LAYOUT_COMPONENTS_FILTER)

        // The view count below the title of the watch page and at the top of the description.
        hookElement("$LAYOUT_COMPONENTS_FILTER->hideWatchPageViewCount")

        // endregion

        // region post buttons

        hookElement("$LAYOUT_COMPONENTS_FILTER->setPostButtons")

        // endregion

        // region hide comments carousel and Topics, and disable collapsing of the replies

        hookElement("$COMMENTS_FILTER->onCommentsLoaded")

        // The title of the carousel scrolls its pages while the preview comment is hidden.
        // Litho uses the touch listener of the view.
        hookRenderNextTouch("$COMMENTS_FILTER->onRenderNextTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z")

        // endregion

        // region hide comments info button

        hookCommentsInfoButton("$COMMENTS_FILTER->hideCommentsInfoButton(Landroid/view/View;)V")


        //endregion

        // region hide guidelines sheet shown before commenting

        hookEntityPayload("$COMMENTS_FILTER->hideGuidelinesSheet")

        // endregion

        // region disable opening the replies page of a comment

        hookEntityPayload("$COMMENTS_FILTER->removeRepliesPageCommands")

        // endregion

        // region add Reply to the menu of the comments

        hookEntityPayload("$COMMENTS_FILTER->addReplyToMenu")

        // endregion

        // region hide crowdfunding box

        // 21.49+ does not have the layout.
        if (!is_21_49_or_greater) {
            CrowdfundingBoxFingerprint.let {
                it.method.injectHideViewCall(
                    it.instructionMatches.last().index,
                    LAYOUT_COMPONENTS_FILTER,
                    "hideCrowdfundingBox"
                )
            }
        }

        // endregion

        // region hide HaTS surveys

        HatsSurveyDisplayFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $LAYOUT_COMPONENTS_FILTER->hideHatsSurvey()Z
                move-result v0
                if-eqz v0, :show
                return-void
                :show
                nop
            """
        )

        // endregion

        // region hide live chat donators bar

        LiveChatDonatorsBarFingerprint.let {
            it.method.injectHideViewCall(
                it.instructionMatches.last().index,
                COMMENTS_FILTER,
                "hideLiveChatDonatorsBar"
            )
        }

        // endregion

        // region collapse filtered boxes of the fullscreen engagement panel

        // The box keeps its rounded border and padding when the element in it is filtered.
        MetadataHighlightsColumnMeasureFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow {
                opcode == Opcode.INVOKE_SUPER && getReference<MethodReference>()?.name == "onMeasure"
            }.forEach { index ->
                val boxRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$boxRegister }, $LAYOUT_COMPONENTS_FILTER->isEngagementPanelBoxEmpty(Landroid/view/ViewGroup;)Z
                        move-result t0
                        if-eqz t0, :not_empty
                        const/4 t0, 0x0
                        invoke-virtual { v$boxRegister, t0, t0 }, $definingClass->setMeasuredDimension(II)V
                        :not_empty
                        nop
                    """
                )
            }
        }

        // endregion

        // region hide floating microphone

        fun Match.hideFloatingMicrophoneButton() {
            method.apply {
                val index = instructionMatches.last().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $LAYOUT_COMPONENTS_FILTER->hideFloatingMicrophoneButton(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        if (is_21_11_or_greater) {
            // Hook every controller class, because a server flag chooses which one is used.
            ShowFloatingMicrophoneButtonParentFingerprint.matchAllClasses().forEach { classDef ->
                // matchAll, because match(classDef) keeps the first match and returns it for every class.
                ShowFloatingMicrophoneButtonFingerprint.matchAll(classDef, 1..1)
                    .forEach { it.hideFloatingMicrophoneButton() }
                if (is_21_25_or_greater) {
                    ShowFloatingMicrophoneButtonStubFingerprint.matchAll(classDef, 1..1)
                        .forEach { it.hideFloatingMicrophoneButton() }
                }
            }
        } else {
            ShowFloatingMicrophoneButtonLegacyFingerprint.match().hideFloatingMicrophoneButton()
        }

        // endregion

        // region hide latest videos button

        listOf(
            LatestVideosContentPillFingerprint,
            LatestVideosBarFingerprint,
        ).forEach { fingerprint ->
            fingerprint.let {
                it.method.injectHideViewCall(
                    it.instructionMatches.last().index,
                    LAYOUT_COMPONENTS_FILTER,
                    "hideLatestVideosButton"
                )
            }
        }

        // endregion

        // region hide YouTube Doodles

        YouTubeDoodlesImageViewFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(
                methodCall(name = "setImageDrawable")
            ).forEach { insertIndex ->
                val drawableRegister = getInstruction<FiveRegisterInstruction>(insertIndex).registerD
                val imageViewRegister = getInstruction<FiveRegisterInstruction>(insertIndex).registerC

                replaceInstruction(
                    insertIndex,
                    "invoke-static { v$imageViewRegister, v$drawableRegister }, $LAYOUT_COMPONENTS_FILTER->" +
                            "setDoodleDrawable(Landroid/widget/ImageView;Landroid/graphics/drawable/Drawable;)V"
                )
            }
        }

        // endregion

        // region hide view count

        HideViewCountFingerprint.let {
            it.method.apply {
                // The string passed to the span method is the returned string.
                // 21.42+ jumps to a shared return, so the register of a return instruction can't be used.
                val returnStringRegister = it.instructionMatches.last()
                    .getInstruction<FiveRegisterInstruction>().registerC

                // The instruction where the text dimension is retrieved.
                val applyDimensionIndex = it.instructionMatches[2].index

                // A float value is passed which is used to determine subtitle text size.
                val floatDimensionRegister = getInstruction<OneRegisterInstruction>(
                    applyDimensionIndex + 1
                ).registerA

                addInstructions(
                    applyDimensionIndex,
                    """
                        invoke-static { v$returnStringRegister, v$floatDimensionRegister }, $LAYOUT_COMPONENTS_FILTER->modifyFeedSubtitleSpan(Landroid/text/SpannableString;F)Landroid/text/SpannableString;
                        move-result-object v$returnStringRegister
                    """
                )
            }
        }

        // The metadata of the videos of channel pages is created as a text of its own.
        hookSpannableStringResult(LAYOUT_COMPONENTS_FILTER, "modifyVideoMetadataText")

        // 20.51 and lower show the metadata of the videos of a playlist in a text view of their own,
        // which is changed once the app sets its text. 21.23+ shows them as Litho elements.
        PlaylistVideoViewCountConstructorFingerprint.matchAll().forEach { constructorMatch ->
            getPlaylistVideoViewCountSetTextFingerprint(
                constructorMatch.instructionMatches.last().fieldReference
            ).let {
                it.method.apply {
                    // The text view is passed to the method that sets its text.
                    val textViewRegister = it.instructionMatches.first()
                        .getInstruction<TwoRegisterInstruction>().registerA

                    addInstruction(
                        it.instructionMatches.last().index + 1,
                        "invoke-static { v$textViewRegister }, $LAYOUT_COMPONENTS_FILTER->modifyPlaylistVideoMetadata(Landroid/widget/TextView;)V"
                    )
                }
            }
        }

        // The videos of some lists, such as the watch history, are native views.
        CompactVideoViewCountFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val viewCountRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$viewCountRegister }, $LAYOUT_COMPONENTS_FILTER->hideCompactVideoViewCount(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                        move-result-object v$viewCountRegister
                    """
                )
            }
        }

        HistoryVideoViewCountFingerprint.let {
            it.method.apply {
                val concatIndex = it.instructionMatches.last().index
                val textsRegister = getInstruction<FiveRegisterInstruction>(concatIndex).registerC

                replaceInstruction(
                    concatIndex,
                    "invoke-static { v$textsRegister }, $LAYOUT_COMPONENTS_FILTER->concatHistoryVideoText([Ljava/lang/CharSequence;)Ljava/lang/CharSequence;"
                )

                val viewCountRegister = getInstruction<OneRegisterInstruction>(
                    it.instructionMatches[3].index
                ).registerA

                // The view count is the whole text of a video without an upload time.
                addInstructionsAtControlFlowLabel(
                    it.instructionMatches.first().index,
                    """
                        invoke-static { v$viewCountRegister }, $LAYOUT_COMPONENTS_FILTER->hideCompactVideoViewCount(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                        move-result-object v$viewCountRegister
                    """
                )
            }
        }

        // The videos of the playlist panel of the player are native views.
        getPlaylistPanelVideoInfoSetTextFingerprint(
            PlaylistPanelVideoInfoConstructorFingerprint.instructionMatches.last().fieldReference
        ).let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val textRegister = getInstruction<FiveRegisterInstruction>(index).registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$textRegister }, $LAYOUT_COMPONENTS_FILTER->modifyPlaylistVideoMetadata(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                        move-result-object v$textRegister
                    """
                )
            }
        }

        // endregion

        // region hide filter bar

        arrayOf(
            if (is_20_31_or_greater && !is_21_49_or_greater) {
                FilterBarHeightFingerprint
            } else {
                FilterBarHeightLegacyFingerprint
            } to "hideInFeed",
            SearchResultsChipBarFingerprint to "hideInSearch"
        ).forEach { (fingerprint, methodName) ->
            fingerprint.method.apply {
                val moveIndex = fingerprint.instructionMatches[fingerprint.instructionMatches.lastIndex - 1].index
                val sizeRegister = getInstruction<OneRegisterInstruction>(moveIndex).registerA

                addInstructions(
                    moveIndex + 1,
                    """
                        invoke-static { v$sizeRegister }, $LAYOUT_COMPONENTS_FILTER->$methodName(I)I
                        move-result v$sizeRegister
                    """
                )
            }
        }

        // The search results can also show the filter bar as a chip cloud item of the results list.
        ChipCloudPresenterBindFingerprint.let {
            it.method.apply {
                it.instructionMatches.takeLast(2).forEach { match ->
                    val addViewInstruction = match.getInstruction<FiveRegisterInstruction>()

                    replaceInstruction(
                        match.index,
                        "invoke-static { v${addViewInstruction.registerC}, v${addViewInstruction.registerD} }, " +
                                "$LAYOUT_COMPONENTS_FILTER->hideInSearch(Landroid/widget/FrameLayout;Landroid/view/View;)V"
                    )
                }
            }
        }

        // The mirror class has two views to hide, the last one is hooked first to keep the index of the other.
        listOf(
            RelatedChipCloudFingerprint to 2,
            RelatedChipCloudMirrorClassFingerprint to 4,
            RelatedChipCloudMirrorClassFingerprint to 2
        ).forEach { (fingerprint, matchIndex) ->
            fingerprint.let {
                it.method.apply {
                    val match = it.instructionMatches[matchIndex]
                    val index = match.index
                    val register = match.instruction.registersUsed[0]

                    addInstruction(
                        index + 1,
                        "invoke-static { v$register }, $LAYOUT_COMPONENTS_FILTER->hideInRelatedVideos(Landroid/view/View;)V"
                    )
                }
            }
        }

        // fix: related video overlay is broken due to patch.
        overrideRelatedVideoOverlay("$LAYOUT_COMPONENTS_FILTER->hideInRelatedVideos(Z)Z")

        PanelSubheaderFingerprint.let {
            it.method.apply {
                val setVisibilityIndex = it.instructionMatches.last().index
                val subheaderRegister = getInstruction<FiveRegisterInstruction>(setVisibilityIndex).registerC

                addInstruction(
                    setVisibilityIndex + 1,
                    "invoke-static { v$subheaderRegister }, $COMMENTS_FILTER->hideInComments(Landroid/view/View;)V"
                )
            }
        }

        // endregion

        // region hide you may like section

        val searchSuggestionEndpointField = SearchSuggestionEndpointFingerprint
            .instructionMatches.first().fieldReference
        val searchSuggestionEndpointClass = searchSuggestionEndpointField.definingClass

        SearchBoxTypingStringFingerprint.let {
            it.method.apply {
                // A collection of search suggestions.
                // This includes trending search (also known as 'You may like' section) and your search history.
                val searchSuggestionCollectionField =
                    it.instructionMatches.first().fieldReference
                val typedStringField =
                    it.instructionMatches[2].fieldReference

                val helperMethod = it.classDef.addMethod(
                    name = "patch_setSearchSuggestions",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                    parameters = listOf(parameterTypes.first().toString()),
                    smali = """
                        move-object/from16 v0, p1
                        iget-object v1, v0, $typedStringField

                        # Check if the setting is enabled and if the typed string is empty.
                        invoke-static { v1 }, $LAYOUT_COMPONENTS_FILTER->hideYouMayLikeSection(Ljava/lang/String;)Z
                        move-result v1

                        # If the setting is disabled or the typed string is not empty, do nothing.
                        if-eqz v1, :ignore

                        # Get a collection of search suggestions.
                        iget-object v1, v0, $searchSuggestionCollectionField
                        if-eqz v1, :ignore

                        # Create a new list to hold filtered search suggestions.
                        new-instance v2, Ljava/util/ArrayList;
                        invoke-direct { v2 }, Ljava/util/ArrayList;-><init>()V

                        # Iterate through the collection and check if the search suggestion is the search history.
                        invoke-interface { v1 }, Ljava/util/Collection;->iterator()Ljava/util/Iterator;
                        move-result-object v3

                        :loop
                        invoke-interface { v3 }, Ljava/util/Iterator;->hasNext()Z
                        move-result v1
                        if-eqz v1, :exit

                        invoke-interface { v3 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                        move-result-object v1

                        instance-of v4, v1, $searchSuggestionEndpointClass
                        if-eqz v4, :add_item

                        check-cast v1, $searchSuggestionEndpointClass

                        # Each search suggestion has a command endpoint.
                        # If the search suggestion is the search history, the command includes the keyword '/delete'.
                        iget-object v4, v1, $searchSuggestionEndpointField
                        invoke-static { v1, v4 }, $LAYOUT_COMPONENTS_FILTER->isSearchHistory(Ljava/lang/Object;Ljava/lang/String;)Z
                        move-result v4

                        # If this search suggestion is not the search history, skip adding it.
                        if-eqz v4, :loop

                        :add_item
                        invoke-virtual { v2, v1 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                        goto :loop

                        # Save the updated collection to a field.
                        :exit
                        iput-object v2, v0, $searchSuggestionCollectionField

                        :ignore
                        return-void
                    """
                )

                addInstruction(
                    0,
                    "invoke-direct { p0, p1 }, $helperMethod"
                )
            }
        }

        // endregion

        // region hide flyout menu items

        BottomSheetMenuItemBuilderFingerprint.matchAll().forEach { match ->
            match.let {
                it.method.apply {
                    val index = it.instructionMatches[1].index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index + 1,
                        """
                            invoke-static { v$register }, $LAYOUT_COMPONENTS_FILTER->hideFlyoutMenu(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                            move-result-object v$register      
                        """
                    )
                }
            }
        }

        ContextualMenuItemBuilderFingerprint.let {
            it.clearMatch()

            it.method.apply {
                val index = it.instructionMatches[2].index
                val targetInstruction = getInstruction<FiveRegisterInstruction>(index)

                addInstruction(
                    index + 1,
                    "invoke-static { v${targetInstruction.registerC}, v${targetInstruction.registerD} }, " +
                            "$LAYOUT_COMPONENTS_FILTER->hideFlyoutMenu(Landroid/widget/TextView;Ljava/lang/CharSequence;)V"
                )
            }
        }

        // The list popup menu ignores the zero height of a hidden item and only keeps its text hidden,
        // so the filtered items are left out of the items of the popup menus instead.
        // The items of the menu are filtered after they are resolved, as an item of the menu,
        // such as a conditional item, can be replaced by another item.
        val menuItemTitleMethod = ContextualMenuItemBuilderFingerprint.instructionMatches.first().methodReference

        MenuItemListBuilderFingerprint.let {
            it.method.apply {
                val menuItemType = it.instructionMatches[4].getInstruction<ReferenceInstruction>().reference.toString()
                if (menuItemTitleMethod.parameterTypes.first().toString() != menuItemType) {
                    throw PatchException("Unexpected menu item title method: $menuItemTitleMethod")
                }

                mutableClassDefBy(menuItemType).apply {
                    addPatchInterface(
                        EXTENSION_FLYOUT_MENU_ITEM_INTERFACE,
                        "patch_getFlyoutMenuItemTitle",
                        """
                            invoke-static { p0 }, $menuItemTitleMethod
                            move-result-object v0
                            return-object v0
                        """
                    )
                }

                val addItemsIndex = it.instructionMatches.last().index
                val itemsRegister = getInstruction<FiveRegisterInstruction>(addItemsIndex).registerD

                addInstructions(
                    addItemsIndex,
                    """
                        invoke-static { v$itemsRegister }, $LAYOUT_COMPONENTS_FILTER->hideFlyoutMenuItems(Ljava/lang/Iterable;)Ljava/lang/Iterable;
                        move-result-object v$itemsRegister
                    """
                )
            }
        }

        // The placeholder of a conditional item, such as the download item, is not filtered.
        // Otherwise, the menu leaves it out and never shows the items it is replaced with in the background,
        // such as the items of a downloaded video. The items it is replaced with are filtered instead.
        ConditionalMenuItemResolvedFingerprint.let {
            it.method.apply {
                val streamIndex = it.instructionMatches.first().index
                val itemsRegister = getInstruction<FiveRegisterInstruction>(streamIndex).registerC

                addInstructions(
                    streamIndex,
                    """
                        invoke-static { v$itemsRegister }, $LAYOUT_COMPONENTS_FILTER->hideFlyoutMenuItems(Ljava/lang/Iterable;)Ljava/lang/Iterable;
                        move-result-object v$itemsRegister
                        check-cast v$itemsRegister, Ljava/util/Collection;
                    """
                )
            }
        }

        ActionBarMenuBuilderFingerprint.let {
            it.method.apply {
                val addIndex = it.instructionMatches[2].index
                val addInstruction = getInstruction<FiveRegisterInstruction>(addIndex)

                // The later index first, so the earlier one is not shifted.
                addInstructionsAtControlFlowLabel(
                    it.instructionMatches.last().index,
                    "invoke-static { p0 }, " +
                            "$LAYOUT_COMPONENTS_FILTER->hideToolbarMenuItems(Landroid/view/Menu;)V"
                )

                val insertIndex = if (getInstruction(addIndex + 1).opcode == Opcode.MOVE_RESULT_OBJECT) {
                    addIndex + 2
                } else {
                    addIndex + 1
                }

                addInstruction(
                    insertIndex,
                    "invoke-static { v${addInstruction.registerE} }, " +
                            "$LAYOUT_COMPONENTS_FILTER->onToolbarMenuItemAdded(I)V"
                )
            }
        }

        // The buttons of the toolbar are not hidden.
        ToolbarMenuItemSetShowAsActionFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_TOOLBAR_MENU_ITEM_INTERFACE,
                "patch_getShowAsAction",
                it.instructionMatches.last().fieldReference
            )
        }

        // endregion

        // region hide channel tab

        ChannelTabRendererFingerprint.method.apply {
            val channelTabMatch = ChannelTabRendererFingerprint.instructionMatches[1]
            val selectedIndexRegister = channelTabMatch.getInstruction<FiveRegisterInstruction>().registerD

            addInstructions(
                channelTabMatch.index,
                """
                    invoke-static { v$selectedIndexRegister }, $LAYOUT_COMPONENTS_FILTER->getChannelTabSelectedIndex(I)I
                    move-result v$selectedIndexRegister
                """
            )

            val iteratorIndex = indexOfFirstInstructionReversedOrThrow(
                methodCall(name = "hasNext")
            )
            val iteratorRegister = getInstruction<FiveRegisterInstruction>(iteratorIndex).registerC

            if (is_21_20_or_greater) {
                val addMethod = ChannelTabAddFingerprint.method
                val channelTabBuilderMethod =
                    if (is_21_25_or_greater) ChannelTabBuilderFingerprint.channelTabBuilderMethod()
                    else channelTabBuilderLegacyMethod

                val targetIndex = addMethod.indexOfFirstInstructionReversedOrThrow(
                    methodCall(
                        returnType = channelTabBuilderMethod.returnType,
                        parameters = channelTabBuilderMethod.parameterTypes.map { it.toString() }
                    )
                )

                val objectIndex = addMethod.indexOfFirstInstructionReversedOrThrow(
                    targetIndex, Opcode.IGET_OBJECT
                )
                val titleStringFieldRef = addMethod.getInstruction<ReferenceInstruction>(
                    objectIndex
                ).reference as FieldReference
                val nextIndex = indexOfFirstInstructionOrThrow(
                    iteratorIndex,
                    methodCall(name = "next")
                )

                val protoObjectIndex = indexOfFirstInstructionOrThrow(nextIndex, Opcode.IGET_OBJECT)

                val protoInstruction = getInstruction<TwoRegisterInstruction>(protoObjectIndex)
                val protoRegister = protoInstruction.registerA
                val tabRegister = protoInstruction.registerB
                val protoFieldRef = getInstruction<ReferenceInstruction>(
                    protoObjectIndex
                ).reference as FieldReference

                // Some versions (21.36 - 21.41, 21.47+) read the tab proto from a typed field.
                // Others read an Object field and cast it.
                val isTypedProtoField = protoFieldRef.type != "Ljava/lang/Object;"

                val insertIndex = if (isTypedProtoField) {
                    protoObjectIndex + 1
                } else {
                    indexOfFirstInstructionOrThrow(protoObjectIndex, Opcode.CHECK_CAST) + 1
                }

                val checkCastInstruction = if (isTypedProtoField) {
                    ""
                } else {
                    val checkCastIndex = insertIndex - 1
                    val checkCastRef = getInstruction<ReferenceInstruction>(checkCastIndex).reference
                    "check-cast v$protoRegister, $checkCastRef"
                }

                addInstructions(
                    insertIndex,
                    """
                        iget-object v$protoRegister, v$protoRegister, $titleStringFieldRef
                        invoke-static { v$protoRegister }, $LAYOUT_COMPONENTS_FILTER->hideChannelTab(Ljava/lang/String;)Z
                        move-result v$protoRegister
                        if-eqz v$protoRegister, :ignore
                        invoke-interface { v$iteratorRegister }, Ljava/util/Iterator;->remove()V
                        goto :next_iterator
                        :ignore
                        iget-object v$protoRegister, v$tabRegister, $protoFieldRef
                        $checkCastInstruction
                    """,
                    ExternalLabel("next_iterator", getInstruction(iteratorIndex))
                )
            } else {
                val channelTabBuilderMethod = channelTabBuilderLegacyMethod
                val targetIndex = indexOfFirstInstructionReversedOrThrow(
                    methodCall(
                        returnType = channelTabBuilderMethod.returnType,
                        parameters = channelTabBuilderMethod.parameterTypes.map { it.toString() }
                    )
                )

                val objectIndex = indexOfFirstInstructionReversedOrThrow(
                    targetIndex, Opcode.IGET_OBJECT
                )
                val objectInstruction = getInstruction<TwoRegisterInstruction>(objectIndex)
                val objectReference = getInstruction<ReferenceInstruction>(objectIndex).reference

                addInstructions(
                    objectIndex + 1,
                    """
                        invoke-static { v${objectInstruction.registerA} }, $LAYOUT_COMPONENTS_FILTER->hideChannelTab(Ljava/lang/String;)Z
                        move-result v${objectInstruction.registerA}
                        if-eqz v${objectInstruction.registerA}, :ignore
                        invoke-interface { v$iteratorRegister }, Ljava/util/Iterator;->remove()V
                        goto :next_iterator
                        :ignore
                        iget-object v${objectInstruction.registerA}, v${objectInstruction.registerB}, $objectReference
                    """,
                    ExternalLabel("next_iterator", getInstruction(iteratorIndex))
                )
            }

            val addAllIndex = indexOfFirstInstructionOrThrow(
                methodCall(smali = "Ljava/util/List;->addAll(Ljava/util/Collection;)Z")
            )
            addInstruction(
                addAllIndex,
                "invoke-static { ${fiveRegisters(addAllIndex)} }, " +
                        "$LAYOUT_COMPONENTS_FILTER->setChannelTabs(Ljava/util/List;Ljava/util/List;)V"
            )
        }

        // endregion

        // region hide search term thumbnails

        CreateSearchSuggestionsFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(
                methodCall(
                    opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL),
                    parameters = listOf("Landroid/widget/ImageView;", "Landroid/net/Uri;")
                )
            ).forEach { insertIndex ->
                val invokeInstruction = getInstruction<FiveRegisterInstruction>(insertIndex)
                val imageViewRegister = invokeInstruction.registerD
                val uriRegister = invokeInstruction.registerE

                addInstructions(
                    insertIndex,
                    """
                        invoke-static { v$imageViewRegister, v$uriRegister }, $LAYOUT_COMPONENTS_FILTER->hideSearchTermThumbnails(Landroid/view/View;Landroid/net/Uri;)Landroid/net/Uri;
                        move-result-object v$uriRegister
                    """
                )
            }
        }

        // endregion

        // region hide live chat tooltips

        TooltipAnchorViewFingerprint.let {
            it.method.apply {
                val anchorFieldGetIndex = it.instructionMatches.first().index
                val anchorRegister = getInstruction<TwoRegisterInstruction>(anchorFieldGetIndex).registerA

                addInstructions(
                    anchorFieldGetIndex + 1,
                    """
                        invoke-static { v$anchorRegister }, $COMMENTS_FILTER->hideLiveChatTooltip(Landroid/view/View;)Landroid/view/View;
                        move-result-object v$anchorRegister
                    """
                )
            }
        }

        // endregion

        // region hide live chat emoji button

        ThumbnailAndEmojiPickerContainerFingerprint.let {
            it.method.injectHideViewCall(
                it.instructionMatches.last().index,
                COMMENTS_FILTER,
                "hideLiveChatEmojiButton"
            )
        }

        // endregion

        // region hide live chat thanks button

        InlineExtraButtonsContainerFingerprint.let {
            it.method.injectHideViewCall(
                it.instructionMatches.last().index,
                COMMENTS_FILTER,
                "hideLiveChatThanksButton"
            )
        }

        // endregion

        // region hide live chat scroll to bottom button

        MoreCommentsIconFingerprint.matchAll().forEach {
            it.method.injectHideViewCall(
                it.instructionMatches.last().index,
                COMMENTS_FILTER,
                "hideLiveChatScrollToBottomButton"
            )
        }

        // endregion

        // region hide live chat timed reactions button

        // 21.46+ shows the reactions button in the chat input bar, outside the Litho emoji panel.
        if (is_21_46_or_greater) {
            LiveChatHeartButtonContainerFingerprint.matchAll().forEach {
                it.method.injectHideViewCall(
                    it.instructionMatches.last().index,
                    COMMENTS_FILTER,
                    "hideLiveChatTimedReactionsButton"
                )
            }
        }

        // endregion

        // region fix live chat text field behind the navigation bar

        // https://github.com/MorpheApp/morphe-patches/issues/3453
        // The flag is read by different layouts, and each must use the same value,
        // otherwise other panels such as the comments show the bottom padding twice.
        // Flag was removed in 21.25+.
        if (is_21_11_or_greater && !is_21_25_or_greater) {
            EngagementPanelEdgeToEdgeFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    false
                )
            }
        }

        // endregion

        // region hide account menu

        // for you tab
        AccountListFingerprint.let { match ->
            match.method.apply {
                val targetIndex = match.instructionMatches.last().index
                val targetInstruction = getInstruction<FiveRegisterInstruction>(targetIndex)

                addInstruction(
                    targetIndex + 1,
                    "invoke-static { v${targetInstruction.registerC}, v${targetInstruction.registerD} }, " +
                            "$LAYOUT_COMPONENTS_FILTER->hideAccountTopItem(Landroid/view/View;Ljava/lang/CharSequence;)V"
                )
            }
        }

        AccountMenuFingerprint.let { match ->
            match.method.apply {
                val targetIndex = match.instructionMatches[2].index
                val targetInstruction = getInstruction<FiveRegisterInstruction>(targetIndex)

                addInstruction(
                    targetIndex + 1,
                    "invoke-static { v${targetInstruction.registerC}, v${targetInstruction.registerD} }, " +
                            "$LAYOUT_COMPONENTS_FILTER->hideAccountBottomItemModern(Landroid/view/View;Ljava/lang/CharSequence;)V"
                )
            }
        }

        // for you tab bottom items and tablet menus
        AccountMenuLegacyFingerprint.let { match ->
            match.method.apply {
                val targetIndex = match.instructionMatches[2].index
                val targetInstruction = getInstruction<FiveRegisterInstruction>(targetIndex)

                addInstruction(
                    targetIndex + 1,
                    "invoke-static { v${targetInstruction.registerC}, v${targetInstruction.registerD} }, " +
                            "$LAYOUT_COMPONENTS_FILTER->hideAccountBottomItemLegacy(Landroid/view/View;Ljava/lang/CharSequence;)V"
                )
            }
        }

        // endregion

        // region hide sync button

        SyncButtonFingerprint.let {
            it.method.injectHideViewCall(
                it.instructionMatches.last().index,
                LAYOUT_COMPONENTS_FILTER,
                "hideSyncButton"
            )
        }

        // endregion

        // region hide tap and hold gradient

        // Track when tap and hold starts. Other patches change this method too,
        // so match it again before and after changing it.
        TapAndHoldSpeedFingerprint.let {
            it.clearMatch()

            // Right after the "already speeding up" check.
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches[5].index + 1,
                "invoke-static { }, $LAYOUT_COMPONENTS_FILTER->onTapAndHoldStart()V"
            )

            // Track when tap and hold ends.
            TapAndHoldSpeedEndFingerprint.method.addInstruction(
                0,
                "invoke-static { }, $LAYOUT_COMPONENTS_FILTER->onTapAndHoldEnd()V"
            )
        }

        // Sliding up in fullscreen drags the "More videos" panel, which also shows the
        // player controls. While holding, the controls stay hidden but their top and
        // bottom gradients still fade in.
        ShowControlsOnRelatedPanelDragFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $LAYOUT_COMPONENTS_FILTER->hideTapAndHoldGradient()Z
                move-result v0
                if-eqz v0, :show
                return-void
                :show
                nop
            """
        )

        // endregion

        // region hide live chat gift button

        // Newer app targets can also inflate the button container from a view stub, or use
        // a placeholder view, so the container returned is hidden instead of the view found by its id.
        JewelsButtonContainerFingerprint.matchAll().forEach { match ->
            match.method.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-static { v$register }, $COMMENTS_FILTER->hideLiveChatGiftButton(Landroid/view/View;)V"
                    )
                }
            }
        }

        // 21.46+ can show the button as an overlay above a placeholder, and the placeholder
        // keeps its space in the chat input bar. Use the inline button container instead.
        if (is_21_46_or_greater) {
            LiveChatJewelsButtonOverlayFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$COMMENTS_FILTER->useLiveChatGiftButtonOverlay(Z)Z"
                )
            }
        }

        // endregion

        // region hide live chat shop button

        EngagementPanelHeaderButtonFingerprint.let {
            val iconTypeMatch = it.instructionMatches[1]
            val iconTypeRegister = iconTypeMatch.instruction.registersUsed.last()
            val imageViewRegister = it.instructionMatches[2].instruction.registersUsed[0]

            it.method.addInstructionsAtControlFlowLabel(
                iconTypeMatch.index,
                "invoke-static { v$imageViewRegister, v$iconTypeRegister }, " +
                        "$COMMENTS_FILTER->hideLiveChatShopButton(Landroid/widget/ImageView;Ljava/lang/Enum;)V"
            )
        }

        // endregion

        // region show all live chat messages

        // The chat filter is a parameter of the continuation the live chat starts with.
        LiveChatControllerStartFingerprint.let {
            val readContinuationData = it.instructionMatches[2]
            val continuationDataRegister = readContinuationData.getInstruction<TwoRegisterInstruction>().registerA
            val continuationField = mutableClassDefBy(readContinuationData.fieldReference.type)
                .fields.single { field -> field.type == "Ljava/lang/String;" }

            it.method.addInstructions(
                readContinuationData.index + 1,
                """
                    if-eqz v$continuationDataRegister, :no_continuation_data
                    iget-object t0, v$continuationDataRegister, $continuationField
                    invoke-static { t0 }, $COMMENTS_FILTER->setLiveChatInitialFilter(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object t0
                    iput-object t0, v$continuationDataRegister, $continuationField
                    :no_continuation_data
                    nop
                """
            )
        }

        // endregion

        // region fix blank live chat

        // The app drops the response of a chat that is paused, such as when the player goes to fullscreen
        // or the app is left. A resumed chat is requested with the continuations of its last response.
        // If the first response was dropped there are none, and the chat stays blank with the chat filter
        // the server chose, until another chat filter is selected. Request the chat again in this case.
        LiveChatControllerRequestFingerprint.let {
            val request = it.instructionMatches[3]
            val controllerField = it.instructionMatches[2].fieldReference
            val awaitsFirstResponseField = it.instructionMatches.last().fieldReference
            val continuationField = ImmutableField(
                it.classDef.type,
                "patch_continuation",
                request.methodReference.parameterTypes.first().toString(),
                AccessFlags.PRIVATE.value,
                null,
                null,
                null
            ).toMutable()
            it.classDef.fields.add(continuationField)

            it.method.addInstruction(
                request.index,
                "iput-object v${request.getInstruction<FiveRegisterInstruction>().registerD}, p0, $continuationField"
            )

            LiveChatControllerResumeFingerprint.let { resume ->
                resume.method.addInstructions(
                    resume.instructionMatches.last().index,
                    """
                        iget-boolean t0, p0, $awaitsFirstResponseField
                        if-eqz t0, :has_response
                        iget-object t0, p0, $controllerField
                        iget-object t1, p0, $continuationField
                        invoke-virtual { t0, t1 }, ${request.methodReference}
                        :has_response
                        nop
                    """
                )

                // The chat can also be paused while its panel is not shown, such as in landscape. The app
                // does not start a chat again that is not stopped, and only resumes it if the panel was
                // already shown. Resume it when the panel is shown. This does nothing if it is not paused.
                liveChatPanelStartFingerprint(it.classDef.type).let { panel ->
                    val isNotStopped = panel.instructionMatches.last()
                    panel.method.addInstruction(
                        isNotStopped.index,
                        "invoke-virtual { v${isNotStopped.getInstruction<FiveRegisterInstruction>().registerC} }, " +
                                resume.method
                    )
                }

                // Log the steps of the live chat, to find why it is blank.
                val stateField = resume.instructionMatches.first().fieldReference
                mapOf(
                    "start" to LiveChatControllerStartFingerprint,
                    "request" to it,
                    "response" to LiveChatControllerResponseFingerprint,
                    "pause" to LiveChatControllerPauseFingerprint,
                    "resume" to resume,
                    "stop" to LiveChatControllerStopFingerprint,
                    "error" to LiveChatControllerErrorFingerprint
                ).forEach { (event, fingerprint) ->
                    fingerprint.method.addInstructions(
                        0,
                        """
                            move-object/from16 t0, p0
                            iget t1, t0, $stateField
                            iget-boolean t2, t0, $awaitsFirstResponseField
                            iget-object t3, t0, $controllerField
                            const-string t0, "$event"
                            invoke-static { t0, t1, t2, t3 }, $COMMENTS_FILTER->logLiveChat(Ljava/lang/String;IZLjava/lang/Object;)V
                        """
                    )
                }
            }
        }

        // endregion

        // region hide player chapters & timeline button

        // Hook the later instruction first: both can be in the same method.
        HideTimeBarChapterTitleFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $LAYOUT_COMPONENTS_FILTER->hideChapterTitle(Landroid/view/View;)V"
                )
            }
        }

        HideTimeBarEntryPointContainerFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $LAYOUT_COMPONENTS_FILTER->hideChaptersTimelineButton(Landroid/view/View;)V"
                )
            }
        }

        // The button shows either the chapter title or 'In this video', so it is hidden
        // each time YouTube sets its visibility, depending on what it shows.
        if (is_21_23_or_greater) {
            TimeBarEntryPointVisibilityFingerprint.let {
                it.method.apply {
                    val isChapterRegister = it.instructionMatches[2].getInstruction<OneRegisterInstruction>().registerA
                    val setVisibilityMatch = it.instructionMatches[4]
                    val showRegister = setVisibilityMatch.getInstruction<FiveRegisterInstruction>().registerD

                    addInstructionsAtControlFlowLabel(
                        setVisibilityMatch.index,
                        """
                            invoke-static { v$showRegister, v$isChapterRegister }, $LAYOUT_COMPONENTS_FILTER->showTimeBarEntryPoint(ZZ)Z
                            move-result v$showRegister
                        """
                    )
                }
            }
        } else {
            // The button is always shown, and the chapter title and 'In this video' are hidden instead.
            fun Match.hideTimeBarEntryPoint(extensionMethodName: String) {
                val setVisibilityMatch = instructionMatches.last { match ->
                    match.instruction.opcode == Opcode.INVOKE_VIRTUAL
                }
                val showRegister = setVisibilityMatch.getInstruction<FiveRegisterInstruction>().registerD

                method.addInstructionsAtControlFlowLabel(
                    setVisibilityMatch.index,
                    """
                        invoke-static { v$showRegister }, $LAYOUT_COMPONENTS_FILTER->$extensionMethodName(Z)Z
                        move-result v$showRegister
                    """
                )
            }

            TimeBarChapterTitleVisibilityLegacyFingerprint.match()
                .hideTimeBarEntryPoint("showTimeBarChapterTitle")
            TimeBarTimelineTitleVisibilityLegacyFingerprint.match()
                .hideTimeBarEntryPoint("showTimeBarInThisVideo")
        }

        // endregion

        // region hide auto-generated chapters

        AddTimelineMarkersFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $LAYOUT_COMPONENTS_FILTER->hideAutoGeneratedChapters(Ljava/lang/String;)Z
                move-result v0
                if-eqz v0, :add_markers
                return-void
                :add_markers
                nop
            """
        )

        // endregion

        // region hide help & feedback menu

        ListMenuItemViewOnMeasureFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p2 }, $LAYOUT_COMPONENTS_FILTER->hideHelpFeedbackMenuRow(Landroid/view/View;I)I
                move-result p2
            """
        )

        // endregion
    }
}
