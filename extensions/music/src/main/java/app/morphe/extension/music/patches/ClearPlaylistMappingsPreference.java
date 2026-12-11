package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

@SuppressWarnings("deprecation")
public final class ClearPlaylistMappingsPreference extends Preference {
    public ClearPlaylistMappingsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
        setTitle(str("morphe_music_clear_replacements_title"));
    }
    @Override protected void onClick() {
        new AlertDialog.Builder(getContext()).setMessage(str("morphe_music_clear_replacements_message"))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> PlaylistReplacement.mappings.clear()).show();
    }
}
