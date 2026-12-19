/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1972
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import java.text.NumberFormat;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.TitledPreferenceCategory;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The stats of a filter that hides videos, with rows rebuilt when one of their settings changes.
 */
@SuppressWarnings("deprecation")
abstract class HideStatsPreferenceCategory extends TitledPreferenceCategory {

    private final SharedPreferences.OnSharedPreferenceChangeListener listener =
            (prefs, key) -> {
                if (refreshKeys().contains(key)) {
                    Utils.runOnMainThread(this::refresh);
                }
            };

    protected final NumberFormat nf = NumberFormat.getInstance(Settings.MORPHE_LANGUAGE.get().getLocale());

    HideStatsPreferenceCategory(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    HideStatsPreferenceCategory(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    HideStatsPreferenceCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    HideStatsPreferenceCategory(Context context) {
        super(context);
    }

    /**
     * @return The keys of the settings the rows show.
     */
    protected abstract Set<String> refreshKeys();

    protected abstract void buildRows();

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        buildRows();
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }

    protected void refresh() {
        Logger.printDebug(() -> "refresh");
        removeAll();
        buildRows();
    }

    protected void showResetDialog(String title, Runnable onConfirm) {
        new CustomDialog.Builder(getContext())
                .setTitle(title)
                .setOkButton(onConfirm)
                .setCancelButton()
                .show();
    }
}
