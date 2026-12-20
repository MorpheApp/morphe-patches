/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.preference.PreferenceScreen;
import android.widget.Toolbar;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.ToolbarPreferenceFragment;
import org.json.JSONObject;

import app.morphe.extension.youtube.patches.HideStatusBarPatch;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory;
import app.morphe.extension.youtube.patches.captions.CaptionSettingsMigration;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;

/**
 * Preference fragment for Morphe settings.
 */
@SuppressWarnings("deprecation")
public class YouTubePreferenceFragment extends ToolbarPreferenceFragment {
    @Override
    protected String prepareImportedSettings(String replacementSettings) {
        String prepared = CaptionSettingsMigration.prepareBackup(replacementSettings,
                Settings.CAPTION_STYLE.get(), Settings.BILINGUAL_CAPTION_STYLE.get());
        // Changing the automatic captions mode in the preference dialog forgets saved
        // channel choices; an imported mode change must do the same instead of
        // bypassing that reset.
        try {
            String text = prepared.trim();
            if (text.endsWith(",")) text = text.substring(0, text.length() - 1);
            if (!text.startsWith("{")) text = "{" + text + "}";
            JSONObject values = new JSONObject(text);
            if (values.has("auto_captions_style")
                    && !values.optString("auto_captions_style")
                            .equals(Settings.AUTO_CAPTIONS_STYLE.get().name())) {
                CaptionChannelMemory.clearVisibility();
            }
        } catch (Exception ex) {
            // The shared importer reports malformed input.
            Logger.printDebug(() -> "Imported captions mode left for the shared importer");
        }
        return prepared;
    }

    /**
     * Initializes the preference fragment.
     */
    @Override
    protected void initialize() {
        super.initialize();

        try {
            PreferenceScreen preferenceScreen = getPreferenceScreen();
            initializeMainScreen(preferenceScreen);

            Activity activity = getActivity();
            Intent intent = activity.getIntent();
            String screenKey = intent.getStringExtra(YouTubeActivityHook.EXTRA_SCREEN_KEY);
            // Removed so recreating the activity, such as for a theme change, shows the main screen.
            intent.removeExtra(YouTubeActivityHook.EXTRA_SCREEN_KEY);
            if (screenKey != null && findPreference(screenKey) instanceof PreferenceScreen screen) {
                performClick(screen, preferenceScreen);
                // The framework does not report clicks until the fragment is started.
                onPreferenceTreeClick(preferenceScreen, screen);
                // Opened from outside the settings, so closing the screen goes straight back.
                Dialog dialog = screen.getDialog();
                if (dialog != null) {
                    dialog.setOnDismissListener(d -> {
                        screen.onDismiss(d);
                        if (!activity.isFinishing()) {
                            YouTubeActivityHook.closeSettings(activity);
                        }
                    });
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * Perform actions after toolbar setup.
     */
    @Override
    protected void onPostToolbarSetup(Toolbar toolbar, Dialog preferenceScreenDialog) {
        HideStatusBarPatch.hideStatusBar(preferenceScreenDialog);

        super.onPostToolbarSetup(toolbar, preferenceScreenDialog);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CustomSeekbarThumbPreference.PICK_THUMB_REQUEST_CODE) {
            CustomSeekbarThumbPreference.handleActivityResult(getContext(), resultCode, data);
        } else if (requestCode == ShortsLikePhotoPreference.PICK_PHOTO_REQUEST_CODE) {
            ShortsLikePhotoPreference.handleActivityResult(getContext(), resultCode, data);
        }
    }
}
