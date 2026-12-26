/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.theme.ThemeFilterPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ThumbnailLoader;

/**
 * A full screen page of Smart downloads, with the rows and the actions of songs that all pages share.
 * <p>
 * The songs are read and changed on the thread of {@link SmartDownloadsManager}.
 */
abstract class SmartDownloadsPage {

    static final int COLOR_DOWNLOADED = 0xFF81C784;
    static final int COLOR_DOWNLOADING = 0xFF4FC3F7;
    static final int COLOR_WAITING = 0xFFFFB74D;
    static final int COLOR_FAILED = 0xFFE57373;

    static final String ICON_DOWNLOAD = "yt_outline_download_white_24";
    static final String ICON_MORE = "yt_outline_overflow_vertical_white_24";
    static final String ICON_REMOVE = "yt_outline_trash_can_black_24";
    static final String ICON_CANCEL = "yt_outline_x_black_24";

    static final int COVER_RADIUS_DP = 6;
    /** Covers of the songs that were played, which are small. */
    private static final int MAX_COVERS = 100;
    private static final String WATCH_URL = "https://music.youtube.com/watch?v=";

    final Context context;
    final SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
    final SmartRecommendationEngine recommendations = SmartRecommendationEngine.getInstance();
    /**
     * The page below its title.
     */
    final LinearLayout content;
    private final LinearLayout titleBar;
    private final Dialog dialog;
    /**
     * The page this one was opened from, which shows the changes once this one closes.
     */
    @Nullable
    private final SmartDownloadsPage parent;
    private final LruCache<String, Bitmap> covers = new LruCache<>(MAX_COVERS);

    SmartDownloadsPage(Context context, @Nullable SmartDownloadsPage parent, String title) {
        this.context = context;
        this.parent = parent;

        dialog = new Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar);
        dialog.setOnDismissListener(d -> onClosed());

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setFitsSystemWindows(true);

        titleBar = new LinearLayout(context);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(Dim.dp4, Dim.dp4, Dim.dp4, Dim.dp4);
        titleBar.addView(createIconButton("yt_outline_arrow_left_white_24", ThemeUtils.getAppForegroundColor(),
                str("morphe_music_smart_downloads_back"), dialog::dismiss));
        TextView titleView = CustomDialog.toSingleLine(CustomDialog.createBoldText(context, title, 20));
        LinearLayout.LayoutParams titleParams = fillRow();
        titleParams.setMarginStart(Dim.dp8);
        titleBar.addView(titleView, titleParams);
        content.addView(titleBar);
    }

    /**
     * Shows the current songs. Called on the main thread when the page opens and after every change.
     */
    abstract void reload();

    void onClosed() {
        if (parent != null) parent.reload();
    }

    final void open() {
        dialog.setContentView(content);
        Window window = dialog.getWindow();
        if (window != null) {
            final int backgroundColor = ThemeUtils.getAppBackgroundColor();
            window.setBackgroundDrawable(new ColorDrawable(backgroundColor));
            window.setStatusBarColor(backgroundColor);
            window.setNavigationBarColor(backgroundColor);
            // Dark system bar icons only on a light background, which the light theme makes of a dark one.
            final boolean dark = Utils.isDarkModeEnabled() != ThemeColorPatch.isInverted();
            window.getDecorView().setSystemUiVisibility(dark
                    ? 0
                    : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        dialog.show();
        reload();
    }

    private void closeAll() {
        dialog.dismiss();
        if (parent != null) parent.closeAll();
    }

    final boolean isOpen() {
        return dialog.isShowing();
    }

    // region Data.

    /**
     * Reads data and shows it on the main thread, unless the page was closed.
     */
    final <T> void load(Supplier<T> read, Consumer<T> show) {
        manager.execute(() -> {
            T data = read.get();
            Utils.runOnMainThread(() -> {
                if (isOpen()) show.accept(data);
            });
        });
    }

    /**
     * Changes songs, and shows the returned message and the changed page.
     */
    final void change(Supplier<String> change) {
        manager.execute(() -> {
            Utils.showToastShort(change.get());
            Utils.runOnMainThread(() -> {
                if (isOpen()) reload();
            });
        });
    }

    // endregion

    // region Actions.

    final void play(String videoId) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(WATCH_URL + videoId));
        intent.setPackage(context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        context.startActivity(intent);
        closeAll();
    }

    final void togglePin(SmartDownloadTrack track) {
        change(() -> str(manager.togglePin(track.videoId, track.title, track.artist)
                ? "morphe_music_smart_downloads_toast_pinned"
                : "morphe_music_smart_downloads_toast_unpinned"));
    }

    final void remove(String videoId) {
        change(() -> str(manager.deleteTrack(videoId)
                ? "morphe_music_smart_downloads_toast_deleted"
                : "morphe_music_smart_downloads_remove_unavailable"));
    }

    final void download(String videoId) {
        whenTurnedOn(() -> change(() -> {
            manager.requestDownload(videoId);
            return str("morphe_music_smart_downloads_toast_queued_critical");
        }));
    }

    final void download(SmartRecommendation recommendation) {
        whenTurnedOn(() -> change(() -> {
            recommendations.download(recommendation);
            return str("morphe_music_smart_downloads_toast_queued_critical");
        }));
    }

    /**
     * Asks to turn on Smart downloads if it's off, as nothing is downloaded until then.
     */
    private void whenTurnedOn(Runnable action) {
        if (Settings.SMART_DOWNLOADS.get()) {
            action.run();
            return;
        }
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_turn_on_title"))
                .setMessage(str("morphe_music_smart_downloads_turn_on_message"))
                .setOkButton(str("morphe_music_smart_downloads_turn_on"), () -> {
                    manager.setEnabled(true);
                    action.run();
                })
                .setCancelButton()
                .show();
    }

    final void showActions(String title, Map<String, Runnable> actions) {
        List<Runnable> runnables = new ArrayList<>(actions.values());
        CustomDialogListPreference.createActionListDialog(context, title,
                actions.keySet().toArray(new String[0]), index -> runnables.get(index).run()).show();
    }

    final void showTrackActions(SmartDownloadTrack track) {
        String videoId = track.videoId;
        Map<String, Runnable> actions = new LinkedHashMap<>();
        actions.put(str("morphe_music_smart_downloads_action_play"), () -> play(videoId));
        actions.put(getPinLabel(track), () -> togglePin(track));
        actions.put(str(track.isProtected
                ? "morphe_music_smart_downloads_action_unprotect"
                : "morphe_music_smart_downloads_action_protect"), () -> change(() -> str(manager.toggleProtected(videoId)
                ? "morphe_music_smart_downloads_toast_protected"
                : "morphe_music_smart_downloads_toast_unprotected")));
        if (!track.isCached && !track.isDownloading) {
            actions.put(str("morphe_music_smart_downloads_action_cache_now"), () -> download(videoId));
        }
        actions.put(str("morphe_music_smart_downloads_action_exclude"), () -> change(() -> str(manager.excludeTrack(videoId)
                ? "morphe_music_smart_downloads_toast_excluded"
                : "morphe_music_smart_downloads_remove_unavailable")));
        actions.put(str("morphe_music_smart_downloads_action_delete"), () -> remove(videoId));
        showActions(track.displayName(), actions);
    }

    static String getPinLabel(SmartDownloadTrack track) {
        return str(track.isPinned
                ? "morphe_music_smart_downloads_action_unpin"
                : "morphe_music_smart_downloads_action_pin");
    }

    final void showRecommendationActions(SmartRecommendation recommendation) {
        Map<String, Runnable> actions = new LinkedHashMap<>();
        actions.put(str("morphe_music_smart_downloads_action_play"), () -> play(recommendation.videoId()));
        actions.put(str("morphe_music_smart_downloads_action_download"), () -> download(recommendation));
        actions.put(str("morphe_music_smart_downloads_action_not_interested"),
                () -> hide(recommendation, false));
        actions.put(str("morphe_music_smart_downloads_action_less_like_this"),
                () -> hide(recommendation, true));
        showActions(recommendation.title(), actions);
    }

    private void hide(SmartRecommendation recommendation, boolean lessLikeThis) {
        change(() -> {
            recommendations.hide(recommendation, lessLikeThis);
            return str(lessLikeThis
                    ? "morphe_music_smart_downloads_toast_less_like_this"
                    : "morphe_music_smart_downloads_toast_hidden");
        });
    }

    // endregion

    // region Views.

    final void addTitleButton(View button) {
        titleBar.addView(button);
    }

    static LinearLayout.LayoutParams fillRow() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    /**
     * @param color The color of the icon, as the icons of the app are black or white.
     */
    final ImageView createIconButton(String icon, int color, String description, Runnable onClick) {
        ImageView button = new ImageView(context);
        button.setImageResource(ResourceUtils.getDrawableIdentifier(icon));
        button.setImageTintList(ColorStateList.valueOf(color));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackgroundResource(ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackgroundBorderless));
        button.setContentDescription(description);
        button.setOnClickListener(v -> onClick.run());
        button.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
        return button;
    }

    /**
     * @param button A button at the end of the title, or null for none.
     */
    final View createSectionHeader(String title, @Nullable View button) {
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(Dim.dp48);
        header.setPadding(Dim.dp16, 0, Dim.dp16, 0);
        header.addView(CustomDialog.createBoldText(context, title, 17), fillRow());
        if (button != null) header.addView(button);
        return header;
    }

    final View createEmptyRow(String text) {
        TextView view = CustomDialog.createSecondaryText(context, text, 14);
        view.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp16);
        return view;
    }

    /**
     * @param size Width and height in pixels.
     */
    final ImageView createCover(String videoId, int size) {
        ImageView cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(CustomDialog.createRoundedBackground(COVER_RADIUS_DP, ThemeUtils.getDialogFaintColor()));
        cover.setClipToOutline(true);
        cover.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        // The light theme inverts the colors of the window.
        float[] photoMatrix = ThemeFilterPatch.createCurrentPhotoMatrix();
        if (photoMatrix != null) cover.setColorFilter(new ColorMatrixColorFilter(photoMatrix));
        loadCover(cover, videoId);
        return cover;
    }

    private void loadCover(ImageView view, String videoId) {
        Bitmap saved = covers.get(videoId);
        if (saved != null) {
            view.setImageBitmap(saved);
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            File file = manager.getThumbnailFile(videoId);
            Bitmap cover = file != null && file.exists() ? BitmapFactory.decodeFile(file.getPath()) : null;
            Utils.runOnMainThread(() -> {
                if (cover == null) {
                    ThumbnailLoader.load(view, videoId);
                } else {
                    covers.put(videoId, cover);
                    view.setImageBitmap(cover);
                }
            });
        });
    }

    /**
     * @param status  Third line of the row.
     * @param buttons Buttons at the end of the row.
     */
    final View createSongRow(String videoId, String title, String artist, CharSequence status, int statusColor,
                             boolean downloading, Runnable onClick, View... buttons) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dim.dp16, Dim.dp6, Dim.dp4, Dim.dp6);
        row.setBackgroundResource(ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground));
        row.setOnClickListener(v -> onClick.run());
        row.addView(createCover(videoId, Dim.dp48));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Dim.dp12, 0, Dim.dp8, 0);
        texts.addView(CustomDialog.toSingleLine(CustomDialog.createText(context, title.isEmpty() ? videoId : title, 15)));
        if (!artist.isEmpty()) {
            texts.addView(CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, artist, 13)));
        }
        TextView statusView = CustomDialog.createText(context, status, 12);
        statusView.setTextColor(statusColor);
        texts.addView(statusView);
        if (downloading) {
            ProgressBar progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
            progress.setIndeterminate(true);
            progress.setIndeterminateTintList(ColorStateList.valueOf(statusColor));
            texts.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp8));
        }
        row.addView(texts, fillRow());

        for (View button : buttons) {
            row.addView(button);
        }
        return row;
    }

    final View createTrackRow(SmartDownloadTrack track, String status, int statusColor, View... buttons) {
        return createSongRow(track.videoId, track.title, track.artist, status, statusColor, track.isDownloading,
                () -> showTrackActions(track), buttons);
    }

    /**
     * A row with the state of the song, and all actions behind one button.
     */
    final View createTrackRow(SmartDownloadTrack track) {
        String status;
        int color = ThemeUtils.getDialogSecondaryTextColor();
        if (track.isDownloading) {
            status = str("morphe_music_smart_downloads_state_downloading");
            color = COLOR_DOWNLOADING;
        } else if (track.isCached) {
            status = withTime(str("morphe_music_smart_downloads_state_cached"), track.cachedAtMs);
            color = COLOR_DOWNLOADED;
        } else if (track.isExcluded) {
            status = str("morphe_music_smart_downloads_toast_excluded");
        } else if (!track.failureReason.isEmpty()) {
            status = track.failureReason;
            color = COLOR_FAILED;
        } else {
            status = withTime(getPlaysText(track), track.lastPlayedMs);
        }
        return createTrackRow(track, status + getTags(track), color, createIconButton(ICON_MORE,
                ThemeUtils.getDialogSecondaryTextColor(), str("morphe_music_smart_downloads_more"),
                () -> showTrackActions(track)));
    }

    final View createRecommendationRow(SmartRecommendation recommendation) {
        String reason = recommendation.seedArtist().isEmpty()
                ? str("morphe_music_smart_downloads_recommendation_played")
                : str("morphe_music_smart_downloads_recommendation_similar", recommendation.seedArtist());
        return createSongRow(recommendation.videoId(), recommendation.title(), recommendation.artist(),
                getMatchText(recommendation) + " - " + reason, ThemeUtils.getDialogSecondaryTextColor(), false,
                () -> showRecommendationActions(recommendation),
                createIconButton(ICON_DOWNLOAD, ThemeUtils.getDialogTextColor(),
                        str("morphe_music_smart_downloads_action_download"), () -> download(recommendation)));
    }

    static String getMatchText(SmartRecommendation recommendation) {
        return str("morphe_music_smart_downloads_recommendation_match", recommendation.matchPercent());
    }

    static String getPlaysText(SmartDownloadTrack track) {
        return str("morphe_music_smart_downloads_state_plays",
                track.playCount, SmartDownloadsManager.getPlayThreshold());
    }

    static String getTags(SmartDownloadTrack track) {
        StringBuilder tags = new StringBuilder();
        if (track.isPinned) tags.append(" - ").append(str("morphe_music_smart_downloads_tag_pinned"));
        if (track.isProtected) tags.append(" - ").append(str("morphe_music_smart_downloads_tag_protected"));
        if (track.isLiked) tags.append(" - ").append(str("morphe_music_smart_downloads_tag_liked"));
        return tags.toString();
    }

    static String withTime(String text, long timeMs) {
        return timeMs <= 0 ? text : text + " - " + DateUtils.getRelativeTimeSpanString(
                timeMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE);
    }

    final String formatSize(long bytes) {
        return Formatter.formatShortFileSize(context, bytes);
    }

    // endregion

    /**
     * A list that creates the rows once they are scrolled to, as Smart downloads can know hundreds of songs.
     */
    static final class RowList extends ListView {
        private List<Supplier<View>> rows = List.of();
        private final BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return rows.size();
            }

            @Override
            public Object getItem(int position) {
                return rows.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, @Nullable View recycled, ViewGroup parent) {
                return rows.get(position).get();
            }
        };

        RowList(Context context) {
            super(context);
            setDivider(null);
            setSelector(android.R.color.transparent);
            setItemsCanFocus(true);
            setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            setAdapter(adapter);
        }

        /**
         * Replaces the rows, and keeps the scroll position.
         */
        void setRows(List<Supplier<View>> newRows) {
            rows = newRows;
            adapter.notifyDataSetChanged();
        }
    }
}
