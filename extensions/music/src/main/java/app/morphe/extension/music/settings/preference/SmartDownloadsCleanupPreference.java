/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Cleanup of Smart downloads: previews and runs the cleanup, removes or protects songs, and removes all songs.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsCleanupPreference extends SmartDownloadsPreference {

    public SmartDownloadsCleanupPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        super.onClick();
        Context context = getContext();
        String[] options = {
                str("morphe_music_smart_downloads_clear_opt_preview"),
                str("morphe_music_smart_downloads_clear_opt_select"),
                str("morphe_music_smart_downloads_clear_opt_protect"),
                str("morphe_music_smart_downloads_clear_opt_all")
        };

        CustomDialogListPreference.createActionListDialog(context, str("morphe_music_smart_downloads_clear_title"),
                options, which -> {
                    switch (which) {
                        case 0 -> showCleanupPreview(context, () -> {});
                        case 1 -> showSongBySongDelete(context);
                        case 2 -> showProtectToggleDialog(context);
                        case 3 -> confirmClearAll(context);
                    }
                }).show();
    }

    /**
     * @param onCleaned Called after songs were removed.
     */
    public static void showCleanupPreview(Context context, Runnable onCleaned) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> candidates = manager.getCleanupCandidates();
        if (candidates.isEmpty()) {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_music_smart_downloads_preview_title"))
                    .setMessage(str("morphe_music_smart_downloads_preview_empty"))
                    .setOkButton()
                    .show();
            return;
        }

        StringBuilder sb = new StringBuilder();
        for (SmartDownloadTrack t : candidates) {
            sb.append("- ").append(t.displayName())
                    .append(" (").append(t.recommendationScore).append(")\n");
        }

        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_preview_candidates_title", candidates.size()))
                .setMessage(sb.toString())
                .setOkButton(str("morphe_music_smart_downloads_preview_run"), () -> {
                    final int removed = manager.runManualCleanup();
                    Utils.showToastShort(removed < 0
                            ? str("morphe_music_smart_downloads_remove_unavailable")
                            : str("morphe_music_smart_downloads_preview_cleaned", removed));
                    onCleaned.run();
                })
                .setCancelButton()
                .show();
    }

    private void showSongBySongDelete(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        if (tracks.isEmpty()) {
            Utils.showToastShort(str("morphe_music_smart_downloads_no_tracks"));
            return;
        }

        List<MultiChoiceDialog.Choice> choices = new ArrayList<>(tracks.size());
        for (SmartDownloadTrack t : tracks) {
            StringBuilder label = new StringBuilder(t.displayName());
            if (t.isPinned) label.append(" [").append(str("morphe_music_smart_downloads_tag_pinned")).append("]");
            if (t.isProtected) label.append(" [").append(str("morphe_music_smart_downloads_tag_protected")).append("]");
            choices.add(new MultiChoiceDialog.Choice(t.videoId, label.toString()));
        }

        new MultiChoiceDialog.Builder(context, str("morphe_music_smart_downloads_delete_selected_title"),
                choices, List.of())
                .setSaveText(str("morphe_music_smart_downloads_delete_selected_btn"))
                .setOnSave(selected -> {
                    for (String videoId : selected) {
                        if (!manager.deleteTrack(videoId)) {
                            Utils.showToastShort(str("morphe_music_smart_downloads_remove_unavailable"));
                            return;
                        }
                    }
                    Utils.showToastShort(str("morphe_music_smart_downloads_removed_count", selected.size()));
                })
                .show();
    }

    private void showProtectToggleDialog(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        if (tracks.isEmpty()) {
            Utils.showToastShort(str("morphe_music_smart_downloads_no_tracks"));
            return;
        }

        List<MultiChoiceDialog.Choice> choices = new ArrayList<>(tracks.size());
        List<String> protectedIds = new ArrayList<>();
        for (SmartDownloadTrack t : tracks) {
            choices.add(new MultiChoiceDialog.Choice(t.videoId, t.isPinned
                    ? t.displayName() + " [" + str("morphe_music_smart_downloads_tag_pinned") + "]"
                    : t.displayName()));
            if (t.isProtected) protectedIds.add(t.videoId);
        }

        new MultiChoiceDialog.Builder(context, str("morphe_music_smart_downloads_protect_title"),
                choices, protectedIds)
                .setSaveText(str("morphe_music_smart_downloads_done"))
                .setOnSave(selected -> {
                    for (SmartDownloadTrack t : tracks) {
                        final boolean protect = selected.contains(t.videoId);
                        if (t.isProtected != protect) {
                            manager.toggleProtected(t.videoId);
                            t.isProtected = protect;
                        }
                    }
                })
                .show();
    }

    private void confirmClearAll(Context context) {
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_confirm_clear_title"))
                .setMessage(str("morphe_music_smart_downloads_confirm_clear_msg"))
                .setOkButton(str("morphe_music_smart_downloads_clear_btn"), () ->
                        Utils.showToastShort(SmartDownloadsManager.getInstance().resetNow()
                                ? str("morphe_music_smart_downloads_cleared_toast")
                                : str("morphe_music_smart_downloads_remove_unavailable")))
                .setCancelButton()
                .show();
    }
}
