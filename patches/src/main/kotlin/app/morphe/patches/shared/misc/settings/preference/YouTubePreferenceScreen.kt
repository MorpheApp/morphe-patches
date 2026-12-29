/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.settings.preference

import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting

/**
 * Settings screens that are the same in YouTube and YT Music.
 *
 * Groups, and the screens of a group, are shown in the order they are declared. The screens are functions,
 * so each app declares them between the screens only it has.
 */
abstract class YouTubePreferenceScreen(
    rootScreenLayout: String,
    groupLayout: String? = null,
    hasAppBoldIcons: () -> Boolean = { true },
) : BasePreferenceScreen(
    rootScreenLayout = rootScreenLayout,
    groupLayout = groupLayout,
    hasAppBoldIcons = hasAppBoldIcons
) {
    protected val CONTENT = Group("morphe_settings_group_content")
    protected val PLAYBACK = Group("morphe_settings_group_playback")
    protected val INTEGRATIONS = Group("morphe_settings_group_integrations")
    protected val APP = Group("morphe_settings_group_app")
    val MISCELLANEOUS = Group("morphe_settings_group_miscellaneous", titleKey = "morphe_misc_screen_title")

    protected fun adsScreen(legacyKey: String) = rootScreen(
        key = "morphe_ads_screen",
        icon = "ads",
        group = CONTENT,
        legacyKey = legacyKey
    )

    protected fun feedScreen(legacyKey: String, appIconBold: String? = null) = rootScreen(
        key = "morphe_feed_screen",
        icon = "feed",
        appIconBold = appIconBold,
        group = CONTENT,
        legacyKey = legacyKey
    )

    protected fun downloadsScreen() = rootScreen(
        key = "morphe_external_downloader_screen",
        appIcon = "@drawable/yt_outline_download_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_download_vd_theme_24",
        sorting = Sorting.UNSORTED,
        group = CONTENT
    )

    protected fun sponsorBlockScreen(legacyKey: String) = rootScreen(
        key = "morphe_sponsorblock_screen",
        icon = "sponsorblock",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = legacyKey
    )

    protected fun returnYouTubeDislikeScreen(legacyKey: String, appIconBold: String? = null) = rootScreen(
        key = "morphe_return_youtube_dislike_screen",
        icon = "return_youtube_dislike",
        appIconBold = appIconBold,
        titleKey = "morphe_ryd_screen_title",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = legacyKey
    )

    protected fun discordRpcScreen(legacyKey: String? = null) = rootScreen(
        key = "morphe_discord_rpc_screen",
        icon = "discord_rpc",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = legacyKey
    )

    protected fun appearanceScreen() = rootScreen(
        key = "morphe_appearance_screen",
        icon = "appearance",
        titleKey = "morphe_appearance_title",
        group = APP
    )

    protected fun navigationScreen() = rootScreen(
        key = "morphe_navigation_screen",
        icon = "navigation",
        group = APP
    )

    protected fun privacyScreen() = rootScreen(
        key = "morphe_privacy_screen",
        icon = "privacy",
        group = APP
    )

    protected fun morpheSettingsScreen() = rootScreen(
        key = "morphe_morphe_settings_screen",
        icon = "morphe",
        group = MISCELLANEOUS
    )

    protected fun translationScreen(parent: Screen, titleKey: String) = Screen(
        key = "morphe_translation_screen",
        titleKey = titleKey,
        sorting = Sorting.UNSORTED,
        parent = parent
    )

    protected fun glassScreen(parent: Screen) = Screen(
        key = "morphe_glass_screen",
        titleKey = "morphe_glass_category_title",
        sorting = Sorting.UNSORTED,
        parent = parent
    )

    protected fun glassPlacesCategory(glass: Screen) = glass.Category(
        key = "morphe_glass_places_category",
        categorySorting = Sorting.UNSORTED
    )

    /**
     * The glass settings of a place in the app, such as its navigation bar.
     */
    protected fun glassPlaceScreen(
        key: String,
        places: Screen.Category,
        titleKey: String = "${key}_title",
    ) = Screen(
        key = key,
        titleKey = titleKey,
        summaryKey = null,
        sorting = Sorting.UNSORTED,
        parentCategory = places
    )

    protected fun videoQualityCategory(video: Screen) = video.Category(
        key = "morphe_video_quality_category",
        categorySorting = Sorting.UNSORTED
    )

    protected fun videoPictureCategory(video: Screen) = video.Category(
        key = "morphe_video_picture_category",
        categorySorting = Sorting.BY_TITLE
    )
}
