/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5632
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.EnableDebuggingPatch;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.preference.FeatureFlagsManagerPreference;
import app.morphe.extension.reddit.settings.preference.SeekBarSettingPreference;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.ClearNewSettingsIndicatorPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.ExportLogToClipboardPreference;
import app.morphe.extension.shared.settings.preference.ImportExportPreference;
import app.morphe.extension.shared.settings.preference.SortedListPreference;
import app.morphe.extension.shared.settings.preference.URLLinkPreference;
import app.morphe.extension.shared.settings.preference.about.MorpheAboutPreference;

@SuppressWarnings("deprecation")
public class AboutPreferenceCategory extends ConditionalPreferenceCategory {
    public AboutPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_about_and_backup_screen",
                "morphe_about_and_backup_screen_title", "morphe_about_and_backup_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return true;
    }

    @Override
    public void addPreferences(Context context) {
        MorpheAboutPreference.showVancedAsPastContributor(false);
        Preference about = new MorpheAboutPreference(context);
        about.setTitle(str("morphe_about_screen_title"));
        about.setSummary(str("morphe_about_summary"));
        addPreference(about);

        addPreference(new SeekBarSettingPreference(context, SharedSettings.SETTINGS_NEW_INDICATOR_DAYS));
        Preference clearNewIndicator = new ClearNewSettingsIndicatorPreference(context);
        clearNewIndicator.setTitle(str("morphe_settings_new_indicator_clear_title"));
        clearNewIndicator.setSummary(str("morphe_settings_new_indicator_clear_summary"));
        addPreference(clearNewIndicator);

        ImportExportPreference importPref = new ImportExportPreference(context);
        importPref.setTitle(str("morphe_pref_import_export_title"));
        importPref.setSummary(str("morphe_pref_import_export_summary"));
        addPreference(importPref);

        addPreference(new SortedListPreference(context, BaseSettings.MORPHE_LANGUAGE));
        addPreference(new CustomDialogListPreference(context, SharedSettings.PATCHES_UPDATE_NOTICE));

        addPreference(new CustomDialogListPreference(context, BaseSettings.DEBUG_LEVEL));
        if (EnableDebuggingPatch.isPatchIncluded()) {
            Preference exportLogs = new ExportLogToClipboardPreference(context);
            exportLogs.setTitle(str("morphe_debug_export_logs_title"));
            exportLogs.setSummary(str("morphe_debug_export_logs_summary"));
            addPreference(exportLogs);

            addPreference(new FeatureFlagsManagerPreference(context));
        }

        // Include original privacy policy link that was changed to open Morphe settings.
        if (RedditActivityHook.isPrivacyPolicyReplaced()) {
            URLLinkPreference preference = new URLLinkPreference(context);
            preference.setTitle(str("reddit_privacy_policy"));
            preference.externalURL = ResourceUtils.getString("privacy_policy_uri");
            addPreference(preference);
        }

        Utils.setPreferenceTitlesToMultiLine(this);
    }
}
