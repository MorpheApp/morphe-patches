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

import app.morphe.extension.reddit.patches.ContentTypeFilterPatch;
import app.morphe.extension.reddit.patches.FlairFiltersPatch;
import app.morphe.extension.reddit.patches.HideAdsPatch;
import app.morphe.extension.reddit.patches.KeywordFiltersPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.FlairFiltersPreference;
import app.morphe.extension.reddit.settings.preference.KeywordFiltersPreference;
import app.morphe.extension.reddit.settings.preference.SeenFlairsPreference;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class AdsAndFiltersPreferenceCategory extends ConditionalPreferenceCategory {
    public AdsAndFiltersPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_ads_and_filters_screen",
                "morphe_ads_and_filters_screen_title", "morphe_ads_and_filters_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return HideAdsPatch.isPatchIncluded() ||
                ContentTypeFilterPatch.isPatchIncluded() ||
                FlairFiltersPatch.isPatchIncluded() ||
                KeywordFiltersPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_ads_screen_title",
                group -> addAdsPreferences(context, group));
        addSection(context, "morphe_screen_filters_title",
                group -> addFiltersPreferences(context, group));

        Utils.setPreferenceTitlesToMultiLine(page != null ? page : this);
    }

    private void addAdsPreferences(Context context, PreferenceGroup group) {
        if (HideAdsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_ADS
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_ADS
            ));
        }
    }

    private void addFiltersPreferences(Context context, PreferenceGroup group) {
        if (ContentTypeFilterPatch.isPatchIncluded()) {
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.CONTENT_TYPE_FILTER
            ));
        }
        if (FlairFiltersPatch.isPatchIncluded()) {
            group.addPreference(new FlairFiltersPreference(context));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.FLAIR_FILTERS_REMEMBER_SEEN
            ));
            group.addPreference(new SeenFlairsPreference(context));
        }
        if (KeywordFiltersPatch.isPatchIncluded()) {
            group.addPreference(new KeywordFiltersPreference(context));
        }
    }
}
