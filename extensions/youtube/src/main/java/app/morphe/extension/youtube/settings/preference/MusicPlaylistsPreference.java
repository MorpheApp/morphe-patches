/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6056
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.patches.SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.Pair;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.youtube.patches.HideMusicPlaylistsPatch;
import app.morphe.extension.youtube.patches.utils.requests.GetPlaylistsRequest;

/**
 * Selects the playlists of the user that are music playlists.
 */
@SuppressWarnings({"unused", "deprecation"})
public class MusicPlaylistsPreference extends Preference {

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
        // The playlists of the user are listed as the playlists a video or playlist can be saved to.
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
            Set<String> markedIds = HideMusicPlaylistsPatch.getMarkedIds();
            List<MultiChoiceDialog.Choice> choices = new ArrayList<>(playlists.size());
            List<String> picked = new ArrayList<>();
            for (Pair<String, String> playlist : playlists) {
                choices.add(new MultiChoiceDialog.Choice(playlist.first, playlist.second));
                if (markedIds.contains(playlist.first)) {
                    picked.add(playlist.first);
                }
            }

            new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, picked)
                    .setOnSave(selected -> {
                        // Marked playlists that are not listed, such as the playlists marked
                        // with the menu of a playlist that is not the user's, stay marked.
                        Set<String> ids = new LinkedHashSet<>(markedIds);
                        for (MultiChoiceDialog.Choice choice : choices) {
                            ids.remove(choice.value());
                        }
                        ids.addAll(selected);
                        HideMusicPlaylistsPatch.setMarkedIds(ids);
                        updateSummary();
                    })
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }
}
