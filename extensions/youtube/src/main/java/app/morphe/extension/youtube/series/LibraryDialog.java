/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.series.TrackerModels.Episode;
import static app.morphe.extension.youtube.series.TrackerModels.Progress;
import static app.morphe.extension.youtube.series.TrackerModels.Series;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.shared.ui.AfterTextChanged;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.ThumbnailLoader;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;

/** Activity-scoped native UI. Catalog pages contain at most 100 views. */
final class LibraryDialog {
    private final Activity activity;
    private final boolean seriesOnly;
    private final TrackerService service;
    private final LinearLayout root;
    private final TextView heading, addAction, moreAction;
    private final ImageButton backAction;
    private final LinearLayout content;
    private final ScrollView scroll;
    private final LinearLayout searchBar;
    private final EditText search;
    private List<Series> libraryRows = Collections.emptyList();
    private final EpisodeReveal episodeReveal = new EpisodeReveal();
    private int renderGeneration;
    private final List<Dialog> children = new ArrayList<>();
    private final Runnable listener = this::reload;
    private String selected = "";
    private int page, request, restoreScroll = -1;
    private boolean showHidden, closed, selecting, resumed = true;
    private final ContinueRequest continuation = new ContinueRequest();
    private final Runnable syncTick =
            new Runnable() {
                public void run() {
                    if (!alive()) return;
                    if (resumed && root.hasWindowFocus() && HistoryUi.libraryExposed())
                        service.syncYouTube(false, () -> {});
                    root.postDelayed(this, 30_000);
                }
            };
    private final LinearLayout undoBar;
    private long displayedUndo = -1;
    private final Application.ActivityLifecycleCallbacks lifecycle =
            new ActivityLifecycleAdapter() {
                public void onActivityDestroyed(@NonNull Activity a) {
                    if (a == activity) close();
                }

                public void onActivityResumed(@NonNull Activity a) {
                    if (a == activity) {
                        resumed = true;
                        if (alive() && HistoryUi.libraryExposed())
                            service.syncYouTube(false, () -> {});
                        root.removeCallbacks(syncTick);
                        root.postDelayed(syncTick, 30_000);
                    }
                }

                public void onActivityPaused(@NonNull Activity a) {
                    if (a == activity) {
                        resumed = false;
                        root.removeCallbacks(syncTick);
                        cancelContinue();
                    }
                }
            };

    static LibraryDialog embedded(Activity activity, boolean seriesOnly) {
        return new LibraryDialog(activity, seriesOnly);
    }

    View view() {
        return root;
    }

    void refresh() {
        reload();
        service.refreshStale();
        if (resumed) service.syncYouTube(false, () -> {});
    }

    void openSeries(String id) {
        hideSearchKeyboard();
        cancelContinue();
        selected = id;
        showHidden = false;
        episodeReveal.request();
        page = 0;
        scroll.scrollTo(0, 0);
        service.acknowledgeEpisodes(id);
        reload();
    }

    String query() {
        return search.getText().toString();
    }

    void setQuery(String query) {
        search.setText(query);
    }

    void hideSearchKeyboard() {
        search.clearFocus();
        InputMethodManager keyboard = (InputMethodManager)
                activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void follow() {
        FollowFlow.show(activity, "", this::openSeries);
    }

    String selected() {
        return selected;
    }

    boolean showHidden() {
        return showHidden;
    }

    int page() {
        return page;
    }

    int scrollY() {
        return scroll.getScrollY();
    }

    void restore(String id, boolean hidden, int value, int y) {
        cancelContinue();
        episodeReveal.cancel();
        selected = id;
        showHidden = hidden;
        page = Math.max(0, value);
        restoreScroll = Math.max(0, y);
        reload();
    }

    boolean back() {
        if (selected.isEmpty()) return false;
        cancelContinue();
        selected = "";
        episodeReveal.cancel();
        page = 0;
        scroll.scrollTo(0, 0);
        reload();
        return true;
    }

    private LibraryDialog(Activity activity, boolean seriesOnly) {
        this.activity = activity;
        this.seriesOnly = seriesOnly;
        service = TrackerService.get(activity);
        TrackerRuntime.flush();
        root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(HistoryUi.surface());
        LinearLayout toolbar = new LinearLayout(activity);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(
                HistoryUi.dp(4),
                HistoryUi.dp(4),
                HistoryUi.dp(4),
                HistoryUi.dp(4));
        backAction = new ImageButton(activity);
        backAction.setImageDrawable(
                new UiIcon(
                        UiIcon.BACK, HistoryUi.foreground(), HistoryUi.dp(24)));
        backAction.setBackground(HistoryUi.ripple(false));
        backAction.setOnClickListener(v -> HistoryUi.navigateUp(activity));
        toolbar.addView(
                backAction,
                new LinearLayout.LayoutParams(
                        HistoryUi.dp(48), HistoryUi.dp(48)));
        heading = new TextView(activity);
        heading.setTextSize(20);
        heading.setMaxLines(1);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setTextColor(HistoryUi.foreground());
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, HistoryUi.dp(48), 1));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        addAction = iconAction(UiIcon.ADD, str("morphe_series_tracker_follow"), this::follow);
        toolbar.addView(addAction);
        moreAction = iconAction(UiIcon.MORE, str("morphe_series_tracker_ui_more_options"), this::menu);
        toolbar.addView(moreAction);
        root.addView(toolbar);
        // Match native History's full-width, 48dp search surface and leading icon.
        root.setFocusableInTouchMode(true);
        searchBar = new LinearLayout(activity);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackgroundColor(HistoryUi.dark() ? 0xff191919 : 0xfff2f2f2);
        ImageView searchIcon = new ImageView(activity);
        searchIcon.setImageDrawable(
                new UiIcon(
                        UiIcon.SEARCH, HistoryUi.secondary(), HistoryUi.dp(24)));
        searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        searchIcon.setPadding(HistoryUi.dp(16), 0, HistoryUi.dp(12), 0);
        searchBar.addView(
                searchIcon,
                new LinearLayout.LayoutParams(
                        HistoryUi.dp(52), HistoryUi.dp(48)));
        search = new EditText(activity);
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setTextColor(HistoryUi.foreground());
        search.setHintTextColor(HistoryUi.secondary());
        search.setHint(str("morphe_series_tracker_search_series"));
        search.setContentDescription(str("morphe_series_tracker_search_series"));
        search.setBackground(null);
        search.setPadding(HistoryUi.dp(4), 0, 0, 0);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setMinHeight(HistoryUi.dp(48));
        searchBar.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton clear = new ImageButton(activity);
        clear.setImageDrawable(new UiIcon(UiIcon.CLOSE, HistoryUi.foreground(), HistoryUi.dp(24)));
        clear.setBackground(HistoryUi.ripple(false));
        clear.setContentDescription(str("morphe_series_tracker_clear_search"));
        clear.setVisibility(View.GONE);
        clear.setOnClickListener(v -> search.setText(""));
        searchBar.addView(
                clear,
                new LinearLayout.LayoutParams(HistoryUi.dp(48), HistoryUi.dp(48)));
        searchBar.setPadding(0, 0, HistoryUi.dp(16), 0);
        root.addView(searchBar, new LinearLayout.LayoutParams(-1, -2));
        content = column();
        scroll = new SeriesScrollView(activity);
        scroll.setFillViewport(true);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        undoBar = new LinearLayout(activity);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setPadding(HistoryUi.dp(16), 0, HistoryUi.dp(8), 0);
        undoBar.setVisibility(View.GONE);
        undoBar.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(undoBar, new LinearLayout.LayoutParams(-1, -2));
        scroll.setClipToPadding(false);
        search.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) {
                return false;
            }
            hideSearchKeyboard();
            return true;
        });
        search.addTextChangedListener((AfterTextChanged) s -> {
            clear.setVisibility(Utils.isEmpty(s) ? View.GONE : View.VISIBLE);
            if (selected.isEmpty() && alive()) {
                scroll.scrollTo(0, 0);
                renderLibrary(libraryRows);
            }
        });
        ViewTreeObserver.OnGlobalLayoutListener layout = () -> {
            final int id = ResourceUtils.getIdIdentifier("bottom_bar_container");
            View bar = activity.findViewById(id);
            int padding = HistoryUi.dp(24);
            if (bar != null && bar.isShown()) {
                int[] top = new int[2], bottom = new int[2];
                bar.getLocationOnScreen(top);
                scroll.getLocationOnScreen(bottom);
                padding += Math.max(0, bottom[1] + scroll.getHeight() - top[1]);
            }
            if (scroll.getPaddingBottom() != padding) scroll.setPadding(0, 0, 0, padding);
        };
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private ViewTreeObserver observer;

            public void onViewAttachedToWindow(@NonNull View v) {
                observer = root.getViewTreeObserver();
                observer.addOnGlobalLayoutListener(layout);
                activity.getApplication().registerActivityLifecycleCallbacks(lifecycle);
                service.listen(listener);
                reload();
                root.post(syncTick);
            }

            public void onViewDetachedFromWindow(@NonNull View v) {
                cancelContinue();
                if (observer != null && observer.isAlive())
                    observer.removeOnGlobalLayoutListener(layout);
                observer = null;
                activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
                service.unlisten(listener);
                root.removeCallbacks(syncTick);
                for (Dialog child : new ArrayList<>(children)) child.dismiss();
                ThumbnailLoader.evictAll();
            }
        });
        label(content, str("morphe_series_tracker_ui_loading_saved_series"), 16);
    }

    private void close() {
        cancelContinue();
        closed = true;
        root.removeCallbacks(syncTick);
        service.unlisten(listener);
        activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
        for (Dialog child : new ArrayList<>(children)) child.dismiss();
        children.clear();
    }

    private boolean alive() {
        return !closed
                && root.isAttachedToWindow()
                && !activity.isDestroyed()
                && !activity.isFinishing();
    }

    private void reload() {
        if (!alive()) return;
        int version = ++request;
        if (selected.isEmpty()) {
            service.library(rows -> {
                        if (alive() && version == request) renderLibrary(rows);
                    },
                    this::readError);
        } else {
            service.series(
                    selected,
                    s -> {
                        if (alive() && version == request) renderSeries(s);
                    },
                    message -> {
                        if (!alive() || version != request) return;
                        selected = "";
                        episodeReveal.cancel();
                        page = 0;
                        error(message);
                        reload();
                    });
        }
    }

    private void startRender(String title) {
        renderGeneration = episodeReveal.beginRender();
        final int y = restoreScroll >= 0 ? restoreScroll : scroll.getScrollY();
        restoreScroll = -1;
        content.removeAllViews();
        heading.setText(title);
        searchBar.setVisibility(selected.isEmpty() ? View.VISIBLE : View.GONE);
        heading.setTextSize(20);
        backAction.setContentDescription(str(!selected.isEmpty()
                ? "morphe_series_tracker_ui_all_series"
                : seriesOnly ? "morphe_settings_navigate_up" : "morphe_series_tracker_ui_watch_history"));
        addAction.setVisibility(selected.isEmpty() ? View.VISIBLE : View.GONE);
        moreAction.setVisibility(selected.isEmpty() ? View.VISIBLE : View.GONE);
        episodeReveal.restoreAfterLayout(scroll, y, renderGeneration);
        if (!service.storageError().isEmpty()) {
            label(content, str(service.storageError()), 14);
            button(
                    content,
                    str("morphe_series_tracker_ui_retry_saving"),
                    () -> service.retryStorage(this::error));
        }
        long currentUndo = service.canUndo() ? service.undoSerial() : -1;
        if (displayedUndo != currentUndo) {
            displayedUndo = currentUndo;
            undoBar.removeAllViews();
            undoBar.setVisibility(currentUndo >= 0 ? View.VISIBLE : View.GONE);
            if (currentUndo >= 0) {
                undoBar.addView(label(null, str(service.undoMessage()), 14),
                        new LinearLayout.LayoutParams(0, -2, 1));
                undoBar.addView(action(
                        str("morphe_series_tracker_undo"),
                        () -> service.undo(this::reload, this::error)));
            }
        }
    }

    private void pausedNotice() {
        String status = service.syncStatus();
        if (!status.isEmpty()) label(content, str(status), 14);
        if (RecordingPrivacy.allowsRecording()) return;
        LinearLayout notice = new LinearLayout(activity);
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.addView(
                label(null, str("morphe_series_tracker_tracking_paused"), 14),
                new LinearLayout.LayoutParams(0, -2, 1));
        notice.addView(action(
                str("morphe_series_tracker_enable_short"),
                () -> RecordingPreference.requestEnable(activity, this::reload)));
        content.addView(notice);
    }

    private void renderLibrary(List<Series> rows) {
        libraryRows = rows;
        startRender(str("morphe_series_tracker_ui_series"));
        if (rows.isEmpty()) {
            addAction.setVisibility(View.GONE);
            moreAction.setVisibility(View.GONE);
            label(content, str("morphe_series_tracker_empty_library"), 14);
            button(content, str("morphe_series_tracker_follow"), this::follow);
            return;
        }
        pausedNotice();
        List<Series> ordered = new ArrayList<>();
        String query = searchKey(query());
        for (Series row : rows) if (searchKey(row.name()).contains(query)) ordered.add(row);
        if (ordered.isEmpty()) label(content, str("morphe_series_tracker_no_search_results"), 14);
        ordered.sort(Comparator.comparingInt(
                s -> ResumePlanner.plan(s).kind() == ResumePlanner.Kind.CAUGHT_UP ? 1 : 0));
        for (Series s : ordered) {
            ResumePlanner.Plan plan = ResumePlanner.plan(s);
            Episode cover = null;
            for (Episode e : s.episodes())
                if (e.videoId.equals(plan.videoId())) {
                    cover = e;
                    break;
                }
            if (cover == null && !s.episodes().isEmpty()) {
                cover = s.episodes().get(0);
                for (Episode e : s.episodes())
                    if (!s.isHidden(e.videoId)) {
                        cover = e;
                        break;
                    }
            }
            String subtitle = plan.playable()
                    ? (plan.ordinal() > 0
                       ? str("morphe_series_tracker_episode_position",
                    s.episodeNumber(plan.ordinal()),
                    MediaTime.format(plan.positionMs()))
                       : str("morphe_series_tracker_saved_position",
                    MediaTime.format(plan.positionMs())))
                    : str(plan.messageKey());
            if (s.newEpisodeCount() > 0 && plan.playable() && plan.positionMs() == 0)
                subtitle = s.newEpisodeCount() == 1
                        ? str("morphe_series_tracker_new_episode")
                        : str("morphe_series_tracker_new_episodes", s.newEpisodeCount());
            if (cover != null && cover.available) {
                String releaseAge = EpisodeInfo.releaseAge(activity, cover.videoInfo, s.fetchedAt());
                if (!releaseAge.isEmpty()) subtitle += " · " + releaseAge;
            }
            LinearLayout row = mediaRow(
                    cover == null ? s.bookmarkId() : cover.videoId,
                    s.name(),
                    "",
                    subtitle,
                    () -> openSeries(s.id()),
                    () -> seriesMenu(s),
                    plan.positionMs(),
                    cover == null ? 0 : cover.durationMs,
                    true);
            if (plan.playable()) resumeThumbnail((FrameLayout) row.getChildAt(0), s);
            else if (plan.kind() == ResumePlanner.Kind.CAUGHT_UP) {
                FrameLayout thumbnail = (FrameLayout) row.getChildAt(0);
                thumbnailBadge(thumbnail, UiIcon.CHECK);
                thumbnail.setContentDescription(
                        s.name() + ", " + str(plan.messageKey()));
            }
            content.addView(row);
        }
    }

    private static String searchKey(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .trim();
    }

    private void thumbnailBadge(FrameLayout thumbnail, int icon) {
        ImageView play = new ImageView(activity);
        play.setImageDrawable(new UiIcon(icon, Color.WHITE, HistoryUi.dp(24)));
        play.setPadding(
                HistoryUi.dp(6),
                HistoryUi.dp(6),
                HistoryUi.dp(6),
                HistoryUi.dp(6));
        play.setBackground(HistoryUi.rounded(0xaa000000, 18));
        play.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        thumbnail.addView(
                play,
                new FrameLayout.LayoutParams(
                        HistoryUi.dp(36),
                        HistoryUi.dp(36),
                        Gravity.CENTER));
    }

    private void resumeThumbnail(FrameLayout thumbnail, Series series) {
        thumbnailBadge(thumbnail, UiIcon.PLAY);
        thumbnail.setForeground(HistoryUi.ripple(false));
        thumbnail.setFocusable(true);
        thumbnail.setContentDescription(str(
                "morphe_series_tracker_continue_series", series.name()));
        thumbnail.setAccessibilityDelegate(
                new View.AccessibilityDelegate() {
                    @Override
                    public void onInitializeAccessibilityNodeInfo(
                            @NonNull View host, @NonNull AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.setClassName(Button.class.getName());
                    }
                });
        thumbnail.setOnClickListener(v -> continueSeries(series.id()));
    }

    private void renderSeries(Series s) {
        startRender(str("morphe_series_tracker_ui_all_series"));
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.TOP);
        TextView title = label(null, s.name(), 20);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(
                iconAction(UiIcon.MORE, str("morphe_series_tracker_ui_more_options"), () -> seriesMenu(s)),
                new LinearLayout.LayoutParams(
                        HistoryUi.dp(48), HistoryUi.dp(48)));
        content.addView(header);
        ResumePlanner.Plan plan = ResumePlanner.plan(s);
        label(
                content,
                plan.kind() == ResumePlanner.Kind.CAUGHT_UP
                        ? str(plan.messageKey())
                        : s.complete()
                                ? str("morphe_series_tracker_watched_count",
                                        s.watchedCount(),
                                        s.playableCount())
                                : str("morphe_series_tracker_ui_playlist_bookmark"),
                14);
        if (plan.playable()) {
            content.addView(
                    continueButton(() -> continueSeries(s.id())),
                    new LinearLayout.LayoutParams(-2, -2));
        } else if (plan.kind() == ResumePlanner.Kind.CHOOSE) {
            recovery(s);
        } else if (plan.kind() != ResumePlanner.Kind.CAUGHT_UP) label(content, str(plan.messageKey()), 14);
        pausedNotice();
        if (!s.bookmarkId().isEmpty() && (!s.complete() || plan.kind() == ResumePlanner.Kind.CHOOSE))
            button(
                    content,
                    str("morphe_series_tracker_ui_open_saved_video"),
                    () -> play(s, s.bookmarkId(), -1, s.progress(s.bookmarkId()).positionMs(), false));
        if (s.status().equals("loading"))
            label(content, str("morphe_series_tracker_ui_refreshing_episodes"), 12);
        if (!s.error().isEmpty()) label(content, str(s.error()), 12);
        if (!s.complete()) {
            label(content, str("morphe_series_tracker_catalog_unavailable"), 14);
            return;
        }
        Switch hide = CustomDialog.createSwitch(activity, str("morphe_series_tracker_hide_watched"), s.hideWatched());
        Switch advance = CustomDialog.createSwitch(
                activity, str("morphe_series_tracker_watched_on_advance"), s.watchedOnAdvance());
        hide.setOnCheckedChangeListener(
                (button, checked) -> {
                    episodeReveal.cancel();
                    hide.setEnabled(false);
                    advance.setEnabled(false);
                    service.seriesOptions(
                            s,
                            s.reverseOrder(),
                            checked,
                            s.watchedOnAdvance(),
                            () -> {
                                page = 0;
                                scroll.scrollTo(0, 0);
                                reload();
                            },
                            this::optionFailed);
                });
        content.addView(hide, new LinearLayout.LayoutParams(-1, -2));
        advance.setOnCheckedChangeListener(
                (button, checked) -> {
                    hide.setEnabled(false);
                    advance.setEnabled(false);
                    service.seriesOptions(
                            s,
                            s.reverseOrder(),
                            s.hideWatched(),
                            checked,
                            this::reload,
                            this::optionFailed);
                });
        content.addView(advance, new LinearLayout.LayoutParams(-1, -2));
        List<Episode> hiddenEpisodes = s.hiddenEpisodes();
        if (!hiddenEpisodes.isEmpty()) {
            Switch hidden = CustomDialog.createSwitch(
                    activity, str("morphe_series_tracker_show_hidden_episodes"), showHidden);
            hidden.setOnCheckedChangeListener(
                    (button, checked) -> {
                        showHidden = checked;
                        episodeReveal.cancel();
                        page = 0;
                        reload();
                    });
            content.addView(hidden, new LinearLayout.LayoutParams(-1, -2));
            if (showHidden)
                button(
                        content,
                        str("morphe_series_tracker_restore_all_episodes"),
                        () -> service.clearHiddenEpisodes(s, this::reload, this::error));
        } else if (showHidden) {
            // The last hidden episode was restored, or is no longer in the playlist.
            showHidden = false;
            page = 0;
        }
        List<Episode> available = showHidden ? hiddenEpisodes : s.visibleEpisodes();
        int currentIndex = episodeReveal.targetIndex(plan, available);
        if (available.isEmpty()) {
            if (s.playableCount() == 0) label(content, str("morphe_series_tracker_no_available_episodes"), 14);
            return;
        }
        if (currentIndex >= 0) page = currentIndex / 100;
        page = Math.min(page, (available.size() - 1) / 100);
        int from = page * 100, to = Math.min(available.size(), from + 100);
        if (available.size() > 100)
            label(
                    content,
                    str("morphe_series_tracker_episode_range",
                            from + 1,
                            to,
                            available.size()),
                    14);
        if (page > 0)
            button(
                    content,
                    str("morphe_series_tracker_ui_previous_100"),
                    () -> {
                        episodeReveal.cancel();
                        page--;
                        scroll.scrollTo(0, 0);
                        reload();
                    });
        for (int i = from; i < to; i++) {
            Episode e = available.get(i);
            Progress p = s.progress(e.videoId);
            Runnable menu = () -> episodeMenu(s, e);
            LinearLayout row =
                    mediaRow(
                            e.videoId,
                            EpisodeInfo.title(e),
                            EpisodeInfo.format(activity, e.videoInfo, s.fetchedAt()),
                            "",
                            showHidden ? menu : () ->
                                    play(
                                            s,
                                            e.videoId,
                                            e.ordinal,
                                            p.watched() ? 0 : p.positionMs(),
                                            p.watched()),
                            menu,
                            p.watched() ? e.durationMs : p.positionMs(),
                            e.durationMs,
                            false);
            if (p.watched()) {
                FrameLayout thumbnail = (FrameLayout) row.getChildAt(0);
                thumbnailBadge(thumbnail, UiIcon.CHECK);
                thumbnail.setContentDescription(
                        EpisodeInfo.title(e)
                                + ", "
                                + str("morphe_series_tracker_watched"));
            }
            content.addView(row);
            if (i == currentIndex) episodeReveal.revealAfterLayout(scroll, row, renderGeneration);
        }
        if (to < available.size())
            button(
                    content,
                    str("morphe_series_tracker_ui_next_100"),
                    () -> {
                        episodeReveal.cancel();
                        page++;
                        scroll.scrollTo(0, 0);
                        reload();
                    });
    }

    /** Shows the saved options again, as the failed switch was already toggled. */
    private void optionFailed(String key) {
        reload();
        error(key);
    }

    private void recovery(Series series) {
        List<Episode> matches = new ArrayList<>();
        for (Episode e : series.episodes())
            if (e.available && e.videoId.equals(series.cursorId())) matches.add(e);
        label(content, str(matches.size() > 1
                ? "morphe_series_tracker_recovery_duplicate"
                : "morphe_series_tracker_recovery_missing"), 14);
        List<Episode> candidates = new ArrayList<>(matches);
        if (candidates.isEmpty() && !series.recoveryId().isEmpty()) {
            for (Episode e : series.episodes()) {
                if (series.isPlayable(e) && e.videoId.equals(series.recoveryId())) candidates.add(e);
            }
        }
        for (Episode e : candidates) {
            String caption = str("morphe_series_tracker_recovery_continue",
                    series.episodeNumber(e.ordinal), EpisodeInfo.title(e));
            Progress progress = series.progress(e.videoId);
            boolean watched = progress.watched();
            button(content, caption, () -> play(series, e.videoId, e.ordinal, watched
                    ? 0
                    : progress.positionMs(), watched));
        }
        label(content, str("morphe_series_tracker_recovery_choose"), 14);
    }

    private void episodeMenu(Series s, Episode e) {
        String title = s.episodeNumber(e.ordinal) + ". " + EpisodeInfo.title(e);
        if (s.isHidden(e.videoId)) {
            choice(title,
                    List.of(str("morphe_series_tracker_restore_episode")),
                    List.of(() -> setEpisodeHidden(s, e, false)));
            return;
        }
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        Progress p = s.progress(e.videoId);
        if (e.available) {
            labels.add(p.watched()
                    ? str("morphe_series_tracker_ui_play_again_from_0_00")
                    : str("morphe_series_tracker_resume_at",
                    MediaTime.format(p.positionMs())));
            actions.add(() -> play(
                    s,
                    e.videoId,
                    e.ordinal,
                    p.watched() ? 0 : p.positionMs(),
                    p.watched()));
            if (!p.watched() && p.positionMs() > 0) {
                labels.add(str("morphe_series_tracker_ui_restart_from_0_00"));
                actions.add(() -> play(s, e.videoId, e.ordinal, 0, true));
            }
        }
        if (e.available) {
            labels.add(str("morphe_series_tracker_start_here"));
            actions.add(() -> {
                TrackerRuntime.flush();
                service.startHere(s, e, this::reload, this::error);
            });
        }
        labels.add(str(p.watched()
                ? "morphe_series_tracker_ui_mark_unwatched"
                : "morphe_series_tracker_ui_mark_watched"));
        actions.add(() -> mark(e, p.watched()
                ? TrackerModels.Override.UNWATCHED
                : TrackerModels.Override.WATCHED));
        if (p.override() != TrackerModels.Override.AUTO) {
            labels.add(str("morphe_series_tracker_ui_use_automatic_status"));
            actions.add(() -> mark(e, TrackerModels.Override.AUTO));
        }
        labels.add(str("morphe_series_tracker_watched_to_here"));
        actions.add(() -> {
            TrackerRuntime.flush();
            service.through(s, e.ordinal, this::reload, this::error);
        });
        labels.add(str("morphe_series_tracker_hide_episode"));
        actions.add(() -> setEpisodeHidden(s, e, true));
        choice(title, labels, actions);
    }

    private void setEpisodeHidden(Series s, Episode e, boolean hidden) {
        episodeReveal.cancel();
        service.setEpisodeHidden(s, e, hidden, this::reload, this::error);
    }

    private void mark(Episode e, TrackerModels.Override value) {
        TrackerRuntime.flush();
        service.mark(e.videoId, value, this::reload, this::error);
    }

    private void cancelContinue() {
        continuation.cancel();
        if (selecting) {
            selecting = false;
            TrackerRuntime.cancelLaunch();
        }
    }

    private void continueSeries(String id) {
        if (continuation.waiting()) return;
        int token = continuation.begin();
        TrackerRuntime.flush();
        // The deadline bounds the user's wait even when a background check is already running.
        Runnable finish = () -> finishContinue(id, token);
        root.postDelayed(finish, 2500);
        service.syncYouTube(id, finish);
    }

    private void finishContinue(String id, int token) {
        if (!alive() || !resumed || !continuation.claim(token)) return;
        service.series(id,
                fresh -> {
                    if (!alive() || !resumed || continuation.stale(token)) return;
                    ResumePlanner.Plan plan = ResumePlanner.plan(fresh);
                    if (plan.playable())
                        play(fresh, plan.videoId(), plan.ordinal(), plan.positionMs(), false);
                    else if (plan.kind() == ResumePlanner.Kind.CHOOSE) openSeries(id);
                    else {
                        reload();
                        toast(plan.messageKey());
                    }
                },
                this::error);
    }

    private void play(Series s, String id, int ordinal, long position, boolean restart) {
        cancelContinue();
        int token = continuation.begin();
        continuation.claim(token); // Protect the queued selection until its launch callback.
        selecting = true;
        TrackerRuntime.prepareLaunch();
        service.select(
                s,
                id,
                ordinal,
                restart,
                () -> {
                    if (continuation.stale(token)) return;
                    selecting = false;
                    if (!alive() || !resumed) {
                        TrackerRuntime.cancelLaunch();
                        return;
                    }
                    try {
                        SeriesPlayback.activate(s, id, ordinal);
                        ResumeLauncher.launch(new LaunchRequest(id, s.id(), position));
                    } catch (RuntimeException failure) {
                        Logger.printException(() -> "Could not open episode", failure);
                        SeriesPlayback.clear();
                        toast("morphe_series_tracker_open_failed");
                    }
                },
                message -> {
                    if (continuation.stale(token)) return;
                    selecting = false;
                    TrackerRuntime.cancelLaunch();
                    error(message);
                });
    }

    private void openPlaylist(Series s) {
        try {
            activity.startActivity(new Intent(
                    Intent.ACTION_VIEW,
                    new Uri.Builder()
                            .scheme("https")
                            .authority("www.youtube.com")
                            .path("playlist")
                            .appendQueryParameter("list", s.id())
                            .build())
                    .setPackage(activity.getPackageName()));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open playlist", failure);
            error("morphe_series_tracker_playlist_failed");
        }
    }

    private void seriesMenu(Series s) {
        choice(
                str("morphe_series_tracker_ui_series_options"),
                Arrays.asList(
                        str("morphe_series_tracker_episode_order"),
                        str("morphe_series_tracker_ui_refresh_episodes"),
                        str("morphe_rename"),
                        str("morphe_series_tracker_ui_open_playlist_in_youtube"),
                        str("morphe_series_tracker_ui_remove_from_library")),
                Arrays.asList(
                        () -> orderMenu(s),
                        () -> service.refresh(s.id(), this::error),
                        () -> rename(s),
                        () -> openPlaylist(s),
                        () -> service.remove(
                                s.id(),
                                () -> {
                                    selected = "";
                                    episodeReveal.cancel();
                                    page = 0;
                                    reload();
                                },
                                this::error)));
    }

    private void orderMenu(Series s) {
        NativeSheet sheet = new NativeSheet(activity, str("morphe_series_tracker_episode_order"));
        ChoiceGroup<Boolean> options = ChoiceGroup.list(activity, reverse -> service.seriesOptions(
                s,
                reverse,
                s.hideWatched(),
                s.watchedOnAdvance(),
                () -> {
                    sheet.dialog.dismiss();
                    episodeReveal.cancel();
                    page = 0;
                    scroll.scrollTo(0, 0);
                    reload();
                },
                this::error));
        options.setOptions(List.of(false, true), reverse -> str(reverse
                ? "morphe_series_tracker_reverse_order"
                : "morphe_series_tracker_playlist_order"));
        options.setChecked(s.reverseOrder());
        sheet.body.addView(options.getView());
        sheet.action(str("morphe_cancel"), sheet.dialog::dismiss, false);
        children.add(sheet.dialog);
        sheet.onDismiss(() -> children.remove(sheet.dialog));
        sheet.show();
    }

    private void rename(Series s) {
        NativeSheet sheet = new NativeSheet(activity, str("morphe_series_tracker_ui_series_name"));
        EditText name = nameField(sheet.body, s.name());
        sheet.action(str("morphe_cancel"), sheet.dialog::dismiss, false);
        sheet.action(str("morphe_settings_save"),
                () -> service.rename(
                        s.id(),
                        name.getText().toString(),
                        sheet.dialog::dismiss,
                        this::error),
                true);
        children.add(sheet.dialog);
        sheet.onDismiss(() -> children.remove(sheet.dialog));
        sheet.show();
    }

    private void menu() {
        choice(str("morphe_series_tracker_ui_library_options"),
                List.of(str("morphe_series_tracker_ui_clear_all_local_progress")),
                List.of(() -> confirmClearProgress(
                        () -> service.clearHistory(
                                () -> toast("morphe_series_tracker_ui_local_progress_cleared"),
                                this::error))));
    }

    private void choice(String title, List<String> labels, List<Runnable> actions) {
        if (!alive()) return;
        NativeSheet sheet = new NativeSheet(activity, title);
        sheet.footer.setVisibility(View.GONE);
        for (int i = 0, labelsSize = labels.size(); i < labelsSize; i++) {
            final int index = i;
            TextView item = action(labels.get(i),
                    () -> {
                        sheet.dialog.dismiss();
                        actions.get(index).run();
                    });
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            sheet.body.addView(item, new LinearLayout.LayoutParams(-1, -2));
        }
        children.add(sheet.dialog);
        sheet.onDismiss(() -> children.remove(sheet.dialog));
        sheet.show();
    }

    private void confirmClearProgress(Runnable work) {
        if (!alive()) return;
        NativeSheet sheet = new NativeSheet(activity, str("morphe_series_tracker_clear_progress_title"));
        sheet.message(str("morphe_series_tracker_clear_progress_message"));
        sheet.action(str("morphe_cancel"), sheet.dialog::dismiss, false);
        sheet.action(str("morphe_series_tracker_ui_clear_history"),
                () -> {
                    sheet.dialog.dismiss();
                    work.run();
                },
                true);
        children.add(sheet.dialog);
        sheet.onDismiss(() -> children.remove(sheet.dialog));
        sheet.show();
    }

    private void readError(String key) {
        if (!alive()) return;
        content.removeAllViews();
        label(content, str(key), 16);
        button(content, str("morphe_series_tracker_ui_retry_saving"), () -> {
            service.retryStorage(this::error);
            reload();
        });
    }

    private void error(String key) {
        if (alive()) toast(key);
    }

    private void toast(String key) {
        Utils.showSnackbarLong(str(key));
    }

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        final int p = (int) (16 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(p, p / 2, p, p / 2);
        return box;
    }

    private TextView label(LinearLayout parent, String text, int size) {
        TextView v = new TextView(activity);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(size <= 14 ? HistoryUi.secondary() : HistoryUi.foreground());
        v.setPadding(0, HistoryUi.dp(4), 0, HistoryUi.dp(4));
        if (parent != null) parent.addView(v);
        return v;
    }

    private void button(LinearLayout parent, String text, Runnable action) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(HistoryUi.foreground());
        b.setAllCaps(false);
        b.setBackground(HistoryUi.ripple(true));
        b.setMinHeight(HistoryUi.dp(48));
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = HistoryUi.dp(8);
        lp.bottomMargin = HistoryUi.dp(8);
        parent.addView(b, lp);
    }

    private Button continueButton(Runnable work) {
        Button button = new Button(activity);
        int ink = HistoryUi.surface();
        button.setText(str("morphe_settings_continue"));
        button.setTextSize(14);
        button.setTextColor(ink);
        button.setAllCaps(false);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setIncludeFontPadding(false);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(HistoryUi.dp(48));
        button.setMinimumHeight(HistoryUi.dp(48));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        Drawable pill = new RippleDrawable(
                ColorStateList.valueOf(HistoryUi.dark() ? 0x22000000 : 0x33ffffff),
                HistoryUi.rounded(HistoryUi.foreground(), 24),
                HistoryUi.rounded(Color.WHITE, 24));
        // A 36 dp visible pill keeps the full 48 dp touch target.
        button.setBackground(new InsetDrawable(pill, 0, HistoryUi.dp(6),
                0, HistoryUi.dp(6)));
        button.setPadding(
                HistoryUi.dp(12),
                HistoryUi.dp(8),
                HistoryUi.dp(16),
                HistoryUi.dp(8));
        button.setCompoundDrawablesRelative(
                new UiIcon(UiIcon.PLAY, ink, HistoryUi.dp(20)), null, null, null);
        button.setCompoundDrawablePadding(HistoryUi.dp(6));
        button.setOnClickListener(v -> work.run());
        return button;
    }

    private TextView action(String title, Runnable work) {
        TextView v = NativeSheet.button(activity, title, work);
        v.setMinWidth(HistoryUi.dp(48));
        return v;
    }

    private TextView iconAction(int icon, String description, Runnable work) {
        TextView v = action("", work);
        v.setPadding(HistoryUi.dp(12), 0, HistoryUi.dp(12), 0);
        v.setCompoundDrawables(
                new UiIcon(icon, HistoryUi.foreground(), HistoryUi.dp(24)), null, null, null);
        v.setContentDescription(description);
        return v;
    }

    private LinearLayout mediaRow(String id, String title, String metadata, String subtitle,
                                  Runnable primary, Runnable more,
                                  long position, long duration, boolean compact) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, HistoryUi.dp(compact ? 8 : 12), 0, HistoryUi.dp(8));
        FrameLayout thumbnail = new FrameLayout(activity);
        final int width = compact
                ? 120
                : Math.min(128, (int) (activity.getResources().getDisplayMetrics().widthPixels
                                       / activity.getResources().getDisplayMetrics().density * .34));
        row.addView(thumbnail,
                new LinearLayout.LayoutParams(HistoryUi.dp(width), HistoryUi.dp(width * 9f / 16)));
        thumbnail.setBackground(HistoryUi.rounded(HistoryUi.control(), 8));
        thumbnail.setClipToOutline(true);
        ImageView picture = new ImageView(activity);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        ThumbnailLoader.load(picture, id);
        if (duration > 0 && !compact) {
            TextView badge = label(null, MediaTime.format(duration), 12);
            badge.setTextColor(0xfff1f1f1);
            badge.setBackground(HistoryUi.rounded(0xbb000000, 4));
            badge.setPadding(HistoryUi.dp(4), 0, HistoryUi.dp(4), 0);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                    -2, -2, Gravity.BOTTOM | Gravity.END);
            bp.setMargins(0, 0, HistoryUi.dp(4), HistoryUi.dp(6));
            thumbnail.addView(badge, bp);
        }
        if (position > 0 && duration > 0) {
            View bar = new View(activity);
            bar.setBackgroundColor(0xffff0033);
            thumbnail.addView(
                    bar,
                    new FrameLayout.LayoutParams(
                            HistoryUi.dp(width * Math.min(1f, (float) position / duration)),
                            HistoryUi.dp(3),
                            Gravity.BOTTOM));
        }
        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(HistoryUi.dp(12), 0, 0, 0);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = label(info, title, compact ? 16 : 14);
        name.setTextColor(HistoryUi.foreground());
        name.setPadding(0, 0, 0, 0);
        name.setMaxLines(compact ? 2 : 3);
        name.setEllipsize(TextUtils.TruncateAt.END);
        if (!metadata.isEmpty()) {
            TextView stats = label(info, metadata, 12);
            stats.setMaxLines(2);
            stats.setEllipsize(TextUtils.TruncateAt.END);
        }
        if (!subtitle.isEmpty()) label(info, subtitle, 12);
        TextView menu = iconAction(UiIcon.MORE, str("morphe_series_tracker_ui_more_options"), more);
        LinearLayout.LayoutParams mp =
                new LinearLayout.LayoutParams(
                        HistoryUi.dp(48), HistoryUi.dp(48));
        menu.setMinWidth(0);
        menu.setPadding(HistoryUi.dp(12), 0, 0, 0);
        row.addView(menu, mp);
        thumbnail.setOnClickListener(v -> primary.run());
        info.setOnClickListener(v -> primary.run());
        info.setBackground(HistoryUi.ripple(false));
        info.setFocusable(true);
        thumbnail.setContentDescription(title);
        return row;
    }

    private EditText nameField(LinearLayout parent, String value) {
        String title = str("morphe_series_tracker_ui_series_name");
        label(parent, title, 14);
        EditText edit = new EditText(activity);
        edit.setSingleLine();
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setContentDescription(title);
        edit.setText(value);
        parent.addView(edit);
        return edit;
    }

}
