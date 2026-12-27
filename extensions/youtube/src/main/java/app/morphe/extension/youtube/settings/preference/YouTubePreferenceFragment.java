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
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BaseActivityHook;
import app.morphe.extension.shared.settings.preference.ResettableEditTextPreference;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.ToolbarPreferenceFragment;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch.AutomaticAlignmentAvailability;
import app.morphe.extension.youtube.patches.HideStatusBarPatch;
import app.morphe.extension.youtube.patches.captions.CaptionSettingsMigration;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;

/**
 * Preference fragment for Morphe settings.
 */
@SuppressWarnings("deprecation")
public class YouTubePreferenceFragment extends ToolbarPreferenceFragment {
    @Nullable
    private ResettableEditTextPreference offset;
    @Nullable
    private PreferenceGroup picture;

    private final SharedPreferences.OnSharedPreferenceChangeListener alignmentListener = (prefs, key) -> {
        if (Settings.FULLSCREEN_VIDEO_ALIGNMENT.key.equals(key) || Settings.FULLSCREEN_VIDEO_SCALE.key.equals(key)) {
            scheduleOffsetUpdate();
        }
    };

    private final Runnable offsetUpdate = this::updateOffsetVisibility;

    private void scheduleOffsetUpdate() {
        Activity activity = getActivity();
        if (activity != null && offset != null) {
            View root = activity.getWindow().getDecorView();
            root.removeCallbacks(offsetUpdate);
            root.post(offsetUpdate);
        }
    }

    private final Preference.OnPreferenceChangeListener selectionListener = (preference, value) -> {
        // The list saves its new value after this callback returns.
        scheduleOffsetUpdate();
        return true;
    };

    private final View.OnLayoutChangeListener layoutListener =
            (v, l, t, r, b, oldL, oldT, oldR, oldB) -> updateOffsetVisibility();

    private void updateOffsetVisibility() {
        Activity activity = getActivity();
        if (activity == null || offset == null || picture == null) {
            return;
        }
        try {
            final boolean show = AutomaticAlignmentAvailability.showOffset(activity.getWindow().getDecorView());
            if (show == (offset.getParent() != null)) {
                return;
            }
            if (show) {
                // ResettableEditTextPreference takes over persistence each time it is attached.
                offset.setPersistent(true);
                picture.addPreference(offset);
            } else {
                picture.removePreference(offset);
            }
            if (BaseActivityHook.searchViewController != null) {
                BaseActivityHook.searchViewController.initializeSearchData();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateOffsetVisibility failure", ex);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (offset != null) {
            updateOffsetVisibility();
        }
    }

    @Override
    public void onDestroy() {
        if (offset != null) {
            Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(alignmentListener);
            View root = getActivity().getWindow().getDecorView();
            root.removeCallbacks(offsetUpdate);
            root.removeOnLayoutChangeListener(layoutListener);
            offset = null;
            picture = null;
        }
        super.onDestroy();
    }

    @Override
    protected String prepareImportedSettings(String replacementSettings) {
        return CaptionSettingsMigration.prepareBackup(replacementSettings,
                Settings.CAPTION_STYLE.get(), Settings.BILINGUAL_CAPTION_STYLE.get());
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
            if (findPreference(Settings.FULLSCREEN_VIDEO_ALIGNMENT_OFFSET.key)
                    instanceof ResettableEditTextPreference preference) {
                offset = preference;
                picture = preference.getParent();
                findPreference(Settings.FULLSCREEN_VIDEO_ALIGNMENT.key).setOnPreferenceChangeListener(selectionListener);
                findPreference(Settings.FULLSCREEN_VIDEO_SCALE.key).setOnPreferenceChangeListener(selectionListener);
                Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(alignmentListener);
                activity.getWindow().getDecorView().addOnLayoutChangeListener(layoutListener);
                updateOffsetVisibility();
            }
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
        if (offset != null) {
            toolbar.post(this::updateOffsetVisibility);
        }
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
