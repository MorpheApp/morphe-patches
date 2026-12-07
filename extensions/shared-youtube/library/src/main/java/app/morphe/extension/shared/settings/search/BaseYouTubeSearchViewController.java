/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.search;

import android.app.Activity;
import android.app.Dialog;
import android.preference.Preference;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.BaseActivityHook;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategoryPreference;

/**
 * Search view controller of the YouTube and YouTube Music settings activity.
 */
@SuppressWarnings("deprecation")
public abstract class BaseYouTubeSearchViewController extends BaseSearchViewController {

    private static final int ID_MORPHE_SEARCH_VIEW_CONTAINER = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "morphe_search_view_container");
    private static final int ID_MORPHE_SETTINGS_FRAGMENTS = ResourceUtils.getIdentifierOrThrow(
            ResourceType.ID, "morphe_settings_fragments");

    @Nullable
    private final Dialog dialog;

    protected BaseYouTubeSearchViewController(Activity activity, Toolbar toolbar, BasePreferenceFragment fragment) {
        super(activity, activity.getWindow(), toolbar,
                activity.findViewById(ID_MORPHE_SEARCH_VIEW_CONTAINER),
                activity.findViewById(ID_MORPHE_SETTINGS_FRAGMENTS),
                fragment);
        this.dialog = null;
    }

    /**
     * Constructs a search controller for a nested settings sub-page dialog.
     */
    protected BaseYouTubeSearchViewController(Activity activity, Dialog dialog, Toolbar toolbar,
                                              FrameLayout searchContainer, PreferenceScreen subPage,
                                              BasePreferenceFragment fragment) {
        super(activity,
                Objects.requireNonNull(dialog.getWindow()),
                toolbar,
                searchContainer,
                dialog.findViewById(android.R.id.content),
                fragment,
                subPage);
        this.dialog = dialog;
    }

    @Override
    protected boolean showLanguageAndAboutButtons() {
        return SharedSettings.SETTINGS_SEARCH_BAR.get();
    }

    @Override
    protected boolean useWideSearchBar() {
        return SharedSettings.SETTINGS_SEARCH_BAR.get();
    }

    @Override
    protected void closeSettings() {
        if (dialog != null) {
            dialog.dismiss();
        } else {
            BaseActivityHook.closeSettings(activity);
        }
    }

    @Override
    protected void bindColorDot(View colorDot, Preference preference) {
        SegmentCategoryPreference.bindColorTarget(colorDot,
                preference instanceof SegmentCategoryPreference categoryPref ? categoryPref : null);
    }
}
