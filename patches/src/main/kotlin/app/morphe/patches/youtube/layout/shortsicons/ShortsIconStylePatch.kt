/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3287
 * https://github.com/MorpheApp/morphe-patches/pull/6157
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsicons

import app.morphe.patcher.patch.filePathOption
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.youtube.layout.player.icons.AppIconWrapper
import app.morphe.patches.youtube.layout.player.icons.CustomIcons
import app.morphe.patches.youtube.layout.player.icons.copyIconStyles
import app.morphe.patches.youtube.layout.player.icons.customIconsOptionDescription
import app.morphe.patches.youtube.layout.player.icons.iconStylePreference
import app.morphe.patches.youtube.layout.player.icons.wrapAppBitmapIcons
import app.morphe.patches.youtube.layout.shortsactionbuttons.shortsActionButtonsLayoutPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val LIKE_PHOTO_EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/shortslikephoto/ShortsCustomLikePatch;"

// App icon of a Shorts action button, the style icon that takes its place and the size of the app icon.
// The original is kept with a morphe_ prefix for the default style.
private fun shortsIcon(appName: String, styleIcon: String, size: Int, likedHeart: Boolean = false) =
    appName to AppIconWrapper("morphe_shorts_$styleIcon", "morphe_$appName", size, likedHeart = likedHeart)

// The same icons since 21.45, with a light and a dark shadow in the image. The image has room for the shadow
// around the 24dp icon, so it is 40dp large.
private fun shadowIcons(appName: String, styleIcon: String, likedHeart: Boolean = false) = listOf(50, 70).map { opacity ->
    val shadowName = "yt_delhi_${appName}_shadow${opacity}_40dp"
    shadowName to AppIconWrapper("morphe_shorts_$styleIcon", "morphe_$shadowName", 24, shortsMargin = 8, likedHeart = likedHeart)
}

// The yt_delhi icons are the Shorts player since 21.21, the youtube_shorts icons are the older one.
private val shortsIcons = listOf(
    shortsIcon("yt_delhi_heart_outline_24dp", "heart", 24),
    shortsIcon("yt_delhi_heart_fill_white_24dp", "heart_fill", 24, likedHeart = true),
    shortsIcon("yt_delhi_comment_24dp", "comment", 24),
    shortsIcon("yt_delhi_bookmark_not_filled_24dp", "save", 24),
    shortsIcon("yt_delhi_bookmark_filled_24dp", "save_fill", 24),
    shortsIcon("yt_delhi_share_24dp", "share", 24),
    shortsIcon("yt_delhi_remix_24dp", "remix", 24),
    shortsIcon("yt_delhi_thumbs_up_not_filled_24dp", "like", 24),
    shortsIcon("yt_delhi_thumbs_up_filled_24dp", "like_fill", 24),
    shortsIcon("yt_delhi_thumbs_down_not_filled_24dp", "dislike", 24),
    shortsIcon("yt_delhi_thumbs_down_filled_24dp", "dislike_fill", 24),
    shortsIcon("youtube_shorts_heart_outline_32dp", "heart", 32),
    shortsIcon("youtube_shorts_heart_fill_32dp", "heart_fill", 32, likedHeart = true),
    shortsIcon("youtube_shorts_heart_off_32dp", "heart_fill", 32),
    shortsIcon("youtube_shorts_comment_outline_32dp", "comment", 32),
    shortsIcon("youtube_shorts_save_outline_32dp", "save", 32),
    shortsIcon("youtube_shorts_save_fill_32dp", "save_fill", 32),
    shortsIcon("youtube_shorts_share_outline_32dp", "share", 32),
    shortsIcon("youtube_shorts_remix_outline_32dp", "remix", 32),
    shortsIcon("youtube_shorts_like_outline_32dp", "like", 32),
    shortsIcon("youtube_shorts_like_fill_32dp", "like_fill", 32),
    shortsIcon("youtube_shorts_dislike_outline_32dp", "dislike", 32),
    shortsIcon("youtube_shorts_dislike_fill_32dp", "dislike_fill", 32),
) + listOf(
    shadowIcons("heart_outline", "heart"),
    shadowIcons("heart_fill_white", "heart_fill", likedHeart = true),
    shadowIcons("comment", "comment"),
    shadowIcons("bookmark_not_filled", "save"),
    shadowIcons("bookmark_filled", "save_fill"),
    shadowIcons("share", "share"),
    shadowIcons("remix", "remix"),
).flatten()

@Suppress("unused")
val shortsIconStylePatch = patch(
    name = "Shorts icon style",
    description = "Adds options to change the style of the Shorts action button icons " +
        "and to fill the liked heart with a picked photo.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // Passes on the views of the Shorts player, for the big heart of a double tap.
        shortsActionButtonsLayoutPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    val customIcons by filePathOption(
        key = "customIcons",
        title = "Custom icons",
        description = customIconsOptionDescription("morphe_shorts_heart.xml"),
        allowedExtensions = listOf("zip"),
    )

    var custom: CustomIcons? = null

    execute {
        custom = customIcons?.takeIf { it.isNotBlank() }?.let(::CustomIcons)

        setExtensionIsPatchIncluded(LIKE_PHOTO_EXTENSION_CLASS)

        PreferenceScreen.SHORTS.addPreferences(
            iconStylePreference("morphe_shorts_icon_style", hasCustomIcons = custom != null),
            PreferenceScreenPreference(
                key = "morphe_shorts_like_photo_screen",
                titleKey = "morphe_shorts_like_photo_title",
                summaryKey = "morphe_shorts_like_photo_summary",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_shorts_like_photo_preview",
                        titleKey = null,
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.ShortsLikePhotoPreviewPreference"
                    ),
                    NonInteractivePreference(
                        key = "morphe_shorts_like_photo_file",
                        titleKey = "morphe_shorts_like_photo_studio_pick",
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.settings.preference.ShortsLikePhotoPreference",
                        selectable = true
                    ),
                    SwitchPreference(
                        key = "morphe_shorts_like_photo_enabled",
                        titleKey = "morphe_shorts_like_photo_studio_enabled_title",
                        summaryKey = "morphe_shorts_like_photo_studio_enabled_summary"
                    ),
                    SwitchPreference(
                        key = "morphe_shorts_like_photo_big_heart",
                        titleKey = "morphe_shorts_like_photo_studio_big_heart_title",
                        summaryKey = "morphe_shorts_like_photo_studio_big_heart_summary"
                    ),
                    seekBarPreference(
                        key = "morphe_shorts_like_photo_size",
                        titleKey = "morphe_shorts_like_photo_studio_size_title",
                        summaryKey = "morphe_shorts_like_photo_studio_size_summary"
                    ),
                    SwitchPreference(
                        key = "morphe_shorts_like_photo_heart_shape",
                        titleKey = "morphe_shorts_like_photo_studio_heart_fill",
                        summaryKey = "morphe_shorts_like_photo_heart_shape_summary"
                    ),
                    SwitchPreference(
                        key = "morphe_shorts_like_photo_rim",
                        titleKey = "morphe_shorts_like_photo_studio_rim_title",
                        summaryKey = "morphe_shorts_like_photo_studio_rim_summary"
                    )
                )
            )
        )

        copyIconStyles(
            "shortsicons",
            arrayOf(
                "morphe_shorts_heart",
                "morphe_shorts_heart_fill",
                "morphe_shorts_comment",
                "morphe_shorts_save",
                "morphe_shorts_save_fill",
                "morphe_shorts_share",
                "morphe_shorts_remix",
                "morphe_shorts_like",
                "morphe_shorts_like_fill",
                "morphe_shorts_dislike",
                "morphe_shorts_dislike_fill"
            ),
            custom
        )

        // The buttons are Litho components that load these by resource id, so the resource itself is replaced.
        // The original is kept under a new name for the default style.
        wrapAppBitmapIcons(shortsIcons, keepOriginals = true)
    }

    finalize {
        custom?.warnUnused()
    }
}
