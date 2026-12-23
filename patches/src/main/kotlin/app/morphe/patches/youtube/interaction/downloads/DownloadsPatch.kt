/*
 * Copyright 2026 Morphe.
 *
 * https://github.com/MorpheApp/morphe-patches/pull/3905
 * https://github.com/MorpheApp/morphe-patches/pull/4890
 * https://github.com/MorpheApp/morphe-patches/pull/4909
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneMutable
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.downloads.EXTENSION_FORMAT_STREAM_INTERFACE
import app.morphe.patches.shared.misc.downloads.EXTENSION_STREAMING_DATA_INTERFACE
import app.morphe.patches.shared.misc.downloads.OfflineSettingsConstructorFingerprint
import app.morphe.patches.shared.misc.downloads.exportDownloadFolderPreference
import app.morphe.patches.shared.misc.downloads.formatStreamInterfacePatch
import app.morphe.patches.shared.misc.downloads.hookDownloadQualities
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseProtoWithRegistry
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerIconStyles
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.spoof.dimensions.spoofDeviceDimensionsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private val downloadsResourcePatch = patch {
    dependsOn(
        settingsPatch,
        // The download settings note points to its setting.
        spoofDeviceDimensionsPatch
    )

    execute {
        PreferenceScreen.DOWNLOADS.addPreferences(
            ListPreference("morphe_download_mode"),
            SwitchPreference("morphe_download_force_4k", summary = true),
            ListPreference(
                "morphe_download_audio_language",
                tag = "app.morphe.extension.youtube.settings.preference.DownloadAudioLanguagePreference",
                entriesKey = null,
                entryValuesKey = null
            ),
            NonInteractivePreference(
                "morphe_download_quality_about",
                tag = "app.morphe.extension.youtube.settings.preference.DownloadQualityAboutPreference"
            ),
            exportDownloadFolderPreference(),
            TextPreference(
                "morphe_external_downloader_name",
                tag = "app.morphe.extension.shared.settings.preference.ExternalDownloaderPreference",
            ),
            SwitchPreference("morphe_external_downloader_quick_menu", summary = true),
            SwitchPreference("morphe_external_downloader_mark_watched", summary = true),
            PreferenceCategory(
                key = "morphe_external_downloader_buttons_category",
                titleKey = "morphe_buttons_category_title",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_external_downloader_overlay_button", summary = true),
                    SwitchPreference("morphe_feed_download_flyout_button", summary = true),
                    SwitchPreference("morphe_shorts_download_flyout_button", summary = true)
                )
            )
        )

        // The thin and bold icons are in the app.
        copyPlayerIconStyles("downloads", "morphe_yt_download_button")

        copyResources(
            "downloads",
            ResourceGroup(
                "drawable",
                "morphe_external_downloader_quick_video.xml",
                "morphe_external_downloader_quick_video_bold.xml",
                "morphe_external_downloader_quick_audio.xml",
                "morphe_external_downloader_quick_audio_bold.xml"
            )
        )
    }
}

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/DownloadsPatch;"

internal const val EXTENSION_IN_APP_DOWNLOADS_CLASS = "Lapp/morphe/extension/youtube/patches/InAppDownloadsPatch;"

private const val EXTENSION_STREAM_SELECTOR_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/InAppDownloadsPatch$DownloadStreamSelector;"

private const val EXTENSION_PLAYLISTS_CHECK_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/InAppDownloadsPatch$PlaylistsCheck;"

private const val EXTENSION_SPOOF_CLASS = "Lapp/morphe/extension/shared/spoof/SpoofVideoStreamsPatch;"

private const val EXTENSION_SHORTS_DOWNLOAD_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/ShortsDownloadButton;"

private const val EXTENSION_EXPORT_DOWNLOAD_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/ExportDownloadButton;"

private const val EXTENSION_BUTTON = "Lapp/morphe/extension/youtube/videoplayer/ExternalDownloadButton;"

val downloadsPatch = patch(
    name = "Downloads",
    description = "Adds support to download videos with an external downloader app " +
        "using the in-app download button or a video player action button, " +
        "adds an option to download videos in-app, and exports saved videos to the device.",
) {
    dependsOn(
        downloadsResourcePatch,
        formatStreamInterfacePatch,
        authHookPatch,
        videoInformationPatch,
        playerTopButtonsPatch,
        fixProtoLibraryPatch,
        elementProtoParserHookPatch,
        flyoutPatch,
        commandRouterHookPatch,
        browseIdHookPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        addPlayerTopButton(EXTENSION_BUTTON)

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
        setExtensionIsPatchIncluded(EXTENSION_SHORTS_DOWNLOAD_BUTTON)
        setExtensionIsPatchIncluded(EXTENSION_EXPORT_DOWNLOAD_BUTTON)

        // Download the video with the download mode that is set, instead of saving it.
        // Other actions such as removing are kept, so videos saved in-app can still be removed.
        YouTubeOfflineVideoEndpointFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p3, p4 }, $EXTENSION_CLASS->inAppDownloadButtonOnClick(Ljava/lang/String;Ljava/lang/Enum;)Z
                move-result v0
                if-eqz v0, :show_native_downloader
                return-void
                :show_native_downloader
                nop
            """
        )

        // Open the external downloader with the playlist link, instead of saving the playlist.
        YouTubeOfflinePlaylistEndpointFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p3, p4 }, $EXTENSION_CLASS->offlinePlaylistEndpointOnClick(Ljava/lang/String;Ljava/lang/Enum;)Z
                move-result v0
                if-eqz v0, :show_native_downloader
                return-void
                :show_native_downloader
                nop
            """
        )

        // Unlock the qualities of the playlist, so the quality picker offers the same qualities as a video download.
        // The called method is changed, as the Download button Premium accounts get from the server calls it as well,
        // without the endpoint. The renderer is the second parameter, after the playlist ID.
        SaveOfflinePlaylistCallFingerprint.instructionMatches.first().getMethodCalled().apply {
            val offlineabilityType = parameterTypes[1].toString()

            addInstructions(
                0,
                """
                    invoke-static { p2 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->unlockOfflineability(Ljava/lang/Object;)[B
                    move-result-object v0
                    if-eqz v0, :keep_offlineability

                    ${parseProtoWithRegistry(offlineabilityType, "v0", "v1", "v2")}
                    check-cast v0, $offlineabilityType
                    move-object/from16 p2, v0
                    :keep_offlineability
                    nop
                """
            )
        }

        // Saving a playlist that is already saved does nothing, so videos added to the playlist since were not saved.
        AddOfflinePlaylistActionFingerprint.let {
            val refreshMethod = RefreshOfflinePlaylistsFingerprint.originalMethod
            val controllerType = refreshMethod.definingClass
            fun field(type: String) = it.classDef.instanceFields.single { field -> field.type == type }

            val helperMethod = it.classDef.addMethod(
                name = "patch_refreshSavedPlaylist",
                accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
                parameters = listOf("Ljava/lang/Object;"),
                returnType = "Ljava/lang/Object;",
                smali = """
                    iget-object v2, p0, ${field("Ljava/lang/String;")}
                    invoke-static { v2 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->refreshSavedPlaylist(Ljava/lang/String;)Z
                    move-result v0
                    if-eqz v0, :original

                    # 2 saves all videos that are not saved. With the default, no video is saved
                    # if a sync already added one to the saved playlist without saving it.
                    const/4 v0, 0x2
                    invoke-static { v0 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                    move-result-object v0
                    invoke-static { v2, v0 }, Ljava/util/Collections;->singletonMap(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map;
                    move-result-object v4
                    invoke-static { }, Ljava/util/Collections;->emptyMap()Ljava/util/Map;
                    move-result-object v3
                    invoke-static { v2 }, Ljava/util/Collections;->singletonList(Ljava/lang/Object;)Ljava/util/List;
                    move-result-object v2
                    iget-object v0, p0, ${field(controllerType)}
                    iget-object v1, p0, ${field(refreshMethod.parameterTypes.first().toString())}
                    const/4 v5, 0x1
                    const/4 v6, 0x1
                    invoke-virtual/range { v0 .. v6 }, $refreshMethod
                    move-result-object v0
                    # The result of the only playlist, with the downloads the app starts.
                    const/4 v1, 0x0
                    invoke-interface { v0, v1 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                    move-result-object p1

                    :original
                    return-object p1
                """
            )

            it.method.apply {
                val returnIndex = it.instructionMatches[3].index
                val resultRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA
                // The method returns, so the other registers are not used anymore.
                val freeRegister = if (resultRegister == 0) 1 else 0

                addInstructions(
                    returnIndex,
                    """
                        move-object/from16 v$freeRegister, p0
                        invoke-direct { v$freeRegister, v$resultRegister }, $helperMethod
                        move-result-object v$resultRegister
                    """
                )
            }
        }

        // Without this, a sync can add a video to a saved playlist without saving it. The video then waits
        // to be downloaded forever, and so do all videos that are added to the playlist after it.
        listOf(
            SyncOfflinePlaylistsFingerprint,
            SyncOfflinePlaylistsRunnableFingerprint
        ).forEach {
            it.method.apply {
                val playlistRegister = it.instructionMatches.first()
                    .getInstruction<FiveRegisterInstruction>().registerD
                val castMatch = it.instructionMatches[2]
                val modeRegister = castMatch.getInstruction<OneRegisterInstruction>().registerA

                addInstructions(
                    castMatch.index + 1,
                    """
                        invoke-static { v$playlistRegister, v$modeRegister }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->getPlaylistSyncMode(Ljava/lang/Object;Ljava/lang/Integer;)Ljava/lang/Integer;
                        move-result-object v$modeRegister
                    """
                )
            }
        }

        // The app only looks for videos that were added to saved playlists outside the app after an interval
        // of the server, which can be hours. Also look for them when the app or a playlist page is opened.
        CheckOfflinePlaylistsNowFingerprint.matchAll().forEach {
            it.classDef.addPatchInterface(
                EXTENSION_PLAYLISTS_CHECK_INTERFACE,
                "patch_checkPlaylistsNow",
                it.method
            )
        }
        ScheduleOfflinePlaylistsCheckFingerprint.matchAll().forEach {
            it.method.addInstruction(
                0,
                "invoke-static/range { p0 .. p1 }, " +
                        "$EXTENSION_IN_APP_DOWNLOADS_CLASS->setPlaylistsCheck(Ljava/lang/Object;Ljava/lang/String;)V"
            )
        }
        SyncOfflinePlaylistsCheckFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p3 .. p3 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->syncAllPlaylists(Z)Z
                move-result p3
            """
        )
        addBrowseIdHook("$EXTENSION_IN_APP_DOWNLOADS_CLASS->onBrowsePageShown(Ljava/lang/String;)V")

        // Add the Download button to the playlist page headers, which only Premium accounts get.
        hookElement("$EXTENSION_IN_APP_DOWNLOADS_CLASS->addPlaylistDownloadButton")

        // region In-app downloads.

        // Save the video instead of asking the server for the download action, which answers with the Premium upsell.
        ResolveCommandFingerprint.method.apply {
            val commandType = parameterTypes.first().toString()

            addInstructions(
                0,
                """
                    invoke-static { p1 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->replaceDownloadActionCommand(Lcom/google/protobuf/MessageLite;)[B
                    move-result-object v0
                    if-eqz v0, :keep_command

                    # The endpoint is an extension, which is lost if parsed without the registry.
                    ${parseProtoWithRegistry(commandType, "v0", "v1", "v2")}
                    check-cast v0, $commandType
                    move-object/from16 p1, v0
                    :keep_command
                    nop
                """
            )
        }

        // Unlock the qualities of the video, and save the video instead of showing the Premium upsell.
        SaveOfflineVideoCallFingerprint.unlockOfflineabilityArgument("patch_unlockVideoOfflineability")

        // Save the video instead of showing the Premium upsell of the offline upsell endpoint.
        OfflineUpsellResponseFingerprint.let {
            val responseType = it.instructionMatches.first().instruction.getReference<TypeReference>()!!.type
            val commandField = it.instructionMatches[2].fieldReference

            it.method.addInstructions(
                0,
                """
                    iget-object v0, p0, $commandField
                    invoke-static { v0, p1 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->replaceOfflineUpsell(Lcom/google/protobuf/MessageLite;Ljava/lang/Object;)[B
                    move-result-object v0
                    if-eqz v0, :keep_upsell_response

                    # The endpoint of the command is an extension, which is lost if parsed without the registry.
                    ${parseProtoWithRegistry(responseType, "v0", "v1", "v2")}
                    move-object/from16 p1, v0
                    :keep_upsell_response
                    nop
                """
            )
        }

        // Save the video with streams of another client, if the server declines to save the video.
        OfflinePlayerResponseFingerprint.replaceDeclinedOfflinePlayerResponse(
            EXTENSION_IN_APP_DOWNLOADS_CLASS,
            saveStoryboards = true,
            offlinePlayerResponseFetchCall(OfflinePlayerResponseFingerprint.method.returnType)
        )

        // Start saved videos played from Downloads at the position saved in Downloads.
        hookOfflineDownloadResume()

        // Keep saved videos playable, if the server disables them when they are refreshed.
        UpdateOfflineVideoPolicyFingerprint.matchAll().forEach { match ->
            match.method.apply {
                val offlineStateType = parameterTypes[2].toString()

                addInstructions(
                    0,
                    """
                        invoke-static { p4 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->replaceDisabledOfflineState(Lcom/google/protobuf/MessageLite;)[B
                        move-result-object t0
                        if-eqz t0, :keep_offline_state

                        ${parseProtoWithRegistry(offlineStateType, "t0", "t1", "t2")}
                        check-cast t0, $offlineStateType
                        move-object/from16 p4, t0
                        :keep_offline_state
                        nop
                    """
                )
            }
        }

        // Show the download settings in YouTube Settings > Background & downloads.
        // Without the offline setting category, the settings are hidden until a video is saved.
        val offlineSettingCategoryClass = OfflineSettingCategoryToStringFingerprint.classDef
        val offlineSettingCategoryType = offlineSettingCategoryClass.type
        val offlineSettingCategoryFromProto = OfflineSettingCategoryFromProtoFingerprint.method

        val addOfflineSettingCategoryMethod = offlineSettingCategoryClass.addMethod(
            name = "patch_addOfflineSettingCategory",
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
            returnType = "Ljava/util/List;",
            parameters = listOf("Ljava/util/List;"),
            smali = """
                const-class v0, $offlineSettingCategoryType
                invoke-static { p0, v0 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->needsOfflineSettingCategory(Ljava/util/List;Ljava/lang/Class;)Z
                move-result v0
                if-eqz v0, :keep_setting_categories

                # Category with the settings of the server all off.
                sget-object v0, ${protoDefaultInstance(offlineSettingCategoryFromProto.parameterTypes.first().toString())}
                invoke-static { v0 }, $offlineSettingCategoryFromProto
                move-result-object v0

                # The original list can be immutable.
                new-instance v1, Ljava/util/ArrayList;
                invoke-direct { v1, p0 }, Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V
                invoke-virtual { v1, v0 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                return-object v1

                :keep_setting_categories
                return-object p0
            """
        )

        SettingCategoriesFingerprint.let {
            val returnMatch = it.instructionMatches.last()
            val categoriesRegister = returnMatch.instruction.registersUsed.first()

            it.method.addInstructionsAtControlFlowLabel(
                returnMatch.index,
                """
                    invoke-static { v$categoriesRegister }, $addOfflineSettingCategoryMethod
                    move-result-object v$categoriesRegister
                """
            )
        }

        // Offer up to 2160p on every screen. The app offers only the qualities up to the
        // shorter side of the screen, and the server offers up to 1080p.
        hookDownloadQualities()
        val copyImmutableListMethod = OfflineSettingsConstructorFingerprint
            .instructionMatches.last().methodReference

        // The download quality setting lists the same qualities as the quality picker.
        OfflineSettingCategoryConstructorFingerprint.method.addInstructions(
            0,
            """
                # Full HD format option is available, which adds 1080p to the download quality formats.
                invoke-static { p1 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->isFullHdFormatOptionAvailable(Z)Z
                move-result p1

                # Download quality is enabled.
                invoke-static { p3 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->unlockOfflineSetting(Z)Z
                move-result p3

                # Download quality formats.
                invoke-static { p5, p7 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->getDownloadQualityFormatTypes(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
                move-result-object p5
                invoke-static { p5 }, $copyImmutableListMethod
                move-result-object p5
            """
        )

        // Open the quality picker of a download fully expanded, since the qualities above
        // 1080p push the lowest qualities below the collapsed sheet.
        val skipCollapsedField = ShowActionSheetCommandFingerprint
            .instructionMatches.last().fieldReference
        DownloadQualityPickerCommandFingerprint.let {
            val bitFieldMatch = it.instructionMatches.last()
            val bitField = bitFieldMatch.fieldReference
            if (bitField.definingClass != skipCollapsedField.definingClass) {
                throw PatchException("Unexpected command class: ${bitField.definingClass}")
            }
            val bitFieldInstruction = bitFieldMatch.getInstruction<TwoRegisterInstruction>()
            val valueRegister = bitFieldInstruction.registerA
            val commandRegister = bitFieldInstruction.registerB

            it.method.addInstructions(
                bitFieldMatch.index + 1,
                """
                    invoke-static { }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->expandDownloadQualityPicker()Z
                    move-result v$valueRegister
                    iput-boolean v$valueRegister, v$commandRegister, $skipCollapsedField
                    iget v$valueRegister, v$commandRegister, $bitField
                    or-int/lit16 v$valueRegister, v$valueRegister, 0x200
                    iput v$valueRegister, v$commandRegister, $bitField
                """
            )
        }

        // Log the download qualities that are dropped or not available, and optionally save 1440p
        // and 2160p even if the device or server checks of the app rule out their streams.
        // The audio stream of a download is matched to the container of the video stream,
        // so the download can be exported as one file.
        DownloadStreamSelectorFingerprint.let {
            it.classDef.apply {
                val originalSelectorMethod = it.method.cloneMutable(name = "patch_originalSelectStream")
                methods.add(originalSelectorMethod)

                addPatchInterface(
                    EXTENSION_STREAM_SELECTOR_INTERFACE,
                    "patch_selectStream",
                    originalSelectorMethod
                )
                addPatchInterface(
                    EXTENSION_STREAM_SELECTOR_INTERFACE,
                    "patch_fetchContentLength",
                    FetchContentLengthFingerprint.method
                )
            }

            it.method.addInstructions(
                0,
                """
                    invoke-static/range { p0 .. p6 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->selectDownloadStream(${EXTENSION_STREAM_SELECTOR_INTERFACE}III${EXTENSION_STREAMING_DATA_INTERFACE}ZLjava/lang/Object;)${EXTENSION_FORMAT_STREAM_INTERFACE}
                    move-result-object v0
                    check-cast v0, ${it.method.returnType}
                    return-object v0
                """
            )
        }
        DownloadTransferStreamsFingerprint.let {
            // The method has no free registers. Its parameters stay in the p registers.
            it.method.cloneParameters().apply {
                val pairIndex = it.instructionMatches[1].index + numberOfParameterRegistersLogical
                val pairInstruction = getInstruction(pairIndex)
                val videoStreamRegister = pairInstruction.registersUsed[1]
                val audioStreamRegister = pairInstruction.registersUsed[2]
                val streamType = pairInstruction.getReference<MethodReference>()!!.parameterTypes.first()

                // p3 and p4 are the audio track and the video ID, which are not needed.
                addInstructions(
                    pairIndex,
                    """
                        move-object/from16 p3, v$videoStreamRegister
                        move/from16 p4, p1
                        invoke-static { p3, p4, p5 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->selectDownloadVideoStream(${EXTENSION_FORMAT_STREAM_INTERFACE}I${EXTENSION_STREAMING_DATA_INTERFACE})${EXTENSION_FORMAT_STREAM_INTERFACE}
                        move-result-object v$videoStreamRegister
                        check-cast v$videoStreamRegister, $streamType

                        move-object/from16 p3, v$audioStreamRegister
                        move-object/from16 p4, v$videoStreamRegister
                        invoke-static { p3, p4, p5 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->selectDownloadAudioStream(${EXTENSION_FORMAT_STREAM_INTERFACE}${EXTENSION_FORMAT_STREAM_INTERFACE}${EXTENSION_STREAMING_DATA_INTERFACE})${EXTENSION_FORMAT_STREAM_INTERFACE}
                        move-result-object v$audioStreamRegister
                        check-cast v$audioStreamRegister, $streamType

                        move-object/from16 p3, v$audioStreamRegister
                        invoke-static { p3 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->markDownloadWatched(${EXTENSION_FORMAT_STREAM_INTERFACE})V
                    """
                )
            }
        }

        // Commands run by the extension have no interaction logger, which saving a video
        // can use without checking it is set. The logger interface has a logger that logs nothing.
        // Everything reading the logger from a context uses the same type, so any match will do.
        val interactionLoggerType = InteractionLoggerContextFingerprint.matchAll().first()
            .instructionMatches.last().instruction.getReference<TypeReference>()!!.type
        val noOpInteractionLogger = classDefBy(interactionLoggerType).fields.single { field ->
            AccessFlags.STATIC.isSet(field.accessFlags) && field.type == interactionLoggerType
        }
        NoOpInteractionLoggerFingerprint.method.addInstructions(
            0,
            """
                sget-object v0, $interactionLoggerType->${noOpInteractionLogger.name}:$interactionLoggerType
                return-object v0
            """
        )

        // endregion
    }
}

/**
 * Unlocks the qualities of the offlineability renderer passed to the save call of this fingerprint,
 * which saves a video and shows its quality picker. The renderer is the second argument, after the
 * video ID. The call is changed instead of the called method, which can be an interface method.
 */
private fun Fingerprint.unlockOfflineabilityArgument(methodName: String) {
    val saveCall = instructionMatches.first()
    val offlineabilityType = saveCall.methodReference.parameterTypes[1].toString()
    val unlockMethod = classDef.addMethod(
        name = methodName,
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        returnType = offlineabilityType,
        parameters = listOf(offlineabilityType),
        smali = """
            invoke-static { p0 }, $EXTENSION_IN_APP_DOWNLOADS_CLASS->unlockOfflineability(Ljava/lang/Object;)[B
            move-result-object v0
            if-eqz v0, :keep_offlineability

            ${parseProtoWithRegistry(offlineabilityType, "v0", "v1", "v2")}
            check-cast v0, $offlineabilityType
            return-object v0

            :keep_offlineability
            return-object p0
        """
    )

    val call = saveCall.instruction
    val isStatic = call.opcode == Opcode.INVOKE_STATIC || call.opcode == Opcode.INVOKE_STATIC_RANGE
    // The registers of the call are the instance, if any, the ID, then the offlineability renderer.
    val offlineabilityRegister = when (call) {
        is RegisterRangeInstruction -> call.startRegister + if (isStatic) 1 else 2
        is FiveRegisterInstruction -> if (isStatic) call.registerD else call.registerE
        else -> throw PatchException("Unexpected save call: $call")
    }
    method.addInstructionsAtControlFlowLabel(
        saveCall.index,
        """
            invoke-static { v$offlineabilityRegister }, $unlockMethod
            move-result-object v$offlineabilityRegister
        """
    )
}

/**
 * Replaces the player response that the server declined to save with the response of another client,
 * after every [fetchCall] of the player response in the method of this fingerprint.
 *
 * @param saveStoryboards If the storyboards (the seekbar thumbnails) are saved with the video.
 */
internal fun Fingerprint.replaceDeclinedOfflinePlayerResponse(
    extensionClass: String,
    saveStoryboards: Boolean,
    fetchCall: InstructionFilter
) {
    val playerResponseModelType = method.returnType

    val fromBytesFingerprint = playerResponseModelFromBytesFingerprint(playerResponseModelType)
    val fromBytesMethod = fromBytesFingerprint.method
    val playerResponseType = fromBytesFingerprint.instructionMatches.last()
        .instruction.getReference<TypeReference>()!!.type
    val playerResponseGetter = playerResponseGetterFingerprint(
        fromBytesMethod.definingClass,
        playerResponseType
    ).method

    val helperMethod = classDef.addMethod(
        name = "patch_replaceDeclinedOfflinePlayerResponse",
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
        returnType = playerResponseModelType,
        parameters = listOf(playerResponseModelType),
        smali = """
            if-eqz p0, :keep_player_response
            invoke-interface { p0 }, $playerResponseModelType->${playerResponseGetter.name}()$playerResponseType
            move-result-object v0
            const/4 v1, ${if (saveStoryboards) "0x1" else "0x0"}
            invoke-static { v0, v1 }, $extensionClass->replaceDeclinedOfflinePlayerResponse(Ljava/lang/Object;Z)[B
            move-result-object v0
            if-eqz v0, :keep_player_response

            # The playback stream override would replace the streams that can be saved.
            const/4 v1, 0x1
            invoke-static { v1 }, $EXTENSION_SPOOF_CLASS->setKeepStreamsOnThread(Z)V

            # The response time, used for the expiration of the stream urls.
            invoke-static { }, Ljava/lang/System;->currentTimeMillis()J
            move-result-wide v1
            invoke-static { v0, v1, v2 }, $fromBytesMethod
            move-result-object v0

            invoke-static { v0 }, $extensionClass->onOfflinePlayerResponseReplaced(Ljava/lang/Object;)V
            if-eqz v0, :keep_player_response
            return-object v0

            :keep_player_response
            return-object p0
        """
    )

    // Replace the player response after it is fetched, before it is cached and returned.
    method.apply {
        findInstructionIndicesReversedOrThrow(fetchCall).forEach { index ->
            val moveResultIndex = index + 1
            val playerResponseModelRegister =
                getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

            addInstructions(
                moveResultIndex + 1,
                """
                    invoke-static { v$playerResponseModelRegister }, $helperMethod
                    move-result-object v$playerResponseModelRegister
                """
            )
        }
    }
}
