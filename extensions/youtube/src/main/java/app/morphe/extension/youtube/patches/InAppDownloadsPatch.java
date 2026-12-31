/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3905
 * https://github.com/MorpheApp/morphe-patches/pull/4890
 * https://github.com/MorpheApp/morphe-patches/pull/4909
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.app.Application;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.ByteString;
import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Offline.ButtonCommand;
import app.morphe.extension.shared.innertube.Offline.DownloadButtonColor;
import app.morphe.extension.shared.innertube.Offline.DownloadButtonLayout;
import app.morphe.extension.shared.innertube.Offline.DownloadButtonSize;
import app.morphe.extension.shared.innertube.Offline.DownloadButtonStyle;
import app.morphe.extension.shared.innertube.Offline.FlexibleAction;
import app.morphe.extension.shared.innertube.Offline.FlexibleActionsRow;
import app.morphe.extension.shared.innertube.Offline.FlexibleActionsViewModel;
import app.morphe.extension.shared.innertube.Offline.OfflineCommand;
import app.morphe.extension.shared.innertube.Offline.OfflineDownloadAction;
import app.morphe.extension.shared.innertube.Offline.OfflineDownloadActionCommand;
import app.morphe.extension.shared.innertube.Offline.OfflineFormat;
import app.morphe.extension.shared.innertube.Offline.OfflineFormatType;
import app.morphe.extension.shared.innertube.Offline.OfflinePlaylistAction;
import app.morphe.extension.shared.innertube.Offline.OfflinePlaylistEndpoint;
import app.morphe.extension.shared.innertube.Offline.OfflineabilityRenderer;
import app.morphe.extension.shared.innertube.Offline.PlaylistDownloadButtonViewModel;
import app.morphe.extension.shared.innertube.Offline.PlaylistDownloadStatusEntityId;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.NetworkReconnect;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;
import app.morphe.extension.shared.patches.DownloadMode;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.ExternalDownloaderPreference.ExternalDownloaderAvailability;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;
import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch;
import app.morphe.extension.youtube.patches.utils.EntityKeys;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.patches.utils.requests.MarkWatchedRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.VideoState;

@SuppressWarnings("unused")
public final class InAppDownloadsPatch extends BaseInAppDownloadsPatch {

    /** Injection point. Let the native downloader save the preferred translation alongside the source. */
    @Nullable
    public static byte[] replaceDeclinedOfflinePlayerResponse(@Nullable Object playerResponse, boolean saveStoryboards) {
        return replaceDeclinedOfflinePlayerResponse(playerResponse, saveStoryboards,
                AutoTranslateCaptionsPatch::addOfflineTranslation);
    }

    /**
     * Key of the interaction logger, in the context a command is run with.
     */
    private static final String INTERACTION_LOGGER_KEY = "com.google.android.libraries.youtube.logging.interaction_logger";

    /**
     * Name of the template of the page headers, such as the header of a playlist page.
     */
    private static final byte[] PAGE_HEADER_TEMPLATE = "page_header".getBytes(StandardCharsets.US_ASCII);

    /**
     * Field of the buttons of a page header, in the proto of the element.
     */
    private static final int FLEXIBLE_ACTIONS_VIEW_MODEL_FIELD = 520990934;

    /**
     * Entities the Download button of a playlist reads the download status from,
     * with the keys the app gives them when the playlist is saved.
     */
    private static final int DOWNLOAD_STATUS_ENTITY_TYPE = 141;
    private static final int PLAYLIST_DOWNLOAD_STATUS_ENTITY_ID_TYPE = 306;
    private static final int GENERATION_STATUS_ENTITY_TYPE = 147;
    private static final String PLAYLIST_GENERATION_STATUS_ENTITY_ID = "playlist";

    private static final String PLAYLIST_DOWNLOAD_BUTTON_IDENTIFIER = "playlist-download-button";

    /**
     * Qualities of the quality picker, highest first. Premium offers up to 1080p,
     * but the app can also save the higher qualities.
     */
    private static final OfflineFormatType[] FORMAT_TYPES = {
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_2160,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_1440,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_1080,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_SD_480,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_SD,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_LD,
    };

    private static final String[] FORMAT_LABELS = {
            "2160p", "1440p", "1080p", "720p", "480p", "360p", "144p"
    };

    /**
     * Injection point.
     * <p>
     * Called for every command the app resolves.
     * The Download button asks the server which download action to take, and the server answers
     * with the Premium upsell, or with the qualities of the server for a playlist of a Premium account.
     * Instead, the video or the playlist is saved directly, with every quality.
     *
     * @param command Command that is resolved.
     * @return A command that saves the video or the playlist, or null to keep the original.
     */
    @Nullable
    public static byte[] replaceDownloadActionCommand(@Nullable MessageLite command) {
        try {
            if (!isInAppDownloadMode() || command == null) {
                return null;
            }

            OfflineDownloadActionCommand downloadActionCommand =
                    OfflineDownloadActionCommand.parseFrom(command.toByteArray());
            if (!downloadActionCommand.hasDownloadAction()) {
                return null;
            }

            OfflineDownloadAction downloadAction = downloadActionCommand.getDownloadAction();
            String videoId = downloadAction.getVideoId();
            String playlistId = downloadAction.getPlaylistId();
            if (videoId.isEmpty() && !playlistId.isEmpty()) {
                Logger.printDebug(() -> "Replacing download action with saving the playlist: " + playlistId);
                return savePlaylistCommand(playlistId).toByteArray();
            }
            if (videoId.isEmpty() || downloadAction.hasPlaylistId()) {
                return null;
            }

            Logger.printDebug(() -> "Replacing download action with saving the video: " + videoId);
            return saveVideoCommand(videoId, List.of()).toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "replaceDownloadActionCommand failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     *
     * @param settingCategories            Setting categories of the server.
     * @param offlineSettingCategoryClass  Class of the offline setting category.
     * @return If the offline setting category must be added to the setting categories.
     */
    public static boolean needsOfflineSettingCategory(List<?> settingCategories,
                                                      Class<?> offlineSettingCategoryClass) {
        try {
            if (!isInAppDownloadMode()) {
                return false;
            }

            for (Object settingCategory : settingCategories) {
                if (offlineSettingCategoryClass.isInstance(settingCategory)) {
                    return false;
                }
            }

            Logger.printDebug(() -> "Adding offline setting category");
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "needsOfflineSettingCategory failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when the offline setting category is created, for the download quality setting,
     * which the server can turn off.
     *
     * @param original If the server enables the setting.
     */
    public static boolean unlockOfflineSetting(boolean original) {
        return original || isInAppDownloadMode();
    }

    /**
     * Injection point.
     * <p>
     * Called when the offline setting category is created. The 1080p option adds 1080p
     * in front of the download quality formats, which already have it.
     *
     * @param original If the server enables the 1080p option.
     */
    public static boolean isFullHdFormatOptionAvailable(boolean original) {
        return original && !isInAppDownloadMode();
    }

    /**
     * Injection point.
     * <p>
     * Called when the offline setting category is created, for the entries of the download quality setting.
     *
     * @param formatTypes Format types of the server, or an empty list to use the default qualities.
     * @param formatType  Default format type of the smart downloads quality, a constant of the
     *                    format type enum of the app.
     * @return The format types of every quality of the quality picker, highest first.
     */
    public static List<?> getDownloadQualityFormatTypes(List<?> formatTypes, @Nullable Object formatType) {
        try {
            if (!isInAppDownloadMode()) {
                return formatTypes;
            }
            if (!(formatType instanceof Enum<?> type)) {
                Logger.printException(() -> "Unknown format type: " + formatType);
                return formatTypes;
            }

            return appFormatTypes(type, FORMAT_TYPES);
        } catch (Exception ex) {
            Logger.printException(() -> "getDownloadQualityFormatTypes failure", ex);
            return formatTypes;
        }
    }

    /**
     * Implemented by the app class that picks the streams of a download quality.
     */
    public interface DownloadStreamSelector {
        /**
         * The stream selection of the app, which uses the same device and server checks as playback.
         *
         * @return The stream of the quality, a stream of a lower quality, or null.
         */
        @Nullable
        FormatStreamInterface patch_selectStream(int quality, int maxHeight, int audioQuality,
                                                 StreamingDataInterface streamingData, boolean audio,
                                                 Object playerConfig);

        /**
         * @return The stream with its content length, which is fetched if the server did not give it.
         */
        FormatStreamInterface patch_fetchContentLength(FormatStreamInterface stream) throws IOException;
    }

    /**
     * Injection point.
     * <p>
     * Called for each quality of the quality picker of a download, to pick the video and audio
     * streams of the quality. The picker drops a quality whose stream is the same as one of a lower
     * quality, and the app picks a lower quality if the device or server checks rule out the stream
     * of the quality. These are the same checks as playback, such as which codecs the device can decode.
     *
     * @return The stream of the quality, or the stream the app picked.
     */
    @Nullable
    public static FormatStreamInterface selectDownloadStream(DownloadStreamSelector selector, int quality,
                                                             int maxHeight, int audioQuality,
                                                             StreamingDataInterface streamingData,
                                                             boolean audio, Object playerConfig) {
        FormatStreamInterface stream = selector.patch_selectStream(
                quality, maxHeight, audioQuality, streamingData, audio, playerConfig);
        if (audio) {
            return stream;
        }

        try {
            FormatStreamInterface videoStream = getDownloadVideoStream(quality, maxHeight, streamingData, stream);
            return videoStream == stream
                    ? stream
                    : selector.patch_fetchContentLength(videoStream);
        } catch (Exception ex) {
            Logger.printException(() -> "selectDownloadStream failure", ex);
            return stream;
        }
    }

    private static final OfflineWatchHistoryTracker watchHistoryTracker =
            new OfflineWatchHistoryTracker(MarkWatchedRequest::markOfflinePlaybackWatched,
                    AuthUtils::getAccountEpoch, NetworkReconnect::runWhenOnline);

    private static final AtomicBoolean watchHistoryObserversRegistered = new AtomicBoolean();

    private static void ensureWatchHistoryObserversRegistered() {
        if (!watchHistoryObserversRegistered.compareAndSet(false, true)) {
            return;
        }
        VideoState.getOnChange().addObserver(state -> {
            if (state == VideoState.PAUSED) {
                watchHistoryTracker.onPaused();
            } else if (state == VideoState.ENDED) {
                watchHistoryTracker.onEnded();
            }
        });
        PlayerType.getOnChange().addObserver(playerType -> {
            if (playerType.isNoneOrHidden()) {
                watchHistoryTracker.onPlayerClosedOrVideoChanged();
            }
        });
        VideoInformation.onVideoIdChange.addObserver(watchHistoryTracker::onVideoIdChanged);
    }

    /**
     * Injection point.
     * <p>
     * Called from the video time hook (~once per second) to track the exact watch position of
     * videos played from Downloads ({@code PPSV}) in in-app download mode and report it to
     * YouTube watch history on pause, end, close, video switch, or periodic checkpoints.
     */
    public static void onPlaybackTime(long videoTimeMs) {
        try {
            if (!isInAppDownloadMode()) {
                watchHistoryTracker.onPlayerClosedOrVideoChanged();
                return;
            }
            ensureWatchHistoryObserversRegistered();
            watchHistoryTracker.onPlaybackTime(
                    true,
                    VideoInformation.getVideoId(),
                    VideoInformation.getPlaylistId(),
                    videoTimeMs,
                    VideoInformation.getVideoLength()
            );
        } catch (Exception ex) {
            Logger.printException(() -> "onPlaybackTime failure", ex);
        }
    }

    /**
     * 'Mark downloads as watched' applies only to the external downloader; in-app downloads
     * report their exact watch position when actually played.
     */
    public static final class MarkDownloadsWatchedAvailability implements Setting.Availability {
        private final ExternalDownloaderAvailability externalDownloader = new ExternalDownloaderAvailability();

        @Override
        public boolean isAvailable() {
            return externalDownloader.isAvailable();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return externalDownloader.getParentSettings();
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when the quality picker of a download is created. The picker opens collapsed to
     * 60% of the screen height, which cuts off the lowest qualities of the longer list.
     *
     * @return If the picker opens fully expanded.
     */
    public static boolean expandDownloadQualityPicker() {
        return isInAppDownloadMode();
    }

    /**
     * Injection point.
     * <p>
     * YouTube override of the base unlock, which additionally adds the default download types
     * the server omitted. The recommended downloads of the Downloads page list only 360p and 144p,
     * since the server omits the qualities it would not automatically download.
     * This also applies to the unlock of the base, which unlocks Premium locked formats
     * but keeps the entries of the server.
     * The same shared save method shows the quality picker of every download entry point,
     * so this keeps every entry point saving with the same qualities.
     * <p>
     * YouTube Music keeps the formats of the server and does not use this method.
     *
     * @param offlineability Offlineability renderer of the video or playlist.
     * @return The renderer with every quality available, or null to keep the original.
     */
    @Nullable
    public static byte[] unlockOfflineability(@Nullable Object offlineability) {
        try {
            if (!isInAppDownloadMode()) {
                return null;
            }

            byte[] unlocked = BaseInAppDownloadsPatch.unlockOfflineability(offlineability);
            byte[] source = unlocked;
            if (source == null && offlineability instanceof MessageLite message) {
                // The base kept the original: the server lists formats and none are Premium locked.
                source = message.toByteArray();
            }
            if (source == null) {
                return null;
            }

            // The base may have unlocked the Premium locked formats, but it always keeps the
            // entries of the server. The types the server omitted are added as well,
            // so the picker shows every quality.
            OfflineabilityRenderer renderer = OfflineabilityRenderer.parseFrom(source);
            List<OfflineFormat> merged = mergeMissingFormatTypes(
                    renderer.getFormatsList(), FORMAT_TYPES, FORMAT_LABELS);
            if (merged == null) {
                return unlocked;
            }

            Logger.printDebug(() -> "Adding offline formats the server omitted");
            return renderer.toBuilder()
                    .clearFormats()
                    .addAllFormats(merged)
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "unlockOfflineability failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when a playlist that is already saved is saved again, which the app ignores.
     * Videos that were added to the playlist since are only saved when the server tells the app to.
     *
     * @return If the saved playlist is updated, and the videos that are not saved yet are saved.
     */
    public static boolean refreshSavedPlaylist(String playlistId) {
        if (!isInAppDownloadMode()) {
            return false;
        }
        Logger.printDebug(() -> "Updating saved playlist: " + playlistId);
        return true;
    }

    /**
     * Injection point.
     * <p>
     * Called when a saved playlist is synced, for the videos that were added to the playlist since,
     * such as from another device.
     *
     * @param mode 0 saves the added videos, but only if all other videos of the playlist are saved.
     *             1 adds the videos to the saved playlist without saving them.
     *             2 saves all videos of the playlist that are not saved.
     */
    @Nullable
    public static Integer getPlaylistSyncMode(Object playlistId, @Nullable Integer mode) {
        if (mode == null || !isInAppDownloadMode()) {
            return mode;
        }
        Logger.printDebug(() -> "Saving videos added to playlist: " + playlistId + " original mode: " + mode);
        return 2;
    }

    /**
     * Implemented by the app classes that schedule the checks of the saved playlists.
     */
    public interface PlaylistsCheck {
        /**
         * Checks the saved playlists now, and syncs them.
         * The app sends no request if no playlist is saved, and waits for a network if offline,
         * or for Wi-Fi if videos are only downloaded over Wi-Fi.
         *
         * @param accountId Identity of the account the playlists are saved for.
         */
        void patch_checkPlaylistsNow(String accountId);
    }

    /**
     * Start of the browse id of a playlist page, before the playlist id.
     */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";

    /**
     * Minimum time between two checks of the saved playlists when the app is opened.
     */
    private static final long APP_OPENED_CHECK_INTERVAL_MILLISECONDS = 15 * 60 * 1000;

    /**
     * Minimum time between two checks of the saved playlists when a playlist page is opened.
     */
    private static final long PLAYLIST_OPENED_CHECK_INTERVAL_MILLISECONDS = 2 * 60 * 1000;

    private static final Application.ActivityLifecycleCallbacks PLAYLISTS_CHECK_LIFECYCLE =
            new ActivityLifecycleAdapter() {
                @Override
                public void onActivityStarted(@NonNull Activity activity) {
                    checkSavedPlaylists(APP_OPENED_CHECK_INTERVAL_MILLISECONDS);
                }
            };

    private static boolean playlistsCheckLifecycleRegistered;

    @Nullable
    private static PlaylistsCheck playlistsCheck;

    /**
     * Account of {@link #playlistsCheck}.
     */
    private static String playlistsCheckAccountId = "";

    /**
     * Time since boot of the last check, or 0 if the playlists of the account are not checked yet.
     */
    private static long lastPlaylistsCheckTime;

    /**
     * If the next check syncs all saved playlists.
     */
    private static volatile boolean syncAllPlaylists;

    /**
     * Injection point.
     * <p>
     * Called when the saved videos of an account are loaded, such as after the app starts or the account changes.
     *
     * @param check Class of the app that implements {@link PlaylistsCheck}.
     */
    public static void setPlaylistsCheck(Object check, String accountId) {
        try {
            synchronized (PLAYLISTS_CHECK_LIFECYCLE) {
                playlistsCheck = (PlaylistsCheck) check;
                playlistsCheckAccountId = accountId;
                lastPlaylistsCheckTime = 0;
            }
            if (!isInAppDownloadMode()) {
                return;
            }

            Utils.runOnMainThreadNowOrLater(() -> {
                if (!playlistsCheckLifecycleRegistered) {
                    playlistsCheckLifecycleRegistered = true;
                    ((Application) Utils.getContext().getApplicationContext())
                            .registerActivityLifecycleCallbacks(PLAYLISTS_CHECK_LIFECYCLE);
                }
                // Not checked if the app is started in the background, such as for a notification.
                if (Utils.getActivity() != null) {
                    checkSavedPlaylists(APP_OPENED_CHECK_INTERVAL_MILLISECONDS);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "setPlaylistsCheck failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when the saved playlists are checked. The server can answer that a playlist did not change
     * even if videos were added to it, so the answer is not used for the checks of this class.
     * The app then loads all saved playlists, and only saves the videos that are not saved yet.
     *
     * @param original If all saved playlists are synced, and not only the playlists that changed for the server.
     */
    public static boolean syncAllPlaylists(boolean original) {
        if (!syncAllPlaylists) {
            return original;
        }
        syncAllPlaylists = false;
        return true;
    }

    /**
     * Injection point.
     * <p>
     * Called when a page is opened or shown again.
     */
    public static void onBrowsePageShown(@Nullable String browseId) {
        if (browseId != null && browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)) {
            checkSavedPlaylists(PLAYLIST_OPENED_CHECK_INTERVAL_MILLISECONDS);
        }
    }

    /**
     * The app only syncs a saved playlist after it's changed in the app, or after an interval of the server,
     * so videos that were added outside the app, such as on the website, would not be saved for hours.
     *
     * @param minimumInterval Minimum time since the last check, in milliseconds.
     */
    private static void checkSavedPlaylists(long minimumInterval) {
        if (!isInAppDownloadMode()) {
            return;
        }

        PlaylistsCheck check;
        String accountId;
        synchronized (PLAYLISTS_CHECK_LIFECYCLE) {
            final long now = SystemClock.elapsedRealtime();
            if (playlistsCheck == null
                    || (lastPlaylistsCheckTime != 0 && now - lastPlaylistsCheckTime < minimumInterval)) {
                return;
            }
            lastPlaylistsCheckTime = now;
            check = playlistsCheck;
            accountId = playlistsCheckAccountId;
        }

        Utils.runOnBackgroundThread(() -> {
            try {
                Logger.printDebug(() -> "Checking saved playlists for changes");
                syncAllPlaylists = true;
                check.patch_checkPlaylistsNow(accountId);
            } catch (Exception ex) {
                Logger.printException(() -> "checkSavedPlaylists failure", ex);
            }
        });
    }

    /**
     * Implemented by the app class that loads the player response of saved videos.
     */
    public interface OfflinePlaybackWorker {
        /**
         * Sets the start time of a saved video played from Downloads, or from a playlist saved
         * in Downloads, to the position saved in its Downloads entry.
         *
         * @param descriptor     Playback start descriptor.
         * @param playerResponse Player response model of the saved video.
         */
        void patch_setDownloadStartTime(Object descriptor, @Nullable Object playerResponse);
    }

    /**
     * Injection point.
     * <p>
     * Called when the player response of a saved video is loaded. The play command of a Downloads card
     * keeps the position from when the card was built, and the app can use an older position than the
     * one saved in Downloads, so a saved video can start at 0:00 or at an older position.
     */
    public static void setDownloadStartTime(OfflinePlaybackWorker worker,
                                            Object descriptor,
                                            @Nullable Object playerResponse) {
        try {
            worker.patch_setDownloadStartTime(descriptor, playerResponse);
        } catch (Exception ex) {
            Logger.printException(() -> "setDownloadStartTime failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called for every element the app parses.
     * The server only gives a Download button to the playlist page headers of Premium accounts,
     * so it's added to the headers of other accounts. The button saves the playlist in-app,
     * or opens the external downloader in External downloader mode.
     *
     * @param bytes Proto of the element.
     * @return The element with a Download button, or the original element.
     */
    public static byte[] addPlaylistDownloadButton(byte[] bytes) {
        try {
            // Playlists can't be downloaded to documents.
            DownloadMode mode = Settings.DOWNLOAD_MODE.get();
            if ((mode != DownloadMode.IN_APP && mode != DownloadMode.EXTERNAL)
                    || !FeedVideoCardsPatch.contains(bytes, PAGE_HEADER_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            for (ProtoNode actionsNode : ProtoNode.findMessages(element, FLEXIBLE_ACTIONS_VIEW_MODEL_FIELD)) {
                FlexibleActionsViewModel actions = withPlaylistDownloadButton(
                        FlexibleActionsViewModel.parseFrom(actionsNode.getPayload()));
                if (actions != null) {
                    actionsNode.setPayload(actions.toByteArray());
                    return ProtoNode.write(element);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addPlaylistDownloadButton failure", ex);
        }

        return bytes;
    }

    /**
     * @return The buttons with a Download button in the row of the Play all button of a playlist,
     *         or null if the buttons are not of a playlist or already have a Download button.
     */
    @Nullable
    private static FlexibleActionsViewModel withPlaylistDownloadButton(FlexibleActionsViewModel actions) {
        int playlistRowIndex = -1;
        String playlistId = "";

        List<FlexibleActionsRow> rows = actions.getActionsRowsList();
        for (int i = 0; i < rows.size(); i++) {
            for (FlexibleAction action : rows.get(i).getActionsList()) {
                if (action.hasDownloadButtonViewModel()) {
                    return null;
                }
                String id = action.getButtonViewModel().getOnTap().getInnertubeCommand()
                        .getWatchEndpoint().getPlaylistId();
                if (playlistId.isEmpty() && !id.isEmpty()) {
                    playlistRowIndex = i;
                    playlistId = id;
                }
            }
        }
        if (playlistId.isEmpty()) {
            return null;
        }

        return actions.toBuilder()
                .setActionsRows(playlistRowIndex, rows.get(playlistRowIndex).toBuilder()
                        .addActions(playlistDownloadButton(playlistId)))
                .build();
    }

    /**
     * @return A command that saves the playlist with every quality, or removes it if it's saved.
     */
    private static OfflineCommand savePlaylistCommand(String playlistId) {
        List<OfflineFormat> formats = mergeMissingFormatTypes(List.of(), FORMAT_TYPES, FORMAT_LABELS);
        return OfflineCommand.newBuilder()
                .setOfflinePlaylistEndpoint(OfflinePlaylistEndpoint.newBuilder()
                        .setPlaylistId(playlistId)
                        .setAction(OfflinePlaylistAction.OFFLINE_PLAYLIST_ACTION_INFER_AUTOMATICALLY)
                        .setOfflineability(offlineability(formats == null ? List.of() : formats)))
                .build();
    }

    /**
     * @return The Download button the server gives to the playlist page header of Premium accounts,
     *         which saves the playlist or removes it if it's saved.
     */
    private static FlexibleAction playlistDownloadButton(String playlistId) {
        Logger.printDebug(() -> "Adding download button to playlist: " + playlistId);

        // Texts of the app, which all supported app versions have.
        String downloadableText = ResourceUtils.getString("accessibility_playlist_download");
        String inProgressText = ResourceUtils.getString("offline_button_progress_text");
        String completedText = ResourceUtils.getString("offline_button_complete_text");
        ByteString downloadStatusEntityId = PlaylistDownloadStatusEntityId.newBuilder()
                .setPlaylistId(playlistId)
                .setType(PLAYLIST_DOWNLOAD_STATUS_ENTITY_ID_TYPE)
                .build()
                .toByteString();

        PlaylistDownloadButtonViewModel button = PlaylistDownloadButtonViewModel.newBuilder()
                .setPlaylistId(playlistId)
                .setDownloadableText(downloadableText)
                .setInProgressText(inProgressText)
                .setCompletedText(completedText)
                .setDownloadableA11YText(downloadableText)
                .setInProgressA11YText(inProgressText)
                .setCompletedA11YText(completedText)
                .setDownloadStatusKey(EntityKeys.key(DOWNLOAD_STATUS_ENTITY_TYPE, downloadStatusEntityId))
                .setGenerationStatusKey(EntityKeys.key(GENERATION_STATUS_ENTITY_TYPE,
                        ByteString.copyFromUtf8(PLAYLIST_GENERATION_STATUS_ENTITY_ID)))
                .setLayout(DownloadButtonLayout.DOWNLOAD_BUTTON_LAYOUT_PLAYLIST_HEADER)
                .setIconColor(DownloadButtonColor.DOWNLOAD_BUTTON_COLOR_PLAYLIST_HEADER)
                .setTextColor(DownloadButtonColor.DOWNLOAD_BUTTON_COLOR_PLAYLIST_HEADER)
                .setButtonSize(DownloadButtonSize.DOWNLOAD_BUTTON_SIZE_DEFAULT)
                .setButtonStyle(DownloadButtonStyle.DOWNLOAD_BUTTON_STYLE_OVERLAY)
                .setOnTapCommand(ButtonCommand.newBuilder().setInnertubeCommand(savePlaylistCommand(playlistId)))
                .setIdentifier(PLAYLIST_DOWNLOAD_BUTTON_IDENTIFIER)
                .build();
        return FlexibleAction.newBuilder().setDownloadButtonViewModel(button).build();
    }

    /**
     * Saves a video the same as the Download button of the app, for videos that have no such button.
     * Must be called from the main thread.
     */
    public static void saveVideo(String videoId) {
        Logger.printDebug(() -> "Saving video: " + videoId);
        // If the formats of the video are loaded first, the command logs to the interaction logger
        // without checking it is set.
        Map<String, Object> context = new HashMap<>();
        context.put(INTERACTION_LOGGER_KEY, getNoOpInteractionLogger());
        if (!CommandRouterPatch.executeCommand(saveVideoCommand(videoId, List.of()).toByteArray(), context)) {
            Logger.printException(() -> "Could not save the video, no activity is shown: " + videoId);
        }
    }

    /**
     * @return The interaction logger of the app that logs nothing.
     */
    @Nullable
    @SuppressWarnings("SameReturnValue")
    private static Object getNoOpInteractionLogger() {
        return null; // Modified during patching.
    }
}


