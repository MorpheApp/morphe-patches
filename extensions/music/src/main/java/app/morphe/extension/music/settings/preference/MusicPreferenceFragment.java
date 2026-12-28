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

import android.app.Dialog;
import android.content.Intent;
import android.preference.Preference;
import android.view.View;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.ToolbarPreferenceFragment;
import app.morphe.extension.shared.theme.ThemeFilterPatch;

/**
 * Preference fragment for Morphe settings.
 */
@SuppressWarnings("deprecation")
public class MusicPreferenceFragment extends ToolbarPreferenceFragment {
    @Nullable
    private static String pendingPreferenceKey;

    public static void requestPreferenceNavigation(String preferenceKey) {
        pendingPreferenceKey = preferenceKey;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == LyricsCustomFontPreference.PICK_FONT_REQUEST_CODE
                || requestCode == LyricsCustomFontPreference.PICK_FULLSCREEN_FONT_REQUEST_CODE) {
            LyricsCustomFontPreference.handleActivityResult(getContext(), requestCode, resultCode, data);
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
            initializeMainScreen(getPreferenceScreen());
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
        Preference preference = findPreference(preferenceKey);
        if (preference != null) {
            getNavigator().show(preference);
        }
    }

    /**
     * Perform actions after toolbar setup.
     */
    @Override
    protected void onPostToolbarSetup(Toolbar toolbar, Dialog preferenceScreenDialog) {
        // The framework shows the dialog of a sub-page, which the patched calls do not reach.
        ThemeFilterPatch.onDialogShown(preferenceScreenDialog);

        super.onPostToolbarSetup(toolbar, preferenceScreenDialog);
    }
}
