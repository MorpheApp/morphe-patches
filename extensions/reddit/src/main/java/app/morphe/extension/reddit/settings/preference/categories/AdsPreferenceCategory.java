/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import app.morphe.extension.reddit.patches.HideInteractivePostsPatch;
import app.morphe.extension.reddit.patches.HideViewedPostsPatch;
import app.morphe.extension.reddit.patches.KeywordFiltersPatch;
import app.morphe.extension.reddit.patches.PermanentNsfwPatch;
import app.morphe.extension.reddit.patches.RemoveSubRedditDialogPatch;
import app.morphe.extension.reddit.patches.SubredditFiltersPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.FlairFiltersPreference;
import app.morphe.extension.reddit.settings.preference.HideViewedPostsPreference;
import app.morphe.extension.reddit.settings.preference.RegexFiltersPreference;
import app.morphe.extension.reddit.settings.preference.SeenFlairsPreference;
import app.morphe.extension.reddit.settings.preference.ViewedPostsPreference;

@SuppressWarnings("deprecation")
public class AdsPreferenceCategory extends ConditionalPreferenceCategory {
    public AdsPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_ads_screen",
                "morphe_ads_and_filters_screen_title", "morphe_ads_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return HideAdsPatch.isPatchIncluded() ||
                ContentTypeFilterPatch.isPatchIncluded() ||
                FlairFiltersPatch.isPatchIncluded() ||
                HideViewedPostsPatch.isPatchIncluded() ||
                KeywordFiltersPatch.isPatchIncluded() ||
                SubredditFiltersPatch.isPatchIncluded() ||
                HideInteractivePostsPatch.isPatchIncluded() ||
                PermanentNsfwPatch.isPatchIncluded() ||
                RemoveSubRedditDialogPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_ads_screen_title", this::addAdsPreferences);
        addSection(context, "morphe_screen_filters_title",
                group -> addFiltersPreferences(context, group));
        addSection(context, "morphe_ads_section_mature_title", this::addMaturePreferences);
    }

    private void addAdsPreferences(PreferenceGroup group) {
        if (HideAdsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HIDE_POST_ADS,
                    Settings.HIDE_COMMENT_ADS);
        }
    }

    private void addFiltersPreferences(Context context, PreferenceGroup group) {
        if (ContentTypeFilterPatch.isPatchIncluded()) {
            addList(group, Settings.CONTENT_TYPE_FILTER);
        }

        if (FlairFiltersPatch.isPatchIncluded()) {
            group.addPreference(new FlairFiltersPreference(context));
            addSwitches(group, Settings.FLAIR_FILTERS_REMEMBER_SEEN);
            group.addPreference(new SeenFlairsPreference(context));
        }

        if (HideViewedPostsPatch.isPatchIncluded()) {
            group.addPreference(new HideViewedPostsPreference(context));
            group.addPreference(new ViewedPostsPreference(context));
        }

        if (KeywordFiltersPatch.isPatchIncluded()) {
            group.addPreference(new RegexFiltersPreference(context, Settings.KEYWORD_FILTERS));
        }

        if (SubredditFiltersPatch.isPatchIncluded()) {
            group.addPreference(new RegexFiltersPreference(context, Settings.SUBREDDIT_FILTERS));
        }

        if (HideInteractivePostsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_INTERACTIVE_POSTS);
        }
    }

    private void addMaturePreferences(PreferenceGroup group) {
        if (PermanentNsfwPatch.isPatchIncluded()) {
            addSwitches(group, Settings.PERMANENTLY_DISABLE_NSFW);
        }

        if (RemoveSubRedditDialogPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.REMOVE_NSFW_DIALOG,
                    Settings.REMOVE_MATURE_POST_DIALOG);
        }
    }
}
