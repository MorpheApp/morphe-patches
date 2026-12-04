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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.view.animation.AnimationSet;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LayoutAnimationController;
import android.view.animation.TranslateAnimation;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadStore;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadWorker;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Status of Smart downloads: the tracks, an overview, the activity log and insights, and the backup.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsStatusPreference extends SmartDownloadsPreference {

    private static final int TAB_TRACKS = 0;
    private static final int TAB_OVERVIEW = 1;
    private static final int TAB_ACTIVITY = 2;
    private static final int TAB_INSIGHTS = 3;

    private static final int SORT_SCORE = 0;
    private static final int SORT_PLAYS = 1;
    private static final int SORT_RECENT = 2;
    private static final int SORT_SIZE = 3;
    private static final int SORT_MODE_COUNT = 4;

    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final int LIST_HEIGHT_DP = 340;
    private static final int THUMB_SIZE_DP = 44;
    private static final int THUMB_RADIUS_DP = 6;
    private static final int SORT_RADIUS_DP = 8;

    private static final int COLOR_ACCENT_GREEN = 0xFF81C784;
    private static final int COLOR_ACCENT_BLUE = 0xFF4FC3F7;
    private static final int COLOR_ACCENT_AMBER = 0xFFFFB74D;
    private static final int COLOR_ACCENT_RED = 0xFFE57373;
    private static final int COLOR_MUTED_TEXT = 0xFFB0B0B0;
    private static final int COLOR_HINT_TEXT = 0xFF888888;
    private static final int COLOR_SURFACE_DARK = 0xFF2C2C2C;

    private static final long ENTRANCE_ANIM_MS = 220L;
    private static final long TAB_FADE_MS = 160L;
    private static final long ROW_ANIM_MS = 180L;
    private static final float ROW_CASCADE_DELAY = 0.10f;
    private static final float ROW_SLIDE_Y_FRACTION = 0.20f;
    private static final int SLIDE_OFFSET_DP = 14;
    private static final int MAX_ACTIVITY_DISPLAY = 30;
    private static final int MAX_INSIGHTS_ITEMS = 8;

    public SmartDownloadsStatusPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onSmartDownloadsEnabled() {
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
        root.setAlpha(0f);
        root.setTranslationY(dp(context, SLIDE_OFFSET_DP));

        TextView header = new TextView(context);
        header.setText(str("morphe_music_smart_downloads_header_summary",
                manager.getStatusSummary(), manager.getPendingCount()));
        header.setTextColor(COLOR_ACCENT_GREEN);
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
        searchBox.setHint(str("morphe_music_smart_downloads_search_hint"));
        searchBox.setHintTextColor(COLOR_HINT_TEXT);
        searchBox.setTextColor(Color.WHITE);
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        searchBox.setSingleLine(true);
        searchBox.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        controls.addView(searchBox);

        Button sortBtn = new Button(context);
        sortBtn.setText(str("morphe_music_smart_downloads_sort_prefix", str("morphe_music_smart_downloads_sort_score")));
        sortBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sortBtn.setTextColor(Color.WHITE);
        sortBtn.setAllCaps(false);
        GradientDrawable sortBg = new GradientDrawable();
        sortBg.setColor(COLOR_SURFACE_DARK);
        sortBg.setCornerRadius(dp(context, SORT_RADIUS_DP));
        sortBtn.setBackground(sortBg);
        sortBtn.setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6));
        controls.addView(sortBtn);
        root.addView(controls);

        ListView listView = new ListView(context);
        listView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, LIST_HEIGHT_DP)));
        listView.setLayoutAnimation(createRowCascadeAnimation());
        root.addView(listView);

        ScrollView infoScroll = new ScrollView(context);
        infoScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, LIST_HEIGHT_DP)));
        TextView infoText = new TextView(context);
        infoText.setTextColor(Color.WHITE);
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        infoText.setLineSpacing(dp(context, 3), 1f);
        infoScroll.addView(infoText);
        infoScroll.setVisibility(View.GONE);
        root.addView(infoScroll);

        int[] state = {TAB_TRACKS, SORT_SCORE};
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
            header.setText(str("morphe_music_smart_downloads_header_summary",
                    manager.getStatusSummary(), manager.getPendingCount()));
            setSummary(manager.getStatusSummary());
        };

        Button btnTracks = makeTabBtn(context, str("morphe_music_smart_downloads_tab_tracks"));
        Button btnOverview = makeTabBtn(context, str("morphe_music_smart_downloads_tab_overview"));
        Button btnActivity = makeTabBtn(context, str("morphe_music_smart_downloads_tab_activity"));
        Button btnInsights = makeTabBtn(context, str("morphe_music_smart_downloads_tab_insights"));
        tabRow.addView(btnTracks);
        tabRow.addView(btnOverview);
        tabRow.addView(btnActivity);
        tabRow.addView(btnInsights);

        Runnable updateTabUi = () -> {
            final boolean isTracks = state[0] == TAB_TRACKS;
            controls.setVisibility(isTracks ? View.VISIBLE : View.GONE);
            listView.setVisibility(isTracks ? View.VISIBLE : View.GONE);
            infoScroll.setVisibility(isTracks ? View.GONE : View.VISIBLE);

            styleTabBtn(context, btnTracks, state[0] == TAB_TRACKS);
            styleTabBtn(context, btnOverview, state[0] == TAB_OVERVIEW);
            styleTabBtn(context, btnActivity, state[0] == TAB_ACTIVITY);
            styleTabBtn(context, btnInsights, state[0] == TAB_INSIGHTS);

            if (isTracks) {
                refreshTracks.run();
                listView.startLayoutAnimation();
            } else {
                if (state[0] == TAB_OVERVIEW) {
                    infoText.setText(buildOverviewText(manager));
                } else if (state[0] == TAB_ACTIVITY) {
                    infoText.setText(buildActivityText(manager));
                } else if (state[0] == TAB_INSIGHTS) {
                    infoText.setText(buildInsightsText(manager));
                }
                animateFadeIn(infoScroll);
            }
        };

        btnTracks.setOnClickListener(v -> { state[0] = TAB_TRACKS; updateTabUi.run(); });
        btnOverview.setOnClickListener(v -> { state[0] = TAB_OVERVIEW; updateTabUi.run(); });
        btnActivity.setOnClickListener(v -> { state[0] = TAB_ACTIVITY; updateTabUi.run(); });
        btnInsights.setOnClickListener(v -> { state[0] = TAB_INSIGHTS; updateTabUi.run(); });

        sortBtn.setOnClickListener(v -> {
            state[1] = (state[1] + 1) % SORT_MODE_COUNT;
            String[] names = {
                    str("morphe_music_smart_downloads_sort_score"),
                    str("morphe_music_smart_downloads_sort_plays"),
                    str("morphe_music_smart_downloads_sort_recent"),
                    str("morphe_music_smart_downloads_sort_size")
            };
            sortBtn.setText(str("morphe_music_smart_downloads_sort_prefix", names[state[1]]));
            refreshTracks.run();
            listView.startLayoutAnimation();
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
                .setTitle(str("morphe_music_smart_downloads_dashboard_title"))
                .setView(root)
                .setNeutralButton(str("morphe_music_smart_downloads_btn_backup"), (d, w) -> {
                    String path = manager.exportBackup();
                    Utils.showToastLong(path != null
                            ? str("morphe_music_smart_downloads_backup_saved", path)
                            : str("morphe_music_smart_downloads_backup_failed"));
                })
                .setNegativeButton(str("morphe_music_smart_downloads_btn_restore"), (d, w) -> {
                    SmartDownloadStore.RestoreResult res = manager.importBackup();
                    Utils.showToastLong(res != null
                            ? str("morphe_music_smart_downloads_restore_ok", res.restoredCount, res.requeueVideoIds.size())
                            : str("morphe_music_smart_downloads_restore_none"));
                    setSummary(manager.getStatusSummary());
                })
                .setPositiveButton(str("morphe_music_smart_downloads_btn_close"), null)
                .show();

        root.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(ENTRANCE_ANIM_MS)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void showTrackActions(Context context, SmartDownloadTrack track, Runnable onChanged) {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        String pinLabel = str(track.isPinned
                ? "morphe_music_smart_downloads_action_unpin"
                : "morphe_music_smart_downloads_action_pin");
        String protectLabel = str(track.isProtected
                ? "morphe_music_smart_downloads_action_unprotect"
                : "morphe_music_smart_downloads_action_protect");
        String[] actions = {
                pinLabel,
                protectLabel,
                str("morphe_music_smart_downloads_action_cache_now"),
                str("morphe_music_smart_downloads_action_exclude"),
                str("morphe_music_smart_downloads_action_delete")
        };

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(track.displayName())
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0 -> Utils.showToastShort(str(manager.togglePin(track.videoId, track.title, track.artist)
                                ? "morphe_music_smart_downloads_toast_pinned"
                                : "morphe_music_smart_downloads_toast_unpinned"));
                        case 1 -> Utils.showToastShort(str(manager.toggleProtected(track.videoId)
                                ? "morphe_music_smart_downloads_toast_protected"
                                : "morphe_music_smart_downloads_toast_unprotected"));
                        case 2 -> {
                            manager.requestDownload(track.videoId);
                            Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
                        }
                        case 3 -> Utils.showToastShort(str(manager.excludeTrack(track.videoId)
                                ? "morphe_music_smart_downloads_toast_excluded"
                                : "morphe_music_smart_downloads_remove_unavailable"));
                        case 4 -> Utils.showToastShort(str(manager.deleteTrack(track.videoId)
                                ? "morphe_music_smart_downloads_toast_deleted"
                                : "morphe_music_smart_downloads_remove_unavailable"));
                    }
                    onChanged.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static String buildOverviewText(SmartDownloadsManager manager) {
        List<SmartDownloadTrack> all = manager.getAllTracksSorted();
        int cached = 0;
        int downloading = 0;
        int pinned = 0;
        int prot = 0;
        int liked = 0;
        int failed = 0;
        for (SmartDownloadTrack t : all) {
            if (t.isCached) cached++;
            if (t.isDownloading) downloading++;
            if (t.isPinned) pinned++;
            if (t.isProtected) prot++;
            if (t.isLiked) liked++;
            if (!t.failureReason.isEmpty()) failed++;
        }
        final long usedMb = manager.getUsedStorageBytes() / BYTES_PER_MB;
        final long maxMb = manager.getMaxStorageBytes() / BYTES_PER_MB;
        final long remMb = manager.getRemainingStorageBytes() / BYTES_PER_MB;
        final long devMb = manager.getAvailableDeviceBytes() / BYTES_PER_MB;
        final int cleanupCount = manager.getCleanupCandidates().size();

        return str("morphe_music_smart_downloads_overview_text",
                cached,
                SmartDownloadsManager.getMaxSongs(),
                downloading,
                pinned,
                prot,
                liked,
                manager.getPendingCount(),
                failed,
                usedMb,
                maxMb,
                str("morphe_music_smart_downloads_storage_mode_entry_"
                        + Settings.SMART_DOWNLOADS_STORAGE_MODE.get().name().toLowerCase(Locale.ROOT)),
                remMb,
                devMb,
                str("morphe_music_smart_downloads_cleanup_mode_entry_"
                        + Settings.SMART_DOWNLOADS_CLEANUP_MODE.get().name().toLowerCase(Locale.ROOT)),
                cleanupCount);
    }

    private static String buildActivityText(SmartDownloadsManager manager) {
        List<SmartDownloadStore.ActivityEvent> events = manager.getActivityLog();
        if (events.isEmpty()) return str("morphe_music_smart_downloads_activity_empty");
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        final int limit = Math.min(MAX_ACTIVITY_DISPLAY, events.size());
        for (int i = 0; i < limit; i++) {
            SmartDownloadStore.ActivityEvent e = events.get(i);
            sb.append("[").append(e.type).append("] ").append(fmt.format(new Date(e.timestampMs))).append("\n")
                    .append(e.label).append(" - ").append(e.detail).append("\n\n");
        }
        return sb.toString();
    }

    private static String buildInsightsText(SmartDownloadsManager manager) {
        List<SmartDownloadTrack> all = manager.getAllTracksSorted();
        final int threshold = SmartDownloadsManager.getPlayThreshold();
        StringBuilder sb = new StringBuilder();

        sb.append(str("morphe_music_smart_downloads_insights_top")).append("\n");
        List<SmartDownloadTrack> byPlays = new ArrayList<>(all);
        byPlays.sort((a, b) -> Integer.compare(b.playCount, a.playCount));
        for (int i = 0; i < Math.min(MAX_INSIGHTS_ITEMS, byPlays.size()); i++) {
            SmartDownloadTrack t = byPlays.get(i);
            sb.append("- ").append(t.displayName())
                    .append(" (").append(t.playCount).append(", ").append(t.recommendationScore).append(")\n");
        }

        sb.append("\n").append(str("morphe_music_smart_downloads_insights_approaching")).append("\n");
        int appCount = 0;
        for (SmartDownloadTrack t : all) {
            if (!t.isCached && !t.isExcluded && t.playCount > 0 && t.playCount < threshold) {
                sb.append("- ").append(t.displayName())
                        .append(" (").append(t.playCount).append("/").append(threshold).append(")\n");
                appCount++;
                if (appCount >= MAX_INSIGHTS_ITEMS) break;
            }
        }
        if (appCount == 0) {
            sb.append("- ").append(str("morphe_music_smart_downloads_insights_none")).append("\n");
        }

        sb.append("\n").append(str("morphe_music_smart_downloads_insights_queue")).append("\n");
        List<SmartDownloadWorker.QueueItem> q = manager.getPendingQueue();
        if (q.isEmpty()) {
            sb.append("- ").append(str("morphe_music_smart_downloads_insights_queue_empty")).append("\n");
        } else {
            for (SmartDownloadWorker.QueueItem item : q) {
                sb.append("- ").append(item.videoId).append(" [P").append(item.priority)
                        .append(", ").append(item.score).append("]\n");
            }
        }
        return sb.toString();
    }

    private static LayoutAnimationController createRowCascadeAnimation() {
        AnimationSet set = new AnimationSet(true);
        set.setInterpolator(new DecelerateInterpolator());

        AlphaAnimation fade = new AlphaAnimation(0f, 1f);
        fade.setDuration(ROW_ANIM_MS);
        set.addAnimation(fade);

        TranslateAnimation slide = new TranslateAnimation(
                TranslateAnimation.RELATIVE_TO_SELF, 0f,
                TranslateAnimation.RELATIVE_TO_SELF, 0f,
                TranslateAnimation.RELATIVE_TO_SELF, ROW_SLIDE_Y_FRACTION,
                TranslateAnimation.RELATIVE_TO_SELF, 0f);
        slide.setDuration(ROW_ANIM_MS);
        set.addAnimation(slide);

        LayoutAnimationController controller = new LayoutAnimationController(set, ROW_CASCADE_DELAY);
        controller.setOrder(LayoutAnimationController.ORDER_NORMAL);
        return controller;
    }

    private static void animateFadeIn(View view) {
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(TAB_FADE_MS).start();
    }

    private static Button makeTabBtn(Context c, String title) {
        Button b = new Button(c);
        b.setText(title);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    private static void styleTabBtn(Context c, Button b, final boolean active) {
        b.setTextColor(active ? COLOR_ACCENT_GREEN : Color.WHITE);
        if (active) {
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(COLOR_SURFACE_DARK);
            pill.setCornerRadius(dp(c, SORT_RADIUS_DP));
            b.setBackground(pill);
        } else {
            b.setBackgroundColor(Color.TRANSPARENT);
        }
    }

    private static int dp(Context c, final int dp) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics());
    }

    private static final class TrackAdapter extends BaseAdapter {
        private final Context context;
        private final List<SmartDownloadTrack> tracks;
        private final SmartDownloadsManager manager;
        /**
         * Covers that were read, or null for tracks without a cover, so the list scrolls without reading them again.
         */
        private final Map<String, Bitmap> thumbnails = new HashMap<>();

        TrackAdapter(Context context, List<SmartDownloadTrack> tracks, SmartDownloadsManager manager) {
            this.context = context;
            this.tracks = tracks;
            this.manager = manager;
        }

        @Override public int getCount() { return tracks.size(); }
        @Override public Object getItem(final int pos) { return tracks.get(pos); }
        @Override public long getItemId(final int pos) { return pos; }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8));

            SmartDownloadTrack t = tracks.get(position);
            final int threshold = SmartDownloadsManager.getPlayThreshold();

            ImageView thumb = new ImageView(context);
            final int size = dp(context, THUMB_SIZE_DP);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(dp(context, 10));
            thumb.setLayoutParams(lp);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(COLOR_SURFACE_DARK);
            bg.setCornerRadius(dp(context, THUMB_RADIUS_DP));
            thumb.setBackground(bg);
            thumb.setClipToOutline(true);

            Bitmap thumbnail = getThumbnail(t.videoId);
            if (thumbnail != null) thumb.setImageBitmap(thumbnail);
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

            String statusLabel = t.isCached
                    ? str("morphe_music_smart_downloads_state_cached")
                    : (t.isDownloading
                        ? str("morphe_music_smart_downloads_state_downloading")
                        : str("morphe_music_smart_downloads_state_plays", t.playCount, threshold));
            StringBuilder meta = new StringBuilder();
            meta.append(statusLabel).append(" - ").append(t.recommendationScore);
            if (t.isPinned) meta.append(" - ").append(str("morphe_music_smart_downloads_tag_pinned"));
            if (t.isProtected) meta.append(" - ").append(str("morphe_music_smart_downloads_tag_protected"));
            if (t.isLiked) meta.append(" - ").append(str("morphe_music_smart_downloads_tag_liked"));
            if (!t.failureReason.isEmpty()) meta.append(" - ").append(t.failureReason);

            TextView sub = new TextView(context);
            sub.setText(meta.toString());
            final int color = !t.failureReason.isEmpty() ? COLOR_ACCENT_RED
                    : (t.isDownloading ? COLOR_ACCENT_BLUE
                    : (t.isEvictionProtected() ? COLOR_ACCENT_AMBER
                    : (t.isCached ? COLOR_ACCENT_GREEN : COLOR_MUTED_TEXT)));
            sub.setTextColor(color);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            col.addView(sub);

            row.addView(col);
            return row;
        }

        @Nullable
        private Bitmap getThumbnail(String videoId) {
            if (thumbnails.containsKey(videoId)) {
                return thumbnails.get(videoId);
            }
            File file = manager.getThumbnailFile(videoId);
            Bitmap thumbnail = file != null && file.exists()
                    ? BitmapFactory.decodeFile(file.getAbsolutePath())
                    : null;
            thumbnails.put(videoId, thumbnail);
            return thumbnail;
        }
    }
}
