package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.askmusic.AskMusicPatch;

@SuppressWarnings({"unused", "deprecation"})
public final class AskMusicStudioPreference extends Preference {

    public AskMusicStudioPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public AskMusicStudioPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public AskMusicStudioPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AskMusicStudioPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        AskMusicPatch.openStudio(getContext());
    }
}
