/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.downloads

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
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
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.mediasession.addSetMetadataHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsPatch;"
private const val SYNC_AUTH_CACHE_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/sync/InnerTubeAuthCache;"
private const val SYNC_PLAYLIST_FILTER =
    "Lapp/morphe/extension/music/patches/components/SmartDownloadsSyncPlaylistFilter;"
private const val MENU_ITEM_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsMenuItem;"
private const val TOOLBAR_BUTTON_CLASS =
    "Lapp/morphe/extension/music/patches/smartdownloads/SmartDownloadsToolbarButton;"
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
        commandResolverHookPatch,
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        mediaSessionHookPatch,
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

        // Capture live InnerTube auth headers & host URL from Cronet calls for Google account cloud sync.
        classDefForEach { classDef ->
            val type = classDef.type
            if (type.startsWith("Lapp/morphe/") ||
                type.startsWith("Lorg/chromium/net/") ||
                type.startsWith("Ljava/") ||
                type.startsWith("Landroid/")
            ) {
                return@classDefForEach
            }

            val hasCronetCall = classDef.methods.any { method ->
                method.implementation?.instructions?.any(::isCronetTargetCall) == true
            }
            if (!hasCronetCall) return@classDefForEach

            mutableClassDefBy(classDef).methods.forEach { method ->
                val instructions = method.implementation?.instructions?.toList() ?: return@forEach
                for (index in instructions.indices.reversed()) {
                    val instr = instructions[index]
                    if (!isCronetTargetCall(instr)) continue
                    val fiveReg = instr as FiveRegisterInstruction
                    val ref = (instr as ReferenceInstruction).reference as MethodReference

                    if (ref.name == "addHeader") {
                        method.addInstructions(
                            index,
                            "invoke-static { v${fiveReg.registerD}, v${fiveReg.registerE} }, " +
                                "$SYNC_AUTH_CACHE_CLASS->captureHeader(Ljava/lang/String;Ljava/lang/String;)V"
                        )
                    } else if (ref.name == "newUrlRequestBuilder") {
                        method.addInstructions(
                            index,
                            "invoke-static { v${fiveReg.registerD} }, " +
                                "$SYNC_AUTH_CACHE_CLASS->captureUrl(Ljava/lang/String;)V"
                        )
                    }
                }
            }
        }

        // Hides the private Smart Downloads cloud backup playlist from the Library UI.
        addLithoFilter(SYNC_PLAYLIST_FILTER)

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

private fun isCronetTargetCall(instr: Instruction): Boolean {
    if (instr.opcode != Opcode.INVOKE_VIRTUAL && instr.opcode != Opcode.INVOKE_INTERFACE) return false
    if (instr !is FiveRegisterInstruction) return false
    val ref = (instr as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    if (!ref.definingClass.startsWith("Lorg/chromium/net/")) return false
    return (ref.name == "addHeader" &&
            ref.parameterTypes == listOf("Ljava/lang/String;", "Ljava/lang/String;")) ||
            (ref.name == "newUrlRequestBuilder" &&
                    ref.parameterTypes.firstOrNull() == "Ljava/lang/String;")
}
