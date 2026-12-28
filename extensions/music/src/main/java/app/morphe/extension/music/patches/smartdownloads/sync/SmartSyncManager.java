/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.json.JSONException;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadStore;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Backs up the songs of Smart downloads to a private playlist of the signed in account, and restores them.
 * Does nothing, and keeps no headers of the account, while the cloud backup is off.
 * <p>
 * The songs are kept for the device and not for an account. So once a playlist is used, no other playlist
 * is read or written until the user confirms it, as the songs could end up in another account.
 */
public final class SmartSyncManager {

    /**
     * How often the songs are backed up automatically.
     */
    public enum Schedule {
        DAILY(1),
        WEEKLY(7),
        MONTHLY(30),
        /**
         * Nothing is done automatically.
         */
        MANUAL(0);

        final long intervalMs;

        Schedule(int days) {
            intervalMs = TimeUnit.DAYS.toMillis(days);
        }
    }

    /**
     * The playlist that was used cannot be opened with the signed in account, or has no backup that can be read.
     */
    static final class PlaylistUnusableException extends Exception {
    }

    record Backup(String playlistId, SmartSyncPayload songs) {
    }

    private static final String AUTHORIZATION_HEADER = "Authorization";
    /**
     * The headers that tell which account a request is for. The page id is the channel of the account.
     */
    private static final String[] ACCOUNT_HEADERS = {
            AUTHORIZATION_HEADER, "X-Goog-Visitor-Id", "X-Goog-PageId"
    };
    /**
     * Requests the app always sends for the account, unless the user is signed out or incognito.
     */
    private static final String[] ACCOUNT_ENDPOINTS = {"browse", "next", "player"};

    /**
     * Time between two automatic attempts, so a failure is not repeated all the time.
     */
    private static final long AUTOMATIC_ATTEMPT_INTERVAL_MS = TimeUnit.HOURS.toMillis(2);

    /**
     * Headers of the last request of the app, or null if there was none or the user is signed out.
     * All are of the same request, so they are always of one account. Only kept in memory, and never logged.
     */
    @Nullable
    static volatile Map<String, String> accountHeaders;
    /**
     * Uptime of the next automatic attempt.
     */
    private static long nextAutomaticAttemptMs;

    private SmartSyncManager() {
    }

    public static boolean isEnabled() {
        return Settings.SMART_DOWNLOADS.get() && Settings.SMART_DOWNLOADS_CLOUD_SYNC.get();
    }

    // region Account.

    /**
     * Injection point.
     */
    public static void setRequestHeaders(String url, Map<String, String> headers) {
        try {
            if (!isEnabled()) {
                accountHeaders = null;
                return;
            }
            if (!url.startsWith(InnerTubeSyncClient.YT_API_URL)) return;

            if (Utils.isNotEmpty(headers.get(AUTHORIZATION_HEADER))) {
                Map<String, String> newHeaders = new HashMap<>();
                for (String name : ACCOUNT_HEADERS) {
                    String value = headers.get(name);
                    if (Utils.isNotEmpty(value)) newHeaders.put(name, value);
                }
                final boolean isFirst = accountHeaders == null;
                accountHeaders = newHeaders;
                if (isFirst) runIfDue();
            } else if (isAccountEndpoint(url)) {
                accountHeaders = null;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setRequestHeaders failure", ex);
        }
    }

    private static boolean isAccountEndpoint(String url) {
        final int start = InnerTubeSyncClient.YT_API_URL.length();
        for (String endpoint : ACCOUNT_ENDPOINTS) {
            final int end = start + endpoint.length();
            if (url.startsWith(endpoint, start) && (url.length() == end || url.charAt(end) == '?')) return true;
        }
        return false;
    }

    // endregion

    // region Playlist.

    /**
     * @return If the backup playlist is hidden from the Library.
     */
    public static boolean isHidingPlaylist() {
        return isEnabled() && !Settings.SMART_DOWNLOADS_SYNC_PLAYLIST_ID.get().isEmpty();
    }

    /**
     * @param browseId Id of a Library item.
     */
    public static boolean isHiddenPlaylist(String browseId) {
        return isHidingPlaylist() && browseId.equals(InnerTubeSyncClient.PLAYLIST_BROWSE_ID_PREFIX
                + Settings.SMART_DOWNLOADS_SYNC_PLAYLIST_ID.get());
    }

    /**
     * Forgets the playlist, so the playlist of the signed in account is used from now on.
     */
    static void forgetPlaylist() {
        Settings.SMART_DOWNLOADS_SYNC_PLAYLIST_ID.resetToDefault();
        Settings.SMART_DOWNLOADS_SYNC_LAST_BACKUP_MS.resetToDefault();
        onSongsLost();
    }

    /**
     * Called when the songs on this device are gone or could not be read, so the backup is restored,
     * and is not replaced with fewer songs.
     */
    public static void onSongsLost() {
        Settings.SMART_DOWNLOADS_SYNC_KNOWN_BACKUP_SEC.resetToDefault();
        Settings.SMART_DOWNLOADS_SYNC_CONTENT_HASH.resetToDefault();
        Settings.SMART_DOWNLOADS_SYNC_RESTORE_CHECKED.resetToDefault();
    }

    /**
     * @return The backup of the account, or null if it has none.
     */
    @Nullable
    static Backup findBackup(InnerTubeSyncClient client)
            throws IOException, JSONException, PlaylistUnusableException {
        String usedId = Settings.SMART_DOWNLOADS_SYNC_PLAYLIST_ID.get();
        if (!usedId.isEmpty()) {
            SmartSyncPayload songs = client.readBackup(usedId);
            if (songs == null) throw new PlaylistUnusableException();
            return new Backup(usedId, songs);
        }

        // There can be more than one, such as if two devices made the first backup at the same time.
        Backup newest = null;
        for (String playlistId : client.findPlaylistIds()) {
            SmartSyncPayload songs = client.readBackup(playlistId);
            if (songs != null && (newest == null || songs.createdSec > newest.songs.createdSec)) {
                newest = new Backup(playlistId, songs);
            }
        }
        return newest;
    }

    // endregion

    // region Backup and restore.

    private static int backUp(InnerTubeSyncClient client, boolean onlyIfChanged)
            throws IOException, JSONException, PlaylistUnusableException {
        return backUp(client, SmartDownloadsManager.getInstance().exportSyncPayload(), onlyIfChanged);
    }

    /**
     * @param songs The songs on this device.
     * @return The number of songs that were saved, or -1 if there was nothing to save.
     */
    static int backUp(InnerTubeSyncClient client, SmartSyncPayload songs, boolean onlyIfChanged)
            throws IOException, JSONException, PlaylistUnusableException {
        if (songs.tracks.isEmpty()) return -1;
        String contentHash = songs.getContentHash();
        if (onlyIfChanged && contentHash.equals(Settings.SMART_DOWNLOADS_SYNC_CONTENT_HASH.get())) return -1;

        Backup backup = findBackup(client);
        // Another device changed the backup, or it was not restored on this device yet.
        final boolean hasUnknownSongs = backup != null
                && backup.songs.createdSec != Settings.SMART_DOWNLOADS_SYNC_KNOWN_BACKUP_SEC.get();
        if (hasUnknownSongs) songs = SmartSyncPayload.merge(songs, backup.songs);

        SmartSyncPayload.Description description = songs.encode();
        String playlistId;
        if (backup == null) {
            playlistId = client.createBackup(description.text());
        } else {
            playlistId = backup.playlistId;
            client.updateBackup(playlistId, description.text());
        }

        Settings.SMART_DOWNLOADS_SYNC_PLAYLIST_ID.save(playlistId);
        Settings.SMART_DOWNLOADS_SYNC_CONTENT_HASH.save(contentHash);
        if (!hasUnknownSongs) {
            // Otherwise the next backup has to keep the unknown songs as well.
            Settings.SMART_DOWNLOADS_SYNC_KNOWN_BACKUP_SEC.save(songs.createdSec);
            Settings.SMART_DOWNLOADS_SYNC_RESTORE_CHECKED.save(true);
        }
        Settings.SMART_DOWNLOADS_SYNC_LAST_BACKUP_MS.save(System.currentTimeMillis());

        final int songCount = songs.tracks.size();
        Logger.printDebug(() -> "Backed up " + description.songCount() + " of " + songCount + " songs");
        return description.songCount();
    }

    /**
     * @return Null if the account has no backup.
     */
    @Nullable
    private static SmartDownloadStore.RestoreResult restore(InnerTubeSyncClient client)
            throws IOException, JSONException, PlaylistUnusableException {
        Backup backup = findBackup(client);
        if (backup == null || backup.songs.tracks.isEmpty()) {
            Settings.SMART_DOWNLOADS_SYNC_RESTORE_CHECKED.save(true);
            return null;
        }

        SmartDownloadStore.RestoreResult result =
                SmartDownloadsManager.getInstance().restoreSyncPayload(backup.songs);
        onRestored(backup);
        return result;
    }

    static void onRestored(Backup backup) {
        Settings.SMART_DOWNLOADS_SYNC_PLAYLIST_ID.save(backup.playlistId);
        Settings.SMART_DOWNLOADS_SYNC_KNOWN_BACKUP_SEC.save(backup.songs.createdSec);
        Settings.SMART_DOWNLOADS_SYNC_RESTORE_CHECKED.save(true);
        // The clock of the device that made the backup can be wrong.
        Settings.SMART_DOWNLOADS_SYNC_LAST_BACKUP_MS.save(
                Math.min(System.currentTimeMillis(), TimeUnit.SECONDS.toMillis(backup.songs.createdSec)));
        Settings.SMART_DOWNLOADS_SYNC_WELCOME_PENDING.save(true);
    }

    private static String getBackedUpMessage(int songCount) {
        return str("morphe_music_smart_downloads_sync_backup_success", songCount);
    }

    private static String getRestoredMessage(SmartDownloadStore.RestoreResult result) {
        return str("morphe_music_smart_downloads_sync_welcome_message",
                result.restoredCount, result.requeueVideoIds.size());
    }

    private static void onFailure(String name, Exception ex, Map<String, String> usedHeaders) {
        if (ex instanceof InnerTubeSyncClient.StatusException statusException
                && statusException.status == HttpURLConnection.HTTP_UNAUTHORIZED
                && accountHeaders == usedHeaders) {
            // The login expired. The next request of the app has a new one.
            accountHeaders = null;
        }
        RequestErrors.log(name, ex);
    }

    // endregion

    // region Automatic backup.

    /**
     * Restores the songs once, and backs them up if the schedule says so. Can be called often.
     */
    public static void runIfDue() {
        if (!isEnabled() || accountHeaders == null
                || Settings.SMART_DOWNLOADS_SYNC_SCHEDULE.get() == Schedule.MANUAL) return;
        Utils.runOnBackgroundThread(SmartSyncManager::runAutomatic);
    }

    private static synchronized void runAutomatic() {
        Map<String, String> headers = accountHeaders;
        if (!isEnabled() || headers == null) return;
        try {
            final long now = SystemClock.elapsedRealtime();
            if (now < nextAutomaticAttemptMs || !Utils.isNetworkConnected()) return;

            final boolean restoreChecked = Settings.SMART_DOWNLOADS_SYNC_RESTORE_CHECKED.get();
            if (restoreChecked && !isBackupDue()) return;
            nextAutomaticAttemptMs = now + AUTOMATIC_ATTEMPT_INTERVAL_MS;

            InnerTubeSyncClient client = new InnerTubeSyncClient(headers);
            if (!restoreChecked) {
                SmartDownloadStore.RestoreResult result = restore(client);
                if (result != null) Utils.showToastLong(getRestoredMessage(result));
            }
            if (isBackupDue()) {
                final int songCount = backUp(client, true);
                if (songCount >= 0) Utils.showToastLong(getBackedUpMessage(songCount));
            }
        } catch (PlaylistUnusableException ex) {
            Logger.printInfo(() -> "Backup playlist cannot be used, another account can be signed in");
        } catch (Exception ex) {
            onFailure("Automatic cloud backup", ex, headers);
        }
    }

    private static boolean isBackupDue() {
        final long elapsedMs = System.currentTimeMillis() - Settings.SMART_DOWNLOADS_SYNC_LAST_BACKUP_MS.get();
        // The time is in the future if the clock was changed.
        return elapsedMs < 0 || elapsedMs >= Settings.SMART_DOWNLOADS_SYNC_SCHEDULE.get().intervalMs;
    }

    // endregion

    // region Settings.

    /**
     * Backs up the songs, and shows the result.
     */
    public static void backUpNow(Context context) {
        Utils.showToastShort(str("morphe_music_smart_downloads_sync_backing_up"));
        runManually(context, false, false);
    }

    /**
     * Adds the songs of the backup to the songs on this device, and shows the result.
     */
    public static void restoreNow(Context context) {
        Utils.showToastShort(str("morphe_music_smart_downloads_sync_restoring"));
        runManually(context, true, false);
    }

    private static void runManually(Context context, boolean isRestore, boolean forgetPlaylist) {
        Utils.runOnBackgroundThread(() -> {
            try {
                showResult(context, isRestore, runManually(isRestore, forgetPlaylist));
            } catch (PlaylistUnusableException ex) {
                Logger.printInfo(() -> "Backup playlist cannot be used, another account can be signed in");
                Utils.runOnMainThread(() -> askToForgetPlaylist(context, isRestore));
            }
        });
    }

    /**
     * @return The message to show.
     */
    private static synchronized String runManually(boolean isRestore, boolean forgetPlaylist)
            throws PlaylistUnusableException {
        Map<String, String> headers = accountHeaders;
        if (headers == null) return str("morphe_music_smart_downloads_sync_session_not_ready");
        try {
            if (forgetPlaylist) forgetPlaylist();
            InnerTubeSyncClient client = new InnerTubeSyncClient(headers);
            if (isRestore) {
                SmartDownloadStore.RestoreResult result = restore(client);
                return result == null
                        ? str("morphe_music_smart_downloads_sync_no_backup_found")
                        : getRestoredMessage(result);
            }
            final int songCount = backUp(client, false);
            return songCount < 0
                    ? str("morphe_music_smart_downloads_sync_no_songs")
                    : getBackedUpMessage(songCount);
        } catch (PlaylistUnusableException ex) {
            throw ex;
        } catch (Exception ex) {
            onFailure(isRestore ? "Cloud restore" : "Cloud backup", ex, headers);
            return isRestore
                    ? str("morphe_music_smart_downloads_sync_restore_failed")
                    : str("morphe_music_smart_downloads_sync_backup_failed");
        }
    }

    private static void showResult(Context context, boolean isRestore, String message) {
        Utils.runOnMainThread(() -> {
            if (isRestore && ActivityUtils.canShowDialog(context)) {
                new CustomDialog.Builder(context)
                        .setTitle(str("morphe_music_smart_downloads_screen_title"))
                        .setMessage(message)
                        .setOkButton()
                        .show();
            } else {
                Utils.showToastLong(message);
            }
        });
    }

    private static void askToForgetPlaylist(Context context, boolean isRestore) {
        if (!ActivityUtils.canShowDialog(context)) return;
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_sync_other_account_title"))
                .setMessage(str("morphe_music_smart_downloads_sync_other_account_message"))
                .setOkButton(() -> runManually(context, isRestore, true))
                .setCancelButton()
                .show();
    }

    public static String getLastBackupText() {
        final long lastBackupMs = Settings.SMART_DOWNLOADS_SYNC_LAST_BACKUP_MS.get();
        return lastBackupMs <= 0
                ? str("morphe_music_smart_downloads_sync_never")
                : str("morphe_music_smart_downloads_sync_last_format", DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(lastBackupMs)));
    }

    // endregion
}
