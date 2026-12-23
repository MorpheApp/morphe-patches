/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1972
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import java.text.NumberFormat;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.BulletPointPreference;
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

    HideStatsPreferenceCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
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

    /**
     * Adds the number of videos hidden in the last 24 hours.
     *
     * @param onReset Called if the user resets the number.
     */
    protected void addHidden24hRow(String summary, Runnable onReset) {
        addHiddenRow(str("morphe_hide_stats_hidden_24h_title"), summary,
                str("morphe_hide_stats_hidden_24h_reset_title"), onReset);
    }

    /**
     * Adds the number of all hidden videos.
     *
     * @param onReset Called if the user resets the number.
     */
    protected void addHiddenAllTimeRow(String summary, Runnable onReset) {
        addHiddenRow(str("morphe_hide_stats_hidden_all_title"), summary,
                str("morphe_hide_stats_hidden_all_reset_title"), onReset);
    }

    private void addHiddenRow(String title, String summary, String resetTitle, Runnable onReset) {
        Preference row = new BulletPointPreference(getContext());
        row.setTitle(title);
        row.setSummary(summary);
        row.setOnPreferenceClickListener(preference -> {
            new CustomDialog.Builder(getContext())
                    .setTitle(resetTitle)
                    .setOkButton(onReset)
                    .setCancelButton()
                    .show();
            return true;
        });
        addPreference(row);
    }
}
