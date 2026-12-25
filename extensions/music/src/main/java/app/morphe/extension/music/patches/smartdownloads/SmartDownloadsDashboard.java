/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboardController.DashboardState;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Smart Downloads V4 native-style dark dashboard.
 */
public final class SmartDownloadsDashboard {

    private static final int BG_BASE = 0xFF0F0F0F;
    private static final int SURFACE_PILL = 0xFF232326;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFFAAAAAA;
    private static final int TEXT_MUTED = 0xFF71717A;
    private static final int ACCENT_ORANGE = 0xFFFF6D00;
    private static final int ACCENT_GREEN = 0xFF34D399;
    private static final int ACCENT_BLUE = 0xFF38BDF8;
    private static final int ACCENT_RED = 0xFFF87171;
    private static final int MAX_RECENT_PREVIEW = 4;

    private final Activity activity;
    private final Dialog dialog;
    private final SmartDownloadsDashboardController controller = new SmartDownloadsDashboardController();

    private EditText searchInput;
    private LinearLayout searchContainer, recommendationsContainer, recentActivityContainer;
    private TextView statTotalValue, statCacheValue, statPinnedValue, statQueuedValue;
    private Switch masterSwitch;
    private String currentQuery = "";
    private boolean loadingRecommendations, updatingSwitch;
    @Nullable private DashboardState latestState;

    private SmartDownloadsDashboard(Activity activity) {
        this.activity = activity;
        this.dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
    }

    public static void show(Activity activity) { new SmartDownloadsDashboard(activity).open(); }

    private void open() {
        Window w = dialog.getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(BG_BASE);
            w.setNavigationBarColor(BG_BASE);
        }
        dialog.setContentView(buildRootView());
        dialog.show();
        refreshDashboard(true);
        refreshRecommendations(false);
    }

    private boolean isAlive() { return dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed(); }

    private View buildRootView() {
        FrameLayout root = new FrameLayout(activity);
        root.setBackground(new WarmBackdropDrawable());

        LinearLayout main = new LinearLayout(activity);
        main.setOrientation(LinearLayout.VERTICAL);
        main.addView(buildTopAppBar());
        main.addView(buildSearchContainer());

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Dim.dp(16), Dim.dp(6), Dim.dp(16), Dim.dp(18));
        body.addView(buildToggleHeader());
        body.addView(buildSummaryRow());
        body.addView(buildRecommendationsSection());
        body.addView(buildRecentActivitySection());
        scroll.addView(body);

        main.addView(scroll);
        main.addView(buildBottomBar());
        root.addView(main, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private View buildTopAppBar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(4));
        bar.addView(iconBtn(VectorIconDrawable.TYPE_BACK, v -> dialog.dismiss()));
        TextView title = tv(str("morphe_music_smart_downloads_dashboard_title"), 20, TEXT_PRIMARY, true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMarginStart(Dim.dp(8));
        bar.addView(title, tLp);
        bar.addView(iconBtn(VectorIconDrawable.TYPE_SEARCH, v -> toggleSearchBar()));
        bar.addView(iconBtn(VectorIconDrawable.TYPE_OVERFLOW, v -> showOverflowMenu()));
        return bar;
    }

    private View buildSearchContainer() {
        searchContainer = new LinearLayout(activity);
        searchContainer.setGravity(Gravity.CENTER_VERTICAL);
        searchContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Dim.dp(16), Dim.dp(2), Dim.dp(16), Dim.dp(8));
        searchContainer.setLayoutParams(lp);
        searchContainer.setBackground(pillBg(14, SURFACE_PILL, 0x24FFFFFF));
        searchContainer.setPadding(Dim.dp(12), Dim.dp(4), Dim.dp(12), Dim.dp(4));

        searchInput = new EditText(activity);
        searchInput.setHint(str("morphe_music_smart_downloads_search_hint"));
        searchInput.setHintTextColor(TEXT_MUTED);
        searchInput.setTextColor(TEXT_PRIMARY);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                currentQuery = s != null ? s.toString() : "";
                refreshDashboard(false);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchContainer.addView(searchInput);

        TextView clear = tv("✕", 14, TEXT_SECONDARY, false);
        clear.setPadding(Dim.dp(8), Dim.dp(4), Dim.dp(4), Dim.dp(4));
        clear.setOnClickListener(v -> { searchInput.setText(""); toggleSearchBar(); });
        searchContainer.addView(clear);
        return searchContainer;
    }

    private void toggleSearchBar() {
        boolean show = searchContainer.getVisibility() != View.VISIBLE;
        searchContainer.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) { searchInput.setText(""); currentQuery = ""; refreshDashboard(false); }
        else searchInput.requestFocus();
    }

    private View buildToggleHeader() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp(6), 0, Dim.dp(18));

        LinearLayout left = new LinearLayout(activity);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        left.addView(tv(str("morphe_music_smart_downloads_v4_hero_title"), 16, TEXT_PRIMARY, true));
        TextView sub = tv(str("morphe_music_smart_downloads_v4_hero_subtitle"), 13, TEXT_SECONDARY, false);
        sub.setPadding(0, Dim.dp(2), Dim.dp(10), 0);
        left.addView(sub);
        row.addView(left);

        masterSwitch = new Switch(activity);
        masterSwitch.setChecked(Settings.SMART_DOWNLOADS.get());
        masterSwitch.setThumbTintList(ColorStateList.valueOf(TEXT_PRIMARY));
        masterSwitch.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{ACCENT_ORANGE, 0xFF3F3F46}));
        masterSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (updatingSwitch) return;
            controller.setSmartDownloadsEnabled(checked);
            refreshDashboard(false);
        });
        row.addView(masterSwitch);
        return row;
    }

    private View buildSummaryRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setWeightSum(4f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Dim.dp(22);
        row.setLayoutParams(lp);

        statTotalValue = tv("0", 20, TEXT_PRIMARY, true);
        statCacheValue = tv("0", 20, TEXT_PRIMARY, true);
        statPinnedValue = tv("0", 20, TEXT_PRIMARY, true);
        statQueuedValue = tv("0", 20, TEXT_PRIMARY, true);

        row.addView(statItem(VectorIconDrawable.TYPE_MUSIC, statTotalValue, str("morphe_music_smart_downloads_v4_stat_total"),
                v -> SmartDownloadsSubScreens.showTotalSongsLibrary(activity, controller, () -> refreshDashboard(true), dialog::dismiss)));
        row.addView(statItem(VectorIconDrawable.TYPE_DATABASE, statCacheValue, str("morphe_music_smart_downloads_v4_stat_cache"),
                v -> SmartDownloadsSubScreens.showStorageOverview(activity, controller, () -> refreshDashboard(true))));
        row.addView(statItem(VectorIconDrawable.TYPE_PIN, statPinnedValue, str("morphe_music_smart_downloads_v4_stat_pinned"),
                v -> SmartDownloadsSubScreens.showPinnedSongs(activity, controller, () -> refreshDashboard(true))));
        row.addView(statItem(VectorIconDrawable.TYPE_QUEUE, statQueuedValue, str("morphe_music_smart_downloads_v4_stat_queued"),
                v -> SmartDownloadsSubScreens.showQueueManager(activity, controller, () -> refreshDashboard(true))));
        return row;
    }

    private View statItem(int iconType, TextView valView, String labelStr, View.OnClickListener onClick) {
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.setOnClickListener(onClick);
        valView.setMaxLines(1);
        col.addView(valView);

        LinearLayout lblRow = new LinearLayout(activity);
        lblRow.setGravity(Gravity.CENTER_VERTICAL);
        lblRow.setPadding(0, Dim.dp(4), 0, 0);
        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(new VectorIconDrawable(iconType, TEXT_SECONDARY));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(Dim.dp(13), Dim.dp(13));
        iLp.setMarginEnd(Dim.dp(4));
        lblRow.addView(icon, iLp);
        lblRow.addView(ellipsizedTv(labelStr, 12, TEXT_SECONDARY, false));
        col.addView(lblRow);
        return col;
    }

    private View buildRecommendationsSection() {
        LinearLayout sec = new LinearLayout(activity);
        sec.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = Dim.dp(22);
        sec.setLayoutParams(sLp);

        sec.addView(sectionHeader(str("morphe_music_smart_downloads_v4_rec_title"),
                str("morphe_music_smart_downloads_v4_see_all"), v -> showAllRecommendationsDialog()));

        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        recommendationsContainer = new LinearLayout(activity);
        scroll.addView(recommendationsContainer);
        sec.addView(scroll);
        return sec;
    }

    private View buildRecentActivitySection() {
        LinearLayout sec = new LinearLayout(activity);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.addView(sectionHeader(str("morphe_music_smart_downloads_v4_recent_title"),
                str("morphe_music_smart_downloads_v4_see_all"), v -> showAllTracksDialog()));
        recentActivityContainer = new LinearLayout(activity);
        recentActivityContainer.setOrientation(LinearLayout.VERTICAL);
        sec.addView(recentActivityContainer);
        return sec;
    }

    private View sectionHeader(String titleStr, String actionStr, View.OnClickListener onAction) {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, Dim.dp(10));
        TextView title = tv(titleStr, 17, TEXT_PRIMARY, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);
        TextView seeAll = tv(actionStr, 13, 0xFFE4E4E7, true);
        seeAll.setPadding(Dim.dp(8), Dim.dp(4), 0, Dim.dp(4));
        seeAll.setOnClickListener(onAction);
        header.addView(seeAll);
        return header;
    }

    private View buildBottomBar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Dim.dp(14), Dim.dp(10), Dim.dp(14), Dim.dp(14));
        bar.setBackgroundColor(0xEE0F0F0F);

        bar.addView(bottomPill(str("morphe_music_smart_downloads_v4_btn_backup"), false, v -> controller.exportBackup()));
        bar.addView(spacer(10));
        bar.addView(bottomPill(str("morphe_music_smart_downloads_v4_btn_restore"), false,
                v -> controller.importBackup(() -> refreshDashboard(false))));
        bar.addView(spacer(10));
        bar.addView(bottomPill(str("morphe_music_smart_downloads_v4_settings_btn"), true, v -> showQuickSettingsDialog()));
        return bar;
    }

    private View bottomPill(String label, boolean whiteStyle, View.OnClickListener onClick) {
        LinearLayout pill = new LinearLayout(activity);
        pill.setGravity(Gravity.CENTER);
        pill.setLayoutParams(new LinearLayout.LayoutParams(0, Dim.dp(44), 1f));
        pill.setBackground(pillBg(22, whiteStyle ? 0xFFF4F4F5 : SURFACE_PILL, 0));
        pill.setOnClickListener(onClick);
        if (whiteStyle) {
            ImageView gear = new ImageView(activity);
            gear.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_SETTINGS, 0xFF111114));
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(Dim.dp(16), Dim.dp(16));
            gLp.setMarginEnd(Dim.dp(6));
            pill.addView(gear, gLp);
        }
        pill.addView(tv(label, 14, whiteStyle ? 0xFF111114 : TEXT_PRIMARY, true));
        return pill;
    }

    private View spacer(int dp) {
        View v = new View(activity);
        v.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(dp), 1));
        return v;
    }

    private void refreshDashboard(boolean syncStorage) {
        controller.loadState(currentQuery, syncStorage, state -> { if (isAlive()) bindState(state); });
    }

    private void refreshRecommendations(boolean forceRefresh) {
        loadingRecommendations = true;
        renderRecommendations(latestState != null ? latestState.recommendations : List.of());
        controller.loadRecommendations(currentQuery, forceRefresh, recs -> {
            loadingRecommendations = false;
            if (isAlive()) renderRecommendations(recs);
        });
    }

    private void bindState(DashboardState state) {
        this.latestState = state;
        updatingSwitch = true;
        masterSwitch.setChecked(state.smartDownloadsEnabled);
        updatingSwitch = false;

        statTotalValue.setText(String.valueOf(state.totalSongs));
        statCacheValue.setText(str("morphe_music_smart_downloads_v4_stat_mb_format", state.cacheUsedMb));
        statPinnedValue.setText(String.valueOf(state.pinnedCount));
        statQueuedValue.setText(String.valueOf(state.queuedCount));
        renderRecommendations(state.recommendations);
        renderRecentActivity(state.recentTracks);
    }

    private void renderRecommendations(List<SmartRecommendation> recs) {
        recommendationsContainer.removeAllViews();
        if (recs.isEmpty()) {
            LinearLayout empty = new LinearLayout(activity);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setPadding(Dim.dp(14), Dim.dp(12), Dim.dp(14), Dim.dp(12));
            empty.setBackground(pillBg(12, SURFACE_PILL, 0x1AFFFFFF));
            empty.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(270), ViewGroup.LayoutParams.WRAP_CONTENT));
            empty.addView(tv(str(loadingRecommendations ? "morphe_music_smart_downloads_v4_rec_loading"
                    : "morphe_music_smart_downloads_v4_rec_empty"), 12, TEXT_SECONDARY, false));
            if (!loadingRecommendations) {
                TextView ref = tv(str("morphe_music_smart_downloads_v4_rec_refresh"), 12, TEXT_PRIMARY, true);
                ref.setPadding(0, Dim.dp(8), 0, 0);
                ref.setOnClickListener(v -> refreshRecommendations(true));
                empty.addView(ref);
            }
            recommendationsContainer.addView(empty);
            return;
        }
        for (SmartRecommendation rec : recs) recommendationsContainer.addView(createRecCard(rec));
    }

    private View createRecCard(SmartRecommendation rec) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Dim.dp(142), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Dim.dp(12));
        card.setLayoutParams(lp);

        FrameLayout art = new FrameLayout(activity);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(Dim.dp(142), Dim.dp(142));
        aLp.bottomMargin = Dim.dp(8);
        art.setLayoutParams(aLp);
        art.setBackground(pillBg(12, 0xFF1D1D20, 0));
        clipRounded(art, Dim.dp(12));

        ImageView ph = new ImageView(activity);
        ph.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_MUSIC, 0x55FFFFFF));
        art.addView(ph, new FrameLayout.LayoutParams(Dim.dp(34), Dim.dp(34), Gravity.CENTER));
        ImageView cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.loadRecommendationThumbnail(rec, bmp -> { cover.setImageBitmap(bmp); ph.setVisibility(View.GONE); });

        TextView badge = tv(str("morphe_music_smart_downloads_v4_rec_match_format", rec.matchPercent), 11, TEXT_PRIMARY, true);
        badge.setPadding(Dim.dp(7), Dim.dp(2), Dim.dp(7), Dim.dp(2));
        badge.setBackground(pillBg(10, 0xB818181B, 0));
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        bLp.setMargins(0, Dim.dp(6), Dim.dp(6), 0);
        art.addView(badge, bLp);
        card.addView(art);

        LinearLayout meta = new LinearLayout(activity);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, 0, 0, Dim.dp(8));
        LinearLayout txt = new LinearLayout(activity);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        txt.addView(ellipsizedTv(rec.title, 14, TEXT_PRIMARY, true));
        txt.addView(ellipsizedTv(rec.artist.isEmpty() ? rec.reason : rec.artist, 12, TEXT_SECONDARY, false));
        meta.addView(txt);

        ImageView menu = new ImageView(activity);
        menu.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_OVERFLOW, TEXT_SECONDARY));
        menu.setPadding(Dim.dp(2), Dim.dp(4), 0, Dim.dp(4));
        menu.setOnClickListener(v -> controller.showRecommendationMenu(activity, rec, () -> refreshDashboard(false)));
        meta.addView(menu, new LinearLayout.LayoutParams(Dim.dp(20), Dim.dp(26)));
        card.addView(meta);

        TextView dlBtn = tv(str("morphe_music_smart_downloads_v4_rec_download"), 12, TEXT_PRIMARY, true);
        dlBtn.setGravity(Gravity.CENTER);
        dlBtn.setBackground(pillBg(16, SURFACE_PILL, 0));
        dlBtn.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(92), Dim.dp(32)));
        dlBtn.setOnClickListener(v -> controller.acceptRecommendation(activity, rec, () -> refreshDashboard(false)));
        card.addView(dlBtn);
        return card;
    }

    private void renderRecentActivity(List<SmartDownloadTrack> tracks) {
        recentActivityContainer.removeAllViews();
        if (tracks.isEmpty()) {
            recentActivityContainer.addView(tv(str("morphe_music_smart_downloads_no_tracks"), 13, TEXT_SECONDARY, false));
            return;
        }
        int count = Math.min(MAX_RECENT_PREVIEW, tracks.size());
        for (int i = 0; i < count; i++) recentActivityContainer.addView(createActivityRow(tracks.get(i)));
    }

    private View createActivityRow(SmartDownloadTrack track) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp(8), 0, Dim.dp(8));
        row.setOnClickListener(v -> controller.showTrackActions(activity, track, () -> refreshDashboard(false)));

        FrameLayout box = new FrameLayout(activity);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(Dim.dp(48), Dim.dp(48));
        tLp.setMarginEnd(Dim.dp(12));
        box.setLayoutParams(tLp);
        box.setBackground(pillBg(8, 0xFF1D1D20, 0));
        clipRounded(box, Dim.dp(8));

        ImageView ph = new ImageView(activity);
        ph.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_MUSIC, 0x55FFFFFF));
        box.addView(ph, new FrameLayout.LayoutParams(Dim.dp(22), Dim.dp(22), Gravity.CENTER));
        ImageView thumb = new ImageView(activity);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(thumb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.loadTrackThumbnail(track.videoId, bmp -> { thumb.setImageBitmap(bmp); ph.setVisibility(View.GONE); });
        row.addView(box);

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(ellipsizedTv(track.title.isEmpty() ? track.videoId : track.title, 14, TEXT_PRIMARY, true));

        String artistPart = track.artist.isEmpty() ? track.videoId : track.artist;
        if (track.isDownloading) {
            info.addView(ellipsizedTv(artistPart + "  •  " + str("morphe_music_smart_downloads_v4_state_downloading"),
                    12, ACCENT_BLUE, false));
            ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT_ORANGE));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(4));
            bLp.topMargin = Dim.dp(4);
            info.addView(bar, bLp);
        } else if (track.isCached) {
            String ago = formatRelativeTime(track.cachedAtMs > 0 ? track.cachedAtMs : track.lastPlayedMs);
            info.addView(ellipsizedTv(artistPart + "   ✓ " + str("morphe_music_smart_downloads_v4_state_cached")
                    + (ago.isEmpty() ? "" : " · " + ago), 12, TEXT_SECONDARY, false));
        } else if (!track.failureReason.isEmpty()) {
            info.addView(ellipsizedTv(artistPart + "  •  " + str("morphe_music_smart_downloads_v4_state_failed"),
                    12, ACCENT_RED, false));
        } else {
            info.addView(ellipsizedTv(artistPart + "   "
                    + str("morphe_music_smart_downloads_state_plays", track.playCount, SmartDownloadsManager.getPlayThreshold()),
                    12, TEXT_SECONDARY, false));
        }
        row.addView(info);

        ImageView menu = new ImageView(activity);
        menu.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_OVERFLOW, TEXT_SECONDARY));
        menu.setPadding(Dim.dp(6), Dim.dp(6), Dim.dp(2), Dim.dp(6));
        menu.setOnClickListener(v -> controller.showTrackActions(activity, track, () -> refreshDashboard(false)));
        row.addView(menu, new LinearLayout.LayoutParams(Dim.dp(24), Dim.dp(28)));
        return row;
    }

    private void showOverflowMenu() {
        String[] options = {
                str("morphe_music_smart_downloads_v4_menu_sync"),
                str("morphe_music_smart_downloads_v4_menu_refresh_ai"),
                str("morphe_music_smart_downloads_v4_menu_cleanup"),
                str("morphe_music_smart_downloads_v4_menu_reset_taste")
        };
        CustomDialogListPreference.createActionListDialog(activity, str("morphe_music_smart_downloads_dashboard_title"), options, w -> {
            switch (w) {
                case 0 -> controller.syncNow(() -> refreshDashboard(false));
                case 1 -> refreshRecommendations(true);
                case 2 -> controller.showCleanupPreview(activity, () -> refreshDashboard(true));
                case 3 -> controller.resetTasteProfile(() -> refreshRecommendations(true));
            }
        }).show();
    }

    private void showAllRecommendationsDialog() {
        List<SmartRecommendation> recs = latestState != null ? latestState.recommendations : List.of();
        if (recs.isEmpty()) { refreshRecommendations(true); return; }
        ScrollView scroll = new ScrollView(activity);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(340)));
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        for (SmartRecommendation r : recs) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Dim.dp(6), 0, Dim.dp(6));
            LinearLayout txt = new LinearLayout(activity);
            txt.setOrientation(LinearLayout.VERTICAL);
            txt.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            txt.addView(ellipsizedTv(r.title + " (" + r.matchPercent + "%)", 14, TEXT_PRIMARY, true));
            txt.addView(ellipsizedTv(r.artist.isEmpty() ? r.reason : r.artist, 12, TEXT_SECONDARY, false));
            row.addView(txt);
            TextView dl = tv(str("morphe_music_smart_downloads_v4_rec_download"), 12, ACCENT_GREEN, true);
            dl.setPadding(Dim.dp(10), Dim.dp(6), Dim.dp(4), Dim.dp(6));
            dl.setOnClickListener(v -> controller.acceptRecommendation(activity, r, () -> refreshDashboard(false)));
            row.addView(dl);
            list.addView(row);
        }
        scroll.addView(list);
        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_music_smart_downloads_v4_rec_title"))
                .addContent(scroll)
                .setNeutralButton(str("morphe_music_smart_downloads_v4_rec_refresh"), () -> refreshRecommendations(true))
                .setOkButton(str("morphe_music_smart_downloads_btn_close"))
                .show();
    }

    private void showAllTracksDialog() {
        DashboardState state = latestState;
        if (state == null) return;
        ScrollView scroll = new ScrollView(activity);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(360)));
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        if (state.allTracks.isEmpty()) list.addView(tv(str("morphe_music_smart_downloads_no_tracks"), 13, TEXT_SECONDARY, false));
        else for (SmartDownloadTrack t : state.allTracks) list.addView(createActivityRow(t));
        if (!state.activityEvents.isEmpty()) {
            TextView actHeader = tv(str("morphe_music_smart_downloads_tab_activity"), 14, ACCENT_ORANGE, true);
            actHeader.setPadding(0, Dim.dp(14), 0, Dim.dp(6));
            list.addView(actHeader);
            SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
            for (int i = 0; i < Math.min(20, state.activityEvents.size()); i++) {
                SmartDownloadStore.ActivityEvent ev = state.activityEvents.get(i);
                TextView row = tv("[" + ev.type + "] " + fmt.format(new Date(ev.timestampMs)) + "\n" + ev.label + " — " + ev.detail,
                        11, TEXT_SECONDARY, false);
                row.setPadding(0, Dim.dp(4), 0, Dim.dp(4));
                list.addView(row);
            }
        }
        scroll.addView(list);
        new CustomDialog.Builder(activity).setTitle(str("morphe_music_smart_downloads_tab_tracks"))
                .addContent(scroll).setOkButton(str("morphe_music_smart_downloads_btn_close")).show();
    }

    private void showQuickSettingsDialog() {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Dim.dp(4), Dim.dp(4), Dim.dp(4), Dim.dp(4));
        panel.addView(toggle(str("morphe_music_smart_downloads_title"), Settings.SMART_DOWNLOADS, true));
        panel.addView(toggle(str("morphe_music_smart_downloads_toolbar_launcher_title"), Settings.SMART_DOWNLOADS_TOOLBAR_LAUNCHER, false));
        panel.addView(toggle(str("morphe_music_smart_downloads_taste_ai_title"), Settings.SMART_DOWNLOADS_TASTE_AI, false));
        panel.addView(toggle(str("morphe_music_smart_downloads_wifi_only_title"), Settings.SMART_DOWNLOADS_WIFI_ONLY, false));
        panel.addView(toggle(str("morphe_music_smart_downloads_like_boost_title"), Settings.SMART_DOWNLOADS_LIKE_BOOST, false));
        panel.addView(toggle(str("morphe_music_smart_downloads_battery_guard_title"), Settings.SMART_DOWNLOADS_BATTERY_GUARD, false));

        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_music_smart_downloads_v4_settings_title"))
                .addContent(panel)
                .setNeutralButton(str("morphe_music_smart_downloads_cleanup_title"),
                        () -> controller.showCleanupPreview(activity, () -> refreshDashboard(true)))
                .setOkButton(str("morphe_music_smart_downloads_done"), () -> { refreshDashboard(false); refreshRecommendations(false); })
                .show();
    }

    private View toggle(String label, BooleanSetting setting, boolean isMaster) {
        CheckBox cb = new CheckBox(activity);
        cb.setText(label);
        cb.setTextColor(TEXT_PRIMARY);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        cb.setChecked(setting.get());
        cb.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(8));
        cb.setOnCheckedChangeListener((b, c) -> {
            if (isMaster) controller.setSmartDownloadsEnabled(c);
            else setting.save(c);
        });
        return cb;
    }

    private ImageView iconBtn(int type, View.OnClickListener onClick) {
        ImageView btn = new ImageView(activity);
        btn.setImageDrawable(new VectorIconDrawable(type, TEXT_PRIMARY));
        int pad = Dim.dp(10);
        btn.setPadding(pad, pad, pad, pad);
        btn.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(42), Dim.dp(42)));
        btn.setOnClickListener(onClick);
        return btn;
    }

    private TextView tv(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView ellipsizedTv(String text, int sp, int color, boolean bold) {
        TextView t = tv(text, sp, color, bold);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static String formatRelativeTime(long ts) {
        if (ts <= 0) return "";
        long diff = Math.max(0, System.currentTimeMillis() - ts);
        long mins = TimeUnit.MILLISECONDS.toMinutes(diff);
        if (mins < 1) return str("morphe_music_smart_downloads_v4_time_just_now");
        if (mins < 60) return str("morphe_music_smart_downloads_v4_time_min_ago", mins);
        long hrs = TimeUnit.MILLISECONDS.toHours(diff);
        return hrs < 24 ? str("morphe_music_smart_downloads_v4_time_hr_ago", hrs)
                : str("morphe_music_smart_downloads_v4_time_day_ago", TimeUnit.MILLISECONDS.toDays(diff));
    }

    private static void clipRounded(View v, int rPx) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rPx); }
        });
    }

    private static GradientDrawable pillBg(int rDp, int fill, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(Dim.dp(rDp));
        if (border != 0) d.setStroke(Dim.dp(1), border);
        return d;
    }

    private static final class WarmBackdropDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(@NonNull Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            paint.setShader(null);
            paint.setColor(BG_BASE);
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(w * 0.5f, h * 0.08f, w * 0.85f,
                    new int[]{0x40683412, 0x1A3B1E0B, 0x000F0F0F}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.45f, paint);
            paint.setShader(null);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    private static final class VectorIconDrawable extends Drawable {
        static final int TYPE_BACK = 0, TYPE_SEARCH = 1, TYPE_OVERFLOW = 2, TYPE_MUSIC = 3,
                TYPE_DATABASE = 4, TYPE_PIN = 5, TYPE_QUEUE = 6, TYPE_SETTINGS = 7;

        private final int type, color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        VectorIconDrawable(int type, int color) { this.type = type; this.color = color; }

        @Override public void draw(@NonNull Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            float sx = w / 24f, sy = h / 24f;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(2f * sx);
            path.reset();

            switch (type) {
                case TYPE_BACK -> { paint.setStyle(Paint.Style.STROKE); path.moveTo(19 * sx, 12 * sy); path.lineTo(5 * sx, 12 * sy); path.moveTo(11 * sx, 6 * sy); path.lineTo(5 * sx, 12 * sy); path.lineTo(11 * sx, 18 * sy); c.drawPath(path, paint); }
                case TYPE_SEARCH -> { paint.setStyle(Paint.Style.STROKE); c.drawCircle(10.5f * sx, 10.5f * sy, 6f * sx, paint); c.drawLine(15 * sx, 15 * sy, 20 * sx, 20 * sy, paint); }
                case TYPE_OVERFLOW -> { paint.setStyle(Paint.Style.FILL); c.drawCircle(12 * sx, 6 * sy, 1.7f * sx, paint); c.drawCircle(12 * sx, 12 * sy, 1.7f * sx, paint); c.drawCircle(12 * sx, 18 * sy, 1.7f * sx, paint); }
                case TYPE_MUSIC -> { paint.setStyle(Paint.Style.FILL); c.drawCircle(9 * sx, 17 * sy, 3.2f * sx, paint); paint.setStyle(Paint.Style.STROKE); path.moveTo(12 * sx, 17 * sy); path.lineTo(12 * sx, 5 * sy); path.lineTo(18 * sx, 7 * sy); c.drawPath(path, paint); }
                case TYPE_DATABASE -> { paint.setStyle(Paint.Style.STROKE); rect.set(5 * sx, 5 * sy, 19 * sx, 9 * sy); c.drawOval(rect, paint); path.moveTo(5 * sx, 7 * sy); path.lineTo(5 * sx, 17 * sy); path.arcTo(5 * sx, 15 * sy, 19 * sx, 19 * sy, 180, -180, false); path.lineTo(19 * sx, 7 * sy); c.drawPath(path, paint); c.drawArc(5 * sx, 10 * sy, 19 * sx, 14 * sy, 0, 180, false, paint); }
                case TYPE_PIN -> { paint.setStyle(Paint.Style.STROKE); path.moveTo(15 * sx, 4 * sy); path.lineTo(20 * sx, 9 * sy); path.moveTo(16 * sx, 6 * sy); path.lineTo(10 * sx, 12 * sy); path.lineTo(7 * sx, 12 * sy); path.lineTo(12 * sx, 17 * sy); path.lineTo(12 * sx, 14 * sy); path.lineTo(18 * sx, 8 * sy); path.moveTo(9.5f * sx, 14.5f * sy); path.lineTo(5 * sx, 19 * sy); c.drawPath(path, paint); }
                case TYPE_QUEUE -> { paint.setStyle(Paint.Style.STROKE); c.drawLine(9 * sx, 7 * sy, 19 * sx, 7 * sy, paint); c.drawLine(9 * sx, 12 * sy, 19 * sx, 12 * sy, paint); c.drawLine(9 * sx, 17 * sy, 19 * sx, 17 * sy, paint); paint.setStyle(Paint.Style.FILL); c.drawCircle(5.5f * sx, 7 * sy, 1.3f * sx, paint); c.drawCircle(5.5f * sx, 12 * sy, 1.3f * sx, paint); c.drawCircle(5.5f * sx, 17 * sy, 1.3f * sx, paint); }
                case TYPE_SETTINGS -> { paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.9f * sx); c.drawCircle(12 * sx, 12 * sy, 3.2f * sx, paint); c.drawCircle(12 * sx, 12 * sy, 6.4f * sx, paint); paint.setStrokeWidth(2.6f * sx); for (int a = 0; a < 360; a += 60) { double rad = Math.toRadians(a); c.drawLine((float) (12 + Math.cos(rad) * 6.8) * sx, (float) (12 + Math.sin(rad) * 6.8) * sy, (float) (12 + Math.cos(rad) * 9.0) * sx, (float) (12 + Math.sin(rad) * 9.0) * sy, paint); } }
            }
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
