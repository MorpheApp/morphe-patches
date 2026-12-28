/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncPayload.SyncTrack;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Backs up and restores with a fake server that has the playlists of two accounts.
 */
public class SmartSyncManagerTest {

    private static final String BROWSE_URL = InnerTubeSyncClient.YT_API_URL + "browse?prettyPrint=false";
    private static final String ACCOUNT = "Bearer first";
    private static final String OTHER_ACCOUNT = "Bearer second";

    private static final class Playlist {
        final String owner;
        final String title;
        String description;
        String privacy;

        Playlist(String owner, String title, String description, String privacy) {
            this.owner = owner;
            this.title = title;
            this.description = description;
            this.privacy = privacy;
        }
    }

    private final class ServerConnection extends FakeHttpConnection {
        private byte[] response;

        ServerConnection(URL url) {
            super(url, HTTP_OK, "");
        }

        @Override
        public int getResponseCode() {
            if (serverStatus != HTTP_OK) return serverStatus;
            if (response == null) {
                assertEquals("https", url.getProtocol());
                assertEquals("youtubei.googleapis.com", url.getHost());
                assertFalse(getInstanceFollowRedirects());
                requestCount++;
                JSONObject answer;
                try {
                    answer = answer(url.getPath(), new JSONObject(getSentBody()), getRequestProperty("Authorization"));
                } catch (JSONException ex) {
                    throw new AssertionError(ex);
                }
                responseCode = answer == null ? HTTP_NOT_FOUND : HTTP_OK;
                response = String.valueOf(answer).getBytes(StandardCharsets.UTF_8);
            }
            return responseCode;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(response);
        }
    }

    private final Map<String, Playlist> playlists = new LinkedHashMap<>();
    private int serverStatus = 200;
    private int requestCount;
    private long nowSec = 1_790_000_000L;

    private JSONObject answer(String path, JSONObject body, String account) throws JSONException {
        if (path.endsWith("/playlist/create")) {
            String id = "PL" + (playlists.size() + 1);
            playlists.put(id, new Playlist(account, body.getString("title"),
                    body.getString("description"), body.getString("privacyStatus")));
            return new JSONObject().put("playlistId", id);
        }
        if (path.endsWith("/browse/edit_playlist")) {
            Playlist playlist = playlists.get(body.getString("playlistId"));
            if (playlist == null || !playlist.owner.equals(account)) return null;
            for (JSONObject change : JsonUtils.objects(body.getJSONArray("actions"))) {
                switch (change.getString("action")) {
                    case "ACTION_SET_PLAYLIST_DESCRIPTION" ->
                            playlist.description = change.getString("playlistDescription");
                    case "ACTION_SET_PLAYLIST_PRIVACY" -> playlist.privacy = change.getString("playlistPrivacy");
                    default -> throw new AssertionError(change);
                }
            }
            return new JSONObject().put("status", "STATUS_SUCCEEDED");
        }

        String continuation = body.optString("continuation");
        String browseId = body.optString("browseId");
        if (browseId.equals("FEmusic_liked_playlists")) {
            // The playlists are on the second page.
            return new JSONObject().put("continuations", new JSONArray().put(new JSONObject()
                    .put("nextContinuationData", new JSONObject().put("continuation", "page2"))));
        }
        if (continuation.equals("page2")) {
            JSONArray items = new JSONArray();
            for (Map.Entry<String, Playlist> entry : playlists.entrySet()) {
                if (!entry.getValue().owner.equals(account)) continue;
                items.put(new JSONObject().put("musicTwoRowItemRenderer", new JSONObject()
                        .put("title", runs(entry.getValue().title))
                        .put("menu", new JSONObject().put("watchPlaylistEndpoint",
                                new JSONObject().put("playlistId", "RDAMPL" + entry.getKey())))
                        .put("navigationEndpoint", new JSONObject().put("browseEndpoint",
                                new JSONObject().put("browseId", "VL" + entry.getKey())))));
            }
            return new JSONObject().put("items", items);
        }
        Playlist playlist = playlists.get(browseId.substring(2));
        if (playlist == null || !playlist.owner.equals(account)) return null;
        return new JSONObject().put("header", new JSONObject().put("description", runs(playlist.description)));
    }

    private static JSONObject runs(String text) throws JSONException {
        // Long text can come in parts.
        final int middle = text.length() / 2;
        return new JSONObject().put("runs", new JSONArray()
                .put(new JSONObject().put("text", text.substring(0, middle)))
                .put(new JSONObject().put("text", text.substring(middle))));
    }

    @BeforeClass
    public static void setUpClass() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void setUp() {
        Requester.setConnectionProvider(ServerConnection::new);
        Settings.SMART_DOWNLOADS.save(true);
        Settings.SMART_DOWNLOADS_CLOUD_SYNC.save(true);
        Settings.SMART_DOWNLOADS_SYNC_SCHEDULE.save(SmartSyncManager.Schedule.MANUAL);
        SmartSyncManager.accountHeaders = null;
        SmartSyncManager.forgetPlaylist();
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
        Settings.SMART_DOWNLOADS.resetToDefault();
        Settings.SMART_DOWNLOADS_CLOUD_SYNC.resetToDefault();
        Settings.SMART_DOWNLOADS_SYNC_SCHEDULE.resetToDefault();
        Settings.SMART_DOWNLOADS_SYNC_WELCOME_PENDING.resetToDefault();
        SmartSyncManager.forgetPlaylist();
    }

    private static InnerTubeSyncClient client(String account) {
        return new InnerTubeSyncClient(Map.of("Authorization", account));
    }

    /**
     * Backs up the songs of a device, each time some seconds later than the last time.
     */
    private int backUp(String account, String... videoIds) throws Exception {
        nowSec += 10;
        SmartSyncPayload songs = new SmartSyncPayload(nowSec);
        for (String videoId : videoIds) {
            songs.add(new SyncTrack(videoId, SmartSyncPayload.FLAG_LIKED, 3, 1, nowSec, "Title", "Artist"));
        }
        return SmartSyncManager.backUp(client(account), songs, false);
    }

    private Set<String> getSavedSongs(String playlistId) {
        SmartSyncPayload saved = SmartSyncPayload.decode(playlists.get(playlistId).description);
        assertNotNull(saved);
        return saved.tracks.keySet();
    }

    @Test
    public void updatesTheSamePrivatePlaylist() throws Exception {
        assertEquals(1, backUp(ACCOUNT, "firstSong11"));
        playlists.get("PL1").privacy = "PUBLIC";
        assertEquals(2, backUp(ACCOUNT, "firstSong11", "secondSong1"));
        assertEquals(Set.of("firstSong11", "secondSong1"), getSavedSongs("PL1"));

        // A song that was removed on the only device is removed from the backup.
        assertEquals(1, backUp(ACCOUNT, "secondSong1"));
        assertEquals(Set.of("secondSong1"), getSavedSongs("PL1"));

        assertEquals(Set.of("PL1"), playlists.keySet());
        assertEquals("PRIVATE", playlists.get("PL1").privacy);
    }

    @Test
    public void findsTheNewestBackupOnANewDevice() throws Exception {
        backUp(ACCOUNT, "firstSong11");
        SmartSyncManager.forgetPlaylist();
        SmartSyncPayload older = new SmartSyncPayload(1);
        older.add(new SyncTrack("olderSong11", 0, 1, 1, 1, "", ""));
        playlists.put("older", new Playlist(ACCOUNT, InnerTubeSyncClient.PLAYLIST_TITLE,
                older.encode().text(), "PRIVATE"));
        playlists.put("broken", new Playlist(ACCOUNT, InnerTubeSyncClient.PLAYLIST_TITLE, "Text", "PRIVATE"));

        SmartSyncManager.Backup backup = SmartSyncManager.findBackup(client(ACCOUNT));

        assertNotNull(backup);
        assertEquals("PL1", backup.playlistId());
        assertEquals(Set.of("firstSong11"), backup.songs().tracks.keySet());
    }

    @Test
    public void doesNotRemoveSongsThatWereNotRestored() throws Exception {
        backUp(ACCOUNT, "firstSong11");

        // Another device, or the songs of this one are lost.
        for (Runnable change : new Runnable[]{SmartSyncManager::forgetPlaylist, SmartSyncManager::onSongsLost}) {
            change.run();
            assertEquals("Nothing to back up", -1, backUp(ACCOUNT));
            // The first backup must not make the second one forget the unknown songs.
            backUp(ACCOUNT, "secondSong1");
            backUp(ACCOUNT, "secondSong1");
            assertEquals(Set.of("firstSong11", "secondSong1"), getSavedSongs("PL1"));
            assertFalse(Settings.SMART_DOWNLOADS_SYNC_RESTORE_CHECKED.get());
        }

        SmartSyncManager.Backup backup = SmartSyncManager.findBackup(client(ACCOUNT));
        assertNotNull(backup);
        SmartSyncManager.onRestored(backup);
        backUp(ACCOUNT, "secondSong1");
        assertEquals("The restored song was removed on the device",
                Set.of("secondSong1"), getSavedSongs("PL1"));
        assertEquals(Set.of("PL1"), playlists.keySet());
    }

    @Test
    public void doesNotUseAnotherAccount() throws Exception {
        backUp(ACCOUNT, "firstSong11");
        playlists.put("other", new Playlist(OTHER_ACCOUNT, InnerTubeSyncClient.PLAYLIST_TITLE, "Text", "PRIVATE"));

        assertThrows(SmartSyncManager.PlaylistUnusableException.class, () -> backUp(OTHER_ACCOUNT, "firstSong11"));
        assertThrows(SmartSyncManager.PlaylistUnusableException.class,
                () -> SmartSyncManager.findBackup(client(OTHER_ACCOUNT)));
        assertEquals(2, playlists.size());

        // The user confirmed it.
        SmartSyncManager.forgetPlaylist();
        backUp(OTHER_ACCOUNT, "firstSong11");
        assertEquals("A playlist without a backup is not changed", "Text", playlists.get("other").description);
        assertEquals(OTHER_ACCOUNT, playlists.get("PL3").owner);
    }

    @Test
    public void doesNotReplaceABackupThatCannotBeRead() throws Exception {
        backUp(ACCOUNT, "firstSong11");
        serverStatus = 500;
        assertThrows(IOException.class, () -> backUp(ACCOUNT, "secondSong1"));
        serverStatus = 200;
        assertEquals(Set.of("firstSong11"), getSavedSongs("PL1"));

        playlists.get("PL1").description = "Edited";
        assertThrows(SmartSyncManager.PlaylistUnusableException.class, () -> backUp(ACCOUNT, "secondSong1"));
        assertEquals("Edited", playlists.get("PL1").description);
        assertEquals(Set.of("PL1"), playlists.keySet());
    }

    @Test
    public void sendsNothingIfTheSongsDidNotChange() throws Exception {
        backUp(ACCOUNT, "firstSong11");
        final int before = requestCount;
        SmartSyncPayload songs = SmartSyncPayload.decode(playlists.get("PL1").description);

        assertEquals(-1, SmartSyncManager.backUp(client(ACCOUNT), songs, true));

        assertEquals(before, requestCount);
    }

    @Test
    public void onlyKeepsTheAccountOfTheApp() {
        Map<String, String> headers = Map.of("Authorization", ACCOUNT, "X-Goog-PageId", "5", "Other", "1");

        SmartSyncManager.setRequestHeaders("https://example.googleapis.com/v1/browse", headers);
        assertNull("Another service", SmartSyncManager.accountHeaders);

        SmartSyncManager.setRequestHeaders(BROWSE_URL, headers);
        assertEquals(Map.of("Authorization", ACCOUNT, "X-Goog-PageId", "5"), SmartSyncManager.accountHeaders);

        SmartSyncManager.setRequestHeaders(BROWSE_URL, Map.of("Authorization", OTHER_ACCOUNT));
        assertEquals("No header of the other account is left",
                Map.of("Authorization", OTHER_ACCOUNT), SmartSyncManager.accountHeaders);

        SmartSyncManager.setRequestHeaders(InnerTubeSyncClient.YT_API_URL + "log_event", Map.of());
        assertNotNull("Not always sent for the account", SmartSyncManager.accountHeaders);

        SmartSyncManager.setRequestHeaders(BROWSE_URL, Map.of());
        assertNull("Signed out", SmartSyncManager.accountHeaders);
    }

    @Test
    public void keepsNoHeadersWhileOff() {
        SmartSyncManager.setRequestHeaders(BROWSE_URL, Map.of("Authorization", ACCOUNT));
        Settings.SMART_DOWNLOADS_CLOUD_SYNC.save(false);
        SmartSyncManager.setRequestHeaders(BROWSE_URL, Map.of("Authorization", ACCOUNT));

        assertNull(SmartSyncManager.accountHeaders);
    }
}
