/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.privacy.ghostplay

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.request.hookMediaRequest
import app.morphe.patches.shared.misc.request.mediaRequestPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.loadvideo.loadVideoHookPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playercontrols.addLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.initializeLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.legacyPlayerControlsPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.playerresponse.Hook
import app.morphe.patches.youtube.video.playerresponse.addPlayerResponseMethodHook
import app.morphe.patches.youtube.video.playerresponse.playerResponseMethodHookPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/ghostplay/GhostPlayPatch;"

private const val EXTENSION_EXTERNAL_LINKS_CLASS =
    "Lapp/morphe/extension/youtube/patches/ghostplay/GhostExternalLinks;"

private const val LINK_ACTIVITY_CLASS_NAME =
    "app.morphe.extension.youtube.patches.ghostplay.GhostLinkActivity"

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/GhostPlayButton;"

/**
 * Returns at the start of the method if the extension blocks the stats of the video.
 *
 * @param videoIdField Field of this class with the video id of the stats, or null to use the current video.
 */
private fun MutableMethod.addStatsGuard(videoIdField: FieldReference? = null) {
    // v0 is free at the start of the method, as long as it is not a parameter.
    require(p0Register > 0) { "No free register in $this" }

    addInstructions(
        0,
        if (videoIdField == null) {
            "const/4 v0, 0x0"
        } else {
            """
                move-object/from16 v0, p0
                iget-object v0, v0, $videoIdField
            """
        } + """
            invoke-static { v0 }, $EXTENSION_CLASS->shouldBlockStats(Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :allow
            return-void
            :allow
            nop
        """
    )
}

@Suppress("unused")
val ghostPlayPatch = patch(
    name = "Ghost mode",
    description = "Adds a ghost mode to watch videos without affecting YouTube watch history or recommendations."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // Save-to-history requests are sent with the signed-in account.
        authHookPatch,
        buildRequestPatch,
        mediaRequestPatch,
        flyoutPatch,
        loadVideoHookPatch,
        videoInformationPatch,
        playerResponseMethodHookPatch,
        startVideoInformerPatch,
        navigationBarHookPatch,
        playerOverlayButtonsSettingsPatch,
        playerOverlayButtonsHookPatch,
        legacyPlayerControlsPatch,
        fixProtoLibraryPatch,
        elementProtoParserHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PRIVACY.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_ghost_play_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    PreferenceCategory(
                        key = "morphe_ghost_play_cat_general",
                        titleKey = "morphe_general_title",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_ghost_play_enabled", summary = true),
                            SwitchPreference("morphe_ghost_play_mode_active", summary = true),
                            SwitchPreference("morphe_ghost_play_persist_mode", summary = true)
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_ghost_play_cat_buttons",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_ghost_play_toolbar_button", summary = true),
                            SwitchPreference("morphe_ghost_play_flyout_button", summary = true),
                            ListPreference("morphe_ghost_play_player_button_action")
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_ghost_play_cat_rules",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = setOf(
                            NonInteractivePreference(
                                key = "morphe_ghost_play_manage_channels",
                                tag = "app.morphe.extension.youtube.settings.preference.GhostChannelsPreference"
                            ),
                            SwitchPreference("morphe_ghost_play_auto_shorts", summary = true),
                            SwitchPreference("morphe_ghost_play_auto_search", summary = true),
                            ListPreference("morphe_ghost_play_external_links")
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_ghost_play_cat_history",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = setOf(
                            NonInteractivePreference(
                                key = "morphe_ghost_play_view_history",
                                tag = "app.morphe.extension.youtube.settings.preference.GhostHistoryPreference"
                            ),
                            SwitchPreference("morphe_ghost_play_local_history", summary = true),
                            ListPreference(
                                key = "morphe_ghost_play_history_limit",
                                tag = "app.morphe.extension.youtube.settings.preference.GhostHistoryLimitPreference"
                            )
                        )
                    ),
                    PreferenceCategory(
                        key = "morphe_ghost_play_cat_advanced",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = setOf(
                            SwitchPreference("morphe_ghost_play_anonymize_requests", summary = true)
                        )
                    )
                )
            )
        )

        addPlayerOverlayPreferences(
            SwitchPreference("morphe_ghost_play_player_button", summary = true)
        )

        copyPlayerButtonIcons(
            "ghostplay",
            "morphe_ghost_play_button_off",
            "morphe_ghost_play_button_on",
            "morphe_ghost_play_button_save",
            "morphe_ghost_play_button_saved"
        )

        copyResources(
            "ghostplay",
            ResourceGroup(
                "drawable",
                "morphe_ghost_play_flyout.xml",
                "morphe_ghost_play_timer.xml",
                "morphe_ghost_play_power.xml",
                "morphe_ghost_play_channels.xml",
                "morphe_ghost_play_open_normally.xml",
                "morphe_ghost_play_save_history.xml",
                "morphe_ghost_play_saved.xml",
                "morphe_ghost_play_history.xml",
                "morphe_ghost_play_chevron.xml",
                "morphe_ghost_play_thumb_placeholder.xml"
            )
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // Video links of other apps: ask how to open them, or open them in Ghost mode.
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("application").first().appendChild("activity") {
                setAttribute("android:name", LINK_ACTIVITY_CLASS_NAME)
                setAttribute("android:exported", "false")
                setAttribute("android:excludeFromRecents", "true")
                // The other app stays visible behind the sheet.
                setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
                setAttribute("android:configChanges", "orientation|screenSize|screenLayout|smallestScreenSize")
            }
        }

        // Before the link is resolved, which already requests it, and before the app opens.
        UrlActivityResolveLinkFingerprint.method.apply {
            // v0 is free at the start of the method, as long as it is not a parameter.
            require(p0Register > 0) { "No free register in $this" }

            addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_EXTERNAL_LINKS_CLASS->onResolveLink(Landroid/app/Activity;)Z
                    move-result v0
                    if-nez v0, :resolve
                    return v0
                    :resolve
                    nop
                """
            )
        }

        UrlActivityStartActivityFingerprint.method.apply {
            require(p0Register > 0) { "No free register in $this" }

            addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_EXTERNAL_LINKS_CLASS->shouldBlockStart(Landroid/app/Activity;)Z
                    move-result v0
                    if-eqz v0, :start
                    return-void
                    :start
                    nop
                """
            )
        }

        // Runs after overrideRequestHeaders (both insert at firstBuilderIndex) so it strips
        // account-only protobuf context fields (client auth flag and Brand Account onBehalfOfUser)
        // only from requests whose account headers were removed.
        hookBuildRequest(
            "$EXTENSION_CLASS->overrideRequestBody",
            hookBody = true,
            first = true
        )

        // Before the other hooks, so they also use the headers without the account.
        hookBuildRequest(
            "$EXTENSION_CLASS->overrideRequestHeaders",
            hookHeader = true,
            includeBody = true,
            first = true
        )

        // Intercept native C++ NetFetch requests (Onesie / player / stats) to strip auth headers.
        hookMediaRequest(
            "$EXTENSION_CLASS->onMediaRequest",
            replacesRequest = true
        )

        // Capture incoming video loads (including Shorts & search opens) before stats clients start.
        addPlayerResponseMethodHook(
            Hook.VideoId("$EXTENSION_CLASS->onVideoResponse(Ljava/lang/String;Z)V")
        )
        hookVideoStarted("$EXTENSION_CLASS->onVideoStarted()V")

        // The watch page loaded without the account has a Save button that signs in.
        hookElement("$EXTENSION_CLASS->restoreSaveButton")

        // Block the playback, watchtime and delayplay pings and their log events.
        val videoStats2VideoIdField = VideoStats2DocIdFingerprint.instructionMatches[3].fieldReference
        VideoStats2SendPingFingerprint.method.addStatsGuard(videoStats2VideoIdField)
        VideoStats2LogEventFingerprint.method.addStatsGuard(videoStats2VideoIdField)

        // Block the WatchTimeSegment log events.
        VideoStats3FinishSegmentFingerprint.method.addStatsGuard(
            VideoStats3SegmentIdsFingerprint.instructionMatches[2].fieldReference
        )

        // Block the playback tracking pings.
        PtrackingSendFingerprint.method.addStatsGuard()

        // Player overlay button (modern + legacy).
        addPlayerBottomButton(EXTENSION_BUTTON)
        initializeLegacyBottomControl(EXTENSION_BUTTON)

        addLegacyBottomControl("ghostplay")
    }
}
