/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5917
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.patches.videobookmarks.VideoBookmarksSheet;

/**
 * Shows the bookmarks of all videos.
 */
@SuppressWarnings({"unused", "deprecation"})
public class VideoBookmarksLibraryPreference extends Preference {

    public VideoBookmarksLibraryPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public VideoBookmarksLibraryPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public VideoBookmarksLibraryPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public VideoBookmarksLibraryPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        setOnPreferenceClickListener(preference -> {
            VideoBookmarksSheet.showAll(preference.getContext());
            return true;
        });
    }
}
