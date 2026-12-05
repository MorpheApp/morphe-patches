package app.morphe.patches.youtube.interaction.videobookmarks

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.initializeLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.legacyPlayerControlsPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/VideoBookmarkButton;"

private val videoBookmarksResourcePatch = patch {
    dependsOn(settingsPatch, legacyPlayerControlsPatch)
    execute {
        copyPlayerButtonIcons("videobookmarksbutton", "morphe_video_bookmark")
        copyPlayerButtonIcons("videobookmarksbutton", "morphe_video_bookmark_library")
        addLegacyBottomControl("videobookmarksbutton")

        PreferenceScreen.MISC.addPreferences(
            NonInteractivePreference(
                key = "morphe_video_bookmarks_library",
                titleKey = "morphe_video_bookmarks_library_title",
                summaryKey = "morphe_video_bookmarks_library_summary",
                tag = "app.morphe.extension.youtube.settings.preference.VideoBookmarksLibraryPreference",
                selectable = true,
            )
        )
    }
}

val videoBookmarksPatch = patch(
    name = "Video bookmarks",
    description = "Save timestamps in the current video and browse all saved bookmarks.",
) {
    dependsOn(
        sharedExtensionPatch,
        videoBookmarksResourcePatch,
        playerOverlayButtonsHookPatch,
        legacyPlayerControlsPatch,
        videoInformationPatch,
    )
    compatibleWith(COMPATIBILITY_YOUTUBE)
    execute {
        addPlayerBottomButton(EXTENSION_BUTTON)
        initializeLegacyBottomControl(EXTENSION_BUTTON)
    }
}
