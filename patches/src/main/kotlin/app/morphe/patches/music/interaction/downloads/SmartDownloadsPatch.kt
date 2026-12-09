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
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.shared.layout.returnyoutubedislike.EndpointServiceNameFingerprint
import app.morphe.patches.shared.layout.returnyoutubedislike.LikeEndpointParserFingerprint
import app.morphe.patches.shared.layout.returnyoutubedislike.RequestParameterCheckFingerprint
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import app.morphe.patches.shared.misc.mediasession.addSetMetadataHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.interaction.downloads.ResolveCommandFingerprint
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch;"
private const val MENU_ITEM_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsMenuItem;"
private const val COMMAND_RESOLVER =
    $$"Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch$CommandResolver;"
private const val TRACK_REMOVER =
    $$"Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch$TrackRemover;"

private val smartDownloadsResourcePatch = patch {
    dependsOn(settingsPatch)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_smart_downloads_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_smart_downloads", summary = true),
                    ListPreference("morphe_music_smart_downloads_play_threshold"),
                    NonInteractivePreference(
                        key = "morphe_music_smart_downloads_max_songs",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_smart_downloads_max_storage",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                        selectable = true
                    ),
                    ListPreference("morphe_music_smart_downloads_storage_mode"),
                    ListPreference("morphe_music_smart_downloads_cleanup_mode"),
                    ListPreference("morphe_music_smart_downloads_inactivity_days"),
                    ListPreference("morphe_music_smart_downloads_reset_days"),
                    SwitchPreference("morphe_music_smart_downloads_wifi_only", summary = true),
                    SwitchPreference("morphe_music_smart_downloads_like_boost", summary = true),
                    SwitchPreference("morphe_music_smart_downloads_battery_guard", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_smart_downloads_status",
                        tag = "app.morphe.extension.music.settings.preference.SmartDownloadsStatusPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_smart_downloads_cleanup",
                        tag = "app.morphe.extension.music.settings.preference.SmartDownloadsCleanupPreference",
                        selectable = true
                    ),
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
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        mediaSessionHookPatch,
        fixProtoLibraryPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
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

        // The resolver of the offline video endpoint is created with the first offline command,
        // so the first download is resolved by the command resolver of the app.
        ResolveCommandFingerprint.let {
            val resolveMethod = it.method
            val commandType = resolveMethod.parameterTypes.first().toString()

            it.classDef.addPatchInterface(
                COMMAND_RESOLVER,
                "patch_resolveCommand",
                """
                    sget-object v0, ${protoDefaultInstance(commandType)}
                    invoke-static { }, $GET_GENERATED_REGISTRY
                    move-result-object v1
                    invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                    move-result-object v0
                    check-cast v0, $commandType
                    new-instance v1, Ljava/util/HashMap;
                    invoke-direct { v1 }, Ljava/util/HashMap;-><init>()V
                    invoke-virtual { p0, v0, v1 }, $resolveMethod
                    return-void
                """
            )

            resolveMethod.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setCommandResolver($COMMAND_RESOLVER)V"
            )
        }

        // Removes downloads without the confirmation the offline video endpoint asks for.
        MusicRemoveOfflineTrackFingerprint.let {
            it.classDef.addPatchInterface(TRACK_REMOVER, "patch_removeTrack", it.method)
        }

        MusicRemoveOfflineTrackConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setTrackRemover($TRACK_REMOVER)V"
            )
        }

        // Pin item of the song menus.
        addMenuBottomSheetItems(MENU_ITEM_CLASS, "SmartDownloads")
    }
}
