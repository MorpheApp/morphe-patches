package app.morphe.extension.music.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadStore;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadWorker;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;

@SuppressWarnings({"deprecation", "unused"})
public class SmartCacheStatusPreference extends Preference {

    private static final int TAB_TRACKS = 0;
    private static final int TAB_OVERVIEW = 1;
    private static final int TAB_ACTIVITY = 2;
    private static final int TAB_INSIGHTS = 3;

    private static final int SORT_SCORE = 0;
    private static final int SORT_PLAYS = 1;
    private static final int SORT_RECENT = 2;
    private static final int SORT_SIZE = 3;

    public SmartCacheStatusPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSummary(SmartDownloadsManager.getInstance().getStatusSummary());
    }

    @Override
    protected void onClick() {
        super.onClick();
        showDashboard();
    }

    private void showDashboard() {
        Context context = getContext();
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        manager.syncWithOfflineStorage();
        setSummary(manager.getStatusSummary());

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 6));

        TextView header = new TextView(context);
        header.setText(manager.getStatusSummary() + " • " + manager.getPendingCount() + " pending");
        header.setTextColor(0xFF81C784);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.setPadding(0, 0, 0, dp(context, 8));
        root.addView(header);

        HorizontalScrollView tabScroll = new HorizontalScrollView(context);
        LinearLayout tabRow = new LinearLayout(context);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabRow);
        root.addView(tabScroll);

        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(0, dp(context, 6), 0, dp(context, 6));

        EditText searchBox = new EditText(context);
        searchBox.setHint("Search title / artist...");
        searchBox.setHintTextColor(0xFF888888);
        searchBox.setTextColor(Color.WHITE);
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        searchBox.setSingleLine(true);
        searchBox.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        controls.addView(searchBox);

        Button sortBtn = new Button(context);
        sortBtn.setText("Sort: Score");
        sortBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sortBtn.setTextColor(Color.WHITE);
        sortBtn.setAllCaps(false);
        GradientDrawable sortBg = new GradientDrawable();
        sortBg.setColor(0xFF2C2C2C);
        sortBg.setCornerRadius(dp(context, 8));
        sortBtn.setBackground(sortBg);
        sortBtn.setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6));
        controls.addView(sortBtn);
        root.addView(controls);

        ListView listView = new ListView(context);
        listView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 340)));
        root.addView(listView);

        ScrollView infoScroll = new ScrollView(context);
        infoScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 340)));
        TextView infoText = new TextView(context);
        infoText.setTextColor(Color.WHITE);
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        infoText.setLineSpacing(dp(context, 3), 1f);
        infoScroll.addView(infoText);
        infoScroll.setVisibility(View.GONE);
        root.addView(infoScroll);

        final int[] state = {TAB_TRACKS, SORT_SCORE};
        List<SmartDownloadTrack> displayed = new ArrayList<>();
        TrackAdapter adapter = new TrackAdapter(context, displayed, manager);
        listView.setAdapter(adapter);

        Runnable refreshTracks = () -> {
            displayed.clear();
            String q = searchBox.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                if (q.isEmpty() || t.displayName().toLowerCase(Locale.ROOT).contains(q)) {
                    displayed.add(t);
                }
            }
            displayed.sort((a, b) -> switch (state[1]) {
                case SORT_PLAYS -> Integer.compare(b.playCount, a.playCount);
                case SORT_RECENT -> Long.compare(b.lastPlayedMs, a.lastPlayedMs);
                case SORT_SIZE -> Long.compare(b.effectiveSizeBytes(), a.effectiveSizeBytes());
                default -> Double.compare(b.recommendationScore, a.recommendationScore);
            });
            adapter.notifyDataSetChanged();
            header.setText(manager.getStatusSummary() + " • " + manager.getPendingCount() + " pending");
            setSummary(manager.getStatusSummary());
        };

        Button btnTracks = makeTabBtn(context, "Tracks");
        Button btnOverview = makeTabBtn(context, "Overview");
        Button btnActivity = makeTabBtn(context, "Activity");
        Button btnInsights = makeTabBtn(context, "Insights");
        tabRow.addView(btnTracks);
        tabRow.addView(btnOverview);
        tabRow.addView(btnActivity);
        tabRow.addView(btnInsights);

        Runnable updateTabUi = () -> {
            boolean isTracks = state[0] == TAB_TRACKS;
            controls.setVisibility(isTracks ? View.VISIBLE : View.GONE);
            listView.setVisibility(isTracks ? View.VISIBLE : View.GONE);
            infoScroll.setVisibility(isTracks ? View.GONE : View.VISIBLE);

            btnTracks.setTextColor(state[0] == TAB_TRACKS ? 0xFF81C784 : Color.WHITE);
            btnOverview.setTextColor(state[0] == TAB_OVERVIEW ? 0xFF81C784 : Color.WHITE);
            btnActivity.setTextColor(state[0] == TAB_ACTIVITY ? 0xFF81C784 : Color.WHITE);
            btnInsights.setTextColor(state[0] == TAB_INSIGHTS ? 0xFF81C784 : Color.WHITE);

            if (isTracks) {
                refreshTracks.run();
            } else if (state[0] == TAB_OVERVIEW) {
                infoText.setText(buildOverviewText(manager));
            } else if (state[0] == TAB_ACTIVITY) {
                infoText.setText(buildActivityText(manager));
            } else if (state[0] == TAB_INSIGHTS) {
                infoText.setText(buildInsightsText(manager));
            }
        };

        btnTracks.setOnClickListener(v -> { state[0] = TAB_TRACKS; updateTabUi.run(); });
        btnOverview.setOnClickListener(v -> { state[0] = TAB_OVERVIEW; updateTabUi.run(); });
        btnActivity.setOnClickListener(v -> { state[0] = TAB_ACTIVITY; updateTabUi.run(); });
        btnInsights.setOnClickListener(v -> { state[0] = TAB_INSIGHTS; updateTabUi.run(); });

        sortBtn.setOnClickListener(v -> {
            state[1] = (state[1] + 1) % 4;
            String[] names = {"Score", "Plays", "Recent", "Size"};
            sortBtn.setText("Sort: " + names[state[1]]);
            refreshTracks.run();
        });

        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { refreshTracks.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        listView.setOnItemClickListener((p, v, pos, id) -> {
            if (pos >= 0 && pos < displayed.size()) {
                showTrackActions(context, displayed.get(pos), refreshTracks);
            }
        });

        updateTabUi.run();

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Smart Cache Insights")
                .setView(root)
                .setNeutralButton("Backup", (d, w) -> {
                    String path = manager.exportBackup();
                    Toast.makeText(context, path != null ? "Saved: " + path : "Backup failed", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Restore", (d, w) -> {
                    SmartDownloadStore.RestoreResult res = manager.importBackupAndRevalidate();
                    String msg = res != null
                            ? "Restored " + res.restoredCount + " tracks (" + res.requeueVideoIds.size() + " queued)"
                            : "No valid backup file found";
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show();
                    setSummary(manager.getStatusSummary());
                })
                .setPositiveButton("Close", null)
                .show();
    }

    private void showTrackActions(Context context, SmartDownloadTrack track, Runnable onChanged) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        String pinLabel = track.isPinned ? "Unpin Track" : "Pin Track";
        String protectLabel = track.isProtected ? "Unprotect Track" : "Protect Track (Manual)";
        String[] actions = {pinLabel, protectLabel, "Cache Now (Critical Priority)", "Exclude & Remove", "Delete Track"};

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(track.displayName())
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0 -> {
                            boolean p = manager.togglePin(track.videoId, track.title, track.artist);
                            Toast.makeText(context, p ? "Pinned" : "Unpinned", Toast.LENGTH_SHORT).show();
                        }
                        case 1 -> {
                            boolean pr = manager.toggleProtected(track.videoId);
                            Toast.makeText(context, pr ? "Protected" : "Unprotected", Toast.LENGTH_SHORT).show();
                        }
                        case 2 -> {
                            manager.requestExplicitDownload(track.videoId);
                            Toast.makeText(context, "Queued with Critical priority", Toast.LENGTH_SHORT).show();
                        }
                        case 3 -> {
                            manager.excludeTrack(track.videoId);
                            Toast.makeText(context, "Excluded", Toast.LENGTH_SHORT).show();
                        }
                        case 4 -> {
                            manager.deleteSingleTrack(track.videoId);
                            Toast.makeText(context, "Deleted", Toast.LENGTH_SHORT).show();
                        }
                    }
                    onChanged.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static String buildOverviewText(SmartDownloadsManager manager) {
        List<SmartDownloadTrack> all = manager.getAllTracksSorted();
        int cached = 0, downloading = 0, pinned = 0, prot = 0, liked = 0, failed = 0;
        for (SmartDownloadTrack t : all) {
            if (t.isCached) cached++;
            if (t.isDownloading) downloading++;
            if (t.isPinned) pinned++;
            if (t.isProtected) prot++;
            if (t.isLiked) liked++;
            if (!t.failureReason.isEmpty()) failed++;
        }
        long usedMb = manager.getUsedStorageBytes() / (1024L * 1024L);
        long maxMb = manager.getMaxStorageBytes() / (1024L * 1024L);
        long remMb = manager.getRemainingStorageBytes() / (1024L * 1024L);
        long devMb = SmartCleanupEngine.getAvailableDeviceBytes() / (1024L * 1024L);
        int cleanupCount = manager.previewCleanupCandidates().size();

        return "CACHE OVERVIEW\n"
                + "• Verified Cached: " + cached + " / " + SmartDownloadsManager.getMaxCapacity() + "\n"
                + "• Downloading: " + downloading + "\n"
                + "• Pinned / Protected: " + pinned + " pinned, " + prot + " protected\n"
                + "• Liked Tracked: " + liked + "\n"
                + "• Pending Queue: " + manager.getPendingCount() + "\n"
                + "• Failed Downloads: " + failed + "\n\n"
                + "STORAGE INSIGHTS\n"
                + "• Estimated Cache Used: " + usedMb + " MB\n"
                + "• Configured Budget: " + maxMb + " MB (" + SmartDownloadsManager.getOptimizationMode() + ")\n"
                + "• Remaining Budget: " + remMb + " MB\n"
                + "• Device Free Space: " + devMb + " MB\n"
                + "• Cleanup Mode: " + SmartDownloadsManager.getCleanupMode() + "\n"
                + "• Eligible for Cleanup: " + cleanupCount + " song(s)";
    }

    private static String buildActivityText(SmartDownloadsManager manager) {
        List<SmartDownloadStore.ActivityEvent> events = manager.getActivityLog();
        if (events.isEmpty()) return "No recent cache activity recorded yet.";
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(30, events.size());
        for (int i = 0; i < limit; i++) {
            SmartDownloadStore.ActivityEvent e = events.get(i);
            sb.append("[").append(e.type).append("] ").append(fmt.format(new Date(e.timestampMs))).append("\n")
                    .append(e.label).append(" — ").append(e.detail).append("\n\n");
        }
        return sb.toString();
    }

    private static String buildInsightsText(SmartDownloadsManager manager) {
        List<SmartDownloadTrack> all = manager.getAllTracksSorted();
        int threshold = SmartDownloadsManager.getPlayThreshold();
        StringBuilder sb = new StringBuilder();

        sb.append("TOP SCORING & MOST PLAYED\n");
        List<SmartDownloadTrack> byPlays = new ArrayList<>(all);
        byPlays.sort((a, b) -> Integer.compare(b.playCount, a.playCount));
        for (int i = 0; i < Math.min(8, byPlays.size()); i++) {
            SmartDownloadTrack t = byPlays.get(i);
            sb.append("• ").append(t.displayName())
                    .append(" (").append(t.playCount).append(" plays, ★").append(t.recommendationScore).append(")\n");
        }

        sb.append("\nAPPROACHING THRESHOLD\n");
        int appCount = 0;
        for (SmartDownloadTrack t : all) {
            if (!t.isCached && !t.isExcluded && t.playCount > 0 && t.playCount < threshold) {
                sb.append("• ").append(t.displayName())
                        .append(" (").append(t.playCount).append("/").append(threshold).append(")\n");
                appCount++;
                if (appCount >= 8) break;
            }
        }
        if (appCount == 0) sb.append("• None right now\n");

        sb.append("\nPENDING PRIORITY QUEUE\n");
        List<SmartDownloadWorker.QueueItem> q = manager.getPendingQueue();
        if (q.isEmpty()) {
            sb.append("• Queue is empty\n");
        } else {
            for (SmartDownloadWorker.QueueItem item : q) {
                sb.append("• ").append(item.videoId).append(" [Prio ").append(item.priority)
                        .append(", ★").append(item.score).append("]\n");
            }
        }
        return sb.toString();
    }

    private static Button makeTabBtn(Context c, String title) {
        Button b = new Button(c);
        b.setText(title);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(Color.WHITE);
        return b;
    }

    private static int dp(Context c, int dp) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics());
    }

    private static final class TrackAdapter extends BaseAdapter {
        private final Context context;
        private final List<SmartDownloadTrack> tracks;
        private final SmartDownloadsManager manager;

        TrackAdapter(Context context, List<SmartDownloadTrack> tracks, SmartDownloadsManager manager) {
            this.context = context;
            this.tracks = tracks;
            this.manager = manager;
        }

        @Override public int getCount() { return tracks.size(); }
        @Override public Object getItem(int pos) { return tracks.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8));

            SmartDownloadTrack t = tracks.get(position);
            int threshold = SmartDownloadsManager.getPlayThreshold();

            ImageView thumb = new ImageView(context);
            int size = dp(context, 44);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(dp(context, 10));
            thumb.setLayoutParams(lp);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF2C2C2C);
            bg.setCornerRadius(dp(context, 6));
            thumb.setBackground(bg);
            thumb.setClipToOutline(true);

            File f = manager.getThumbnailFile(t.videoId);
            if (f != null && f.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (bmp != null) thumb.setImageBitmap(bmp);
            }
            row.addView(thumb);

            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView title = new TextView(context);
            title.setText(t.displayName());
            title.setTextColor(Color.WHITE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(title);

            String statusLabel = t.isCached ? "Cached"
                    : (t.isDownloading ? "Downloading…" : (t.playCount + "/" + threshold + " plays"));
            StringBuilder meta = new StringBuilder();
            meta.append(statusLabel).append(" • ★").append(t.recommendationScore);
            if (t.isPinned) meta.append(" • 📌");
            if (t.isProtected) meta.append(" • 🛡");
            if (t.isLiked) meta.append(" • ❤");
            if (!t.failureReason.isEmpty()) meta.append(" • ⚠ ").append(t.failureReason);

            TextView sub = new TextView(context);
            sub.setText(meta.toString());
            int color = !t.failureReason.isEmpty() ? 0xFFE57373
                    : (t.isDownloading ? 0xFF4FC3F7
                    : (t.isEvictionProtected() ? 0xFFFFB74D
                    : (t.isCached ? 0xFF81C784 : 0xFFB0B0B0)));
            sub.setTextColor(color);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            col.addView(sub);

            row.addView(col);
            return row;
        }
    }
}
