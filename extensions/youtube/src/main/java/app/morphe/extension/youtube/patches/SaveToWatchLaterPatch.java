/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1274
 * https://github.com/MorpheApp/morphe-patches/pull/4016
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import com.google.protobuf.MessageLite;

import java.util.HashMap;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.youtube.innertube.PlaylistEdit.PlaylistEditAction;
import app.morphe.extension.youtube.innertube.PlaylistEdit.PlaylistEditActionType;
import app.morphe.extension.youtube.patches.utils.EntityKeys;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class SaveToWatchLaterPatch {

    public static final String WATCH_LATER_PLAYLIST_ID = "WL";

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param actions Edit actions of the request.
     * @return The playlist the edit request is sent to.
     */
    public static String getEditPlaylistId(String playlistId, List<MessageLite> actions) {
        try {
            if (FeedVideoActionsPatch.isPatchIncluded()) {
                FeedVideoActionsPatch.onPlaylistEdit(playlistId, actions);
            }

            if (!WATCH_LATER_PLAYLIST_ID.equals(playlistId)) {
                return playlistId;
            }
            String redirectId = Settings.SAVE_TO_WATCH_LATER_REDIRECT_PLAYLIST_ID.get();
            if (redirectId.isEmpty()) {
                return playlistId;
            }

            // Only redirect video additions. Removals reference the
            // video entry of the Watch later playlist and fail with any other playlist.
            for (MessageLite action : actions) {
                if (PlaylistEditAction.parseFrom(action.toByteArray()).getAction()
                        != PlaylistEditActionType.ACTION_ADD_VIDEO) {
                    return playlistId;
                }
            }

            return redirectId;
        } catch (Exception ex) {
            Logger.printException(() -> "getEditPlaylistId failure", ex);
        }

        return playlistId;
    }

    /**
     * Saves a video to Watch later with the command that the save items of the app run,
     * so the app shows its own message, and updates the save buttons of the video, such as of the watch page.
     * The playlist edit of the command is redirected to the playlist of the setting.
     * Must be called from the main thread.
     */
    public static void saveVideo(String videoId) {
        if (AuthUtils.isNotLoggedIn()) {
            Utils.showSnackbarShort(str("morphe_queue_manager_check_failed_auth"));
            return;
        }
        if (Utils.isEmpty(videoId)) {
            Utils.showSnackbarShort(str("morphe_queue_manager_check_failed_video_id"));
            return;
        }

        Logger.printDebug(() -> "Saving to Watch later: " + videoId);
        if (!CommandRouterPatch.executeCommand(saveCommand(videoId).toByteArray(), new HashMap<>())) {
            Logger.printDebug(() -> "No command router of a shown activity");
        }
    }

    /**
     * @return The command of the save items of the app, which saves a video to Watch later.
     */
    static PlaylistQueueRenderer.NavigationEndpoint saveCommand(String videoId) {
        // The save buttons of the video are updated the same as by the save items.
        String entityKey = EntityKeys.videoKey(EntityKeys.SAVE_TO_PLAYLIST_LIST_ENTITY_TYPE, videoId);
        return PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                .setPlaylistEditEndpoint(PlaylistQueueRenderer.PlaylistEditEndpoint.newBuilder()
                        .setPlaylistId(WATCH_LATER_PLAYLIST_ID)
                        .addActions(PlaylistQueueRenderer.PlaylistEditAction.newBuilder()
                                .setAction(PlaylistEditActionType.ACTION_ADD_VIDEO_VALUE)
                                .setAddedVideoId(videoId))
                        .addClientActions(saveButtonStateCommand(entityKey,
                                PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.Action.ADD)))
                .build();
    }

    /**
     * @return The command that adds or removes Watch later in the playlists of a video,
     *         which the save buttons of the video show.
     */
    static PlaylistQueueRenderer.NavigationEndpoint saveButtonStateCommand(
            String entityKey, PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.Action action) {
        return PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                .setSaveToPlaylistListEntityUpdateCommand(
                        PlaylistQueueRenderer.SaveToPlaylistListEntityUpdateCommand.newBuilder()
                                .setSaveToPlaylistListEntityKey(entityKey)
                                .setPlaylistId(WATCH_LATER_PLAYLIST_ID)
                                .setAction(action))
                .build();
    }
}
