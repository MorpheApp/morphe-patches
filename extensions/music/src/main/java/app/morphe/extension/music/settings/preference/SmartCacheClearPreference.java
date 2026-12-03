package app.morphe.extension.music.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.widget.Toast;

import java.util.List;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;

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
                "Preview Cleanup Candidates",
                "Remove Selected Tracks (Song-by-Song)",
                "Protect / Unprotect Tracks",
                "Clear All Non-Protected Tracks"
        };

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Cleanup & Cache Controls")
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
                    .setTitle("Cleanup Preview")
                    .setMessage("No tracks currently qualify for automatic cleanup.")
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }

        StringBuilder sb = new StringBuilder();
        for (SmartDownloadTrack t : candidates) {
            sb.append("• ").append(t.displayName())
                    .append(" (★").append(t.recommendationScore).append(")\n");
        }

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Cleanup Candidates (" + candidates.size() + ")")
                .setMessage(sb.toString())
                .setPositiveButton("Run Cleanup Now", (d, w) -> {
                    int removed = manager.runManualCleanupNow();
                    Toast.makeText(context, "Cleaned " + removed + " track(s)", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSongBySongDelete(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        if (tracks.isEmpty()) {
            Toast.makeText(context, "No tracks in Smart Cache", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] names = new String[tracks.size()];
        boolean[] checked = new boolean[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            SmartDownloadTrack t = tracks.get(i);
            names[i] = t.displayName() + (t.isPinned ? " 📌" : "") + (t.isProtected ? " 🛡" : "");
        }

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Remove Selected Tracks")
                .setMultiChoiceItems(names, checked, (d, idx, isChecked) -> checked[idx] = isChecked)
                .setPositiveButton("Delete Selected", (d, w) -> {
                    int deleted = 0;
                    for (int i = 0; i < tracks.size(); i++) {
                        if (checked[i]) {
                            manager.deleteSingleTrack(tracks.get(i).videoId);
                            deleted++;
                        }
                    }
                    Toast.makeText(context, "Removed " + deleted + " song(s)", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showProtectToggleDialog(Context context) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
        if (tracks.isEmpty()) {
            Toast.makeText(context, "No tracks in Smart Cache", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] names = new String[tracks.size()];
        boolean[] checked = new boolean[tracks.size()];
        for (int i = 0; i < tracks.size(); i++) {
            SmartDownloadTrack t = tracks.get(i);
            names[i] = t.displayName() + (t.isPinned ? " 📌" : "");
            checked[i] = t.isProtected;
        }

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Protect / Unprotect Tracks")
                .setMultiChoiceItems(names, checked, (d, idx, isChecked) -> {
                    SmartDownloadTrack t = tracks.get(idx);
                    if (t.isProtected != isChecked) {
                        manager.toggleProtected(t.videoId);
                        t.isProtected = isChecked;
                    }
                })
                .setPositiveButton("Done", null)
                .show();
    }

    private void confirmClearAll(Context context) {
        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Clear All Non-Protected?")
                .setMessage("Pinned and manually protected songs will be kept safe.")
                .setPositiveButton("Clear", (d, w) -> {
                    SmartDownloadsManager.getInstance().rePersonalizeNow();
                    Toast.makeText(context, "Smart Cache cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
