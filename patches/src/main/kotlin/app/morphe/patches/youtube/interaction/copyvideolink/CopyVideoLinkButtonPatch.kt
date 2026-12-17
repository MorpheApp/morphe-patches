package app.morphe.patches.youtube.interaction.copyvideolink

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_BUTTON = "Lapp/morphe/extension/youtube/videoplayer/CopyVideoLinkButton;"

val copyVideoLinkButtonPatch = patch(
    name = "Copy video link",
    description = "Adds options to display buttons in the video player to copy video links, " +
        "and an item to the menu of the Shorts player.",
) {
    dependsOn(
        playerOverlayButtonsSettingsPatch,
        playerOverlayButtonsHookPatch,
        settingsPatch,
        flyoutPatch,
        videoInformationPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        copyPlayerButtonIcons("copyvideolinkbutton", "morphe_yt_copy", "morphe_yt_copy_timestamp")

        addPlayerOverlayPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_copy_video_link_button", summary = true),
                SwitchPreference("morphe_copy_video_link_with_timestamp_button", summary = true)
            )
        )

        PreferenceScreen.SHORTS_MENU.addPreferences(
            SwitchPreference("morphe_shorts_copy_link_flyout_button", summary = true)
        )

        addPlayerBottomButton(EXTENSION_BUTTON)

        setExtensionIsPatchIncluded(EXTENSION_BUTTON)
    }
}
