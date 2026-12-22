/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings({"unused", "deprecation"})
public class LyricsSaveFormatPreference extends Preference {

    static final String SOURCE = "source";
    static final String TTML = "ttml";
    static final String LRC = "lrc";
    static final String ALL = "all";

    public LyricsSaveFormatPreference(Context context, AttributeSet attrs, int defStyleAttr,
            int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public LyricsSaveFormatPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public LyricsSaveFormatPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public LyricsSaveFormatPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setPersistent(false);
        setSelectable(true);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        refreshSummary();
    }

    @Override
    protected void onClick() {
        buildDialog(getContext(), this).show();
    }

    static String currentMode() {
        return modeFor(Settings.LYRICS_SAVE_TTML.get(), Settings.LYRICS_SAVE_LRC.get());
    }

    static String modeFor(boolean saveTtml, boolean saveLrc) {
        if (saveTtml && saveLrc) return ALL;
        if (saveTtml) return TTML;
        if (saveLrc) return LRC;
        return SOURCE;
    }

    static void applyMode(String mode) {
        final boolean ttml = TTML.equals(mode) || ALL.equals(mode);
        final boolean lrc = LRC.equals(mode) || ALL.equals(mode);
        Settings.LYRICS_SAVE_TTML.save(ttml);
        Settings.LYRICS_SAVE_LRC.save(lrc);
    }

    static String[] optionModes() {
        return Settings.LYRICS_SAVE_ALL_FORMATS.get()
                ? new String[]{SOURCE, TTML, LRC, ALL}
                : new String[]{SOURCE, TTML, LRC};
    }

    static String labelFor(String mode) {
        return str("morphe_music_lyrics_save_format_" + mode);
    }

    private void refreshSummary() {
        setSummary(str("morphe_music_lyrics_save_format_summary", labelFor(currentMode())));
    }

    static Dialog buildDialog(Context context, @Nullable LyricsSaveFormatPreference preference) {
        final String[] modes = optionModes();
        final CharSequence[] entries = new CharSequence[modes.length];
        for (int i = 0; i < modes.length; i++) {
            entries[i] = labelFor(modes[i]);
        }
        return CustomDialogListPreference.createListDialog(context,
                str("morphe_music_lyrics_save_format_title"), entries, modes,
                currentMode(), index -> {
                    applyMode(modes[index]);
                    if (preference != null) {
                        preference.refreshSummary();
                    }
                });
    }
}
