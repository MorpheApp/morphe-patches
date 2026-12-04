/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.widget.Toast;

import java.util.List;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;

/**
 * Provides manual cleanup preview, song-by-song removal, protection toggles, and cache reset.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SmartCacheClearPreference extends Preference {

    public SmartCacheClearPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        super.onClick();
        Context context = getContext();
        String[] options = {
                str("morphe_smart_downloads_clear_opt_preview"),
                str("morphe_smart_downloads_clear_opt_select"),
                str("morphe_smart_downloads_clear_opt_protect"),
                str("morphe_smart_downloads_clear_opt_all")
        };

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(str("morphe_smart_downloads_clear_title"))
                .setItems(options, (d, which) -> {
                    switch (which) {
                        case 0 -> showCleanupPreview(context);
                        case 1 -> showSongBySongDelete(context);
                        case 2 -> showProtectToggleDialog(context);
                        case 3 -> confirmClearAll(context);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCleanupPreview(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> candidates = manager.previewCleanupCandidates();
        if (candidates.isEmpty()) {
            new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(str("morphe_smart_downloads_preview_title"))
                    .setMessage(str("morphe_smart_downloads_preview_empty"))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }

        StringBuilder sb = new StringBuilder();
        for (SmartDownloadTrack t : candidates) {
            sb.append("- ").append(t.displayName())
                    .append(" (").append(t.recommendationScore).append(")\n");
        }

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(str("morphe_smart_downloads_preview_candidates_title", candidates.size()))
                .setMessage(sb.toString())
                .setPositiveButton(str("morphe_smart_downloads_preview_run"), (d, w) -> {
                    final int removed = manager.runManualCleanupNow();
                    Toast.makeText(context,
                            str("morphe_smart_downloads_preview_cleaned", removed),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSongBySongDelete(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        if (tracks.isEmpty()) {
            Toast.makeText(context, str("morphe_smart_downloads_no_tracks"), Toast.LENGTH_SHORT).show();
            return;
        }

        String[] names = new String[tracks.size()];
        boolean[] checked = new boolean[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            SmartDownloadTrack t = tracks.get(i);
            StringBuilder label = new StringBuilder(t.displayName());
            if (t.isPinned) label.append(" [").append(str("morphe_smart_downloads_tag_pinned")).append("]");
            if (t.isProtected) label.append(" [").append(str("morphe_smart_downloads_tag_protected")).append("]");
            names[i] = label.toString();
        }

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(str("morphe_smart_downloads_delete_selected_title"))
                .setMultiChoiceItems(names, checked, (d, idx, isChecked) -> checked[idx] = isChecked)
                .setPositiveButton(str("morphe_smart_downloads_delete_selected_btn"), (d, w) -> {
                    int deleted = 0;
                    for (int i = 0; i < tracks.size(); i++) {
                        if (checked[i]) {
                            manager.deleteSingleTrack(tracks.get(i).videoId);
                            deleted++;
                        }
                    }
                    Toast.makeText(context,
                            str("morphe_smart_downloads_removed_count", deleted),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showProtectToggleDialog(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        if (tracks.isEmpty()) {
            Toast.makeText(context, str("morphe_smart_downloads_no_tracks"), Toast.LENGTH_SHORT).show();
            return;
        }

        String[] names = new String[tracks.size()];
        boolean[] checked = new boolean[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            SmartDownloadTrack t = tracks.get(i);
            names[i] = t.isPinned
                    ? t.displayName() + " [" + str("morphe_smart_downloads_tag_pinned") + "]"
                    : t.displayName();
            checked[i] = t.isProtected;
        }

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(str("morphe_smart_downloads_protect_title"))
                .setMultiChoiceItems(names, checked, (d, idx, isChecked) -> {
                    SmartDownloadTrack t = tracks.get(idx);
                    if (t.isProtected != isChecked) {
                        manager.toggleProtected(t.videoId);
                        t.isProtected = isChecked;
                    }
                })
                .setPositiveButton(str("morphe_smart_downloads_done"), null)
                .show();
    }

    private void confirmClearAll(Context context) {
        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(str("morphe_smart_downloads_confirm_clear_title"))
                .setMessage(str("morphe_smart_downloads_confirm_clear_msg"))
                .setPositiveButton(str("morphe_smart_downloads_clear_btn"), (d, w) -> {
                    SmartDownloadsManager.getInstance().rePersonalizeNow();
                    Toast.makeText(context, str("morphe_smart_downloads_cleared_toast"), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
