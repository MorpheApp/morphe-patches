/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.readXml
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.all.misc.clone.setOrGetFallbackPackageName
import app.morphe.patches.all.misc.crashlog.crashLogPatch
import app.morphe.patches.all.misc.fix.openurllinks.removeLinkVerification
import app.morphe.patches.all.misc.resources.addAppResources
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.all.misc.resources.localesYouTube
import app.morphe.patches.all.misc.resources.setAddResourceLocale
import app.morphe.patches.music.misc.extension.hooks.youTubeMusicApplicationInitOnCreateHook
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.gms.Constants.MUSIC_PACKAGE_NAME
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.patches.shared.BoldIconsFeatureFlagFingerprint
import app.morphe.patches.shared.GoogleApiActivityOnCreateFingerprint
import app.morphe.patches.shared.misc.announcements.patchesUpdateNoticePatch
import app.morphe.patches.shared.misc.checks.experimentalAppNoticePatch
import app.morphe.patches.shared.misc.initialization.initializationPatch
import app.morphe.patches.shared.misc.settings.MORPHE_SETTINGS_INTENT
import app.morphe.patches.shared.misc.settings.SETTINGS_NAME_PREFERENCE_KEY
import app.morphe.patches.shared.misc.settings.autoExportPatch
import app.morphe.patches.shared.misc.settings.customSettingsNameInstructions
import app.morphe.patches.shared.misc.settings.customSettingsNamePreference
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.IntentPreference
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.shared.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.settings.modifyActivityForSettingsInjection
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.inputStreamFromBundledResource
import app.morphe.util.insertLiteralOverride

private const val MUSIC_ACTIVITY_HOOK_CLASS = "Lapp/morphe/extension/music/settings/MusicActivityHook;"
private const val SETTINGS_GROUP_CATEGORY_CLASS =
    "Lapp/morphe/extension/shared/settings/preference/SettingsGroupCategory;"

private val preferences = mutableSetOf<BasePreference>()

private val settingsResourcePatch = patch {
    dependsOn(
        settingsPatch(
            rootPreferences = listOf(
                IntentPreference(
                    key = SETTINGS_NAME_PREFERENCE_KEY,
                    titleKey = "morphe_settings_title",
                    summaryKey = null,
                    intent = newIntent(MORPHE_SETTINGS_INTENT),
                ) to "settings_headers"
            ),
            preferences = preferences,
            legacyScreenKeys = PreferenceScreen.legacyScreenKeys
        )
    )

    execute {
        copyResources(
            "settings",
            ResourceGroup("drawable",
                *PreferenceScreen.screenIconFiles
            ),
            ResourceGroup("layout",
                "morphe_preference_with_icon.xml",
                "morphe_color_dot_widget.xml"
            )
        )

        // Set the style for the Morphe settings to follow the style of the music settings,
        // namely: action bar height, menu item padding and remove horizontal dividers.
        val targetResource = "values/styles.xml"
        readXml(inputStreamFromBundledResource("settings/music", targetResource)!!).use { source ->
            resourceXml("res/$targetResource").use { styles ->
                source.root.children.forEach { styles.root.appendCopy(it) }

                // Remove horizontal dividers from the music settings.
                styles.root.children.forEach { style ->
                    style.children("item").forEach { item ->
                        val name = item.attribute("name").orEmpty()
                        if ((name.endsWith("allowDividerAbove") || name.endsWith("allowDividerBelow")) &&
                            item.text == "true"
                        ) {
                            item.text = "false"
                        }
                    }
                }
            }
        }
    }
}

val settingsPatch = patch(
    description = "Adds settings for Morphe to YouTube Music."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsResourcePatch,
        addResourcesPatch,
        versionCheckPatch,
        removeLinkVerification,
        crashLogPatch(
            mainActivityFingerprint = MusicActivityOnCreateFingerprint
        ),
        experimentalAppNoticePatch(
            mainActivityFingerprint = youTubeMusicApplicationInitOnCreateHook.fingerprint,
            recommendedAppVersion = COMPATIBILITY_YOUTUBE_MUSIC.targets.first { !it.isExperimental }.version!!
        ),
        patchesUpdateNoticePatch(
            mainActivityFingerprint = youTubeMusicApplicationInitOnCreateHook.fingerprint,
            changelogScope = "YouTube Music"
        ),
        autoExportPatch(
            mainActivityFingerprint = youTubeMusicApplicationInitOnCreateHook.fingerprint,
            appName = "YouTube Music"
        ),
        initializationPatch(
            extensionPatch = sharedExtensionPatch
        )
    )

    execute {
        setAddResourceLocale(localesYouTube)
        addAppResources("shared-youtube")
        addAppResources("music")

        PreferenceScreen.MORPHE_SETTINGS.addPreferences(
            SwitchPreference("morphe_settings_search_bar", summary = true),
            SwitchPreference("morphe_settings_search_history"),
            SwitchPreference("morphe_show_menu_icons"),
            customSettingsNamePreference(),
            noTitleUnsortedPreferenceCategory(
                NonInteractivePreference(
                    key = "morphe_settings_new_indicator_days",
                    tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                    selectable = true
                ),
                NonInteractivePreference(
                    key = "morphe_settings_new_indicator_clear",
                    tag = "app.morphe.extension.shared.settings.preference.ClearNewSettingsIndicatorPreference",
                    selectable = true
                )
            ),
            TextPreference(
                key = null,
                titleKey = "morphe_pref_import_export_title",
                summaryKey = "morphe_pref_import_export_summary",
                inputType = InputType.TEXT_MULTI_LINE,
                tag = "app.morphe.extension.shared.settings.preference.ImportExportPreference"
            ),
            NonInteractivePreference(
                key = "morphe_auto_export",
                titleKey = "morphe_auto_export_title",
                summaryKey = null,
                tag = "app.morphe.extension.shared.settings.autoexport.AutoExportPreference",
                selectable = true
            ),
            ListPreference(
                key = "morphe_language",
                tag = "app.morphe.extension.shared.settings.preference.SortedListPreference"
            ),
            ListPreference("morphe_patches_update_notice")
        )

        PreferenceScreen.addAboutPreference(PreferenceScreen.MISCELLANEOUS)

        PreferenceScreen.GENERAL.addPreferences(
            NonInteractivePreference(
                key = "morphe_music_app_language",
                summaryKey = null,
                tag = "app.morphe.extension.music.settings.preference.AppLanguagePreference",
                selectable = true
            )
        )

        SettingsHeadersOnCreatePreferencesFingerprint.let {
            val peerMethod = it.instructionMatches.first().methodReference
            val fragmentField = it.instructionMatches.last()
                .fieldReference

            // 9.44+ overwrites the peer register before returning, so the peer is
            // read again from the unchanged p0.
            it.method.cloneParameters().apply {
                val insertIndex = implementation!!.instructions.size - 1

                addInstructions(
                    insertIndex,
                    customSettingsNameInstructions(
                        getPreferenceScreen = """
                            invoke-virtual { p0 }, $peerMethod
                            move-result-object t0
                            iget-object t0, t0, $fragmentField
                            invoke-virtual { t0 }, $SETTINGS_HEADERS_FRAGMENT_CLASS->getPreferenceScreen()Landroidx/preference/PreferenceScreen;
                            move-result-object t0
                        """,
                        screenRegister = "t0",
                        preferenceRegister = "t1",
                        nameRegister = "t2"
                    )
                )
            }

            // Other patches hook the cloned method.
            it.clearMatch()
        }

        modifyActivityForSettingsInjection(
            GoogleApiActivityOnCreateFingerprint,
            MUSIC_ACTIVITY_HOOK_CLASS,
            true
        )

        // The context is set before this, since the extension hooks are added in finalize.
        youTubeMusicApplicationInitOnCreateHook.fingerprint.method.addInstruction(
            0,
            "invoke-static {}, $MUSIC_ACTIVITY_HOOK_CLASS->onMainActivityCreate()V"
        )

        BoldIconsFeatureFlagFingerprint.matchAll().forEach {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$MUSIC_ACTIVITY_HOOK_CLASS->useBoldIcons(Z)Z"
            )
        }

        // Sections without titles when the menu icons are off, like the YouTube Music settings.
        Fingerprint(
            definingClass = SETTINGS_GROUP_CATEGORY_CLASS,
            name = "hideTitleWithoutIcons"
        ).method.returnEarly(true)
    }

    finalize {
        PreferenceScreen.close()
    }
}

/**
 * Creates an intent to open Morphe settings.
 */
fun newIntent(settingsName: String) = IntentPreference.Intent(
    data = settingsName,
    targetClass = "com.google.android.gms.common.api.GoogleApiActivity"
) {
    // The package name change has to be reflected in the intent.
    setOrGetFallbackPackageName(MUSIC_PACKAGE_NAME)
}

object PreferenceScreen : BasePreferenceScreen(rootScreenLayout = "@layout/morphe_preference_with_icon") {
    // Groups and the screens of a group are shown in the order they are declared.
    // If no preferences are added to a screen, the screen will not be added to the settings.
    private val CONTENT = Group("morphe_settings_group_content")
    private val PLAYBACK = Group("morphe_settings_group_playback")
    private val INTEGRATIONS = Group("morphe_settings_group_integrations")
    private val APP = Group("morphe_settings_group_app")
    val MISCELLANEOUS = Group("morphe_settings_group_miscellaneous", titleKey = "morphe_misc_screen_title")

    val ADS = rootScreen(
        key = "morphe_ads_screen",
        icon = "ads",
        group = CONTENT,
        legacyKey = "morphe_settings_music_screen_01_ads"
    )
    val FEED = rootScreen(
        key = "morphe_feed_screen",
        icon = "feed",
        group = CONTENT,
        legacyKey = "morphe_settings_music_screen_02_feed"
    )
    val DOWNLOADS = rootScreen(
        key = "morphe_external_downloader_screen",
        appIcon = "@drawable/yt_outline_download_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_download_vd_theme_24",
        sorting = Sorting.UNSORTED,
        group = CONTENT
    )
    val PLAYER = rootScreen(
        key = "morphe_player_screen",
        icon = "player",
        group = PLAYBACK,
        legacyKey = "morphe_settings_music_screen_06_player"
    )
    val VIDEO = rootScreen(
        key = "morphe_video_screen",
        icon = "video",
        sorting = Sorting.UNSORTED,
        group = PLAYBACK,
        legacyKey = "morphe_settings_music_screen_10_video"
    )
    val LYRICS = rootScreen(
        key = "morphe_lyrics_screen",
        icon = "lyrics",
        titleKey = "morphe_settings_music_screen_04_lyrics_title",
        sorting = Sorting.UNSORTED,
        group = PLAYBACK,
        legacyKey = "morphe_settings_music_screen_04_lyrics"
    )
    val SPONSORBLOCK = rootScreen(
        key = "morphe_sponsorblock_screen",
        icon = "sponsorblock",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_settings_music_screen_09_sponsorblock"
    )
    val RETURN_YOUTUBE_DISLIKE = rootScreen(
        key = "morphe_return_youtube_dislike_screen",
        icon = "return_youtube_dislike",
        titleKey = "morphe_ryd_screen_title",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_settings_music_screen_07_return_youtube_dislike"
    )
    val SCROBBLING = rootScreen(
        key = "morphe_scrobbling_screen",
        icon = "scrobbling",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_settings_music_screen_08_scrobbling"
    )
    val DISCORD_RPC = rootScreen(
        key = "morphe_discord_rpc_screen",
        icon = "discord_rpc",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_music_discord_rpc_screen"
    )
    val GENERAL = rootScreen(
        key = "morphe_general_screen",
        icon = "general",
        titleKey = "morphe_general_title",
        group = APP,
        legacyKey = "morphe_settings_music_screen_03_general"
    )
    val APPEARANCE = rootScreen(
        key = "morphe_appearance_screen",
        icon = "appearance",
        titleKey = "morphe_appearance_title",
        group = APP
    )
    val NAVIGATION = rootScreen(
        key = "morphe_navigation_screen",
        icon = "navigation",
        group = APP
    )
    val PRIVACY = rootScreen(
        key = "morphe_privacy_screen",
        icon = "privacy",
        group = APP
    )
    val MORPHE_SETTINGS = rootScreen(
        key = "morphe_morphe_settings_screen",
        icon = "morphe",
        group = MISCELLANEOUS
    )
    val MISC = rootScreen(
        key = "morphe_advanced_screen",
        icon = "advanced",
        titleKey = "morphe_advanced_screen_title",
        group = MISCELLANEOUS,
        legacyKey = "morphe_settings_music_screen_05_misc"
    )

    val MINIPLAYER = Screen(
        key = "morphe_music_miniplayer_screen",
        titleKey = "morphe_miniplayer_screen_title",
        sorting = Sorting.UNSORTED,
        parent = PLAYER
    )

    val VIDEO_QUALITY = VIDEO.Category(
        key = "morphe_video_quality_category",
        categorySorting = Sorting.UNSORTED
    )
    val VIDEO_AUDIO = VIDEO.Category(
        key = "morphe_video_audio_category",
        categorySorting = Sorting.BY_TITLE
    )
    val VIDEO_PICTURE = VIDEO.Category(
        key = "morphe_video_picture_category",
        categorySorting = Sorting.BY_TITLE
    )

    override fun commit(preference: BasePreference) {
        preferences += preference
    }
}
