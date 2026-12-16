package app.morphe.patches.youtube.layout.livering

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.hookVideoIntent
import app.morphe.patches.youtube.shared.hookVideoIntentInterceptor
import app.morphe.patches.youtube.shared.openVideoIntentPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/OpenChannelOfLiveAvatarPatch;"

val openChannelOfLiveAvatarPatch = patch(
    name = "Open channel of live avatar",
    description = "Adds an option to prevent a channel's current live video from opening when tapping its avatar."
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        addResourcesPatch,
        settingsPatch,
        versionCheckPatch,
        elementProtoParserHookPatch,
        openVideoIntentPatch
    )

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_open_channel_of_live_avatar", summary = true)
        )

        // The live ring of the feed videos and of the channel bar of the watch page is changed in its element,
        // as the live ring of the channel header
        // opens the live video too and is kept. A live ring that opens the live tab of the channel opens its home,
        // and one that opens the live video is marked.
        hookElement("$EXTENSION_CLASS->onElementLoaded")

        // RenderNext keeps the accessibility label of the live ring in its native code,
        // so the marked command of the live ring is recognized too.
        hookVideoIntentInterceptor(EXTENSION_CLASS, "onWatchCommand")
        hookVideoIntent(EXTENSION_CLASS, detectVideo = true, detectShorts = true)
    }
}
