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

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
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
            TabStyle supported = getSupportedStyle(style);
            if (style == supported) continue;

            // A list cannot show a value that has no entry.
            if (Settings.TAB_STYLE.get() == style) {
                Settings.TAB_STYLE.save(supported);
            }
            removeEntry(style.name());
        }
    }

    /**
     * @return The style without the parts that the included patches or this app version do not support.
     */
    private static TabStyle getSupportedStyle(TabStyle style) {
        final boolean filled = style.filled && TabStylePatch.isPatchIncluded();
        final boolean glass = style.glass && GlassNavigationBarPatch.isPatchIncluded()
                && GlassNavigationBarPatch.isSearchButtonSupported();
        if (filled) {
            return glass ? TabStyle.GLASS_FILLED : TabStyle.FILLED;
        }
        return glass ? TabStyle.GLASS : TabStyle.REDDIT;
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
