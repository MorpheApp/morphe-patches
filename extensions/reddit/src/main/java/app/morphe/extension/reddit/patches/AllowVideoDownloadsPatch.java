/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.DownloadManager;
import android.net.Uri;
import android.os.Environment;

import androidx.annotation.Nullable;

import com.reddit.domain.model.RedditVideo;
import com.reddit.domain.model.VideoUrls;
import com.reddit.fullbleedcontainer.impl.composables.bottomsheet.BottomSheetMenuItemUiState;
import com.reddit.fullbleedcontainer.impl.screen.FullBleedContainerEvent;
import com.reddit.fullbleedplayer.composables.IconType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.DownloadPathPattern;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * Reddit shows Download for a video only if the server gives the video a download url,
 * which it does not for the videos of some subreddits.
 * The packaged mp4 of the video, which has its audio, is downloaded instead.
 * <p>
 * The viewer of videos in comments has no Download at all, so a Download item is added to its menu.
 * The item sends a video click event with the video url, which is handled here instead.
 */
@SuppressWarnings("unused")
public final class AllowVideoDownloadsPatch {

    /**
     * Video pages of the comment video viewer.
     */
    public interface CommentVideoPage {
        @Nullable
        VideoUrls patch_getVideoUrls();
    }

    /**
     * Items of the menu of the comment video viewer.
     */
    public interface CommentVideoMenuItem {
        Object patch_getEvent();
    }

    /**
     * Video click event of the comment video viewer.
     */
    public interface VideoClickedEvent {
        @Nullable
        String patch_getMediaId();
    }

    /**
     * Prefix of the media id of the click event of the Download item, followed by the video url.
     */
    private static final String DOWNLOAD_EVENT_PREFIX = "morphe-download:";

    private static final String VIDEO_EXTENSION = ".mp4";

    /**
     * Download is added before these items.
     */
    private static final String[] ITEMS_AFTER_DOWNLOAD = {
            "$OnBlockCommentAuthorClicked",
            "$OnReportCommentClicked"
    };

    /**
     * Url of the comment video whose menu is being created.
     */
    @Nullable
    private static volatile String menuVideoUrl;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point. Replaces the result of {@link RedditVideo#getDownloadUrl()}.
     *
     * @param original The download url of the video, which is empty or null if it has none.
     */
    @Nullable
    public static String getDownloadUrl(RedditVideo video, @Nullable String original) {
        try {
            if (!Settings.ALLOW_VIDEO_DOWNLOADS.get() || !isEmpty(original)) return original;

            String packagedUrl = video.getPackagedMp4Url();
            return isEmpty(packagedUrl) ? original : packagedUrl;
        } catch (Exception ex) {
            Logger.printException(() -> "getDownloadUrl failure", ex);
        }

        return original;
    }

    /**
     * Injection point. Called when the menu of the comment video viewer opens, before its items are created.
     */
    public static void setMenuVideoPage(Object page) {
        try {
            menuVideoUrl = null;
            if (!Settings.ALLOW_VIDEO_DOWNLOADS.get()) return;

            VideoUrls urls = ((CommentVideoPage) page).patch_getVideoUrls();
            // The url is the packaged mp4 of the video, or its DASH playlist if it has none.
            String url = urls == null ? null : urls.getLegacyUrl();
            if (isVideoFile(url)) {
                menuVideoUrl = url;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setMenuVideoPage failure", ex);
        }
    }

    /**
     * Injection point. Adds Download to the items of the menu of the comment video viewer.
     */
    public static void addMenuItems(List<Object> items) {
        try {
            String url = menuVideoUrl;
            menuVideoUrl = null;
            if (url == null) return;

            BottomSheetMenuItemUiState download = new BottomSheetMenuItemUiState(
                    IconType.Download,
                    ResourceUtils.getString("action_download"),
                    false,
                    new FullBleedContainerEvent.OnVideoClicked(DOWNLOAD_EVENT_PREFIX + url)
            );
            items.add(getDownloadItemIndex(items), download);
        } catch (Exception ex) {
            Logger.printException(() -> "addMenuItems failure", ex);
        }
    }

    /**
     * Injection point. Called with each event of the comment video viewer.
     *
     * @return If the event is a click of the Download item, which is then handled here.
     */
    public static boolean handleEvent(Object event) {
        String url;
        try {
            if (!(event instanceof VideoClickedEvent clicked)) return false;

            String mediaId = clicked.patch_getMediaId();
            if (mediaId == null || !mediaId.startsWith(DOWNLOAD_EVENT_PREFIX)) return false;
            url = mediaId.substring(DOWNLOAD_EVENT_PREFIX.length());
        } catch (Exception ex) {
            Logger.printException(() -> "handleEvent failure", ex);
            return false;
        }

        try {
            downloadVideo(url);
            showToast("download_media_start", false);
        } catch (Exception ex) {
            Logger.printException(() -> "downloadVideo failure", ex);
            showToast("error_unable_download_media", true);
        }
        return true;
    }

    /**
     * Downloads a video like Reddit does, which applies the chosen download location.
     */
    private static void downloadVideo(String url) {
        Uri uri = Uri.parse(url);
        DownloadManager downloadManager = Utils.getContext().getSystemService(DownloadManager.class);
        DownloadManager.Request request = new DownloadManager.Request(uri)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);

        DownloadLocationPatch.onVideoDownload(uri);
        request = DownloadLocationPatch.setDestinationInExternalPublicDir(
                request,
                Environment.DIRECTORY_DOWNLOADS,
                DownloadPathPattern.getRedditFileName(LocalDateTime.now()) + VIDEO_EXTENSION
        );
        DownloadLocationPatch.enqueue(downloadManager, request);
    }

    /**
     * @return The index before Block and Report, or the end of the menu.
     */
    private static int getDownloadItemIndex(List<Object> items) {
        for (int i = 0, size = items.size(); i < size; i++) {
            if (items.get(i) instanceof CommentVideoMenuItem item) {
                String eventClass = item.patch_getEvent().getClass().getName();
                for (String suffix : ITEMS_AFTER_DOWNLOAD) {
                    if (eventClass.endsWith(suffix)) return i;
                }
            }
        }
        return items.size();
    }

    /**
     * Shows a toast with a string of Reddit.
     */
    private static void showToast(String name, boolean longDuration) {
        String text = ResourceUtils.getString(name);
        if (text == null) return;

        if (longDuration) {
            Utils.showToastLong(text);
        } else {
            Utils.showToastShort(text);
        }
    }

    private static boolean isVideoFile(@Nullable String url) {
        if (url == null) return false;
        String path = Uri.parse(url).getPath();
        return path != null && path.toLowerCase(Locale.ROOT).endsWith(VIDEO_EXTENSION);
    }

    private static boolean isEmpty(@Nullable String url) {
        return url == null || url.isEmpty();
    }
}
