/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5137
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.effects

import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playermenu.addPlayerMenuItem
import app.morphe.patches.music.misc.playermenu.playerMenuItemPatch
import app.morphe.patches.music.misc.playservice.is_9_51_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.videoeffects.videoEffectsPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/VideoEffectMenuPatch;"

@Suppress("unused")
val videoEffectsPatch = videoEffectsPatch(
    description = "Adds an option to change the colors of videos or add visual effects, such as black and white.",
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            musicVideoInformationPatch,
            playerMenuItemPatch,
            versionCheckPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    },
    hasGlSurfaceViewType = { !is_9_51_or_greater },
    preferenceScreen = PreferenceScreen.VIDEO_PICTURE,
    hookVideoId = ::musicVideoIdHook,
    executeBlock = {
        PreferenceScreen.VIDEO_PICTURE.addPreferences(
            SwitchPreference("morphe_music_video_effect_menu", titleKey = "morphe_show_video_effect_menu_title", summary = true)
        )

        // Add the video effect item after the Quality item, which the app adds only while a video plays.
        addPlayerMenuItem(
            EXTENSION_CLASS,
            "VideoEffect",
            addItemMethod = "$EXTENSION_CLASS->addVideoEffectMenuItem(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;"
        )
    }
)
