/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5582
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import kotlin.jvm.functions.Function0;

/**
 * Turns the Repost button below posts into a Download button.
 * <p>
 * A click runs the Share click of the post and remembers that a download is pending.
 * When the share sheet has loaded the post, its own Download action is run,
 * which saves the same files and shows the same toasts as Share, then Download.
 */
@SuppressWarnings("unused")
public final class RepostButtonDownloadPatch {

    /**
     * Added during patching to the state of an action bar button.
     */
    public interface ActionBarAction {
        Function0<?> patch_getOnClick();

        Object patch_newDownloadAction(String contentDescription, Function0<?> onClick);
    }

    /**
     * Added during patching to the coroutine that loads the post of the share sheet.
     */
    public interface ShareSheetLinkLoader {
        @Nullable
        Object patch_getShareActionHandler();
    }

    /**
     * Added during patching to the share sheet action handler.
     */
    public interface ShareActionHandler {
        Object patch_newDownloadMedia();

        void patch_launchMediaDownload(Object block);
    }

    /**
     * A share sheet that fails to load must not download on a later Share click.
     */
    private static final long PENDING_DOWNLOAD_TIMEOUT_MILLIS = 10_000;

    /**
     * Time of the last download click, or 0 if no download is pending.
     */
    private static volatile long pendingDownloadTime;

    @Nullable
    private static volatile String downloadDescription;

    /**
     * Click of a download button, which runs the share click of the post.
     * Compose compares the actions, so recompositions must stay equal.
     */
    private static final class DownloadClick implements Function0<Object> {
        private final Function0<?> shareClick;

        DownloadClick(Function0<?> shareClick) {
            this.shareClick = shareClick;
        }

        @Override
        public Object invoke() {
            pendingDownloadTime = SystemClock.elapsedRealtime();
            return shareClick.invoke();
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof DownloadClick other && shareClick.equals(other.shareClick);
        }

        @Override
        public int hashCode() {
            return shareClick.hashCode();
        }
    }

    private RepostButtonDownloadPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    private static String getDownloadDescription() {
        String description = downloadDescription;
        if (description == null) {
            description = ResourceUtils.getStringIdentifier("action_download") != 0
                    ? ResourceUtils.getString("action_download")
                    : str("morphe_repost_button_download_description");
            downloadDescription = description;
        }
        return description;
    }

    /**
     * Injection point. Called by the action bar of posts.
     *
     * @return A download button in place of the repost button, if enabled.
     */
    @Nullable
    public static Object getRepostButton(@Nullable Object repost, @Nullable Object share) {
        if (repost == null || share == null || !Settings.REPOST_BUTTON_DOWNLOAD.get()) {
            return repost;
        }

        try {
            Function0<?> shareClick = ((ActionBarAction) share).patch_getOnClick();
            if (shareClick == null) return repost;

            return ((ActionBarAction) repost).patch_newDownloadAction(
                    getDownloadDescription(), new DownloadClick(shareClick));
        } catch (Exception ex) {
            Logger.printException(() -> "getRepostButton failure", ex);
            return repost;
        }
    }

    /**
     * Injection point. Called by the action bar buttons of posts and comments.
     *
     * @return If the button is a download button, which shows the download icon.
     */
    public static boolean isDownloadAction(Object action) {
        try {
            return ((ActionBarAction) action).patch_getOnClick() instanceof DownloadClick;
        } catch (Exception ex) {
            Logger.printException(() -> "isDownloadAction failure", ex);
            return false;
        }
    }

    /**
     * Injection point. Called when the share sheet has loaded its post.
     */
    public static void onShareSheetLinkLoaded(ShareSheetLinkLoader loader) {
        final long downloadTime = pendingDownloadTime;
        pendingDownloadTime = 0;
        if (downloadTime == 0
                || SystemClock.elapsedRealtime() - downloadTime > PENDING_DOWNLOAD_TIMEOUT_MILLIS) {
            return;
        }

        try {
            Object handler = loader.patch_getShareActionHandler();
            if (handler == null) return;

            Object block = ((ShareActionHandler) handler).patch_newDownloadMedia();
            if (handler instanceof DownloadAllFromGalleryPatch.ShareActionHandler galleryHandler) {
                // Galleries then get the dialog of 'Download all from gallery'.
                DownloadAllFromGalleryPatch.launchDownload(galleryHandler, block);
            } else {
                ((ShareActionHandler) handler).patch_launchMediaDownload(block);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onShareSheetLinkLoaded failure", ex);
        }
    }
}
