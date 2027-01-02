/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.Arrays;

import app.morphe.extension.reddit.patches.TabStylePatch;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

/**
 * Tab styles that the included patches support, with a note on where the glass is shown and set up.
 */
@SuppressWarnings("deprecation")
public class TabStylePreference extends CustomDialogListPreference {

    public TabStylePreference(Context context) {
        super(context, Settings.TAB_STYLE);

        for (TabStyle style : TabStyle.values()) {
            TabStyle supported = TabStylePatch.getSupportedStyle(style);
            if (style == supported) continue;

            // A list cannot show a value that has no entry.
            if (Settings.TAB_STYLE.get() == style) {
                Settings.TAB_STYLE.save(supported);
            }
            removeEntry(style.name());
        }
    }

    @Override
    public void setSummary(@Nullable CharSequence summary) {
        // Only the text of an entry gets the note, and not a summary that already has it.
        final int index = Arrays.asList(getEntries()).indexOf(summary);
        if (index >= 0 && TabStyle.valueOf(getEntryValues()[index].toString()).glass) {
            summary = summary + "\n" + str("morphe_tab_style_glass_note");
        }
        super.setSummary(summary);
    }
}
