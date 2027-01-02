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

import app.morphe.extension.reddit.patches.AutoTranslatePatch;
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
import app.morphe.extension.reddit.patches.ShowHiddenProfileActivityPatch;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.assistant.RedditSettingsAssistantHost;
import app.morphe.extension.reddit.settings.preference.FeatureFlagsManagerPreference;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.preference.SeekBarSettingPreference;
import app.morphe.extension.reddit.settings.preference.StringSettingPreference;
import app.morphe.extension.reddit.settings.preference.TranslationLanguagePreference;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.patches.SettingsAssistantPatch;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.autoexport.AutoExportPreference;
import app.morphe.extension.shared.settings.preference.ClearNewSettingsIndicatorPreference;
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
        addSection(context, "morphe_misc_section_translation_title",
                group -> addTranslationPreferences(context, group));
        addSection(context, "morphe_misc_section_inbox_chat_title", this::addInboxAndChatPreferences);
        addSection(context, "morphe_misc_section_links_title", this::addLinksPreferences);
        addSection(context, "morphe_misc_section_sharing_title",
                group -> addSharingPreferences(context, group));
        addSection(context, "morphe_misc_section_privacy_title",
                group -> addPrivacyPreferences(context, group));
        addSection(context, "morphe_debug_screen_title",
                group -> addDebuggingPreferences(context, group));
    }

    private void addMorphePreferences(Context context, PreferenceGroup group) {
        addSwitches(group, SharedSettings.SETTINGS_SEARCH_BAR);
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
        addList(group, SharedSettings.PATCHES_UPDATE_NOTICE);
    }

    private void addTranslationPreferences(Context context, PreferenceGroup group) {
        if (AutoTranslatePatch.isPatchIncluded()) {
            addSwitches(group, Settings.AUTO_TRANSLATE_POSTS, Settings.AUTO_TRANSLATE_COMMENTS);
            addIndentedPreference(group, new TranslationLanguagePreference(context));
        }
    }

    private void addInboxAndChatPreferences(PreferenceGroup group) {
        if (DisableNotificationSwipeDeletePatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_NOTIFICATION_SWIPE_DELETE);
        }

        if (ChatBubblesPatch.isPatchIncluded()) {
            addSwitches(group, Settings.CHAT_BUBBLES);
        }
    }

    private void addLinksPreferences(PreferenceGroup group) {
        if (OpenLinksDirectlyPatch.isPatchIncluded()) {
            addSwitches(group, Settings.OPEN_LINKS_DIRECTLY);
        }

        if (OpenLinksExternallyPatch.isPatchIncluded()) {
            addSwitches(group, Settings.OPEN_LINKS_EXTERNALLY);
        }
    }

    private void addSharingPreferences(Context context, PreferenceGroup group) {
        if (OpenSystemShareSheetPatch.isPatchIncluded()) {
            addSwitches(group, SharedSettings.OPEN_SYSTEM_SHARE_SHEET);
        }

        if (SanitizeSharingLinksPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SANITIZE_SHARING_LINKS);
            addList(group, Settings.SHARE_LINK_DOMAIN);
            group.addPreference(new StringSettingPreference(
                    context,
                    Settings.SHARE_LINK_CUSTOM_DOMAIN
            ));
        }

        if (SharePostContentPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SHARE_POST_CONTENT);
        }
    }

    private void addPrivacyPreferences(Context context, PreferenceGroup group) {
        if (PrivateBrowsingModePatch.isPatchIncluded()) {
            addList(group, Settings.PRIVATE_BROWSING_MODE);
        }

        if (SearchHiddenProfilesPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SEARCH_HIDDEN_PROFILES);
        }

        if (ShowHiddenProfileActivityPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SHOW_HIDDEN_PROFILE_ACTIVITY, Settings.SHOW_HIDDEN_PROFILE_NOTICE);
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
        addList(group, BaseSettings.DEBUG_LEVEL);

        if (EnableDebuggingPatch.isPatchIncluded()) {
            Preference exportLogs = new ExportLogToClipboardPreference(context);
            exportLogs.setTitle(str("morphe_debug_export_logs_title"));
            exportLogs.setSummary(str("morphe_debug_export_logs_summary"));
            group.addPreference(exportLogs);

            group.addPreference(new FeatureFlagsManagerPreference(context));
        }
    }
}
