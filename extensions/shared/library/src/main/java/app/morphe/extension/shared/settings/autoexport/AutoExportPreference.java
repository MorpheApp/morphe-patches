/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/6315
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.autoexport;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.DocumentTree;

/**
 * The row that turns the automatic export of the settings on and off.
 */
@SuppressWarnings({"unused", "deprecation"})
public class AutoExportPreference extends Preference {

    {
        setPersistent(false);
    }

    /**
     * The summary shows where the settings are saved, so it is updated when the folder changes.
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener folderListener =
            (preferences, key) -> {
                if (SharedSettings.AUTO_EXPORT_FOLDER.key.equals(key)) updateSummary();
            };

    public AutoExportPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }
    public AutoExportPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }
    public AutoExportPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }
    public AutoExportPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        updateSummary();
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(folderListener);
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(folderListener);
    }

    @Override
    protected void onClick() {
        try {
            updateSummary();
            if (SharedSettings.AUTO_EXPORT_FOLDER.get().isEmpty()) {
                pickFolder();
            } else {
                showOptions();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }

    /**
     * Opens the folder picker, so the user can pick the folder the settings are saved to.
     */
    private void pickFolder() {
        AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
        Activity activity = fragment != null ? fragment.getActivity() : null;
        if (activity == null) {
            Logger.printException(() -> "No settings screen");
            return;
        }

        fragment.pickFolderActivity(tree -> AutoExportSettings.onFolderPicked(activity, tree));
    }

    /**
     * Lets the user change the folder or turn auto-export off.
     */
    private void showOptions() {
        final String folder = SharedSettings.AUTO_EXPORT_FOLDER.get();

        new CustomDialog.Builder(getContext())
                .setTitle(str("morphe_auto_export_title"))
                .setMessage(str("morphe_auto_export_summary_location", DocumentTree.getLabel(folder)))
                .setOkButton(str("morphe_auto_export_change_folder"), this::pickFolder)
                .setNeutralButton(str("morphe_auto_export_turn_off"), () -> {
                    AutoExportSettings.disable();
                    updateSummary();
                })
                .setCancelButton()
                .show();
    }

    private void updateSummary() {
        setSummary(AutoExportSettings.getStatus());
    }
}
