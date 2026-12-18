/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.Pair;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.GuardedBy;

import org.apache.commons.collections4.BidiMap;
import org.apache.commons.collections4.bidimap.DualHashBidiMap;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.requests.CreatePlaylistRequest;
import app.morphe.extension.youtube.patches.utils.requests.EditPlaylistRequest;
import app.morphe.extension.youtube.patches.utils.requests.GetPlaylistItemsRequest;
import app.morphe.extension.youtube.patches.utils.requests.GetPlaylistsRequest;
import app.morphe.extension.youtube.patches.utils.requests.SavePlaylistRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings({"unused", "StaticFieldLeak"})
public class PlaylistPatch {
    private static final int PLAYLIST_LIST_MAX_HEIGHT_PERCENT = 50;

    private static final String checkFailedAuth = str("morphe_queue_manager_check_failed_auth");
    private static final String checkFailedPlaylistId = str("morphe_queue_manager_check_failed_playlist_id");
    private static final String checkFailedQueue = str("morphe_queue_manager_check_failed_queue");
    private static final String checkFailedVideoId = str("morphe_queue_manager_check_failed_video_id");
    private static final String checkFailedGeneric = str("morphe_queue_manager_check_failed_generic");

    private static final String fetchFailedAdd = str("morphe_queue_manager_fetch_failed_add");
    private static final String fetchFailedCreate = str("morphe_queue_manager_fetch_failed_create");
    private static final String fetchFailedRemove = str("morphe_queue_manager_fetch_failed_remove");
    private static final String fetchFailedSave = str("morphe_queue_manager_fetch_failed_save");

    private static final String fetchSucceededAdd = str("morphe_queue_added");
    private static final String fetchSucceededCreate = str("morphe_queue_manager_fetch_succeeded_create");
    private static final String fetchSucceededRemove = str("morphe_queue_manager_fetch_succeeded_remove");
    private static final String fetchSucceededSave = str("morphe_queue_manager_fetch_succeeded_save");

    private static volatile String playlistId = Settings.QUEUE_RESTORE.get()
            ? Settings.QUEUE_PLAYLIST_ID.get()
            : Settings.QUEUE_PLAYLIST_ID.resetToDefault();
    private static volatile String videoId = "";
    /**
     * If the video of the dialog plays next, instead of at the end of the queue.
     */
    private static volatile boolean playNext;
    private static volatile boolean syncStarted;

    @GuardedBy("itself")
    private static final BidiMap<String, String> lastVideoIds = new DualHashBidiMap<>();

    /**
     * Makes the queue edits run one at a time. Not {@link #lastVideoIds},
     * because the edits wait for network requests and the main thread reads the video ids.
     */
    private static final Object queueEditLock = new Object();

    /**
     * Invoked by extension.
     */
    public static void prepareDialogBuilder(Context context, String currentVideoId) {
        prepareDialogBuilder(context, currentVideoId, false);
    }

    /**
     * Invoked by extension.
     *
     * @param playNext If the video is added after the playing video if it's in the queue,
     *                 or else at the start of the queue, instead of at the end of the queue.
     */
    public static void prepareDialogBuilder(Context context, String currentVideoId, boolean playNext) {
        Utils.verifyOnMainThread();
        PlaylistPatch.playNext = playNext;

        if (AuthUtils.isNotLoggedIn()) {
            handleCheckError(checkFailedAuth);
            return;
        }
        if (currentVideoId.isEmpty()) {
            buildBottomSheetDialog(context, QueueManager.noVideoIdQueueEntries);
        } else {
            synchronized (lastVideoIds) {
                videoId = currentVideoId;
                QueueManager[] customActionsEntries;
                boolean canReload = !PlayerType.getCurrent().isNoneOrHidden() &&
                        lastVideoIds.get(VideoInformation.getVideoId()) != null;
                if (playlistId.isEmpty() || lastVideoIds.get(currentVideoId) == null) {
                    customActionsEntries = canReload
                            ? QueueManager.addToQueueWithReloadEntries
                            : QueueManager.addToQueueEntries;
                } else {
                    customActionsEntries = canReload
                            ? QueueManager.removeFromQueueWithReloadEntries
                            : QueueManager.removeFromQueueEntries;
                }
                buildBottomSheetDialog(context, customActionsEntries);
            }
        }
    }

    /**
     * Invoked by extension.
     */
    public static void syncIfNeeded() {
        if (!playlistId.isEmpty() && !syncStarted && !AuthUtils.isNotLoggedIn()) {
            syncStarted = true;
            syncPlaylistItems();
        }
    }

    private static void syncPlaylistItems() {
        Utils.submitOnBackgroundThread(() -> {
            Map<String, String> items = GetPlaylistItemsRequest.fetch(playlistId, AuthUtils.getRequestHeader());
            if (items != null && !items.isEmpty()) {
                synchronized (lastVideoIds) {
                    for (Map.Entry<String, String> entry : items.entrySet()) {
                        lastVideoIds.putIfAbsent(entry.getKey(), entry.getValue());
                    }
                }
                Logger.printDebug(() -> "Synced " + items.size() + " items from queue playlist");
            }
            return null;
        });
    }

    private static void buildBottomSheetDialog(Context context, QueueManager[] queueManagerEntries) {
        LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context);
        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, mainLayout);

        for (QueueManager queueManager : queueManagerEntries) {
            mainLayout.addView(createItemLayout(context, queueManager.label, queueManager.drawableId, () -> {
                dialog.dismiss();
                queueManager.onClickAction.apply(context);
            }));
        }

        dialog.show();
    }

    private static View createItemLayout(Context context, String title, int iconId, Runnable onClick) {
        return SheetBottomDialog.createActionRow(context,
                iconId == 0 ? null : context.getDrawable(iconId), title, null, onClick);
    }

    private static void fetchQueue(Context context, boolean remove, boolean openPlaylist,
                                   boolean openVideo, boolean reload, boolean retry) {
        String currentPlaylistId = playlistId;
        String currentVideoId = videoId;
        final boolean currentPlayNext = playNext;
        String playingVideoId = PlayerType.getCurrent().isNoneOrHidden() ? "" : VideoInformation.getVideoId();
        Utils.runOnBackgroundThread(() -> {
            synchronized (queueEditLock) {
                if (currentPlaylistId.isEmpty()) {
                    Pair<String, String> playlistIds = CreatePlaylistRequest.fetchRequestIfNeeded(
                            currentVideoId, AuthUtils.getRequestHeader()).getPlaylistId();
                    if (playlistIds != null) {
                        String createdPlaylistId = playlistIds.first;
                        String setVideoId = playlistIds.second;
                        if (createdPlaylistId != null && setVideoId != null) {
                            playlistId = createdPlaylistId;
                            if (Settings.QUEUE_RESTORE.get()) {
                                Settings.QUEUE_PLAYLIST_ID.save(createdPlaylistId);
                            }
                            synchronized (lastVideoIds) {
                                lastVideoIds.putIfAbsent(currentVideoId, setVideoId);
                            }
                            showSnackbar(fetchSucceededCreate);
                            Logger.printDebug(() -> "Queue created, playlistId: "
                                    + createdPlaylistId + ", setVideoId: " + setVideoId);
                            if (openPlaylist) {
                                openQueue(context, currentVideoId, openVideo, reload);
                            }
                            return;
                        }
                    }
                    showSnackbar(fetchFailedCreate);
                } else {
                    String setVideoId;
                    synchronized (lastVideoIds) {
                        setVideoId = lastVideoIds.get(currentVideoId);
                    }
                    String fetchedSetVideoId = EditPlaylistRequest.fetchRequestIfNeeded(currentVideoId,
                            currentPlaylistId, setVideoId, AuthUtils.getRequestHeader()).getResult();
                    Logger.printDebug(() -> "fetchedSetVideoId: " + fetchedSetVideoId);
                    if (remove) {
                        if ("".equals(fetchedSetVideoId)) {
                            synchronized (lastVideoIds) {
                                lastVideoIds.remove(currentVideoId, setVideoId);
                            }
                            showSnackbar(fetchSucceededRemove);
                            if (openPlaylist) {
                                openQueue(context, currentVideoId, openVideo, reload);
                            }
                            return;
                        }
                        showSnackbar(fetchFailedRemove);
                    } else {
                        if (fetchedSetVideoId == null || fetchedSetVideoId.isEmpty()) {
                            Logger.printDebug(() -> "Playlist not available fetchedSetVideoId: "
                                    + fetchedSetVideoId);
                            if (!retry) {
                                // Already retried, give up.
                                showSnackbar(fetchFailedAdd);
                                return;
                            }
                            // Clear saved playlist and try again.
                            playlistId = Settings.QUEUE_PLAYLIST_ID.resetToDefault();
                            fetchQueue(context, false, openPlaylist, openVideo, reload, false);
                            return;
                        }

                        String predecessorSetVideoId;
                        synchronized (lastVideoIds) {
                            lastVideoIds.putIfAbsent(currentVideoId, fetchedSetVideoId);
                            predecessorSetVideoId = playingVideoId.equals(currentVideoId)
                                    ? null
                                    : lastVideoIds.get(playingVideoId);
                        }
                        Logger.printDebug(() -> "Video added, setVideoId: " + fetchedSetVideoId);
                        if (currentPlayNext) {
                            // After the playing video if it's in the queue, or else at the start of the queue.
                            EditPlaylistRequest.moveVideo(currentPlaylistId, fetchedSetVideoId,
                                    predecessorSetVideoId, AuthUtils.getRequestHeader());
                        }
                        showSnackbar(fetchSucceededAdd);
                        if (openPlaylist) {
                            openQueue(context, currentVideoId, openVideo, reload);
                        }
                    }
                }
            }
        });
    }

    private static void saveToPlaylist(Context context) {
        String currentPlaylistId = playlistId;
        if (currentPlaylistId.isEmpty()) {
            handleCheckError(checkFailedQueue);
            return;
        }
        showPlaylistPicker(context, currentPlaylistId, PlaylistPatch::saveToPlaylist);
    }

    public static void showPlaylistPicker(Context context, String sourcePlaylistId,
                                         BiConsumer<String, String> onSelected) {
        try {
            GetPlaylistsRequest request = GetPlaylistsRequest.fetchRequestIfNeeded(
                    sourcePlaylistId, AuthUtils.getRequestHeader());
            if (request == null) {
                return;
            }
            Utils.runOnBackgroundThread(() -> {
                List<Pair<String, String>> playlists = request.getPlaylists();
                // Fetch again next time, so a failed request can be retried.
                GetPlaylistsRequest.clear();
                if (playlists == null || playlists.isEmpty()) return;
                Utils.runOnMainThread(() -> {
                    LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context);
                    SheetBottomDialog.SlideDialog dialog =
                            SheetBottomDialog.createSlideDialog(context, mainLayout);
                    int libraryIconId = QueueManager.SAVE_QUEUE.drawableId;

                    LinearLayout listContainer = new LinearLayout(context);
                    listContainer.setOrientation(LinearLayout.VERTICAL);
                    for (Pair<String, String> playlist : playlists) {
                        listContainer.addView(createItemLayout(context, playlist.second, libraryIconId, () -> {
                            dialog.dismiss();
                            onSelected.accept(playlist.first, playlist.second);
                        }));
                    }

                    SheetBottomDialog.addScrollableContent(mainLayout, listContainer,
                            PLAYLIST_LIST_MAX_HEIGHT_PERCENT);
                    dialog.show();
                });
            });
        } catch (Exception ex) {
            Logger.printException(() -> "showPlaylistPicker failure", ex);
        }
    }

    private static void saveToPlaylist(@Nullable String libraryId, @Nullable String libraryTitle) {
        try {
            if (Utils.isEmpty(libraryId)) {
                handleCheckError(checkFailedPlaylistId);
                return;
            }
            SavePlaylistRequest request = SavePlaylistRequest.fetchRequestIfNeeded(
                    playlistId, libraryId, AuthUtils.getRequestHeader());
            Utils.runOnBackgroundThread(() -> {
                Boolean result = request.getResult();
                if (Boolean.TRUE.equals(result)) {
                    showSnackbar(String.format(fetchSucceededSave, libraryTitle));
                    return;
                }
                showSnackbar(fetchFailedSave);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "saveToPlaylist failure", ex);
        }
    }

    private static void openQueue(Context context) {
        openQueue(context, "", false, false);
    }

    private static void openQueue(Context context, String currentVideoId, boolean openVideo, boolean reload) {
        Utils.runOnMainThreadNowOrLater(() -> {
            String currentPlaylistId = playlistId;
            if (currentPlaylistId.isEmpty()) {
                handleCheckError(checkFailedQueue);
                return;
            }
            try {
                String url;
                if (openVideo) {
                    if (Utils.isEmpty(currentVideoId)) {
                        handleCheckError(checkFailedVideoId);
                        return;
                    }
                    if (reload) {
                        final long videoTime = VideoInformation.getVideoTime();

                        url = "https://www.youtube.com/watch?v=" +
                                VideoInformation.getVideoId() +
                                "&list=" +
                                currentPlaylistId +
                                (videoTime > 0 ? "&t=" + (videoTime / 1000) : "");
                    } else {
                        url = "https://www.youtube.com/watch?v=" +
                                currentVideoId +
                                "&list=" +
                                currentPlaylistId;
                    }
                } else {
                    url = "https://www.youtube.com/playlist?list=" +
                            currentPlaylistId;
                }

                LoadVideoPatch.openUrl(url, reload);
            } catch (Exception ex) {
                Logger.printException(() -> "openQueue failure", ex);
            }
        });
    }

    private static void handleCheckError(String reason) {
        showSnackbar(String.format(checkFailedGeneric, reason));
    }

    private static void showSnackbar(String reason) {
        Utils.showSnackbarShort(reason);
    }

    public enum QueueManager {
        ADD_TO_QUEUE(
                "morphe_queue_add_to_queue",
                "yt_outline_list_add_black_24",
                "yt_outline_experimental_playlist_add_vd_theme_24",
                context -> {
                    fetchQueue(context, false, false, false, false, true);
                    return null;
                }
        ),
        ADD_TO_QUEUE_AND_OPEN_QUEUE(
                "morphe_queue_manager_add_to_queue_and_open_queue",
                "yt_outline_list_add_black_24",
                "yt_outline_experimental_playlist_add_vd_theme_24",
                context -> {
                    fetchQueue(context, false, true, false, false, true);
                    return null;
                }
        ),
        ADD_TO_QUEUE_AND_PLAY_VIDEO(
                "morphe_queue_manager_add_to_queue_and_play_video",
                "yt_outline_list_play_arrow_black_24",
                "yt_outline_experimental_playlist_vd_theme_24",
                context -> {
                    fetchQueue(context, false, true, true, false, true);
                    return null;
                }
        ),
        ADD_TO_QUEUE_AND_RELOAD_VIDEO(
                "morphe_queue_manager_add_to_queue_and_reload_video",
                "yt_outline_arrow_circle_black_24",
                "yt_outline_experimental_replay_vd_theme_24",
                context -> {
                    fetchQueue(context, false, true, true, true, true);
                    return null;
                }
        ),
        REMOVE_FROM_QUEUE(
                "morphe_queue_manager_remove_from_queue",
                "yt_outline_trash_can_black_24",
                "yt_outline_experimental_circle_slash_vd_theme_24",
                context -> {
                    fetchQueue(context, true, false, false, false, true);
                    return null;
                }
        ),
        REMOVE_FROM_QUEUE_AND_OPEN_QUEUE(
                "morphe_queue_manager_remove_from_queue_and_open_queue",
                "yt_outline_trash_can_black_24",
                "yt_outline_experimental_circle_slash_vd_theme_24",
                context -> {
                    fetchQueue(context, true, true, false, false, true);
                    return null;
                }
        ),
        REMOVE_FROM_QUEUE_AND_RELOAD_VIDEO(
                "morphe_queue_manager_remove_from_queue_and_reload_video",
                "yt_outline_arrow_circle_black_24",
                "yt_outline_experimental_replay_vd_theme_24",
                context -> {
                    fetchQueue(context, true, true, true, true, true);
                    return null;
                }
        ),
        OPEN_QUEUE(
                "morphe_queue_manager_open_queue",
                "yt_outline_list_view_black_24",
                "yt_outline_experimental_queue_vd_theme_24",
                context -> {
                    PlaylistPatch.openQueue(context);
                    return null;
                }
        ),
        SAVE_QUEUE(
                "morphe_queue_manager_save_queue",
                "yt_outline_bookmark_black_24",
                "yt_outline_experimental_bookmark_vd_theme_24",
                context -> {
                    PlaylistPatch.saveToPlaylist(context);
                    return null;
                }
        );

        public final int drawableId;
        public final String label;

        public final Function<Context, Void> onClickAction;

        QueueManager(String label, String icon, String boldIcon, Function<Context, Void> onClickAction) {
            this.drawableId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE,
                    YouTubeActivityHook.USE_BOLD_ICONS ? boldIcon : icon);
            this.label = str(label);
            this.onClickAction = onClickAction;
        }

        public static final QueueManager[] addToQueueEntries = {
                ADD_TO_QUEUE,
                ADD_TO_QUEUE_AND_OPEN_QUEUE,
                ADD_TO_QUEUE_AND_PLAY_VIDEO,
                OPEN_QUEUE,
                SAVE_QUEUE,
        };

        public static final QueueManager[] addToQueueWithReloadEntries = {
                ADD_TO_QUEUE,
                ADD_TO_QUEUE_AND_OPEN_QUEUE,
                ADD_TO_QUEUE_AND_PLAY_VIDEO,
                ADD_TO_QUEUE_AND_RELOAD_VIDEO,
                OPEN_QUEUE,
                SAVE_QUEUE,
        };

        public static final QueueManager[] removeFromQueueEntries = {
                REMOVE_FROM_QUEUE,
                REMOVE_FROM_QUEUE_AND_OPEN_QUEUE,
                OPEN_QUEUE,
                SAVE_QUEUE,
        };

        public static final QueueManager[] removeFromQueueWithReloadEntries = {
                REMOVE_FROM_QUEUE,
                REMOVE_FROM_QUEUE_AND_OPEN_QUEUE,
                REMOVE_FROM_QUEUE_AND_RELOAD_VIDEO,
                OPEN_QUEUE,
                SAVE_QUEUE,
        };

        public static final QueueManager[] noVideoIdQueueEntries = {
                OPEN_QUEUE,
                SAVE_QUEUE,
        };
    }
}
