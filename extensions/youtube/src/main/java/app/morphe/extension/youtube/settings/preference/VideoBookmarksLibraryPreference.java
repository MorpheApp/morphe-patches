package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.videoplayer.VideoBookmarkButton;

/** Opens the global local video-bookmark library from Morphe settings. */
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
            VideoBookmarkButton.showAllBookmarks(preference.getContext());
            return true;
        });
    }
}
