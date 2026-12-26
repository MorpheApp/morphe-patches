/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 * https://github.com/MorpheApp/morphe-patches/pull/3033
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.lyrics

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.music.interaction.crossfade.PauseVideoFingerprint
import app.morphe.patches.music.interaction.crossfade.PlayVideoFingerprint
import app.morphe.patches.music.interaction.downloads.MusicOfflineVideoEndpointFingerprint
import app.morphe.patches.music.interaction.downloads.SaveOfflinePlaylistCallFingerprint
import app.morphe.patches.music.interaction.downloads.hookOfflineVideoRemoved
import app.morphe.patches.music.misc.command.commandResolverHookPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.assistant.settingsAssistantManifestPatch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.mediasession.addSetMetadataHook
import app.morphe.patches.shared.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.shared.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.logging.Logger

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/lyrics/LyricsPatch;"
private const val DOWNLOAD_LYRICS_SYNC_CLASS =
    "Lapp/morphe/extension/music/patches/lyrics/DownloadLyricsSync;"
private const val LYRICS_BUTTON_CLASS = "Lapp/morphe/extension/music/patches/lyrics/LyricsButtonPatch;"
internal const val PANEL_INSTALLER_CLASS = "Lapp/morphe/extension/music/patches/lyrics/ui/LyricsPanelInstaller;"
private const val LOCKSCREEN_CLASS = "Lapp/morphe/extension/music/patches/lyrics/session/LockScreenLyrics;"
private const val MINIPLAYER_LYRICS_CLASS = "Lapp/morphe/extension/music/patches/lyrics/session/MiniplayerLyrics;"
private const val DEVICE_LYRICS_TAB_CLASS = "Lapp/morphe/extension/music/patches/lyrics/ui/DeviceLyricsTab;"
private const val TABS_BUILDER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/lyrics/ui/DeviceLyricsTab$TabsBuilderAccess;"
private const val TAB_MODEL_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/lyrics/ui/DeviceLyricsTab$TabModelAccess;"
private const val TAB_CONTROLLER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/lyrics/ui/DeviceLyricsTab$TabControllerAccess;"

private const val LYRICS_PANEL_FILTER =
    "Lapp/morphe/extension/music/patches/components/LyricsPanelFilter;"

private const val PREFERENCE_PACKAGE = "app.morphe.extension.music.settings.preference"

private fun lyricsPreviewPreference(key: String, dependency: String? = null) = NonInteractivePreference(
    key = key,
    titleKey = null,
    summaryKey = null,
    tag = "$PREFERENCE_PACKAGE.LyricsPreviewPreference",
    dependency = dependency
)

/**
 * The rows that fullscreen lyrics have of their own, below the switch that separates them from the panel.
 */
private fun lyricsFullscreenCategory(
    key: String,
    separateKey: String,
    separateSummaryKey: String,
    vararg preferences: BasePreference
) = PreferenceCategory(
    key = key,
    titleKey = "morphe_music_lyrics_surface_fullscreen",
    sorting = Sorting.UNSORTED,
    preferences = setOf(
        SwitchPreference(
            key = separateKey,
            titleKey = "morphe_music_lyrics_appearance_separate_title",
            summaryKey = separateSummaryKey,
            tag = "$PREFERENCE_PACKAGE.LyricsSeparateSwitchPreference"
        ),
        *preferences
    )
)

private fun lyricsTextSizePreference(key: String) = seekBarPreference(
    key = key,
    titleKey = "morphe_music_lyrics_text_size_section_label",
    summaryKey = null
)

private fun lyricsTextColorPreference(key: String) = ListPreference(
    key = key,
    titleKey = "morphe_music_lyrics_text_color_swatch_label",
    tag = "$PREFERENCE_PACKAGE.LyricsColorPreference",
    entriesKey = "morphe_music_lyrics_text_color_entries",
    entryValuesKey = "morphe_music_lyrics_text_color_entry_values"
)

private fun lyricsTextScreen() = PreferenceScreenPreference(
    key = "morphe_music_lyrics_text_screen",
    titleKey = "morphe_music_lyrics_text_size_title",
    summaryKey = "morphe_music_lyrics_text_size_summary",
    sorting = Sorting.UNSORTED,
    dependency = "morphe_music_lyrics_enabled",
    preferences = setOf(
        lyricsPreviewPreference("morphe_music_lyrics_text_preview"),
        lyricsTextSizePreference("morphe_music_lyrics_text_size"),
        lyricsTextColorPreference("morphe_music_lyrics_text_color_slot"),
        lyricsFullscreenCategory(
            key = "morphe_music_lyrics_section_fullscreen_text",
            separateKey = "morphe_music_lyrics_text_color_separate",
            separateSummaryKey = "morphe_music_lyrics_text_color_separate_summary",
            lyricsPreviewPreference(
                "morphe_music_lyrics_fullscreen_text_preview",
                dependency = "morphe_music_lyrics_text_color_separate"
            ),
            lyricsTextSizePreference("morphe_music_lyrics_fullscreen_text_size"),
            lyricsTextColorPreference("morphe_music_lyrics_fullscreen_text_color_slot")
        )
    )
)

/**
 * @param prefix The start of the setting keys of the panel or of fullscreen lyrics.
 */
private fun lyricsBackgroundPreferences(prefix: String, animatedKey: String, dependency: String) = arrayOf(
    lyricsPreviewPreference("${prefix}_preview", dependency),
    ListPreference(
        key = "${prefix}_mode",
        titleKey = "morphe_music_lyrics_panel_bg_style_label",
        tag = "$PREFERENCE_PACKAGE.LyricsBackgroundStylePreference",
        entriesKey = "morphe_music_lyrics_bg_style_entries",
        entryValuesKey = "morphe_music_lyrics_bg_style_entry_values"
    ),
    SwitchPreference(
        key = animatedKey,
        titleKey = "morphe_music_lyrics_dynamic_background_animated_title",
        summaryKey = "morphe_music_lyrics_dynamic_background_animated_summary"
    ),
    ListPreference(
        key = "${prefix}_color_slot",
        titleKey = "morphe_music_lyrics_panel_bg_color_label",
        tag = "$PREFERENCE_PACKAGE.LyricsColorPreference",
        entriesKey = "morphe_music_lyrics_bg_color_entries",
        entryValuesKey = "morphe_music_lyrics_bg_color_entry_values"
    ),
    NonInteractivePreference(
        key = "${prefix}_photo",
        titleKey = "morphe_music_lyrics_panel_bg_photo_label",
        summaryKey = null,
        tag = "$PREFERENCE_PACKAGE.LyricsBackgroundPhotoPreference",
        selectable = true,
        dependency = dependency
    )
)

private fun lyricsBackgroundScreen() = PreferenceScreenPreference(
    key = "morphe_music_lyrics_bg_screen",
    titleKey = "morphe_music_lyrics_panel_bg_title",
    summaryKey = "morphe_music_lyrics_panel_bg_summary",
    sorting = Sorting.UNSORTED,
    dependency = "morphe_music_lyrics_enabled",
    preferences = setOf(
        *lyricsBackgroundPreferences(
            prefix = "morphe_music_lyrics_panel_bg",
            animatedKey = "morphe_music_lyrics_dynamic_background_animated",
            dependency = "morphe_music_lyrics_enabled"
        ),
        lyricsFullscreenCategory(
            key = "morphe_music_lyrics_section_fullscreen_bg",
            separateKey = "morphe_music_lyrics_panel_bg_separate",
            separateSummaryKey = "morphe_music_lyrics_bg_separate_summary",
            *lyricsBackgroundPreferences(
                prefix = "morphe_music_lyrics_fullscreen_bg",
                animatedKey = "morphe_music_lyrics_fullscreen_dynamic_background_animated",
                dependency = "morphe_music_lyrics_panel_bg_separate"
            )
        )
    )
)

val lyricsPatch = patch(
    name = "Third-party lyrics",
    description = "Adds synced lyrics from 20+ providers with word-sync karaoke, translation, " +
        "romanization, ruby, fullscreen, sharing and offline dictionaries."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        lithoFilterPatch,
        elementProtoParserHookPatch,
        fixProtoLibraryPatch,
        // Opens the lyrics panel with the command of the Lyrics button when the button is
        // scrolled off-screen and its view is not mounted.
        commandResolverHookPatch,
        mediaSessionHookPatch,
        musicVideoInformationPatch,
        versionCheckPatch,
        // Gemini Nano on-device lyrics need the AICore / network permissions at runtime.
        settingsAssistantManifestPatch(),
        // The copy, romanize, and jump-to-current buttons need their icons whether
        // the patches that own these resources are applied.
        patch {
            execute {
                copyResources(
                    "copyvideolinkbutton",
                    ResourceGroup("drawable", "morphe_yt_copy_bold.xml")
                )
                copyResources(
                    "romanisationbutton",
                    ResourceGroup("drawable", "morphe_yt_romanize.xml")
                )
                copyResources(
                    "lyricscurrentbutton",
                    ResourceGroup("drawable", "morphe_yt_crosshair.xml")
                )
                copyResources(
                    "lyricsbrand",
                    ResourceGroup("drawable",
                        "morphe_lyrics_brand.xml",
                        "morphe_share_bg_tag.xml",
                        "morphe_share_date_tag.xml",
                        "morphe_share_weekday_tag.xml",
                        "morphe_share_guess_tag.xml",
                        "morphe_share_keyword_tag.xml",
                        "morphe_share_hook_tag.xml",
                        "morphe_share_mood_tag.xml",
                        "morphe_share_source_tag.xml",
                        "morphe_share_story_tag.xml",
                        "morphe_share_time_tag.xml")
                )
                copyResources(
                    "lyricsfullscreenbutton",
                    ResourceGroup("drawable",
                        "morphe_duet_palette.xml",
                        "morphe_fullscreen_enter.xml",
                        "morphe_fullscreen_exit.xml")
                )
            }
        }
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    // The optional on-device similarity filter uses the shared LiteRT-LM embedding extension.
    // Including it here means the lyrics patch works whether or not Settings assistant is selected.
    extendWith("extensions/assistant.mpe")

    execute {
        PreferenceScreen.LYRICS.addPreferences(
            SwitchPreference("morphe_music_lyrics_enabled", summary = true),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_service",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_source",
                        titleKey = null,
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.LyricsOrderedListPreference",
                        selectable = false,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_source_advice",
                        titleKey = null,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_translation_provider",
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.LyricsOrderedListPreference",
                        selectable = false,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_translation_language",
                        titleKey = null,
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.LyricsTargetLanguagePreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_romanization_provider",
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.LyricsOrderedListPreference",
                        selectable = false,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_romanize_language",
                        titleKey = null,
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.LyricsTargetLanguagePreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    SwitchPreference("morphe_music_lyrics_allow_transliteration", summary = true),
                    SwitchPreference("morphe_music_lyrics_auto_fetch_downloads", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_clear_cache",
                        summaryKey = "morphe_music_lyrics_cache_loading_summary",
                        tag = "app.morphe.extension.music.settings.preference.LyricsClearCachePreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    )
                )
            ),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_font_animation",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    lyricsTextScreen(),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_custom_font",
                        summaryKey = "morphe_music_lyrics_custom_font_summary_default",
                        tag = "app.morphe.extension.music.settings.preference.LyricsCustomFontPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    SwitchPreference("morphe_music_lyrics_word_sync", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_word_animation_mode",
                        summaryKey = "morphe_music_lyrics_word_anim_smooth",
                        tag = "app.morphe.extension.music.settings.preference.LyricsWordHighlightPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_word_sync"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_scroll_animation",
                        summaryKey = "morphe_music_lyrics_scroll_animation_entry_spring",
                        tag = "app.morphe.extension.music.settings.preference.LyricsScrollAnimationPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    SwitchPreference("morphe_music_lyrics_gap_dots", summary = true),
                    SwitchPreference("morphe_music_lyrics_focus_spotlight", summary = true),
                    SwitchPreference("morphe_music_lyrics_blur_inactive", summary = true),
                    SwitchPreference("morphe_music_lyrics_line_scale", summary = true),
                    SwitchPreference("morphe_music_lyrics_split_background", summary = true)
                )
            ),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_text_formatting",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_lyrics_force_capitalize", summary = true),
                    SwitchPreference("morphe_music_lyrics_strip_trailing_punctuation", summary = true),
                    SwitchPreference("morphe_music_lyrics_preserve_background_brackets", summary = true),
                    SwitchPreference("morphe_music_lyrics_han_form", summary = true),
                    SwitchPreference("morphe_music_lyrics_swap_trans_roma", summary = true),
                    ListPreference("morphe_music_lyrics_alignment_mode")
                )
            ),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_visibility",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_lyrics_show_section", summary = true),
                    SwitchPreference(
                        key = "morphe_music_lyrics_use_ai_section",
                        summary = true,
                        tag = "app.morphe.extension.music.settings.preference.LyricsAiPromptPreference"
                    ),
                    ListPreference("morphe_music_lyrics_hidden_lines"),
                    SwitchPreference("morphe_music_lyrics_hide_info", summary = true)
                )
            ),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_panel",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_lyrics_tap_to_seek", summary = true),
                    SwitchPreference("morphe_music_lyrics_long_press_share_mode", summary = true),
                    SwitchPreference("morphe_music_lyrics_keep_screen_on", summary = true),
                    lyricsBackgroundScreen(),
                    SwitchPreference("morphe_music_lyrics_show_copy_button", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_save_format",
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.LyricsSaveFormatPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_show_copy_button"
                    ),
                    SwitchPreference("morphe_music_lyrics_show_refresh_button", summary = true),
                    SwitchPreference("morphe_music_lyrics_show_translate_button", summary = true),
                    SwitchPreference("morphe_music_lyrics_show_romanize_button", summary = true),
                    SwitchPreference("morphe_music_lyrics_show_current_button", summary = true),
                    SwitchPreference("morphe_music_lyrics_show_fullscreen_button", summary = true)
                )
            ),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_sync",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    seekBarPreference(
                        "morphe_music_lyrics_offset_ms",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    SwitchPreference("morphe_music_lyrics_sb_matching", summary = true),
                    SwitchPreference("morphe_music_lyrics_player_live", summary = true),
                    SwitchPreference("morphe_music_lyrics_player_live_hide_artist", summary = true),
                    SwitchPreference("morphe_music_lyrics_miniplayer", summary = true),
                    SwitchPreference("morphe_music_lyrics_mediasession", summary = true),
                    SwitchPreference("morphe_music_lyrics_lyricinfo_lockscreen", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_mini_track_format",
                        summaryKey = "morphe_music_lyrics_mini_track_format_menu_summary",
                        tag = "app.morphe.extension.music.settings.preference.LyricsTrackFormatPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    TextPreference(
                        key = "morphe_music_lyrics_mini_encapsulation",
                        tag = "app.morphe.extension.music.settings.preference.LyricsEncapsulationPreference"
                    ),
                    NonInteractivePreference(
                        // Keyed by one of the limits it edits, so it is available when they are.
                        key = "morphe_music_lyrics_mini_char_limit",
                        titleKey = "morphe_music_lyrics_mini_line_limits_title",
                        summaryKey = "morphe_music_lyrics_mini_line_limits_summary",
                        tag = "app.morphe.extension.music.settings.preference.LyricsLineLimitsPreference",
                        selectable = true
                    ),
                    TextPreference(
                        key = "morphe_music_lyrics_mini_instrumental",
                        inputType = InputType.TEXT_MULTI_LINE
                    ),
                    seekBarPreference(
                        "morphe_music_lyrics_mini_next_offset_ms",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    )
                )
            ),
            PreferenceCategory(
                key = "morphe_settings_music_lyrics_metadata",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference(
                        key = "morphe_music_lyrics_embedding_filter",
                        summary = true,
                        tag = "app.morphe.extension.music.settings.preference.LyricsEmbeddingFilterPreference"
                    ),
                    TextPreference(
                        key = "morphe_music_lyrics_custom_regex",
                        inputType = InputType.TEXT_MULTI_LINE
                    ),
                    TextPreference(
                        key = "morphe_music_lyrics_text_filter",
                        inputType = InputType.TEXT_MULTI_LINE
                    ),
                    TextPreference(
                        key = "morphe_music_lyrics_credit_line_regex",
                        inputType = InputType.TEXT_MULTI_LINE
                    ),
                    SwitchPreference("morphe_music_lyrics_show_instrumental", summary = true)
                )
            ),
            PreferenceCategory(
                key = "morphe_music_lyrics_section_cards_and_fullscreen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference(
                        key = "morphe_music_lyrics_share_use_ai",
                        summary = true,
                        tag = "app.morphe.extension.music.settings.preference.LyricsAiPromptPreference"
                    ),
                    SwitchPreference("morphe_music_lyrics_fullscreen_landscape_cover", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_word_cloud_stopwords",
                        tag = "app.morphe.extension.music.settings.preference.LyricsWordCloudStopwordsPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_word_cloud_proper_nouns",
                        tag = "app.morphe.extension.music.settings.preference.LyricsWordCloudProperNounsPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_cover_style_params",
                        tag = "app.morphe.extension.music.settings.preference.LyricsCoverStyleParamsPreference",
                        selectable = true,
                        dependency = "morphe_music_lyrics_enabled"
                    ),
                )
            ),
            screenInfoPreferenceCategory(
                key = "morphe_music_lyrics_section_about",
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_music_lyrics_about",
                        titleKey = null,
                        dependency = "morphe_music_lyrics_enabled"
                    )
                )
            )
        )

        // The panel content is built by Elements, so there is no view to hook. The timed
        // lyrics component is the earliest signal that the opened panel is the lyrics one.
        addLithoFilter(LYRICS_PANEL_FILTER)

        // The Lyrics button under the player is disabled by the server for tracks it has no
        // lyrics for, so it is enabled again to open the panel with the third-party lyrics.
        hookElement("$LYRICS_BUTTON_CLASS->enableLyricsButton")

        // The app builds the watch next response of device files itself, with only a Songs tab,
        // so there is no lyrics tab to show the panel in. A lyrics tab is added to that response,
        // and the page of the tab is replaced with one that only holds the panel. The extension
        // methods filled in here have only their parameter registers.
        fun deviceLyricsTabMethod(name: String) =
            Fingerprint(definingClass = DEVICE_LYRICS_TAB_CLASS, name = name).method

        val tabRendererType = SideloadedWatchNextResponseFingerprint.instructionMatches[1]
            .instruction.getReference<TypeReference>()!!.type

        SideloadedWatchNextResponseFingerprint.let {
            val tabType = it.instructionMatches.last().fieldReference.definingClass
            val messageType = classDefBy(tabType).superclass!!

            it.method.apply {
                val tabDefaultInstance = getInstruction(
                    indexOfFirstInstructionOrThrow(
                        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = tabType, type = tabType)
                    )
                ).getReference<FieldReference>()!!

                // Only the Songs tab is added, in either of the paths that build the response.
                val addTabIndices = findInstructionIndicesReversedOrThrow(
                    methodCall(parameters = listOf(tabType), returnType = "V")
                )
                val addTabMethod = getInstruction(addTabIndices.first()).getReference<MethodReference>()!!
                addTabIndices.forEach { index ->
                    val builderRegister = getInstruction(index).registersUsed.first()
                    addInstruction(
                        index + 1,
                        "invoke-static { v$builderRegister }, " +
                            "$DEVICE_LYRICS_TAB_CLASS->addTab(Ljava/lang/Object;)V"
                    )
                }

                deviceLyricsTabMethod("defaultTab").addInstructions(
                    0,
                    """
                        sget-object v0, $tabDefaultInstance
                        return-object v0
                    """
                )
                deviceLyricsTabMethod("parseTab").addInstructions(
                    0,
                    """
                        check-cast p0, $messageType
                        invoke-static { p0, p1 }, $messageType->parseFrom($messageType[B)$messageType
                        move-result-object p0
                        return-object p0
                    """
                )
                mutableClassDefBy(addTabMethod.definingClass)
                    .addPatchInterface(TABS_BUILDER_INTERFACE, "patch_appendTab", addTabMethod)
            }
        }

        TabControllerAddTabFingerprint.let {
            val tabbedViewField = it.instructionMatches[1].fieldReference

            it.method.addInstructions(
                0,
                """
                    iget-object v0, p0, $tabbedViewField
                    invoke-static { v0, p0, p1, p3 }, $DEVICE_LYRICS_TAB_CLASS->onAddTab(Landroid/view/ViewGroup;Ljava/lang/Object;Ljava/lang/Object;Landroid/view/View;)Landroid/view/View;
                    move-result-object p3
                """
            )

            // Like the app, only check the tab renderer for null before casting it.
            TabModelConstructorFingerprint.let { tabModel ->
                tabModel.classDef.addPatchInterface(
                    TAB_MODEL_INTERFACE,
                    "patch_serializeTabRenderer",
                    """
                        iget-object v0, p0, ${tabModel.instructionMatches.first().fieldReference}
                        if-nez v0, :renderer
                        const/4 v0, 0x0
                        return-object v0
                        :renderer
                        check-cast v0, $tabRendererType
                        invoke-virtual { v0 }, $tabRendererType->toByteArray()[B
                        move-result-object v0
                        return-object v0
                    """
                )
            }

            TabControllerRemoveTabFingerprint.let { removeTab ->
                removeTab.classDef.addPatchInterface(
                    TAB_CONTROLLER_INTERFACE,
                    "patch_removeTab",
                    removeTab.originalMethod
                )
            }
        }

        // Some accounts get lyrics as a player tab instead of an engagement panel. A tab page can
        // be built long before it is selected, so the litho filter alone can't install the panel.
        TabbedViewTabSelectedFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $PANEL_INSTALLER_CLASS->onTabSelected(Landroid/view/ViewGroup;)V"
        )

        // Some accounts get the panel without a heading, and then nothing in the view tree
        // tells the lyrics panel from the other panels sharing the same container. The panel
        // the app itself put in the container is what tells them apart. Panels with a
        // heading do not need this, so a miss here leaves the rest of the patch working.
        val log = Logger.getLogger(this::class.java.name)
        val engagementPanelType = runCatching {
            EngagementPanelControllerFingerprint.classDef.run {
                val controllerType = type

                // Only instance fields the controller reassigns can hold the panel it shows,
                // and leaving the primitive ones out keeps flags from matching as a type.
                val panelFieldTypes = fields.filter { field ->
                    field.type.startsWith("L") &&
                        !AccessFlags.STATIC.isSet(field.accessFlags) &&
                        !AccessFlags.FINAL.isSet(field.accessFlags)
                }.mapTo(mutableSetOf()) { it.type }

                // The only method taking that type along with a flag is the one that assigns it.
                val setCurrentPanel = methods.single { method ->
                    method.returnType == "V" &&
                        method.parameterTypes.size == 2 &&
                        method.parameterTypes[1].toString() == "Z" &&
                        method.parameterTypes[0].toString() in panelFieldTypes
                }
                val panelType = setCurrentPanel.parameterTypes.first().toString()

                setCurrentPanel.apply {
                    // Hooked after the assignment, because the argument is cleared to null
                    // before it when the panel is being closed rather than shown. The panel
                    // is also handed to other objects here, so the owner is checked too.
                    val assignIndex = indexOfFirstInstructionOrThrow(
                        fieldAccess(
                            opcode = Opcode.IPUT_OBJECT,
                            definingClass = controllerType,
                            type = panelType
                        )
                    )
                    addInstruction(
                        assignIndex + 1,
                        "invoke-static { p1 }, " +
                            "$PANEL_INSTALLER_CLASS->onEngagementPanelChanged(Ljava/lang/Object;)V"
                    )
                }

                panelType
            }
        }.onFailure {
            log.warning(
                "Engagement panel controller not found, a lyrics panel shown without a " +
                    "heading will not be used: ${it.message}"
            )
        }.getOrNull()

        // The panel identifier says which panel this is in any language, and with or without
        // a heading. The app reads it with a static helper taking the panel renderer, and the
        // panel hands out its renderer through the only method of the panel type that takes
        // nothing and returns that type.
        if (engagementPanelType != null) {
            val identifierHelper = PanelIdentifierFingerprint.instructionMatches.first().methodReference
            val rendererType = identifierHelper.parameterTypes.single().toString()
            val panelClass = classDefBy(engagementPanelType)
            val rendererGetter = panelClass.methods.single { method ->
                method.parameterTypes.isEmpty() && method.returnType == rendererType
            }
            val invokeGetter = if (AccessFlags.INTERFACE.isSet(panelClass.accessFlags)) {
                "invoke-interface"
            } else {
                "invoke-virtual"
            }

            GetPanelIdentifierFingerprint.method.addInstructions(
                0,
                """
                    check-cast p0, $engagementPanelType
                    $invokeGetter { p0 }, $rendererGetter
                    move-result-object p0
                    if-eqz p0, :no_renderer
                    invoke-static { p0 }, $identifierHelper
                    move-result-object p0
                    return-object p0
                    :no_renderer
                    const/4 p0, 0x0
                    return-object p0
                """
            )
        }

        addSetMetadataHook("$EXTENSION_CLASS->onSetMetadata(Landroid/media/MediaMetadata;)V")
        addSetMetadataWithSessionHook(
            "$MINIPLAYER_LYRICS_CLASS->onMediaSessionSetMetadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V"
        )
        addSetMetadataWithSessionHook(
            "$LOCKSCREEN_CLASS->onMediaSessionSetMetadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V"
        )
        addSetPlaybackStateHook("$EXTENSION_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V")
        PauseVideoFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $EXTENSION_CLASS->onPauseVideo()V",
        )
        PlayVideoFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $EXTENSION_CLASS->onPlayVideo()V",
        )

        // Save the lyrics of downloaded songs, videos, albums and playlists.
        // The registers of both save calls are the instance, then the video or playlist ID.
        mapOf(
            MusicOfflineVideoEndpointFingerprint to "onVideoDownloaded",
            SaveOfflinePlaylistCallFingerprint to "onPlaylistDownloaded",
        ).forEach { (fingerprint, hookMethod) ->
            val saveCall = fingerprint.instructionMatches.first()
            val idRegister = saveCall.instruction.registersUsed[1]

            fingerprint.method.addInstructionsAtControlFlowLabel(
                saveCall.index,
                "invoke-static { v$idRegister }, $DOWNLOAD_LYRICS_SYNC_CLASS->$hookMethod(Ljava/lang/String;)V"
            )
        }

        // Remove the lyrics of songs and videos that are removed from the downloads.
        hookOfflineVideoRemoved("$DOWNLOAD_LYRICS_SYNC_CLASS->onVideoRemoved(Ljava/lang/String;)V")

        val playerLayouts = mutableListOf("res/layout/watch_while_layout.xml")
        if (is_9_39_or_greater) {
            // Inflated instead of the layout above when a server flag defers the player.
            playerLayouts += "res/layout/watch_while_layout_player.xml"
        }

        playerLayouts.forEach { playerLayout ->
            resourceXml(playerLayout).use { layout ->
                // On < 9.39 layouts current_song_view is horizontal around title_and_artist_container.
                val targetContainer = layout.elementByAttributeOrNull(
                    "android:id",
                    "@id/title_and_artist_container"
                ) ?: layout.elementByAttribute("android:id", "@id/current_song_view")
                targetContainer.appendChild(
                    "app.morphe.extension.music.patches.lyrics.ui.PlayerLiveLyricsView"
                ) {
                    setAttribute("android:id", "@+id/morphe_music_player_live_lyrics")
                    setAttribute("android:layout_width", "match_parent")
                    setAttribute("android:layout_height", "wrap_content")
                    setAttribute("android:visibility", "gone")
                }
            }
        }
    }

    finalize {
        // Run in finalize so MicroG / package transforms have already updated manifest@package.
        resourceXml("AndroidManifest.xml").use { manifest ->
            val packageName = manifest.root.attribute("package")
                ?: "com.google.android.apps.youtube.music"
            val authority = "$packageName.morphe.lyricsshare"
            val providerName = "app.morphe.extension.music.patches.lyrics.ui.LyricsShareImageProvider"
            val application = manifest.elements("application").first()
            val existing = application.elements("provider").firstOrNull {
                it.attribute("android:name") == providerName
            }
            if (existing != null) {
                existing.setAttribute("android:authorities", authority)
            } else {
                application.appendChild("provider") {
                    setAttribute("android:name", providerName)
                    setAttribute("android:authorities", authority)
                    setAttribute("android:exported", "false")
                    setAttribute("android:grantUriPermissions", "true")
                }
            }
        }
    }
}
