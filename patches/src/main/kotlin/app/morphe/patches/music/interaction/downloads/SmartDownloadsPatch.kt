/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.downloads

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.layout.playlisttags.libraryItemsHookPatch
import app.morphe.patches.music.misc.command.commandResolverHookPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.misc.toolbar.addToolbarButton
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.shared.layout.returnyoutubedislike.EndpointServiceNameFingerprint
import app.morphe.patches.shared.layout.returnyoutubedislike.LikeEndpointParserFingerprint
import app.morphe.patches.shared.layout.returnyoutubedislike.RequestParameterCheckFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.mediasession.addSetMetadataHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch;"
private const val SYNC_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/sync/SmartSyncManager;"
private const val MENU_ITEM_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsMenuItem;"
private const val TOOLBAR_BUTTON_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsToolbarButton;"
private const val TRACK_REMOVER =
    $$"Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch$TrackRemover;"

private val smartDownloadsResourcePatch = patch {
    dependsOn(settingsPatch)

    execute {
        PreferenceScreen.DOWNLOADS.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_smart_downloads_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_smart_downloads", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_smart_downloads_status",
                        tag = "app.morphe.extension.music.settings.preference.SmartDownloadsStatusPreference",
                        selectable = true
                    ),
                    ListPreference("morphe_music_smart_downloads_play_threshold"),
                    SwitchPreference("morphe_music_smart_downloads_wifi_only", summary = true),
                    SwitchPreference("morphe_music_smart_downloads_like_boost", summary = true),
                    SwitchPreference("morphe_music_smart_downloads_battery_guard", summary = true),
                    SwitchPreference("morphe_music_smart_downloads_recommendations", summary = true),
                    SwitchPreference("morphe_music_smart_downloads_toolbar_button", summary = true),
                    PreferenceCategory(
                        key = "morphe_music_smart_downloads_storage_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            seekBarPreference("morphe_music_smart_downloads_max_songs", selectable = true),
                            seekBarPreference("morphe_music_smart_downloads_max_storage", selectable = true),
                            ListPreference("morphe_music_smart_downloads_storage_mode"),
                            ListPreference("morphe_music_smart_downloads_cleanup_mode"),
                            ListPreference("morphe_music_smart_downloads_inactivity_days"),
                            ListPreference("morphe_music_smart_downloads_reset_days"),
                            NonInteractivePreference(
                                key = "morphe_music_smart_downloads_cleanup",
                                tag = "app.morphe.extension.music.settings.preference.SmartDownloadsCleanupPreference",
                                selectable = true
                            )
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_music_smart_downloads_sync_category",
                        sorting = Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_music_smart_downloads_cloud_sync", summary = true),
                            ListPreference("morphe_music_smart_downloads_sync_schedule"),
                            NonInteractivePreference(
                                key = "morphe_music_smart_downloads_sync_now",
                                tag = "app.morphe.extension.music.settings.preference.SmartDownloadsSyncNowPreference",
                                selectable = true
                            ),
                            NonInteractivePreference(
                                key = "morphe_music_smart_downloads_restore_now",
                                tag = "app.morphe.extension.music.settings.preference.SmartDownloadsRestoreNowPreference",
                                selectable = true
                            )
                        )
                    )
                )
            )
        )
    }
}

val smartDownloadsPatch = patch(
    name = "Smart downloads",
    description = "Adds an option to automatically download the songs that are played often, " +
            "and to remove them when they are no longer played.",
) {
    dependsOn(
        smartDownloadsResourcePatch,
        downloadsPatch,
        // The resolver of the offline video endpoint is created with the first offline command,
        // so the first download is resolved by the command resolver of the app.
        commandResolverHookPatch,
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        mediaSessionHookPatch,
        buildRequestPatch,
        libraryItemsHookPatch,
        fixProtoLibraryPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // Counts the plays of the songs.
        musicVideoTimeHook(EXTENSION_CLASS, "onVideoTimeUpdate")

        // Title, artist and cover of the playing song.
        addSetMetadataHook("$EXTENSION_CLASS->onSetMetadata(Landroid/media/MediaMetadata;)V")

        // Like, dislike and remove like button clicks.
        val endpointServiceNameField = EndpointServiceNameFingerprint
            .instructionMatches.last().fieldReference
        val videoIdField = RequestParameterCheckFingerprint
            .instructionMatches.last().fieldReference

        LikeEndpointParserFingerprint.let {
            val targetMatch = it.instructionMatches[1]
            val likeTargetRegister = targetMatch.getInstruction<TwoRegisterInstruction>().registerA

            it.method.addInstructions(
                targetMatch.index + 1,
                """
                    iget-object t0, p0, $endpointServiceNameField
                    iget-object t1, v$likeTargetRegister, $videoIdField
                    invoke-static { t0, t1 }, $EXTENSION_CLASS->onLikeClicked(Ljava/lang/String;Ljava/lang/String;)V
                """
            )
        }

        // Removes downloads without the confirmation the offline video endpoint asks for.
        MusicRemoveOfflineTrackFingerprint.let {
            it.classDef.addPatchInterface(TRACK_REMOVER, "patch_removeTrack", it.method)
        }

        MusicRemoveOfflineTrackConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { p0 }, $EXTENSION_CLASS->setTrackRemover($TRACK_REMOVER)V"
            )
        }

        // The account the cloud backup is made for.
        hookBuildRequest("$SYNC_CLASS->setRequestHeaders")

        // Pin item of the song menus.
        addMenuBottomSheetItems(MENU_ITEM_CLASS, "SmartDownloads")

        // Top app bar launcher icon (positioned to the left of the notification icon).
        addToolbarButton(
            "morphe_smart_downloads_menu_item",
            "morphe_music_smart_downloads_dashboard_title",
            "$TOOLBAR_BUTTON_CLASS->showToolbarButton(Landroid/view/Menu;)V",
            first = true
        )
    }
}
