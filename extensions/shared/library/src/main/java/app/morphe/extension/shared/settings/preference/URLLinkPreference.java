package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Simple preference that opens a URL when clicked.
 */
@SuppressWarnings("deprecation")
public class URLLinkPreference extends Preference {

    public String externalURL;

    {
        setOnPreferenceClickListener(pref -> {
            if (externalURL == null) {
                Logger.printException(() -> "URL not set " + getClass().getSimpleName());
                return false;
            }
            Utils.openLink(externalURL);
            return true;
        });
    }

    public URLLinkPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public URLLinkPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public URLLinkPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public URLLinkPreference(Context context) {
        super(context);
    }
}
