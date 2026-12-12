/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Opens the music links that the patch adds to the manifest, and music links shared as text,
 * in YouTube Music. The activity has no layout and closes once the app opens. Toasts tell how far
 * the search is, and the back button cancels it.
 */
@SuppressWarnings("unused")
public final class OpenMusicLinksActivity extends Activity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String link = MusicLinks.findLink(getIntent());
        if (link == null) {
            Utils.showToastShort(str("morphe_music_open_music_links_no_link"));
            finish();
            return;
        }

        Utils.showToastShort(str("morphe_music_open_music_links_searching"));
        Utils.runOnBackgroundThread(() -> {
            MusicLinks.Target target = null;
            try {
                target = MusicLinks.findInYouTubeMusic(link);
            } catch (Exception ex) {
                // Usually no network connection, nothing to report.
                Logger.printInfo(() -> "Could not find: " + link, ex);
            }

            MusicLinks.Target finalTarget = target;
            Utils.runOnMainThread(() -> {
                // Closed during the search, such as with the back button.
                if (isFinishing()) return;
                open(finalTarget, link);
                finish();
            });
        });
    }

    private void open(@Nullable MusicLinks.Target target, String link) {
        if (target != null) {
            Intent intent = target.intent();
            intent.setPackage(getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            Logger.printDebug(() -> "Opening " + link + " as " + intent);
            // Only now, as the queue is not opened if the search was cancelled.
            MusicLinks.addToQueueLater(target);
            startActivity(intent);
            return;
        }

        // The app of the service or a browser can still open the link. This activity is left
        // out of the chooser so the link does not come back here.
        Utils.showToastShort(str("morphe_music_open_music_links_not_found"));
        Intent chooser = Intent.createChooser(new Intent(Intent.ACTION_VIEW, Uri.parse(link)), null);
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{getComponentName()});
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(chooser);
        } catch (ActivityNotFoundException ex) {
            Logger.printInfo(() -> "No other app opens: " + link, ex);
        }
    }
}
