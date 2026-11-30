/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5632
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import android.content.Context;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.OpenLinksDirectlyPatch;
import app.morphe.extension.reddit.patches.OpenLinksExternallyPatch;
import app.morphe.extension.reddit.patches.OpenSystemShareSheetPatch;
import app.morphe.extension.reddit.patches.PrivateBrowsingModePatch;
import app.morphe.extension.reddit.patches.SanitizeSharingLinksPatch;
import app.morphe.extension.reddit.patches.SearchHiddenProfilesPatch;
import app.morphe.extension.reddit.patches.SharePostContentPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.StringSettingPreference;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class LinksSharingPreferenceCategory extends ConditionalPreferenceCategory {
    public LinksSharingPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_links_sharing_screen",
                "morphe_links_sharing_screen_title", "morphe_links_sharing_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return OpenLinksDirectlyPatch.isPatchIncluded() ||
                OpenLinksExternallyPatch.isPatchIncluded() ||
                OpenSystemShareSheetPatch.isPatchIncluded() ||
                SanitizeSharingLinksPatch.isPatchIncluded() ||
                SharePostContentPatch.isPatchIncluded() ||
                PrivateBrowsingModePatch.isPatchIncluded() ||
                SearchHiddenProfilesPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_links_sharing_section_links_title",
                group -> addLinksPreferences(context, group));
        addSection(context, "morphe_links_sharing_section_sharing_title",
                group -> addSharingPreferences(context, group));
        addSection(context, "morphe_links_sharing_section_privacy_title",
                group -> addPrivacyPreferences(context, group));

        Utils.setPreferenceTitlesToMultiLine(page != null ? page : this);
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

        if (OpenSystemShareSheetPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    SharedSettings.OPEN_SYSTEM_SHARE_SHEET
            ));
        }
    }

    private void addSharingPreferences(Context context, PreferenceGroup group) {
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
    }
}
