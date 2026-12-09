package app.morphe.extension.music.patches.askmusic;

import android.content.Context;
import android.view.View;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class AskMusicPatch {

    private AskMusicPatch() {}

    public static boolean isEnabled() {
        return Settings.ASK_MUSIC_ENABLED.get();
    }

    public static void openStudio(View anchorView) {
        if (anchorView == null) return;
        openStudio(anchorView.getContext());
    }

    public static void openStudio(Context context) {
        try {
            if (!isEnabled() || context == null) {
                return;
            }
            new AskMusicStudioDialog(context, "").show();
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to open Ask Music Studio", ex);
        }
    }

    public static void openStudioFromTrack(Context context, String songTitle, String artistName) {
        try {
            if (!isEnabled() || context == null) {
                return;
            }
            String seed = (songTitle == null ? "" : songTitle.trim())
                    + (artistName == null || artistName.trim().isEmpty() ? "" : " - " + artistName.trim());
            new AskMusicStudioDialog(context, seed).show();
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to open Ask Music Studio from track", ex);
        }
    }
}
