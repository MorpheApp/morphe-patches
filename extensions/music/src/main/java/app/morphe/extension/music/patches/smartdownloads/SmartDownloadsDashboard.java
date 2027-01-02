/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RectShape;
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

import androidx.annotation.Nullable;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.SmartDownloadsCleanupPreference;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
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

    private static final int COLOR_SWITCH_ON = 0xFFFF6D00;
    private static final int COLOR_SWITCH_OFF = 0xFF3F3F46;
    /** The glow behind the title and the totals, over the background of the app. */
    private static final int[] GLOW_COLORS = {0x3D683412, 0x183B1E0B, Color.TRANSPARENT};
    private static final int MATCH_BACKGROUND_ALPHA = 0xB8;

    private record State(int downloaded, long downloadedBytes, int pinned, int queued,
                         List<SmartDownloadTrack> recentTracks, List<SmartRecommendation> recommendations) {
    }

    private final Runnable onClosed;
    private final EditText searchBar;
    private final View welcomeBanner;
    /** The switch and the totals, which make room for the results of a search. */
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

    /**
     * @param onClosed Called on the main thread after the dashboard was closed.
     */
    public static void show(Context context, Runnable onClosed) {
        SmartDownloadsDashboard dashboard = new SmartDownloadsDashboard(context, onClosed);
        dashboard.open();
        dashboard.sync(null);
        dashboard.loadRecommendations(false, dashboard::reload);
    }

    private SmartDownloadsDashboard(Context context, Runnable onClosed) {
        super(context, null, str("morphe_music_smart_downloads_dashboard_title"));
        this.onClosed = onClosed;
        content.setBackground(createGlow());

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

        welcomeBanner = createWelcomeBanner();
        welcomeBanner.setVisibility(View.GONE);
        body.addView(welcomeBanner);

        overview = new LinearLayout(context);
        overview.setOrientation(LinearLayout.VERTICAL);
        body.addView(overview);

        enabledSwitch = CustomDialog.createSwitch(
                context, str("morphe_music_smart_downloads_title"), Settings.SMART_DOWNLOADS.get());
        enabledSwitch.setPadding(Dim.dp16, 0, Dim.dp16, 0);
        enabledSwitch.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        enabledSwitch.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{COLOR_SWITCH_ON, COLOR_SWITCH_OFF}));
        enabledSwitch.setOnCheckedChangeListener((button, checked) -> setSmartDownloadsEnabled(checked));
        overview.addView(enabledSwitch);
        overview.addView(createEmptyRow(str("morphe_music_smart_downloads_screen_summary")));

        LinearLayout totals = new LinearLayout(context);
        totals.setPadding(Dim.dp8, 0, Dim.dp8, Dim.dp16);
        downloadedCount = addTotal(totals, "yt_outline_music_shape_vd_theme_24",
                str("morphe_music_smart_downloads_state_cached"),
                () -> new SmartDownloadsSubPages.LibraryPage(this).open());
        storageSize = addTotal(totals, "yt_outline_mobile_vd_theme_24",
                str("morphe_music_smart_downloads_storage_category_title"),
                () -> new SmartDownloadsSubPages.StoragePage(this).open());
        pinnedCount = addTotal(totals, "yt_outline_pin_vd_theme_24",
                str("morphe_music_smart_downloads_tag_pinned"),
                () -> new SmartDownloadsSubPages.PinnedPage(this).open());
        queuedCount = addTotal(totals, "yt_outline_list_queue_vd_theme_24",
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
        updateWelcomeBanner();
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

    private void updateWelcomeBanner() {
        final boolean show = searchBar.getVisibility() != View.VISIBLE
                && Settings.SMART_DOWNLOADS_SYNC_WELCOME_PENDING.get();
        if (show == (welcomeBanner.getVisibility() == View.VISIBLE)) return;

        welcomeBanner.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            welcomeBanner.setAlpha(0f);
            welcomeBanner.setTranslationY(-Dim.dp12);
            welcomeBanner.animate().alpha(1f).translationY(0f).setDuration(280).start();
        }
    }

    /**
     * Finds the songs that were downloaded or removed by the app.
     *
     * @param message Shown once it's done, or null for none.
     */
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

    /**
     * @param onLoaded Called on the main thread once the recommendations were loaded.
     */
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
        // Also called when the switch shows a change made elsewhere.
        if (Settings.SMART_DOWNLOADS.get() != enabled) manager.setEnabled(enabled);
    }

    private void toggleSearch() {
        final boolean show = searchBar.getVisibility() != View.VISIBLE;
        searchBar.setVisibility(show ? View.VISIBLE : View.GONE);
        overview.setVisibility(show ? View.GONE : View.VISIBLE);
        bottomButtons.setVisibility(show ? View.GONE : View.VISIBLE);
        updateWelcomeBanner();
        if (show) {
            searchBar.requestFocus();
        } else {
            searchBar.setText("");
        }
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

    /**
     * Shown after a cloud backup was restored, until it's closed.
     */
    private View createWelcomeBanner() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Dim.dp16, Dim.dp12, Dim.dp12, Dim.dp12);

        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF141418, 0xFF1B1216, 0xFF42111B});
        bg.setCornerRadius(Dim.dp16);
        bg.setStroke(Dim.dp(1), 0xFF33262A);
        card.setBackground(bg);

        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp12);
        card.setLayoutParams(cardParams);

        // A red play icon with a sparkle.
        View badge = new View(context) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();

            @Override
            protected void onDraw(Canvas canvas) {
                final float cx = getWidth() * 0.46f;
                final float cy = getHeight() * 0.54f;
                final float r = Math.min(getWidth(), getHeight()) * 0.42f;

                paint.setColor(0xFFE60023);
                canvas.drawCircle(cx, cy, r, paint);

                paint.setColor(Color.WHITE);
                path.reset();
                path.moveTo(cx - r * 0.24f, cy - r * 0.36f);
                path.lineTo(cx - r * 0.24f, cy + r * 0.36f);
                path.lineTo(cx + r * 0.42f, cy);
                path.close();
                canvas.drawPath(path, paint);

                final float sx = cx + r * 0.72f;
                final float sy = cy - r * 0.72f;
                final float sr = r * 0.36f;
                paint.setColor(0xFFF3D7DC);
                path.reset();
                path.moveTo(sx, sy - sr);
                path.quadTo(sx, sy, sx + sr, sy);
                path.quadTo(sx, sy, sx, sy + sr);
                path.quadTo(sx, sy, sx - sr, sy);
                path.quadTo(sx, sy, sx, sy - sr);
                path.close();
                canvas.drawPath(path, paint);
            }
        };
        card.addView(badge, new LinearLayout.LayoutParams(Dim.dp(44), Dim.dp(44)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(Dim.dp12);
        textParams.setMarginEnd(Dim.dp8);

        TextView title = CustomDialog.createBoldText(
                context, str("morphe_music_smart_downloads_sync_banner_title"), 15);
        title.setTextColor(Color.WHITE);
        texts.addView(title);

        TextView subtitle = CustomDialog.createSecondaryText(
                context, str("morphe_music_smart_downloads_sync_banner_subtitle"), 12);
        subtitle.setTextColor(0xFFC2C2CA);
        subtitle.setPadding(0, Dim.dp2, 0, 0);
        texts.addView(subtitle);
        card.addView(texts, textParams);

        TextView okButton = CustomDialog.createBoldText(context, context.getString(android.R.string.ok), 13);
        okButton.setTextColor(Color.WHITE);
        okButton.setGravity(Gravity.CENTER);
        okButton.setPadding(Dim.dp16, Dim.dp6, Dim.dp16, Dim.dp6);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0x33FFFFFF);
        pillBg.setCornerRadius(Dim.dp(18));
        pillBg.setStroke(Dim.dp(1), 0x44FFFFFF);
        okButton.setBackground(pillBg);
        okButton.setOnClickListener(v -> {
            Settings.SMART_DOWNLOADS_SYNC_WELCOME_PENDING.save(false);
            card.animate().alpha(0f).translationY(-Dim.dp8).setDuration(200)
                    .withEndAction(() -> card.setVisibility(View.GONE)).start();
        });
        card.addView(okButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return card;
    }

    /**
     * A warm glow at the top of the page.
     */
    private static ShapeDrawable createGlow() {
        ShapeDrawable glow = new ShapeDrawable(new RectShape());
        glow.setShaderFactory(new ShapeDrawable.ShaderFactory() {
            @Override
            public Shader resize(int width, int height) {
                return new RadialGradient(width * 0.5f, height * 0.08f, Math.max(1, width * 0.85f),
                        GLOW_COLORS, new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP);
            }
        });
        return glow;
    }

    private TextView addTotal(LinearLayout totals, String icon, String label, Runnable onClick) {
        LinearLayout total = new LinearLayout(context);
        total.setOrientation(LinearLayout.VERTICAL);
        total.setPadding(Dim.dp4, Dim.dp8, Dim.dp4, Dim.dp8);
        total.setBackgroundResource(ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground));
        total.setOnClickListener(v -> onClick.run());

        // Above the label and not beside it, where a longer label would be cut off.
        ImageView iconView = new ImageView(context);
        iconView.setImageResource(ResourceUtils.getDrawableIdentifier(icon));
        iconView.setImageTintList(ColorStateList.valueOf(ThemeUtils.getDialogSecondaryTextColor()));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Dim.dp20, Dim.dp20);
        iconParams.gravity = Gravity.CENTER_HORIZONTAL;
        iconParams.bottomMargin = Dim.dp4;
        total.addView(iconView, iconParams);

        TextView value = CustomDialog.toSingleLine(CustomDialog.createBoldText(context, "", 20));
        value.setGravity(Gravity.CENTER);
        total.addView(value);

        TextView labelView = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, label, 12));
        labelView.setGravity(Gravity.CENTER);
        labelView.setPadding(0, Dim.dp4, 0, 0);
        total.addView(labelView);

        totals.addView(total, fillRow());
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
        match.setBackground(CustomDialog.createRoundedBackground(10,
                Utils.withAlpha(ThemeUtils.getAppBackgroundColor(), MATCH_BACKGROUND_ALPHA)));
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

    // endregion
}
