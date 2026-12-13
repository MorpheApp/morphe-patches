/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5917
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.videobookmarks.VideoBookmarks;
import app.morphe.extension.youtube.patches.videobookmarks.VideoBookmarksSheet;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class VideoBookmarkButton {

    private static final String ICON_BOOKMARK = "morphe_video_bookmark";
    private static final String ICON_LIBRARY = "morphe_video_bookmark_library";

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            if (Settings.VIDEO_BOOKMARKS_BUTTON.get()) {
                PlayerOverlayButton.addButton(controlsView, PlayerButton.VIDEO_BOOKMARK, PlayerIcons.name(ICON_BOOKMARK),
                        view -> addBookmark(),
                        view -> {
                            VideoBookmarksSheet.showCurrentVideo(view.getContext());
                            return true;
                        }
                );
            }
            if (Settings.VIDEO_BOOKMARKS_LIBRARY_BUTTON.get()) {
                PlayerOverlayButton.addButton(controlsView, PlayerButton.VIDEO_BOOKMARKS_LIBRARY, PlayerIcons.name(ICON_LIBRARY),
                        view -> VideoBookmarksSheet.showAll(view.getContext()),
                        null
                );
            }
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void initializeLegacyButton(View controlsView) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            new LegacyPlayerControlButton(
                    controlsView,
                    "morphe_video_bookmarks_button",
                    null,
                    ICON_BOOKMARK,
                    Settings.VIDEO_BOOKMARKS_BUTTON,
                    view -> addBookmark(),
                    view -> {
                        VideoBookmarksSheet.showCurrentVideo(view.getContext());
                        return true;
                    }
            );
            new LegacyPlayerControlButton(
                    controlsView,
                    "morphe_video_bookmarks_library_button",
                    null,
                    ICON_LIBRARY,
                    Settings.VIDEO_BOOKMARKS_LIBRARY_BUTTON,
                    view -> VideoBookmarksSheet.showAll(view.getContext()),
                    null
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeLegacyButton failure", ex);
        }
    }

    private static void addBookmark() {
        try {
            String videoId = VideoInformation.getVideoId();
            if (videoId.isEmpty()) return;

            final long timeMillis = VideoInformation.getVideoTime();
            VideoBookmarks.Bookmark existing = VideoBookmarks.add(
                    videoId, VideoInformation.getVideoTitle(), timeMillis);
            Utils.showSnackbarShort(existing == null
                    ? str("morphe_video_bookmarks_added", VideoBookmarks.formatTime(timeMillis))
                    : str("morphe_video_bookmarks_already_added", VideoBookmarks.formatTime(existing.timeMillis)));
        } catch (Exception ex) {
            Logger.printException(() -> "addBookmark failure", ex);
        }
    }
}
