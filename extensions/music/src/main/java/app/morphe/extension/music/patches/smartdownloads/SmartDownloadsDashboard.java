/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.SmartDownloadsCleanupPreference;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ThumbnailLoader;

/**
 * The main page of Smart downloads: the totals, recommended songs and the latest songs.
 */
public final class SmartDownloadsDashboard extends SmartDownloadsPage {

    private static final int MAX_RECENT_TRACKS = 4;
    private static final int MAX_SEARCH_RESULTS = 20;
    private static final int CARD_SIZE = Dim.dp(142);

    private record State(int downloaded, long downloadedBytes, int pinned, int queued,
                         List<SmartDownloadTrack> recentTracks, List<SmartRecommendation> recommendations) {
    }

    private final Runnable onClosed;
    private final EditText searchBar;
    private final LinearLayout overview;
    private final LinearLayout bottomButtons;
    private final Switch enabledSwitch;
    private final TextView downloadedCount;
    private final TextView storageSize;
    private final TextView pinnedCount;
    private final TextView queuedCount;
    private final View recommendationsHeader;
    private final LinearLayout recommendationCards;
    private final LinearLayout recentTracks;
    private String query = "";
    private boolean loadingRecommendations;

    public static void show(Context context, Runnable onClosed) {
        SmartDownloadsDashboard dashboard = new SmartDownloadsDashboard(context, onClosed);
        dashboard.open();
        dashboard.sync(null);
        dashboard.loadRecommendations(false, dashboard::reload);
    }

    private SmartDownloadsDashboard(Context context, Runnable onClosed) {
        super(context, null, str("morphe_music_smart_downloads_dashboard_title"));
        this.onClosed = onClosed;
        content.setBackground(new AuraDrawable(isDark()));

        final int iconColor = ThemeUtils.getAppForegroundColor();
        addTitleButton(createIconButton("yt_outline_search_white_24", iconColor,
                str("morphe_music_smart_downloads_search_hint"), this::toggleSearch));
        addTitleButton(createIconButton(ICON_MORE, iconColor,
                str("morphe_music_smart_downloads_more"), this::showMenu));

        searchBar = CustomDialog.createSearchBar(context, str("morphe_music_smart_downloads_search_hint"), text -> {
            query = text.trim().toLowerCase(Locale.ROOT);
            reload();
        });
        searchBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchParams.setMargins(Dim.dp16, 0, Dim.dp16, Dim.dp8);
        content.addView(searchBar, searchParams);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        overview = new LinearLayout(context);
        overview.setOrientation(LinearLayout.VERTICAL);
        body.addView(overview);

        enabledSwitch = CustomDialog.createSwitch(
                context, str("morphe_music_smart_downloads_title"), Settings.SMART_DOWNLOADS.get());
        enabledSwitch.setPadding(Dim.dp16, 0, Dim.dp16, 0);
        enabledSwitch.setOnCheckedChangeListener((button, checked) -> setSmartDownloadsEnabled(checked));
        overview.addView(enabledSwitch);
        overview.addView(createEmptyRow(str("morphe_music_smart_downloads_screen_summary")));

        LinearLayout totals = new LinearLayout(context);
        totals.setPadding(Dim.dp12, Dim.dp4, Dim.dp12, Dim.dp16);
        downloadedCount = addTotal(totals, StatIcon.MUSIC, 0xFFC084FC,
                str("morphe_music_smart_downloads_state_cached"),
                () -> new SmartDownloadsSubPages.LibraryPage(this).open());
        storageSize = addTotal(totals, StatIcon.STORAGE, 0xFF34D399,
                str("morphe_music_smart_downloads_storage_category_title"),
                () -> new SmartDownloadsSubPages.StoragePage(this).open());
        pinnedCount = addTotal(totals, StatIcon.PIN, 0xFF38BDF8,
                str("morphe_music_smart_downloads_tag_pinned"),
                () -> new SmartDownloadsSubPages.PinnedPage(this).open());
        queuedCount = addTotal(totals, StatIcon.QUEUE, 0xFFF472B6,
                str("morphe_music_smart_downloads_queue"),
                () -> new SmartDownloadsSubPages.QueuePage(this).open());
        overview.addView(totals);

        recommendationsHeader = createSectionHeader(str("morphe_music_smart_downloads_recommendations_header"),
                createSeeAllButton(() -> new SmartDownloadsSubPages.RecommendationsPage(this).open()));
        body.addView(recommendationsHeader);
        recommendationCards = new LinearLayout(context);
        recommendationCards.setPadding(Dim.dp16, 0, Dim.dp4, Dim.dp16);
        HorizontalScrollView cardsScroll = new HorizontalScrollView(context);
        cardsScroll.setHorizontalScrollBarEnabled(false);
        cardsScroll.addView(recommendationCards);
        body.addView(cardsScroll);

        body.addView(createSectionHeader(str("morphe_music_smart_downloads_recent"),
                createSeeAllButton(() -> new SmartDownloadsSubPages.ActivityPage(this).open())));
        recentTracks = new LinearLayout(context);
        recentTracks.setOrientation(LinearLayout.VERTICAL);
        body.addView(recentTracks);

        ScrollView scroll = new ScrollView(context);
        scroll.addView(body);
        content.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        bottomButtons = CustomDialog.createButtonRow(context,
                CustomDialog.createButton(context, str("morphe_music_smart_downloads_btn_backup"), this::backUp),
                CustomDialog.createButton(context, str("morphe_music_smart_downloads_btn_restore"), this::restore),
                CustomDialog.createAccentButton(context, str("morphe_music_smart_downloads_settings"), this::showSettings));
        ((LinearLayout.LayoutParams) bottomButtons.getLayoutParams()).setMargins(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);
        content.addView(bottomButtons);
    }

    private static boolean isDark() {
        return Utils.isDarkModeEnabled() != ThemeColorPatch.isInverted();
    }

    @Override
    void onClosed() {
        ThumbnailLoader.evictAll();
        onClosed.run();
    }

    // region Data.

    @Override
    void reload() {
        String search = query;
        load(() -> {
            List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
            int downloaded = 0;
            int pinned = 0;
            for (SmartDownloadTrack track : tracks) {
                if (track.isCached) downloaded++;
                if (track.isPinned) pinned++;
            }

            tracks.removeIf(track -> !track.matches(search));
            tracks.sort(Comparator
                    .comparing((SmartDownloadTrack track) -> track.isDownloading)
                    .thenComparingLong(SmartDownloadTrack::lastActivityMs)
                    .reversed());
            List<SmartRecommendation> recommended = recommendations.getRecommendations();
            recommended.removeIf(song -> !SmartDownloadTrack.matches(song.title(), song.artist(), search));

            final int maxTracks = search.isEmpty() ? MAX_RECENT_TRACKS : MAX_SEARCH_RESULTS;
            return new State(downloaded, manager.getUsedStorageBytes(), pinned, manager.getQueuedCount(),
                    tracks.subList(0, Math.min(maxTracks, tracks.size())), recommended);
        }, this::showState);
    }

    private void showState(State state) {
        enabledSwitch.setChecked(Settings.SMART_DOWNLOADS.get());
        downloadedCount.setText(String.valueOf(state.downloaded()));
        storageSize.setText(formatSize(state.downloadedBytes()));
        pinnedCount.setText(String.valueOf(state.pinned()));
        queuedCount.setText(String.valueOf(state.queued()));

        final int recommendationsVisibility = Settings.SMART_DOWNLOADS_RECOMMENDATIONS.get() ? View.VISIBLE : View.GONE;
        recommendationsHeader.setVisibility(recommendationsVisibility);
        recommendationCards.setVisibility(recommendationsVisibility);
        recommendationCards.removeAllViews();
        for (SmartRecommendation recommendation : state.recommendations()) {
            recommendationCards.addView(createCard(recommendation));
        }
        if (state.recommendations().isEmpty()) {
            recommendationCards.addView(CustomDialog.createSecondaryText(context, str(loadingRecommendations
                    ? "morphe_music_smart_downloads_recommendations_loading"
                    : "morphe_music_smart_downloads_recommendations_empty"), 14));
        }

        recentTracks.removeAllViews();
        for (SmartDownloadTrack track : state.recentTracks()) {
            recentTracks.addView(createTrackRow(track));
        }
        if (state.recentTracks().isEmpty()) {
            recentTracks.addView(createEmptyRow(str("morphe_music_smart_downloads_no_tracks")));
        }
    }

    private void sync(@Nullable String message) {
        load(() -> {
            manager.syncWithOfflineStorage();
            manager.removeOnlyOpenedBeforeToday();
            return true;
        }, done -> {
            if (message != null) Utils.showToastShort(message);
            reload();
        });
    }

    void loadRecommendations(boolean refresh, Runnable onLoaded) {
        loadingRecommendations = true;
        reload();
        Utils.runOnBackgroundThread(() -> {
            try {
                recommendations.load(refresh);
            } catch (Exception ex) {
                Logger.printException(() -> "loadRecommendations failure", ex);
            }
            Utils.runOnMainThread(() -> {
                loadingRecommendations = false;
                SmartDownloadsToolbarButton.update();
                onLoaded.run();
            });
        });
    }

    // endregion

    // region Actions.

    private void setSmartDownloadsEnabled(boolean enabled) {
        if (Settings.SMART_DOWNLOADS.get() != enabled) manager.setEnabled(enabled);
    }

    private void toggleSearch() {
        final boolean show = searchBar.getVisibility() != View.VISIBLE;
        searchBar.setVisibility(show ? View.VISIBLE : View.GONE);
        overview.setVisibility(show ? View.GONE : View.VISIBLE);
        bottomButtons.setVisibility(show ? View.GONE : View.VISIBLE);
        if (show) searchBar.requestFocus();
        else searchBar.setText("");
    }

    private void showMenu() {
        Map<String, Runnable> actions = new LinkedHashMap<>();
        actions.put(str("morphe_music_smart_downloads_sync"),
                () -> sync(str("morphe_music_smart_downloads_toast_synced")));
        if (Settings.SMART_DOWNLOADS_RECOMMENDATIONS.get()) {
            actions.put(str("morphe_music_smart_downloads_recommendations_refresh"),
                    () -> loadRecommendations(true, this::reload));
            actions.put(str("morphe_music_smart_downloads_recommendations_reset"), this::resetRecommendations);
        }
        actions.put(str("morphe_music_smart_downloads_cleanup_title"), this::showCleanup);
        showActions(str("morphe_music_smart_downloads_dashboard_title"), actions);
    }

    private void showCleanup() {
        SmartDownloadsCleanupPreference.showCleanupPreview(context, this::reload);
    }

    private void resetRecommendations() {
        load(() -> {
            recommendations.reset();
            return str("morphe_music_smart_downloads_toast_recommendations_reset");
        }, message -> {
            Utils.showToastShort(message);
            loadRecommendations(true, this::reload);
        });
    }

    private void backUp() {
        manager.execute(() -> {
            String path = manager.exportBackup();
            Utils.showToastLong(path != null
                    ? str("morphe_music_smart_downloads_backup_saved", path)
                    : str("morphe_music_smart_downloads_backup_failed"));
        });
    }

    private void restore() {
        change(() -> {
            SmartDownloadStore.RestoreResult result = manager.importBackup();
            return result != null
                    ? str("morphe_music_smart_downloads_restore_ok", result.restoredCount, result.requeueVideoIds.size())
                    : str("morphe_music_smart_downloads_restore_none");
        });
    }

    private void showSettings() {
        LinearLayout settings = new LinearLayout(context);
        settings.setOrientation(LinearLayout.VERTICAL);
        addSetting(settings, "morphe_music_smart_downloads_wifi_only_title", Settings.SMART_DOWNLOADS_WIFI_ONLY);
        addSetting(settings, "morphe_music_smart_downloads_like_boost_title", Settings.SMART_DOWNLOADS_LIKE_BOOST);
        addSetting(settings, "morphe_music_smart_downloads_battery_guard_title", Settings.SMART_DOWNLOADS_BATTERY_GUARD);
        addSetting(settings, "morphe_music_smart_downloads_recommendations_title", Settings.SMART_DOWNLOADS_RECOMMENDATIONS);
        addSetting(settings, "morphe_music_smart_downloads_toolbar_button_title", Settings.SMART_DOWNLOADS_TOOLBAR_BUTTON);

        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_settings"))
                .addScrollableContent(settings)
                .setNeutralButton(str("morphe_music_smart_downloads_cleanup_title"), this::showCleanup)
                .setOkButton(str("morphe_music_smart_downloads_done"),
                        () -> loadRecommendations(false, this::reload))
                .show();
    }

    private void addSetting(LinearLayout settings, String title, BooleanSetting setting) {
        CheckBox checkBox = CustomDialog.createCheckBox(context, str(title), setting.get());
        checkBox.setMinHeight(Dim.dp48);
        checkBox.setOnCheckedChangeListener((button, checked) -> setting.save(checked));
        settings.addView(checkBox);
    }

    // endregion

    // region Views.

    private TextView addTotal(LinearLayout totals, int iconType, int accent, String label, Runnable onClick) {
        LinearLayout total = new LinearLayout(context);
        total.setOrientation(LinearLayout.VERTICAL);
        total.setGravity(Gravity.CENTER_HORIZONTAL);
        total.setPadding(Dim.dp4, Dim.dp12, Dim.dp4, Dim.dp12);
        total.setBackground(createGlassCard(accent));
        total.setOnClickListener(v -> onClick.run());

        ImageView icon = new ImageView(context);
        icon.setImageDrawable(new StatIcon(iconType, accent));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Dim.dp(20), Dim.dp(20));
        iconParams.bottomMargin = Dim.dp6;
        total.addView(icon, iconParams);

        TextView value = CustomDialog.toSingleLine(CustomDialog.createBoldText(context, "", 18));
        value.setGravity(Gravity.CENTER);
        total.addView(value);
        TextView labelView = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, label, 11));
        labelView.setGravity(Gravity.CENTER);
        total.addView(labelView);

        LinearLayout.LayoutParams params = fillRow();
        params.setMargins(Dim.dp4, 0, Dim.dp4, 0);
        totals.addView(total, params);
        return value;
    }

    private View createSeeAllButton(Runnable onClick) {
        return CustomDialog.createButton(context, str("morphe_music_smart_downloads_see_all"), onClick);
    }

    private View createCard(SmartRecommendation recommendation) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                CARD_SIZE, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMarginEnd(Dim.dp12);
        card.setLayoutParams(cardParams);

        FrameLayout cover = new FrameLayout(context);
        cover.addView(createCover(recommendation.videoId(), CARD_SIZE));
        TextView match = CustomDialog.createBoldText(context, getMatchText(recommendation), 11);
        match.setPadding(Dim.dp8, Dim.dp2, Dim.dp8, Dim.dp2);
        match.setBackground(CustomDialog.createRoundedBackground(10, isDark() ? 0xB8000000 : 0xCCFFFFFF));
        FrameLayout.LayoutParams matchParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        matchParams.setMargins(0, Dim.dp6, Dim.dp6, 0);
        cover.addView(match, matchParams);
        card.addView(cover);

        LinearLayout songRow = new LinearLayout(context);
        songRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(CustomDialog.toSingleLine(CustomDialog.createText(context, recommendation.title(), 14)));
        texts.addView(CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, recommendation.artist(), 12)));
        songRow.addView(texts, fillRow());
        ImageView more = createIconButton(ICON_MORE, ThemeUtils.getDialogSecondaryTextColor(),
                str("morphe_music_smart_downloads_more"), () -> showRecommendationActions(recommendation));
        songRow.addView(more, new LinearLayout.LayoutParams(Dim.dp32, Dim.dp48));
        card.addView(songRow);

        card.addView(CustomDialog.createButton(context, str("morphe_music_smart_downloads_action_download"),
                () -> download(recommendation)));
        return card;
    }

    private static GradientDrawable createGlassCard(int accent) {
        final boolean dark = isDark();
        final int top = Color.argb(dark ? 0x38 : 0x20, Color.red(accent), Color.green(accent), Color.blue(accent));
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, dark ? 0x10FFFFFF : 0x0A000000});
        d.setCornerRadius(Dim.dp(14));
        d.setStroke(Dim.dp(1), dark ? 0x2AFFFFFF : 0x1A000000);
        return d;
    }

    private static final class AuraDrawable extends Drawable {
        private final boolean dark;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        AuraDrawable(boolean dark) { this.dark = dark; }

        @Override public void draw(@NonNull Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            paint.setShader(new RadialGradient(w * 0.25f, h * 0.12f, w * 0.7f,
                    new int[]{dark ? 0x2838BDF8 : 0x1238BDF8, 0}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.45f, paint);
            paint.setShader(new RadialGradient(w * 0.8f, h * 0.16f, w * 0.7f,
                    new int[]{dark ? 0x28A855F7 : 0x12A855F7, 0}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.45f, paint);
            paint.setShader(null);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class StatIcon extends Drawable {
        static final int MUSIC = 0, STORAGE = 1, PIN = 2, QUEUE = 3;
        private final int type, color;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        StatIcon(int type, int color) { this.type = type; this.color = color; }

        @Override public void draw(@NonNull Canvas c) {
            float sx = getBounds().width() / 24f, sy = getBounds().height() / 24f;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(2f * sx);
            path.reset();
            switch (type) {
                case MUSIC -> { p.setStyle(Paint.Style.FILL); c.drawCircle(9 * sx, 17 * sy, 3.2f * sx, p); p.setStyle(Paint.Style.STROKE); path.moveTo(12 * sx, 17 * sy); path.lineTo(12 * sx, 5 * sy); path.lineTo(18 * sx, 7 * sy); c.drawPath(path, p); }
                case STORAGE -> { p.setStyle(Paint.Style.STROKE); rect.set(5 * sx, 5 * sy, 19 * sx, 9 * sy); c.drawOval(rect, p); path.moveTo(5 * sx, 7 * sy); path.lineTo(5 * sx, 17 * sy); path.arcTo(5 * sx, 15 * sy, 19 * sx, 19 * sy, 180, -180, false); path.lineTo(19 * sx, 7 * sy); c.drawPath(path, p); c.drawArc(5 * sx, 10 * sy, 19 * sx, 14 * sy, 0, 180, false, p); }
                case PIN -> { p.setStyle(Paint.Style.STROKE); path.moveTo(15 * sx, 4 * sy); path.lineTo(20 * sx, 9 * sy); path.moveTo(16 * sx, 6 * sy); path.lineTo(10 * sx, 12 * sy); path.lineTo(7 * sx, 12 * sy); path.lineTo(12 * sx, 17 * sy); path.lineTo(12 * sx, 14 * sy); path.lineTo(18 * sx, 8 * sy); path.moveTo(9.5f * sx, 14.5f * sy); path.lineTo(5 * sx, 19 * sy); c.drawPath(path, p); }
                case QUEUE -> { p.setStyle(Paint.Style.STROKE); c.drawLine(9 * sx, 7 * sy, 19 * sx, 7 * sy, p); c.drawLine(9 * sx, 12 * sy, 19 * sx, 12 * sy, p); c.drawLine(9 * sx, 17 * sy, 19 * sx, 17 * sy, p); p.setStyle(Paint.Style.FILL); c.drawCircle(5.5f * sx, 7 * sy, 1.3f * sx, p); c.drawCircle(5.5f * sx, 12 * sy, 1.3f * sx, p); c.drawCircle(5.5f * sx, 17 * sy, 1.3f * sx, p); }
            }
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // endregion
}
