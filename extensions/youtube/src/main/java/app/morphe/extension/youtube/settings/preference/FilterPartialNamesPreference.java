/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6959
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

/**
 * For a filter that hides every item that contains one of its names, so a part of a name such as
 * "Community" hides the item of every channel.
 */
@SuppressWarnings("unused")
public final class FilterPartialNamesPreference extends FilterNamesPreference {

    public FilterPartialNamesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected boolean matchesPartOfName() {
        return true;
    }
}
