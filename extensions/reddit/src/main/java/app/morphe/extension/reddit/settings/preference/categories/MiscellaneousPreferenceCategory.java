/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.ChatBubblesPatch;
import app.morphe.extension.reddit.patches.DisableNotificationSwipeDeletePatch;
import app.morphe.extension.reddit.patches.EnableDebuggingPatch;
import app.morphe.extension.reddit.patches.OpenLinksDirectlyPatch;
import app.morphe.extension.reddit.patches.OpenLinksExternallyPatch;
import app.morphe.extension.reddit.patches.OpenSystemShareSheetPatch;
import app.morphe.extension.reddit.patches.PrivateBrowsingModePatch;
import app.morphe.extension.reddit.patches.SanitizeSharingLinksPatch;
import app.morphe.extension.reddit.patches.SearchHiddenProfilesPatch;
import app.morphe.extension.reddit.patches.SharePostContentPatch;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.assistant.RedditSettingsAssistantHost;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.FeatureFlagsManagerPreference;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.preference.SeekBarSettingPreference;
import app.morphe.extension.reddit.settings.preference.StringSettingPreference;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.patches.SettingsAssistantPatch;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.autoexport.AutoExportPreference;
import app.morphe.extension.shared.settings.preference.ClearNewSettingsIndicatorPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.ExportLogToClipboardPreference;
import app.morphe.extension.shared.settings.preference.ImportExportPreference;
import app.morphe.extension.shared.settings.preference.SettingsNamePreference;
import app.morphe.extension.shared.settings.preference.SortedListPreference;
import app.morphe.extension.shared.settings.preference.URLLinkPreference;

@SuppressWarnings("deprecation")
public class MiscellaneousPreferenceCategory extends ConditionalPreferenceCategory {
    public MiscellaneousPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_miscellaneous_screen",
                "morphe_misc_screen_title", "morphe_misc_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return true;
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_misc_section_morphe_title",
                group -> addMorphePreferences(context, group));
        addSection(context, "morphe_misc_section_inbox_chat_title",
                group -> addInboxAndChatPreferences(context, group));
        addSection(context, "morphe_misc_section_links_title",
                group -> addLinksPreferences(context, group));
        addSection(context, "morphe_misc_section_sharing_title",
                group -> addSharingPreferences(context, group));
        addSection(context, "morphe_misc_section_privacy_title",
                group -> addPrivacyPreferences(context, group));
        addSection(context, "morphe_debug_screen_title",
                group -> addDebuggingPreferences(context, group));
    }

    private void addMorphePreferences(Context context, PreferenceGroup group) {
        group.addPreference(new BooleanSettingPreference(context, SharedSettings.SETTINGS_SEARCH_BAR));
        group.addPreference(new SettingsNamePreference(context, SharedSettings.SETTINGS_NAME));
        group.addPreference(new SeekBarSettingPreference(context, SharedSettings.SETTINGS_NEW_INDICATOR_DAYS));
        Preference clearNewIndicator = new ClearNewSettingsIndicatorPreference(context);
        clearNewIndicator.setTitle(str("morphe_settings_new_indicator_clear_title"));
        clearNewIndicator.setSummary(str("morphe_settings_new_indicator_clear_summary"));
        group.addPreference(clearNewIndicator);

        if (RedditSettingsStyle.isModernStyle() && SettingsAssistantPatch.isPatchIncluded()) {
            group.addPreference(RedditSettingsAssistantHost.createTypePreference(context));
        }

        ImportExportPreference importPref = new ImportExportPreference(context);
        importPref.setTitle(str("morphe_pref_import_export_title"));
        importPref.setSummary(str("morphe_pref_import_export_summary"));
        group.addPreference(importPref);

        AutoExportPreference autoExport = new AutoExportPreference(context);
        autoExport.setTitle(str("morphe_auto_export_title"));
        group.addPreference(autoExport);

        group.addPreference(new SortedListPreference(context, BaseSettings.MORPHE_LANGUAGE));
        group.addPreference(new CustomDialogListPreference(context, SharedSettings.PATCHES_UPDATE_NOTICE));
    }

    private void addInboxAndChatPreferences(Context context, PreferenceGroup group) {
        if (DisableNotificationSwipeDeletePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_NOTIFICATION_SWIPE_DELETE
            ));
        }

        if (ChatBubblesPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.CHAT_BUBBLES
            ));
        }
    }

    private void addLinksPreferences(Context context, PreferenceGroup group) {
        if (OpenLinksDirectlyPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.OPEN_LINKS_DIRECTLY
            ));
        }

        if (OpenLinksExternallyPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.OPEN_LINKS_EXTERNALLY
            ));
        }
    }

    private void addSharingPreferences(Context context, PreferenceGroup group) {
        if (OpenSystemShareSheetPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    SharedSettings.OPEN_SYSTEM_SHARE_SHEET
            ));
        }

        if (SanitizeSharingLinksPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SANITIZE_SHARING_LINKS
            ));
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.SHARE_LINK_DOMAIN
            ));
            group.addPreference(new StringSettingPreference(
                    context,
                    Settings.SHARE_LINK_CUSTOM_DOMAIN
            ));
        }

        if (SharePostContentPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SHARE_POST_CONTENT
            ));
        }
    }

    private void addPrivacyPreferences(Context context, PreferenceGroup group) {
        if (PrivateBrowsingModePatch.isPatchIncluded()) {
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.PRIVATE_BROWSING_MODE
            ));
        }

        if (SearchHiddenProfilesPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SEARCH_HIDDEN_PROFILES
            ));
        }

        // Include original privacy policy link that was changed to open Morphe settings.
        if (RedditActivityHook.isPrivacyPolicyReplaced()) {
            URLLinkPreference preference = new URLLinkPreference(context);
            preference.setTitle(str("reddit_privacy_policy"));
            preference.externalURL = ResourceUtils.getString("privacy_policy_uri");
            group.addPreference(preference);
        }
    }

    private void addDebuggingPreferences(Context context, PreferenceGroup group) {
        group.addPreference(new CustomDialogListPreference(context, BaseSettings.DEBUG_LEVEL));

        if (EnableDebuggingPatch.isPatchIncluded()) {
            Preference exportLogs = new ExportLogToClipboardPreference(context);
            exportLogs.setTitle(str("morphe_debug_export_logs_title"));
            exportLogs.setSummary(str("morphe_debug_export_logs_summary"));
            group.addPreference(exportLogs);

            group.addPreference(new FeatureFlagsManagerPreference(context));
        }
    }
}
