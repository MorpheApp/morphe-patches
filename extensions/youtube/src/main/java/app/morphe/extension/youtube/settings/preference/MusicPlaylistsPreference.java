/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.Pair;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.HideMusicPlaylistsPatch;
import app.morphe.extension.youtube.patches.utils.requests.GetPlaylistsRequest;

/**
 * Selects the playlists of the user that are music playlists.
 */
@SuppressWarnings({"unused", "deprecation"})
public class MusicPlaylistsPreference extends Preference {

    /**
     * Playlist that the playlists of the user are requested with, as a video or playlist to save is needed.
     */
    private static final String WATCH_LATER_PLAYLIST_ID = "WL";

    /**
     * Height of the list of the playlists, in dp, so the buttons of the dialog stay on the screen.
     */
    private static final int LIST_HEIGHT_DP = 360;

    public MusicPlaylistsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        updateSummary();
    }

    private void updateSummary() {
        final int count = HideMusicPlaylistsPatch.getMarkedIds().size();
        setSummary(count == 0
                ? str("morphe_music_playlists_select_summary")
                : str("morphe_music_playlists_select_count", count));
    }

    @Override
    protected void onClick() {
        if (AuthUtils.isNotLoggedIn()) {
            Utils.showSnackbarShort(str("morphe_queue_manager_check_failed_auth"));
            return;
        }
        GetPlaylistsRequest request = GetPlaylistsRequest.fetchRequestIfNeeded(
                WATCH_LATER_PLAYLIST_ID, AuthUtils.getRequestHeader());
        Utils.runOnBackgroundThread(() -> {
            List<Pair<String, String>> playlists = request.getPlaylists();
            // Fetch again next time, so playlists made since then are listed.
            GetPlaylistsRequest.clear();
            Utils.runOnMainThread(() -> {
                if (playlists == null || playlists.isEmpty()) {
                    Utils.showSnackbarShort(str("morphe_music_playlists_failed"));
                    return;
                }
                showDialog(playlists);
            });
        });
    }

    private void showDialog(List<Pair<String, String>> playlists) {
        try {
            Context context = getContext();
            Set<String> markedIds = HideMusicPlaylistsPatch.getMarkedIds();
            Map<String, CheckBox> checkBoxes = new LinkedHashMap<>();

            LinearLayout list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            for (Pair<String, String> playlist : playlists) {
                CheckBox checkBox = new CheckBox(context);
                checkBox.setText(playlist.second);
                checkBox.setTextColor(ThemeUtils.getAppForegroundColor());
                checkBox.setChecked(markedIds.contains(playlist.first));
                list.addView(checkBox);
                checkBoxes.put(playlist.first, checkBox);
            }

            ScrollView scrollView = new ScrollView(context);
            scrollView.addView(list);

            new CustomDialog.Builder(context)
                    .setTitle(getTitle())
                    .addContent(scrollView, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(LIST_HEIGHT_DP)))
                    .setOkButton(() -> {
                        // Marked playlists that are not listed, such as the playlists marked
                        // with the menu of a playlist that is not the user's, stay marked.
                        Set<String> ids = new LinkedHashSet<>(markedIds);
                        for (Map.Entry<String, CheckBox> entry : checkBoxes.entrySet()) {
                            if (entry.getValue().isChecked()) {
                                ids.add(entry.getKey());
                            } else {
                                ids.remove(entry.getKey());
                            }
                        }
                        HideMusicPlaylistsPatch.setMarkedIds(ids);
                        updateSummary();
                    })
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }
}
