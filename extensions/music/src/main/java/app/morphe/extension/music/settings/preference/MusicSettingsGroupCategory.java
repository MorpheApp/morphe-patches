/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6044
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import app.morphe.extension.shared.settings.preference.SettingsGroupCategory;

/**
 * Section of the main settings screen of YouTube Music.
 * Without the menu icons the section shows no title, so the screens are one list
 * like the YouTube Music settings, which have no section titles.
 */
@SuppressWarnings({"unused", "deprecation"})
public class MusicSettingsGroupCategory extends SettingsGroupCategory {

    public MusicSettingsGroupCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MusicSettingsGroupCategory(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public MusicSettingsGroupCategory(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public MusicSettingsGroupCategory(Context context) {
        super(context);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        if (screensShowIcons()) {
            return super.onCreateView(parent);
        }

        // Zero height view, like NoTitlePreferenceCategory.
        return new View(getContext());
    }
}
