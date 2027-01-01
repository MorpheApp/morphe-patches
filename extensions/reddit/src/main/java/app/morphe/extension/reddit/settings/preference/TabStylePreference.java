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

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
import app.morphe.extension.reddit.patches.TabStylePatch;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class TabStylePreference extends CustomDialogListPreference {

    public TabStylePreference(Context context) {
        super(context, Settings.TAB_STYLE);
        final boolean tabStyleIncluded = TabStylePatch.isPatchIncluded();
        final boolean searchIncluded = GlassNavigationBarPatch.isPatchIncluded()
                && GlassNavigationBarPatch.isSearchButtonSupported();

        CharSequence[] allEntries = getEntries();
        CharSequence[] allValues = getEntryValues();
        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        for (int i = 0, length = Math.min(allEntries.length, allValues.length); i < length; i++) {
            String value = allValues[i].toString();
            if (TabStyle.FILLED.name().equals(value) && !tabStyleIncluded) {
                continue;
            }
            if (TabStyle.GLASS.name().equals(value) && !searchIncluded) {
                continue;
            }
            if (TabStyle.GLASS_FILLED.name().equals(value) && (!tabStyleIncluded || !searchIncluded)) {
                continue;
            }
            entries.add(allEntries[i]);
            values.add(allValues[i]);
        }
        setEntries(entries.toArray(new CharSequence[0]));
        setEntryValues(values.toArray(new CharSequence[0]));
    }

    @Override
    public void setSummary(@Nullable CharSequence entry) {
        if (isGlassEntry(entry)) {
            super.setSummary(entry + "\n" + str("morphe_tab_style_glass_note"));
            return;
        }
        super.setSummary(entry);
    }

    private boolean isGlassEntry(@Nullable CharSequence entry) {
        if (entry == null) {
            return false;
        }
        CharSequence[] entries = getEntries();
        CharSequence[] values = getEntryValues();
        if (entries == null || values == null) {
            return false;
        }
        String text = entry.toString();
        for (int i = 0, length = Math.min(entries.length, values.length); i < length; i++) {
            if (text.equals(entries[i].toString())) {
                String value = values[i].toString();
                return TabStyle.GLASS.name().equals(value)
                        || TabStyle.GLASS_FILLED.name().equals(value);
            }
        }
        return false;
    }
}
