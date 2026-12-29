/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.xml.XmlElement
import app.morphe.patches.all.misc.clone.setOrGetFallbackPackageName
import app.morphe.patches.all.misc.crashlog.crashLogPatch
import app.morphe.patches.all.misc.fix.openurllinks.removeLinkVerification
import app.morphe.patches.all.misc.resources.addAppResources
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.all.misc.resources.localesYouTube
import app.morphe.patches.all.misc.resources.setAddResourceLocale
import app.morphe.patches.shared.BoldIconsFeatureFlagFingerprint
import app.morphe.patches.shared.GoogleApiActivityOnCreateFingerprint
import app.morphe.patches.shared.layout.branding.addLicensePatch
import app.morphe.patches.shared.misc.announcements.patchesUpdateNoticePatch
import app.morphe.patches.shared.misc.checks.experimentalAppNoticePatch
import app.morphe.patches.shared.misc.initialization.initializationPatch
import app.morphe.patches.shared.misc.settings.MORPHE_SETTINGS_INTENT
import app.morphe.patches.shared.misc.settings.SETTINGS_NAME_PREFERENCE_KEY
import app.morphe.patches.shared.misc.settings.autoExportPatch
import app.morphe.patches.shared.misc.settings.customSettingsNameInstructions
import app.morphe.patches.shared.misc.settings.morpheSettingsPreferences
import app.morphe.patches.shared.misc.settings.overrideThemeColors
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.IntentPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.fix.accessibility.fixCaptionsAccessibilityPatch
import app.morphe.patches.youtube.misc.fix.accessibility.fixShortsAccessibilityPatch
import app.morphe.patches.youtube.misc.fix.accessibility.fixTouchExplorationPatch
import app.morphe.patches.youtube.misc.fix.contentprovider.fixContentProviderPatch
import app.morphe.patches.youtube.misc.fix.darktheme.fixDarkThemeSwitchPatch
import app.morphe.patches.youtube.misc.fix.delayedping.fixDelayedPingCrashPatch
import app.morphe.patches.youtube.misc.fix.guidecache.fixGuideCachePatch
import app.morphe.patches.youtube.misc.fix.likebutton.fixLikeButtonPatch
import app.morphe.patches.youtube.misc.fix.location.fixLocationSettingPatch
import app.morphe.patches.youtube.misc.fix.mediasession.fixMediaSessionStopPatch
import app.morphe.patches.youtube.misc.fix.offlinestartup.fixOfflineStartupPatch
import app.morphe.patches.youtube.misc.fix.padding.fixPagePaddingPatch
import app.morphe.patches.youtube.misc.fix.pipchatbar.fixPipChatBarPatch
import app.morphe.patches.youtube.misc.fix.playbackspeed.fixPlaybackSpeedWhilePlayingPatch
import app.morphe.patches.youtube.misc.fix.preference.addPreferenceScreenHook
import app.morphe.patches.youtube.misc.fix.preference.fixPreferenceIconPatch
import app.morphe.patches.youtube.misc.fix.preference.preferenceScreenHookPatch
import app.morphe.patches.youtube.misc.fix.searchfocus.fixSearchFocusPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.util.MethodUtil

private const val BASE_ACTIVITY_HOOK_CLASS = "Lapp/morphe/extension/shared/settings/BaseActivityHook;"
private const val YOUTUBE_ACTIVITY_HOOK_CLASS = "Lapp/morphe/extension/youtube/settings/YouTubeActivityHook;"
private const val NATIVE_SNACKBAR_CLASS = "Lapp/morphe/extension/youtube/patches/NativeSnackbarPatch;"
private const val TITLED_PREFERENCE_CATEGORY_CLASS =
    "Lapp/morphe/extension/shared/settings/preference/TitledPreferenceCategory;"

private val preferences = mutableSetOf<BasePreference>()

private val settingsResourcePatch = patch {
    dependsOn(
        versionCheckPatch,
        settingsPatch(
            rootPreferences = listOf(
                // The Cairo layout shows the Morphe name as the category of the entry,
                // so in both layouts the entry itself is what the name key belongs to.
                IntentPreference(
                    key = SETTINGS_NAME_PREFERENCE_KEY,
                    titleKey = "morphe_settings_title",
                    summaryKey = null,
                    intent = newIntent(MORPHE_SETTINGS_INTENT)
                ) to "settings_fragment",

                object : PreferenceCategory(
                    titleKey = "morphe_settings_title",
                    layout = "@layout/preference_group_title",
                    // A screen of the app, which cannot use the classes of the Morphe screens.
                    tag = "PreferenceCategory",
                    preferences = setOf(
                        IntentPreference(
                            key = SETTINGS_NAME_PREFERENCE_KEY,
                            // The app inflates this entry itself, so only its own strings are translated here.
                            titleKey = "settings",
                            summaryKey = null,
                            icon = "@drawable/morphe_settings_icon_dynamic",
                            layout = "@layout/preference_with_icon",
                            intent = newIntent(MORPHE_SETTINGS_INTENT)
                        )
                    )
                ) {
                    // 21.45+ shows the titles of its sections in its own font with its own section class.
                    // The app version is only known once the patches execute, before this is serialized.
                    override fun serialize(parent: XmlElement, index: Int) = super.serialize(parent, index).apply {
                        if (is_21_45_or_greater) tag = SETTINGS_SECTION_HEADER_CATEGORY_CLASS
                    }
                } to "settings_fragment_cairo"
            ),
            preferences = preferences,
            legacyScreenKeys = PreferenceScreen.legacyScreenKeys
        )
    )

    execute {
        // Use same colors as stock YouTube.
        overrideThemeColors("@color/yt_white1", "@color/yt_black3")

        copyResources(
            "settings",
            ResourceGroup("drawable",
                "morphe_settings_icon_dynamic.xml",
                "morphe_settings_icon_light.xml",
                "morphe_settings_icon_bold_light.xml",
                "morphe_settings_icon_dark.xml",
                "morphe_settings_icon_bold_dark.xml",
                // Icon of the playback speed channel whitelist button, not of a screen.
                "morphe_settings_screen_video.xml",
                "morphe_settings_screen_video_bold.xml",
                *PreferenceScreen.screenIconFiles
            )
        )

        // Remove horizontal divider from the settings Preferences
        // To better match the appearance of the stock YouTube settings.
        resourceXml("res/values/styles.xml").use { styles ->
            arrayOf(
                "Theme.YouTube.Settings",
                "Theme.YouTube.Settings.Dark",
            ).forEach { value ->
                styles.resource(value).appendChild("item") {
                    setAttribute("name", "android:listDivider")
                    text = "@null"
                }
            }
        }

        // Modify the manifest to enhance LicenseActivity behavior
        resourceXml("AndroidManifest.xml").use { manifest ->
            val apiActivity = manifest.elementByAttribute(
                "android:name",
                "com.google.android.gms.common.api.GoogleApiActivity",
            )

            // Prevents the activity from being recreated on configuration changes
            // (e.g., screen rotation), preserving its current state and fragment.
            apiActivity.setAttribute("android:configChanges", "orientation|screenSize|keyboardHidden")

            // Use same theme as other activities. The exiting theme causes the Morphe
            // settings to fade in and not use a transition animation. A custom theme
            // could be used to not show any transition to match the original YT settings
            // submenu behavior.
            apiActivity.setAttribute("android:theme", "@style/Theme.AppCompat.DayNight.NoActionBar")

            // Add a data intent filter with MIME type "text/plain".
            // Some devices crash if undeclared data is passed to an intent,
            // and this change appears to fix the issue.
            apiActivity.appendChild("intent-filter") {
                appendChild("data") { setAttribute("android:mimeType", "text/plain") }
            }
        }
    }
}

val settingsPatch = patch(
    description = "Adds settings for Morphe to YouTube."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsResourcePatch,
        commandRouterHookPatch,
        addResourcesPatch,
        versionCheckPatch,
        // Currently there is no easy way to make patches mandatory,
        // so for now these are all dependents of this patch.
        fixCaptionsAccessibilityPatch,
        fixShortsAccessibilityPatch,
        fixTouchExplorationPatch,
        fixPlaybackSpeedWhilePlayingPatch,
        fixPreferenceIconPatch,
        preferenceScreenHookPatch,
        fixLikeButtonPatch,
        fixContentProviderPatch,
        fixDelayedPingCrashPatch,
        fixLocationSettingPatch,
        fixSearchFocusPatch,
        fixGuideCachePatch,
        fixPipChatBarPatch,
        fixPagePaddingPatch,
        fixMediaSessionStopPatch,
        fixOfflineStartupPatch,
        fixDarkThemeSwitchPatch,
        addLicensePatch,
        removeLinkVerification,
        crashLogPatch(
            mainActivityFingerprint = YouTubeActivityOnCreateFingerprint
        ),
        experimentalAppNoticePatch(
            mainActivityFingerprint = YouTubeActivityOnCreateFingerprint,
            recommendedAppVersion = COMPATIBILITY_YOUTUBE.targets.first { !it.isExperimental }.version!!
        ),
        patchesUpdateNoticePatch(
            mainActivityFingerprint = YouTubeActivityOnCreateFingerprint,
            changelogScope = "YouTube"
        ),
        autoExportPatch(YouTubeActivityOnCreateFingerprint),
        initializationPatch(
            extensionPatch = sharedExtensionPatch
        )
    )

    execute {
        setAddResourceLocale(localesYouTube)
        addAppResources("shared-youtube")
        addAppResources("youtube")

        if (!is_21_30_or_greater) {
            PreferenceScreen.NAVIGATION.addPreferences(
                SwitchPreference("morphe_restore_old_settings_menus")
            )
        }

        PreferenceScreen.MORPHE_SETTINGS.addPreferences(
            SwitchPreference("morphe_settings_search_bar", summary = true),
            SwitchPreference("morphe_settings_search_history"),
            SwitchPreference("morphe_show_menu_icons"),
            SwitchPreference("morphe_native_snackbar", summary = true),
            *morpheSettingsPreferences()
        )

        PreferenceScreen.addAboutPreference(PreferenceScreen.MISCELLANEOUS)

        // Update shared dark mode status based on YT theme.
        // This is needed because YT allows forcing light/dark mode
        // which then differs from the system dark mode status.
        SetThemeFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { v$register }, ${YOUTUBE_ACTIVITY_HOOK_CLASS}->updateLightDarkModeStatus(Ljava/lang/Enum;)V",
                )
            }
        }

        // Add setting to force Cairo settings fragment on/off.
        if (!is_21_30_or_greater) CairoFragmentConfigFingerprint.matchAll().forEach { match ->
            // 21.30+ inlines the flag lookup and must patch ~15 places.
            match.method.insertLiteralOverride(
                match.instructionMatches.first().index,
                "$YOUTUBE_ACTIVITY_HOOK_CLASS->useCairoSettingsFragment(Z)Z"
            )
        }

        // Bold icon resources are found starting in 20.23, but many YT icons are not bold.
        // 20.31 is the first version that seems to have all the bold icons.
        if (is_20_31_or_greater) {
            BoldIconsFeatureFlagFingerprint.matchAll().forEach {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$YOUTUBE_ACTIVITY_HOOK_CLASS->useBoldIcons(Z)Z"
                )
            }
        }

        // Show a line above the titled categories of the Morphe settings, like the YouTube settings.
        Fingerprint(
            definingClass = TITLED_PREFERENCE_CATEGORY_CLASS,
            name = "showDividers"
        ).method.returnEarly(true)

        // Show the section and toolbar titles of the Morphe settings in the style of the app section titles.
        if (is_21_45_or_greater) {
            SettingsSectionHeaderCategoryBindFingerprint.let {
                val headerClass = it.classDef.type
                val fontField = it.instructionMatches[1].fieldReference
                val styleField = it.instructionMatches[2].fieldReference
                val setFontMethod = it.instructionMatches[3].methodReference

                // A new section of the app chooses the style as for the sections of the app settings.
                it.classDef.addMethod(
                    name = "patch_getTitleStyle",
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                    returnType = "Landroid/widget/TextView;",
                    parameters = listOf("Landroid/content/Context;"),
                    smali = """
                        new-instance v0, $headerClass
                        invoke-direct { v0, p0 }, $headerClass-><init>(Landroid/content/Context;)V
                        iget-object v0, v0, $fontField
                        if-eqz v0, :no_font
                        new-instance v1, $YOUTUBE_TEXT_VIEW_CLASS
                        invoke-direct { v1, p0 }, $YOUTUBE_TEXT_VIEW_CLASS-><init>(Landroid/content/Context;)V
                        sget-object v2, $styleField
                        invoke-virtual { v0, v2, p0, v1 }, $setFontMethod
                        return-object v1
                        :no_font
                        const/4 v0, 0x0
                        return-object v0
                    """
                )

                Fingerprint(
                    definingClass = TITLED_PREFERENCE_CATEGORY_CLASS,
                    name = "getAppTitleStyle"
                ).method.addInstructions(
                    0,
                    """
                        invoke-static { p0 }, $headerClass->patch_getTitleStyle(Landroid/content/Context;)Landroid/widget/TextView;
                        move-result-object p0
                        return-object p0
                    """
                )
            }
        }

        addPreferenceScreenHook(2) { screenRegister, (preferenceRegister, nameRegister) ->
            customSettingsNameInstructions(
                getPreferenceScreen = "",
                screenRegister = screenRegister,
                preferenceRegister = preferenceRegister,
                nameRegister = nameRegister
            )
        }

        // Show the extension messages in the YouTube snackbar instead of a toast,
        // by running the command a server response shows a snackbar with.
        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { }, $NATIVE_SNACKBAR_CLASS->initialize()V"
        )

        // Show the snackbars right above the navigation bar and the miniplayer.
        BottomUiContainerOnLayoutFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0 }, $NATIVE_SNACKBAR_CLASS->removeExtraBottomRoom(Landroid/widget/FrameLayout;)V"
            )
        }

        // Do not leave the snackbars at the height of the closed keyboard.
        BottomUiContainerMarginFingerprint.let {
            it.method.apply {
                // The container was checked for null before its layout params are used.
                val getLayoutParamsMatch = it.instructionMatches[1]
                val containerRegister = getLayoutParamsMatch.getInstruction<FiveRegisterInstruction>().registerC

                addInstructions(
                    getLayoutParamsMatch.index,
                    """
                        invoke-static { v$containerRegister, p1 }, $NATIVE_SNACKBAR_CLASS->getBottomMargin(Landroid/widget/FrameLayout;I)I
                        move-result p1
                    """
                )
            }
        }

        modifyActivityForSettingsInjection(
            GoogleApiActivityOnCreateFingerprint,
            YOUTUBE_ACTIVITY_HOOK_CLASS,
            false
        )
    }

    finalize {
        PreferenceScreen.close()
    }
}

/**
 * Modifies the activity to show Morphe settings instead of its original purpose.
 */
internal fun modifyActivityForSettingsInjection(
    activityOnCreateFingerprint: Fingerprint,
    extensionClassType: String,
    isYouTubeMusic: Boolean
) {
    val activityOnCreateClass = activityOnCreateFingerprint.classDef
    val activityOnCreateMethod = activityOnCreateFingerprint.method

    // Modify Activity and remove all existing layout code.
    // Must modify an existing activity and cannot add a new activity to the manifest,
    // as that fails for root installations.
    activityOnCreateMethod.addInstructions(
        0,
        """
            invoke-super { p0, p1 }, ${activityOnCreateClass.superclass}->onCreate(Landroid/os/Bundle;)V
            invoke-static { p0 }, $extensionClassType->initialize(Landroid/app/Activity;)V
            return-void
        """
    )

    // Remove other methods as they will break as the onCreate method is modified above.
    activityOnCreateClass.apply {
        methods.removeIf { it != activityOnCreateMethod && !MethodUtil.isConstructor(it) }
    }

    // Override base context to allow using Morphe specific settings.
    activityOnCreateClass.addMethod(
        name = "attachBaseContext",
        accessFlags = listOf(AccessFlags.PROTECTED),
        parameters = listOf("Landroid/content/Context;"),
        smali = """
            invoke-static { p1 }, $BASE_ACTIVITY_HOOK_CLASS->getAttachBaseContext(Landroid/content/Context;)Landroid/content/Context;
            move-result-object p1
            invoke-super { p0, p1 }, ${activityOnCreateClass.superclass}->attachBaseContext(Landroid/content/Context;)V
            return-void
        """
    )

    // Override finish() to intercept back gesture, and to show the restart dialog if needed.
    // Slightly different hooks are needed, otherwise the back button can behave wrong.
    val extensionMethodName = if (isYouTubeMusic) "handleFinish" else "handleBackPress"
    val invokeFinishOpcode = if (isYouTubeMusic) "invoke-super" else "invoke-virtual"

    activityOnCreateClass.addMethod(
        name = if (isYouTubeMusic) "finish" else "onBackPressed",
        smali = """
            invoke-static { p0 }, $extensionClassType->$extensionMethodName(Landroid/app/Activity;)Z
            move-result v0
            if-nez v0, :handled
            $invokeFinishOpcode { p0 }, Landroid/app/Activity;->finish()V
            :handled
            return-void
        """
    )
}

/**
 * Creates an intent to open Morphe settings.
 */
fun newIntent(settingsName: String) = IntentPreference.Intent(
    data = settingsName,
    targetClass = "com.google.android.gms.common.api.GoogleApiActivity"
) {
    // The package name change has to be reflected in the intent.
    setOrGetFallbackPackageName("com.google.android.youtube")
}

object PreferenceScreen : BasePreferenceScreen(
    rootScreenLayout = "@layout/preference_with_icon",
    groupLayout = "@layout/preference_group_title",
    // The bold app icons are found starting in 20.31, the first version that shows bold icons.
    hasAppBoldIcons = { is_20_31_or_greater }
) {
    // Groups and the screens of a group are shown in the order they are declared.
    // If no preferences are added to a screen, the screen will not be added to the settings.
    private val CONTENT = Group("morphe_settings_group_content")
    private val PLAYBACK = Group("morphe_settings_group_playback")
    private val INTEGRATIONS = Group("morphe_settings_group_integrations")
    private val APP = Group("morphe_settings_group_app")
    val MISCELLANEOUS = Group("morphe_settings_group_miscellaneous", titleKey = "morphe_misc_screen_title")

    val ADS = rootScreen(
        key = "morphe_ads_screen",
        icon = "ads",
        group = CONTENT,
        legacyKey = "morphe_settings_screen_01_ads"
    )
    val FEED = rootScreen(
        key = "morphe_feed_screen",
        icon = "feed",
        appIconBold = "@drawable/yt_outline_experimental_play_square_stack_vd_theme_24",
        group = CONTENT,
        legacyKey = "morphe_settings_screen_03_feed"
    )
    val SHORTS = rootScreen(
        key = "morphe_shorts_screen",
        icon = "shorts",
        appIconBold = "@drawable/yt_outline_experimental_shorts_vd_theme_24",
        titleKey = "morphe_shorts_title",
        group = CONTENT,
        legacyKey = "morphe_settings_screen_09_shorts"
    )
    val COMMENTS = rootScreen(
        key = "morphe_comments_screen",
        appIcon = "@drawable/yt_outline_message_bubble_left_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_text_bubble_vd_theme_24",
        group = CONTENT
    )
    val DOWNLOADS = rootScreen(
        key = "morphe_external_downloader_screen",
        appIcon = "@drawable/yt_outline_download_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_download_vd_theme_24",
        sorting = Sorting.UNSORTED,
        group = CONTENT
    )
    val PLAYER = rootScreen(
        key = "morphe_player_screen",
        appIcon = "@drawable/yt_outline_play_arrow_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_play_vd_theme_24",
        group = PLAYBACK,
        legacyKey = "morphe_settings_screen_06_player"
    )
    val VIDEO = rootScreen(
        key = "morphe_video_screen",
        appIcon = "@drawable/yt_outline_hd_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_hd_vd_theme_24",
        sorting = Sorting.UNSORTED,
        group = PLAYBACK,
        legacyKey = "morphe_settings_screen_12_video"
    )
    val GESTURES = rootScreen(
        key = "morphe_gestures_screen",
        icon = "gestures",
        group = PLAYBACK
    )
    val CAPTIONS = rootScreen(
        key = "morphe_captions_screen",
        appIcon = "@drawable/yt_outline_closed_caption_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_closed_captions_vd_theme_24",
        sorting = Sorting.UNSORTED,
        group = PLAYBACK
    )
    val SPONSORBLOCK = rootScreen(
        key = "morphe_sponsorblock_screen",
        icon = "sponsorblock",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_settings_screen_10_sponsorblock"
    )
    val DEARROW = rootScreen(
        key = "morphe_dearrow_screen",
        icon = "dearrow",
        titleKey = "morphe_dearrow_vote_title",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_settings_screen_02_dearrow"
    )
    val RETURN_YOUTUBE_DISLIKE = rootScreen(
        key = "morphe_return_youtube_dislike_screen",
        icon = "return_youtube_dislike",
        appIconBold = "@drawable/yt_outline_experimental_thumb_down_vd_theme_24",
        titleKey = "morphe_ryd_screen_title",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS,
        legacyKey = "morphe_settings_screen_07_return_youtube_dislike"
    )
    val DISCORD_RPC = rootScreen(
        key = "morphe_discord_rpc_screen",
        icon = "discord_rpc",
        sorting = Sorting.UNSORTED,
        group = INTEGRATIONS
    )
    val GENERAL = rootScreen(
        key = "morphe_general_screen",
        appIcon = "@drawable/yt_outline_gear_vd_theme_24",
        appIconBold = "@drawable/yt_outline_experimental_gear_vd_theme_24",
        titleKey = "morphe_general_title",
        group = APP,
        legacyKey = "morphe_settings_screen_04_general"
    )
    val APPEARANCE = rootScreen(
        key = "morphe_appearance_screen",
        icon = "appearance",
        titleKey = "morphe_appearance_title",
        group = APP
    )
    val NAVIGATION = rootScreen(
        key = "morphe_navigation_screen",
        icon = "navigation",
        group = APP
    )
    val PRIVACY = rootScreen(
        key = "morphe_privacy_screen",
        icon = "privacy",
        group = APP
    )
    val MORPHE_SETTINGS = rootScreen(
        key = "morphe_morphe_settings_screen",
        icon = "morphe",
        group = MISCELLANEOUS
    )
    val MISC = rootScreen(
        key = "morphe_advanced_screen",
        icon = "advanced",
        titleKey = "morphe_captions_advanced_title",
        group = MISCELLANEOUS,
        legacyKey = "morphe_settings_screen_05_misc"
    )

    val SEEKBAR = Screen(
        key = "morphe_seekbar_screen",
        titleKey = "morphe_settings_screen_07_seekbar_title",
        parent = PLAYER,
        legacyKey = "morphe_settings_screen_08_seekbar"
    )
    val SHORTS_PLAYER = Screen(
        key = "morphe_shorts_player_screen",
        sorting = Sorting.UNSORTED,
        parent = SHORTS
    )
    val SWIPE_CONTROLS = Screen(
        key = "morphe_swipe_controls_screen",
        titleKey = "morphe_settings_screen_08_swipe_controls_title",
        sorting = Sorting.UNSORTED,
        parent = GESTURES,
        legacyKey = "morphe_settings_screen_11_swipe_controls"
    )
    val TRANSLATION = Screen(
        key = "morphe_translation_screen",
        titleKey = "morphe_niconico_comments_translation_title",
        sorting = Sorting.UNSORTED,
        parent = GENERAL
    )
    val GLASS = Screen(
        key = "morphe_glass_screen",
        titleKey = "morphe_glass_category_title",
        sorting = Sorting.UNSORTED,
        parent = APPEARANCE
    )
    val GLASS_PLACES = GLASS.Category(
        key = "morphe_glass_places_category",
        categorySorting = Sorting.UNSORTED
    )
    val GLASS_NAVIGATION_BAR = Screen(
        key = "morphe_glass_navigation_bar_screen",
        titleKey = "morphe_navigation_bar_screen_title",
        summaryKey = null,
        sorting = Sorting.UNSORTED,
        parentCategory = GLASS_PLACES
    )
    val GLASS_TOP_BAR = Screen(
        key = "morphe_glass_top_bar_screen",
        summaryKey = null,
        sorting = Sorting.UNSORTED,
        parentCategory = GLASS_PLACES
    )
    val GLASS_MENUS = Screen(
        key = "morphe_glass_menus_screen",
        summaryKey = null,
        sorting = Sorting.UNSORTED,
        parentCategory = GLASS_PLACES
    )
    val GLASS_PLAYER_CONTROLS = Screen(
        key = "morphe_glass_player_controls_screen",
        summaryKey = null,
        sorting = Sorting.UNSORTED,
        parentCategory = GLASS_PLACES
    )

    val VIDEO_QUALITY = VIDEO.Category(
        key = "morphe_video_quality_category",
        categorySorting = Sorting.UNSORTED
    )
    val VIDEO_SPEED = VIDEO.Category(
        key = "morphe_video_speed_category",
        categorySorting = Sorting.UNSORTED
    )
    val VIDEO_AUDIO = VIDEO.Category(
        key = "morphe_video_audio_category",
        categorySorting = Sorting.BY_TITLE
    )
    val VIDEO_PICTURE = VIDEO.Category(
        key = "morphe_video_picture_category",
        categorySorting = Sorting.BY_TITLE
    )
    val VIDEO_PLAYBACK = VIDEO.Category(
        key = "morphe_video_playback_category",
        titleKey = "morphe_settings_group_playback_title",
        categorySorting = Sorting.BY_TITLE
    )

    val PLAYER_FULLSCREEN = PLAYER.Category(key = "morphe_player_fullscreen_category")
    val PLAYER_AUTOPLAY = PLAYER.Category(key = "morphe_player_autoplay_category")
    val PLAYER_BACKGROUND = PLAYER.Category(key = "morphe_player_background_category")
    val PLAYER_END_SCREEN = PLAYER.Category(key = "morphe_player_end_screen_category")
    val PLAYER_COMPONENTS = PLAYER.Category(key = "morphe_player_components_category")
    val PLAYER_PANELS = PLAYER.Category(key = "morphe_player_panels_category")

    val GENERAL_PLAYLISTS = GENERAL.Category(
        key = "morphe_general_playlists_category",
        titleKey = "morphe_feed_playlists_category_title"
    )
    val GENERAL_POPUPS = GENERAL.Category(key = "morphe_general_popups_category")

    val COMMENTS_SECTION = COMMENTS.Category(key = "morphe_comments_section_category")
    val COMMENTS_BUTTONS = COMMENTS.Category(
        key = "morphe_comments_buttons_category",
        titleKey = "morphe_buttons_category_title"
    )

    val SHORTS_AUTOPLAY = SHORTS.Category(key = "morphe_shorts_autoplay_category")
    val SHORTS_MENU = SHORTS.Category(key = "morphe_shorts_menu_category")

    val SHORTS_PLAYER_BUTTONS = SHORTS_PLAYER.Category(
        key = "morphe_shorts_player_buttons_category",
        titleKey = "morphe_buttons_category_title"
    )
    val SHORTS_PLAYER_SUGGESTED_ACTIONS = SHORTS_PLAYER.Category(key = "morphe_shorts_player_suggested_actions_category")
    val SHORTS_PLAYER_VIDEO_DETAILS = SHORTS_PLAYER.Category(key = "morphe_shorts_player_video_details_category")
    val SHORTS_PLAYER_OVERLAY = SHORTS_PLAYER.Category(
        key = "morphe_shorts_player_overlay_category",
        titleKey = "morphe_swipe_overlay_category_title"
    )

    val FEED_SHELVES = FEED.Category(key = "morphe_feed_shelves_category")
    val FEED_CHANNELS = FEED.Category(key = "morphe_feed_channels_category")
    val FEED_BANNERS = FEED.Category(key = "morphe_feed_banners_category")
    val FEED_THUMBNAILS = FEED.Category(key = "morphe_feed_thumbnails_category")
    val FEED_VIDEO_MENU = FEED.Category(key = "morphe_feed_video_menu_category")
    val FEED_POSTS = FEED.Category(key = "morphe_feed_posts_category")
    val FEED_PLAYLISTS = FEED.Category(key = "morphe_feed_playlists_category")

    override fun commit(preference: BasePreference) {
        preferences += preference
    }
}
