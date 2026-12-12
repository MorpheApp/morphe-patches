/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ExternalDownloaderPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.requests.MarkWatchedRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PipDismissHelper;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class ExternalDownloadButton {

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            PlayerTopButtons.add(
                    controlsView,
                    PlayerTopButtons.Position.EXTERNAL_DOWNLOAD,
                    PlayerIcons.id("morphe_yt_download_button"),
                    Settings.EXTERNAL_DOWNLOADER_OVERLAY_BUTTON::get,
                    ExternalDownloadButton::onDownloadClick,
                    ExternalDownloadButton::onDownloadLongClick
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    /**
     * @return If a tap on a download button opens the quick download menu.
     */
    public static boolean quickMenuOnTap() {
        return Settings.EXTERNAL_DOWNLOADER_QUICK_MENU.get()
                && ExternalDownloaderPreference.supportsQuickDownload();
    }

    /**
     * Opens the external downloader, and marks the video as watched if that is on.
     * The video of the open player is not marked, the app adds it to the watch history itself.
     *
     * @param quickDownloadType See {@link ExternalDownloaderPreference#launchExternalDownloader(String, Context, String, String)}.
     */
    public static void launchDownloader(@Nullable Context context, String videoId,
                                        @Nullable String quickDownloadType) {
        if (ExternalDownloaderPreference.launchExternalDownloader(
                videoId, context, "https://youtu.be/" + videoId, quickDownloadType)
                && Settings.EXTERNAL_DOWNLOADER_MARK_WATCHED.get()
                && (PlayerType.getCurrent().isNoneOrHidden() || !videoId.equals(VideoInformation.getVideoId()))) {
            MarkWatchedRequest.markWatched(videoId);
        }
    }

    private static void openDownloader(Context context) {
        launchDownloader(context, VideoInformation.getVideoId(), null);
    }

    private static void onDownloadClick(View view) {
        if (quickMenuOnTap()) {
            showQuickDownloadMenu(view.getContext(), VideoInformation.getVideoId());
        } else {
            openDownloader(view.getContext());
        }
    }

    /**
     * Tap and hold does what a tap does not:
     * the quick download menu, or all options of the downloader if the menu opens on tap.
     */
    private static boolean onDownloadLongClick(View view) {
        if (!ExternalDownloaderPreference.supportsQuickDownload()) {
            return false;
        }
        if (quickMenuOnTap()) {
            openDownloader(view.getContext());
        } else {
            showQuickDownloadMenu(view.getContext(), VideoInformation.getVideoId());
        }
        return true;
    }

    /**
     * Shows the quick download menu for a video.
     * Also used by the YouTube download button and the feed 'Download' menu item
     * in External downloader mode.
     *
     * @param videoId The video to download. Captured by the caller, the player may move on
     *                while the menu is open, and feed menus are not for the playing video.
     */
    public static void showQuickDownloadMenu(Context context, String videoId) {
        try {
            final boolean showQuality = ExternalDownloaderPreference.supportsQuickDownloadQuality();

            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context);
            mainLayout.setPadding(0, 0, 0, Dim.dp8);
            mainLayout.addView(SheetBottomDialog.createTitle(context,
                    str("morphe_external_downloader_quick_menu_header")));

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, mainLayout);

            mainLayout.addView(createItem(context,
                    "morphe_external_downloader_quick_video",
                    "morphe_external_downloader_quick_video_bold",
                    str("morphe_external_downloader_quick_video"),
                    showQuality ? str("morphe_external_downloader_quick_video_quality") : null,
                    () -> {
                        dialog.dismiss();
                        launchDownloader(context, videoId, "video");
                    }));
            mainLayout.addView(createItem(context,
                    "morphe_external_downloader_quick_audio",
                    "morphe_external_downloader_quick_audio_bold",
                    str("morphe_external_downloader_quick_audio"),
                    showQuality ? str("morphe_external_downloader_quick_audio_quality") : null,
                    () -> {
                        dialog.dismiss();
                        launchDownloader(context, videoId, "audio");
                    }));

            mainLayout.addView(SheetBottomDialog.createDivider(context));

            mainLayout.addView(createItem(context,
                    // Icons of the app, the same as the Player screen of the settings.
                    "yt_outline_play_arrow_vd_theme_24",
                    "yt_outline_experimental_play_vd_theme_24",
                    str("morphe_external_downloader_quick_options"),
                    null,
                    () -> {
                        dialog.dismiss();
                        launchDownloader(context, videoId, null);
                    }));

            PipDismissHelper.dismissOnPip(dialog);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showQuickDownloadMenu failure", ex);
        }
    }

    private static View createItem(Context context, String iconName, String iconBoldName, String title,
                                   @Nullable String detail, Runnable onClick) {
        return SheetBottomDialog.createActionRow(context,
                getIcon(context, iconName, iconBoldName), title, detail, onClick);
    }

    @Nullable
    private static Drawable getIcon(Context context, String iconName, String iconBoldName) {
        final String name = Utils.appIsUsingBoldIcons() ? iconBoldName : iconName;
        try {
            final int id = ResourceUtils.getDrawableIdentifier(name);
            if (id == 0) return null;
            return context.getDrawable(id);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Icon not found: " + name);
            return null;
        }
    }
}
