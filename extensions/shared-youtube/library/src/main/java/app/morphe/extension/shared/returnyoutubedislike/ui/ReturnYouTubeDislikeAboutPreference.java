package app.morphe.extension.shared.returnyoutubedislike.ui;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.preference.URLLinkPreference;

/**
 * Allows tapping the RYD about preference to open the website.
 */
@SuppressWarnings("unused")
public class ReturnYouTubeDislikeAboutPreference extends URLLinkPreference {
    {
        externalURL = "https://returnyoutubedislike.com";
    }

    public ReturnYouTubeDislikeAboutPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
}
