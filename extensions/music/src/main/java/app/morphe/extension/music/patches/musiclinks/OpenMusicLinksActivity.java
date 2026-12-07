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
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Opens the music links that the patch adds to the manifest, and music links shared as text,
 * in YouTube Music. The activity has no layout and closes once the app opens. The search for the
 * songs of a playlist shows its progress in a dialog.
 */
@SuppressWarnings("unused")
public final class OpenMusicLinksActivity extends Activity {

    /** Set together, once the search of the songs of a playlist starts. */
    @Nullable
    private CustomDialog progressDialog;
    @Nullable
    private TextView progressText;
    @Nullable
    private ProgressBar progressBar;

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
                target = MusicLinks.findInYouTubeMusic(link, (searched, searches, songs) ->
                        Utils.runOnMainThread(() -> showProgress(searched, searches, songs)));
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

    @Override
    protected void onDestroy() {
        if (progressDialog != null) progressDialog.dismiss();
        super.onDestroy();
    }

    /**
     * Shows the number of songs of the playlist, and how far the search of the songs that start the
     * queue is. Their number is not shown, as it could look like only those are played.
     */
    private void showProgress(int searched, int searches, int songs) {
        if (isFinishing()) return;

        TextView text = progressText;
        ProgressBar bar = progressBar;
        if (text == null || bar == null) {
            text = new TextView(this);
            text.setTextColor(ThemeUtils.getDialogTextColor());
            bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(searches);
            progressText = text;
            progressBar = bar;
            progressDialog = new CustomDialog.Builder(this)
                    .setTitle(str("morphe_music_open_music_links_searching"))
                    .addContent(text)
                    .addContent(bar)
                    .setCancelButton(this::finish)
                    .show();
            // Back button or a tap outside the dialog.
            progressDialog.getDialog().setOnCancelListener(dialog -> finish());
        }

        // The searches finish in any order, so a later update can have a lower count.
        bar.setProgress(Math.max(bar.getProgress(), searched));
        text.setText(str("morphe_music_open_music_links_playlist_songs", songs));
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
