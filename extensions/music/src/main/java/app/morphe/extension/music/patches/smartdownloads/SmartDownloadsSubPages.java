/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadWorker.QueueStatus;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.RoundedCorners;

/**
 * The pages opened from {@link SmartDownloadsDashboard}.
 */
final class SmartDownloadsSubPages {

    private static final Comparator<SmartDownloadTrack> BY_TITLE =
            Comparator.comparing(SmartDownloadTrack::displayName, String.CASE_INSENSITIVE_ORDER);
    private static final Comparator<SmartDownloadTrack> BY_SIZE =
            Comparator.comparingLong(SmartDownloadTrack::effectiveSizeBytes).reversed();
    private static final Comparator<SmartDownloadTrack> BY_PLAYS =
            Comparator.comparingInt((SmartDownloadTrack track) -> track.playCount)
                    .thenComparingLong(track -> track.lastPlayedMs)
                    .reversed();
    private static final Comparator<SmartDownloadTrack> BY_LAST_ACTIVITY =
            Comparator.comparingLong(SmartDownloadTrack::lastActivityMs).reversed();

    private SmartDownloadsSubPages() {
    }

    /**
     * A page with a list of rows.
     */
    private abstract static class ListPage extends SmartDownloadsPage {
        final SmartDownloadsDashboard dashboard;
        final RowList list;

        ListPage(SmartDownloadsDashboard dashboard, String title) {
            super(dashboard.context, dashboard, title);
            this.dashboard = dashboard;
            list = new RowList(context);
            content.addView(list);
        }

        /**
         * Adds a view that does not scroll above the list.
         */
        final void addAboveList(View view) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(Dim.dp16, 0, Dim.dp16, Dim.dp8);
            content.addView(view, content.indexOfChild(list), params);
        }

        final List<SmartDownloadTrack> readDownloaded(Comparator<SmartDownloadTrack> order) {
            List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
            tracks.removeIf(track -> !track.isCached);
            tracks.sort(order);
            return tracks;
        }

        final View createRemoveButton(String description, Runnable onClick) {
            return createIconButton(SmartDownloadsPage.ICON_REMOVE, COLOR_FAILED, description, onClick);
        }

        final View createCancelButton(String description, Runnable onClick) {
            return createIconButton(SmartDownloadsPage.ICON_CANCEL, COLOR_FAILED, description, onClick);
        }
    }

    /**
     * The downloaded songs, which can be searched and sorted.
     */
    static final class LibraryPage extends ListPage {
        private enum Sort {
            TITLE("morphe_music_smart_downloads_sort_title", BY_TITLE),
            ARTIST("morphe_music_smart_downloads_sort_artist",
                    Comparator.comparing((SmartDownloadTrack track) -> track.artist, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(BY_TITLE)),
            RECENT("morphe_music_smart_downloads_sort_recent", BY_LAST_ACTIVITY),
            PLAYS("morphe_music_smart_downloads_sort_plays", BY_PLAYS),
            SIZE("morphe_music_smart_downloads_sort_size", BY_SIZE);

            private final String label;
            private final Comparator<SmartDownloadTrack> order;

            Sort(String label, Comparator<SmartDownloadTrack> order) {
                this.label = label;
                this.order = order;
            }
        }

        private final TextView count;
        private Sort sort = Sort.TITLE;
        private String query = "";

        LibraryPage(SmartDownloadsDashboard dashboard) {
            super(dashboard, str("morphe_music_smart_downloads_library"));

            EditText searchBar = CustomDialog.createSearchBar(
                    context, str("morphe_music_smart_downloads_search_hint"), text -> {
                        query = text.trim().toLowerCase(Locale.ROOT);
                        reload();
                    });
            addAboveList(searchBar);

            ChoiceGroup<Sort> sorts = ChoiceGroup.chips(context, picked -> {
                sort = picked;
                reload();
            });
            sorts.setOptions(List.of(Sort.values()), option -> str(option.label));
            sorts.setChecked(sort);
            // Chips share the width of a dialog, which is too narrow for this many.
            LinearLayout chips = (LinearLayout) sorts.getView();
            for (int i = 0, size = chips.getChildCount(); i < size; i++) {
                View chip = chips.getChildAt(i);
                chip.setPadding(Dim.dp16, 0, Dim.dp16, 0);
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) chip.getLayoutParams();
                params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                params.weight = 0;
            }
            HorizontalScrollView sortScroll = new HorizontalScrollView(context);
            sortScroll.setHorizontalScrollBarEnabled(false);
            sortScroll.addView(chips);
            addAboveList(sortScroll);

            count = CustomDialog.createSecondaryText(context, "", 13);
            addAboveList(count);
        }

        @Override
        void reload() {
            String search = query;
            Comparator<SmartDownloadTrack> order = sort.order;
            load(() -> {
                List<SmartDownloadTrack> tracks = readDownloaded(order);
                tracks.removeIf(track -> !track.matches(search));
                return tracks;
            }, tracks -> {
                count.setText(str("morphe_music_smart_downloads_library_count",
                        tracks.size(), SmartDownloadsManager.getMaxSongs()));
                List<Supplier<View>> rows = new ArrayList<>();
                for (SmartDownloadTrack track : tracks) {
                    rows.add(() -> createTrackRow(track, formatSize(track.effectiveSizeBytes())
                                    + " - " + getPlaysText(track) + getTags(track),
                            ThemeUtils.getDialogSecondaryTextColor(),
                            createIconButton("yt_fill_play_arrow_white_24", COLOR_DOWNLOADED,
                                    str("morphe_music_smart_downloads_action_play"), () -> play(track.videoId))));
                }
                if (rows.isEmpty()) {
                    rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_library_empty")));
                }
                list.setRows(rows);
            });
        }
    }

    /**
     * The storage of the downloaded songs and of the device.
     */
    static final class StoragePage extends ListPage {
        private static final int COLOR_OTHER_FILES = 0xFF64748B;

        private record State(long songBytes, long usedBytes, long freeBytes, List<SmartDownloadTrack> tracks) {
        }

        StoragePage(SmartDownloadsDashboard dashboard) {
            super(dashboard, str("morphe_music_smart_downloads_storage_category_title"));
        }

        @Override
        void reload() {
            load(() -> {
                final long freeBytes = SmartDownloadWorker.getAvailableDeviceBytes();
                return new State(manager.getUsedStorageBytes(), SmartDownloadWorker.getTotalDeviceBytes() - freeBytes,
                        freeBytes, readDownloaded(BY_SIZE));
            }, state -> {
                List<Supplier<View>> rows = new ArrayList<>();
                rows.add(() -> createSummary(state));
                rows.add(() -> createSectionHeader(str("morphe_music_smart_downloads_storage_songs"), null));
                for (SmartDownloadTrack track : state.tracks()) {
                    rows.add(() -> createTrackRow(track, formatSize(track.effectiveSizeBytes()) + getTags(track),
                            ThemeUtils.getDialogSecondaryTextColor(),
                            createRemoveButton(str("morphe_music_smart_downloads_action_delete"),
                                    () -> remove(track.videoId))));
                }
                if (state.tracks().isEmpty()) {
                    rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_library_empty")));
                }
                list.setRows(rows);
            });
        }

        private View createSummary(State state) {
            LinearLayout summary = new LinearLayout(context);
            summary.setOrientation(LinearLayout.VERTICAL);
            summary.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
            summary.addView(CustomDialog.createBoldText(context, formatSize(state.songBytes()), 26));
            summary.addView(CustomDialog.createSecondaryText(context, str("morphe_music_smart_downloads_storage_limit",
                    formatSize(SmartDownloadsManager.getStorageBudgetBytes())), 13));

            LinearLayout bar = new LinearLayout(context);
            bar.setBackgroundColor(ThemeUtils.getDialogFaintColor());
            RoundedCorners.clip(bar, Dim.dp6);
            // Always wide enough to be seen.
            addBarPart(bar, COLOR_DOWNLOADED, state.songBytes(), state.songBytes() > 0 ? Dim.dp4 : 0);
            addBarPart(bar, COLOR_OTHER_FILES, Math.max(0, state.usedBytes() - state.songBytes()), 0);
            addBarPart(bar, 0, state.freeBytes(), 0);
            LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp12);
            barParams.setMargins(0, Dim.dp12, 0, Dim.dp8);
            summary.addView(bar, barParams);

            addLegend(summary, COLOR_DOWNLOADED, str("morphe_music_smart_downloads_dashboard_title"), state.songBytes());
            addLegend(summary, COLOR_OTHER_FILES, str("morphe_music_smart_downloads_storage_used"), state.usedBytes());
            addLegend(summary, ThemeUtils.getDialogFaintColor(),
                    str("morphe_music_smart_downloads_storage_free"), state.freeBytes());
            addLegend(summary, 0, str("morphe_music_smart_downloads_storage_total"),
                    state.usedBytes() + state.freeBytes());
            return summary;
        }

        private void addBarPart(LinearLayout bar, int color, long bytes, int minWidth) {
            View part = new View(context);
            part.setBackgroundColor(color);
            bar.addView(part, new LinearLayout.LayoutParams(minWidth, ViewGroup.LayoutParams.MATCH_PARENT, bytes));
        }

        private void addLegend(LinearLayout summary, int color, String label, long bytes) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Dim.dp4, 0, Dim.dp4);
            View dot = new View(context);
            if (color != 0) dot.setBackground(ColorDot.createColorDotDrawable(color));
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(Dim.dp10, Dim.dp10);
            dotParams.setMarginEnd(Dim.dp8);
            row.addView(dot, dotParams);
            row.addView(CustomDialog.createSecondaryText(context, label, 14), fillRow());
            row.addView(CustomDialog.createText(context, formatSize(bytes), 14));
            summary.addView(row);
        }
    }

    /**
     * The songs that are never cleaned up.
     */
    static final class PinnedPage extends ListPage {

        PinnedPage(SmartDownloadsDashboard dashboard) {
            super(dashboard, str("morphe_music_smart_downloads_pinned"));
            addTitleButton(CustomDialog.createButton(
                    context, str("morphe_music_smart_downloads_pin_songs"), this::pickSongs));
            addAboveList(CustomDialog.createSecondaryText(
                    context, str("morphe_music_smart_downloads_pinned_summary"), 13));
        }

        private List<SmartDownloadTrack> readTracks(boolean pinned) {
            List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
            tracks.removeIf(track -> track.isPinned != pinned || track.isExcluded);
            return tracks;
        }

        @Override
        void reload() {
            load(() -> readTracks(true), tracks -> {
                List<Supplier<View>> rows = new ArrayList<>();
                for (SmartDownloadTrack track : tracks) {
                    rows.add(() -> createTrackRow(track, str(track.isCached
                                    ? "morphe_music_smart_downloads_state_cached"
                                    : "morphe_music_smart_downloads_not_downloaded"),
                            track.isCached ? COLOR_DOWNLOADED : ThemeUtils.getDialogSecondaryTextColor(),
                            createIconButton("yt_outline_pin_off_vd_theme_24", ThemeUtils.getDialogTextColor(),
                                    getPinLabel(track), () -> togglePin(track))));
                }
                if (rows.isEmpty()) {
                    rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_pinned_empty")));
                }
                list.setRows(rows);
            });
        }

        private void pickSongs() {
            load(() -> readTracks(false), tracks -> {
                if (tracks.isEmpty()) {
                    Utils.showToastShort(str("morphe_music_smart_downloads_no_tracks"));
                    return;
                }
                Map<String, SmartDownloadTrack> tracksById = new HashMap<>();
                List<MultiChoiceDialog.Choice> choices = new ArrayList<>();
                for (SmartDownloadTrack track : tracks) {
                    tracksById.put(track.videoId, track);
                    choices.add(new MultiChoiceDialog.Choice(track.videoId, track.displayName()));
                }
                new MultiChoiceDialog.Builder(context, str("morphe_music_smart_downloads_pin_songs"), choices, List.of())
                        .setSearch(str("morphe_music_smart_downloads_search_hint"),
                                str("morphe_music_smart_downloads_library_empty"))
                        .setSaveText(str("morphe_music_smart_downloads_action_pin"))
                        .setOnSave(picked -> pin(picked, tracksById))
                        .show();
            });
        }

        private void pin(List<String> videoIds, Map<String, SmartDownloadTrack> tracksById) {
            if (videoIds.isEmpty()) return;
            change(() -> {
                for (String videoId : videoIds) {
                    SmartDownloadTrack track = tracksById.get(videoId);
                    if (track != null && !manager.isPinned(videoId)) {
                        manager.togglePin(videoId, track.title, track.artist);
                    }
                }
                return str("morphe_music_smart_downloads_toast_pinned");
            });
        }
    }

    /**
     * The songs that are downloading or waiting, and the ones that need more plays.
     */
    static final class QueuePage extends ListPage {
        /** Shows the progress of the queue while there is one. */
        private static final long REFRESH_INTERVAL_MS = 5_000;

        private record State(List<SmartDownloadTrack> downloading, List<SmartDownloadTrack> waiting,
                             QueueStatus status, List<SmartDownloadTrack> notDownloaded) {
        }

        private final Runnable refresh = this::reload;

        QueuePage(SmartDownloadsDashboard dashboard) {
            super(dashboard, str("morphe_music_smart_downloads_queue"));
        }

        @Override
        void reload() {
            load(() -> {
                List<SmartDownloadTrack> waiting = new ArrayList<>();
                for (SmartDownloadWorker.QueueItem item : manager.getPendingQueue()) {
                    SmartDownloadTrack track = manager.getTrack(item.videoId);
                    waiting.add(track != null ? track : new SmartDownloadTrack(item.videoId));
                }
                List<SmartDownloadTrack> downloading = manager.getAllTracksSorted();
                downloading.removeIf(track -> !track.isDownloading);
                List<SmartDownloadTrack> notDownloaded = manager.getAllTracksSorted();
                notDownloaded.removeIf(track -> track.isCached || track.isDownloading
                        || manager.getQueuedIds().contains(track.videoId));
                notDownloaded.sort(BY_PLAYS);
                return new State(downloading, waiting, SmartDownloadWorker.getQueueStatus(), notDownloaded);
            }, this::showState);
        }

        private void showState(State state) {
            list.removeCallbacks(refresh);
            if (!state.downloading().isEmpty() || !state.waiting().isEmpty()) {
                list.postDelayed(refresh, REFRESH_INTERVAL_MS);
            }

            List<Supplier<View>> rows = new ArrayList<>();
            rows.add(() -> createSectionHeader(str("morphe_music_smart_downloads_state_downloading"), null));
            for (SmartDownloadTrack track : state.downloading()) {
                rows.add(() -> createTrackRow(track, str("morphe_music_smart_downloads_state_downloading"),
                        COLOR_DOWNLOADING, createCancelButton(str("morphe_music_smart_downloads_action_cancel"),
                                () -> cancel(track.videoId))));
            }
            if (state.downloading().isEmpty()) {
                rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_queue_none_downloading")));
            }

            rows.add(() -> createSectionHeader(str("morphe_music_smart_downloads_queue_waiting"), null));
            int position = 0;
            for (SmartDownloadTrack track : state.waiting()) {
                String status = "#" + ++position + " - " + getWaitingReason(state.status());
                rows.add(() -> createTrackRow(track, status, COLOR_WAITING, createCancelButton(
                        str("morphe_music_smart_downloads_queue_remove"), () -> removeFromQueue(track.videoId))));
            }
            if (state.waiting().isEmpty()) {
                rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_queue_empty")));
            }

            rows.add(() -> createSectionHeader(str("morphe_music_smart_downloads_not_downloaded"),
                    CustomDialog.createButton(context, str("morphe_music_smart_downloads_clear_opened"),
                            this::clearOpened)));
            for (SmartDownloadTrack track : state.notDownloaded()) {
                rows.add(() -> createNotDownloadedRow(track));
            }
            if (state.notDownloaded().isEmpty()) {
                rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_no_tracks")));
            }
            list.setRows(rows);
        }

        private static String getWaitingReason(QueueStatus status) {
            return str(switch (status) {
                case TURNED_OFF -> "morphe_music_smart_downloads_queue_turned_off";
                case WAITING_FOR_WIFI -> "morphe_music_smart_downloads_queue_wifi";
                case BATTERY_LOW -> "morphe_music_smart_downloads_queue_battery";
                case STORAGE_LOW -> "morphe_music_smart_downloads_queue_storage";
                case READY -> "morphe_music_smart_downloads_queue_waiting";
            });
        }

        private View createNotDownloadedRow(SmartDownloadTrack track) {
            final int missingPlays = SmartDownloadsManager.getPlayThreshold() - track.playCount;
            String status;
            int color = ThemeUtils.getDialogSecondaryTextColor();
            if (track.isExcluded) {
                status = str("morphe_music_smart_downloads_toast_excluded");
            } else if (track.isOnlyOpened()) {
                status = str("morphe_music_smart_downloads_only_opened");
            } else if (missingPlays <= 0) {
                status = str("morphe_music_smart_downloads_enough_plays");
                color = COLOR_DOWNLOADED;
            } else {
                status = str("morphe_music_smart_downloads_missing_plays", missingPlays);
                color = COLOR_WAITING;
            }
            View[] buttons = track.isExcluded ? new View[0] : new View[]{
                    createIconButton(ICON_DOWNLOAD, ThemeUtils.getDialogTextColor(),
                            str("morphe_music_smart_downloads_action_cache_now"), () -> download(track.videoId))
            };
            return createTrackRow(track, withTime(getPlaysText(track), track.lastPlayedMs) + " - " + status,
                    color, buttons);
        }

        private void cancel(String videoId) {
            change(() -> str(manager.cancelDownload(videoId)
                    ? "morphe_music_smart_downloads_toast_canceled"
                    : "morphe_music_smart_downloads_cancel_unavailable"));
        }

        private void removeFromQueue(String videoId) {
            change(() -> {
                manager.removeFromQueue(videoId);
                return str("morphe_music_smart_downloads_toast_dequeued");
            });
        }

        private void clearOpened() {
            change(() -> str("morphe_music_smart_downloads_toast_opened_cleared", manager.removeOnlyOpened()));
        }
    }

    /**
     * All recommended songs.
     */
    static final class RecommendationsPage extends ListPage {

        RecommendationsPage(SmartDownloadsDashboard dashboard) {
            super(dashboard, str("morphe_music_smart_downloads_recommendations_header"));
            addTitleButton(CustomDialog.createButton(context, str("morphe_music_smart_downloads_refresh"), () -> {
                list.setRows(List.of(() -> createEmptyRow(
                        str("morphe_music_smart_downloads_recommendations_loading"))));
                dashboard.loadRecommendations(true, this::reload);
            }));
        }

        @Override
        void reload() {
            load(recommendations::getRecommendations, songs -> {
                List<Supplier<View>> rows = new ArrayList<>();
                for (SmartRecommendation song : songs) {
                    rows.add(() -> createRecommendationRow(song));
                }
                if (rows.isEmpty()) {
                    rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_recommendations_empty")));
                }
                list.setRows(rows);
            });
        }
    }

    /**
     * All songs, and what Smart downloads did.
     */
    static final class ActivityPage extends ListPage {
        private record State(List<SmartDownloadTrack> tracks, List<SmartDownloadStore.ActivityEvent> events) {
        }

        private enum Tab {
            SONGS("morphe_music_smart_downloads_tab_tracks"),
            ACTIVITY("morphe_music_smart_downloads_tab_activity");

            private final String label;

            Tab(String label) {
                this.label = label;
            }
        }

        private Tab tab = Tab.SONGS;

        ActivityPage(SmartDownloadsDashboard dashboard) {
            super(dashboard, str("morphe_music_smart_downloads_recent"));
            ChoiceGroup<Tab> tabs = ChoiceGroup.chips(context, picked -> {
                tab = picked;
                reload();
            });
            tabs.setOptions(List.of(Tab.values()), option -> str(option.label));
            tabs.setChecked(tab);
            addAboveList(tabs.getView());
        }

        @Override
        void reload() {
            load(() -> {
                List<SmartDownloadTrack> tracks = manager.getAllTracksSorted();
                tracks.sort(BY_LAST_ACTIVITY);
                return new State(tracks, manager.getActivityLog());
            }, state -> {
                List<Supplier<View>> rows = new ArrayList<>();
                if (tab == Tab.SONGS) {
                    for (SmartDownloadTrack track : state.tracks()) {
                        rows.add(() -> createTrackRow(track));
                    }
                    if (rows.isEmpty()) {
                        rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_no_tracks")));
                    }
                } else {
                    for (SmartDownloadStore.ActivityEvent event : state.events()) {
                        rows.add(() -> createEventRow(event));
                    }
                    if (rows.isEmpty()) {
                        rows.add(() -> createEmptyRow(str("morphe_music_smart_downloads_activity_empty")));
                    }
                }
                list.setRows(rows);
            });
        }

        private View createEventRow(SmartDownloadStore.ActivityEvent event) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Dim.dp16, Dim.dp6, Dim.dp16, Dim.dp6);
            row.addView(CustomDialog.toSingleLine(CustomDialog.createText(context, event.label, 15)));
            TextView detail = CustomDialog.createText(context, withTime(event.detail, event.timestampMs), 12);
            detail.setTextColor(switch (event.type) {
                case "CACHED" -> COLOR_DOWNLOADED;
                case "FAILED" -> COLOR_FAILED;
                case "REMOVED" -> COLOR_WAITING;
                default -> COLOR_DOWNLOADING;
            });
            row.addView(detail);
            return row;
        }
    }
}
