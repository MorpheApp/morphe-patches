/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.music.settings.search.MusicSearchViewController;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.NewSettingsIndicator;
import app.morphe.extension.shared.settings.preference.ToolbarPreferenceFragment;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

/**
 * Preference fragment for Morphe settings.
 */
@SuppressWarnings("deprecation")
public class MusicPreferenceFragment extends ToolbarPreferenceFragment {
    /**
     * The main PreferenceScreen used to display the current set of preferences.
     */
    private PreferenceScreen preferenceScreen;
    @Nullable
    private static String pendingPreferenceKey;

    public static void requestPreferenceNavigation(String preferenceKey) {
        pendingPreferenceKey = preferenceKey;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == LyricsCustomFontPreference.PICK_FONT_REQUEST_CODE) {
            LyricsCustomFontPreference.handleActivityResult(getContext(), resultCode, data);
        } else if (requestCode == LyricsBackgroundPreference.PICK_BG_PHOTO_REQUEST_CODE) {
            LyricsBackgroundPreference.handleActivityResult(getContext(), resultCode, data);
        }
    }

    /**
     * Initializes the preference fragment.
     */
    @Override
    protected void initialize() {
        super.initialize();

        try {
            preferenceScreen = getPreferenceScreen();
            sortPreferenceGroups(preferenceScreen);
            setPreferenceScreenToolbar(preferenceScreen);

            // Clunky work around until preferences are custom classes that manage themselves.
            // A mount (root) install has its branding applied while patching and cannot change
            // it at runtime. But the preferences must be added during patching because of
            // difficulties detecting during patching if it's a root installation. So instead
            // the non-functional preferences are removed during runtime.
            if (GmsCoreSupportPatch.isPackageNameOriginal()) {
                removePreferences(
                        SharedYouTubeSettings.CUSTOM_BRANDING_ICON.key,
                        SharedYouTubeSettings.CUSTOM_BRANDING_NOTIFICATION_ICON.key,
                        SharedYouTubeSettings.CUSTOM_BRANDING_NAME.key);
            }

            // The search bar of the main screen has an About button instead.
            if (SharedSettings.SETTINGS_SEARCH_BAR.get()) {
                removePreferences("morphe_about");
            }

            NewSettingsIndicator.markNewPreferences(preferenceScreen);
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * Called when the fragment starts.
     */
    @Override
    public void onStart() {
        super.onStart();
        try {
            // Initialize search controller if needed
            if (MusicActivityHook.searchViewController != null) {
                // Trigger search data collection after fragment is ready.
                MusicActivityHook.searchViewController.initializeSearchData();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onStart failure", ex);
        }
        schedulePendingPreferenceNavigation();
    }

    private void schedulePendingPreferenceNavigation() {
        String preferenceKey = pendingPreferenceKey;
        if (preferenceKey == null) return;
        View view = getView();
        if (view == null) return;
        pendingPreferenceKey = null;
        view.post(() -> navigateToPreference(preferenceKey));
    }

    private void navigateToPreference(String preferenceKey) {
        if (MusicActivityHook.searchViewController != null) {
            MusicActivityHook.searchViewController.navigateAndScrollToPreferenceByKey(preferenceKey);
        }
    }

    /**
     * Sets toolbar for all nested preference screens.
     */
    @Override
    protected void customizeToolbar(Toolbar toolbar) {
        MusicActivityHook.setToolbarLayoutParams(toolbar);
    }

    /**
     * Perform actions after toolbar setup.
     */
    @Override
    protected void onPostToolbarSetup(Toolbar toolbar, Dialog preferenceScreenDialog) {
        if (MusicActivityHook.searchViewController != null
                && MusicActivityHook.searchViewController.isSearchActive()) {
            toolbar.post(() -> MusicActivityHook.searchViewController.closeSearch());
        }
    }

    @Override
    protected BaseSearchViewController createSubPageSearchController(
            Activity activity, Toolbar toolbar, PreferenceScreen subPage) {
        return new MusicSearchViewController(activity, toolbar, subPage, this);
    }

    /**
     * Returns the preference screen for external access by SearchViewController.
     */
    public PreferenceScreen getPreferenceScreenForSearch() {
        return preferenceScreen;
    }
}
