/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

public class DiscordPresenceTest {

    private static final Track TRACK = new Track("Title", "Artist", "Album", "aqz-KE-bpKQ", 60_000);

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void resetSettings() {
        SharedYouTubeSettings.DISCORD_RPC_DETAILS_TEMPLATE.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_STATE_TEMPLATE.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_BUTTON_LABEL.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_SHOW_ALBUM.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_LINK_AUTHOR.resetToDefault();
        SharedYouTubeSettings.DISCORD_RPC_TIMESTAMPS_WHEN_PAUSED.resetToDefault();
    }

    @Test
    public void playingTrack() throws JSONException {
        JSONObject activity = DiscordPresence.activity(TRACK, true, 5000, "image", false);
        assertEquals("Title", activity.getString("details"));
        assertEquals("Artist", activity.getString("state"));
        assertTrue(activity.getString("details_url").endsWith("aqz-KE-bpKQ"));
        assertEquals(5000, activity.getJSONObject("timestamps").getLong("start"));
        assertEquals(65_000, activity.getJSONObject("timestamps").getLong("end"));
        assertEquals("image", activity.getJSONObject("assets").getString("large_image"));
        assertFalse(activity.getJSONObject("assets").has("large_text"));
        assertEquals(DiscordApi.APPLICATION_ID, activity.getString("application_id"));
        assertEquals(activity.getString("details_url"),
                activity.getJSONObject("metadata").getJSONArray("button_urls").getString(0));
    }

    @Test
    public void localAppGetsButtonsWithLinks() throws JSONException {
        JSONObject activity = DiscordPresence.activity(TRACK, true, 5000, null, true);
        assertFalse(activity.has("application_id"));
        assertFalse(activity.has("metadata"));
        assertFalse(activity.has("assets"));
        JSONObject button = activity.getJSONArray("buttons").getJSONObject(0);
        assertEquals(activity.getString("details_url"), button.getString("url"));
        assertEquals(SharedYouTubeSettings.DISCORD_RPC_BUTTON_LABEL.defaultValue, button.getString("label"));
    }

    @Test
    public void pausedLocalFileHasNoTimeAndNoLinks() throws JSONException {
        JSONObject activity = DiscordPresence.activity(new Track("Title", "", "", "", 0), false, 5000, null, false);
        for (String key : new String[]{"timestamps", "details_url", "buttons", "metadata", "state"}) {
            assertFalse(key, activity.has(key));
        }
    }

    @Test
    public void pausedTrackWithTime() throws JSONException {
        assertFalse(DiscordPresence.activity(TRACK, false, 5000, null, false).has("timestamps"));

        SharedYouTubeSettings.DISCORD_RPC_TIMESTAMPS_WHEN_PAUSED.save(true);
        assertTrue(DiscordPresence.activity(TRACK, false, 5000, null, false).has("timestamps"));
        Track liveStream = new Track("Title", "Artist", "", "aqz-KE-bpKQ", 0);
        assertFalse(DiscordPresence.activity(liveStream, false, 5000, null, false).has("timestamps"));
    }

    @Test
    public void authorLinkFitsTheLimit() throws JSONException {
        assertFalse(DiscordPresence.activity(TRACK, true, 0, null, false).has("state_url"));

        SharedYouTubeSettings.DISCORD_RPC_LINK_AUTHOR.save(true);
        Track track = new Track("Title", "A & B", "", "", 0);
        assertTrue(DiscordPresence.activity(track, true, 0, null, false)
                .getString("state_url").endsWith("=A+%26+B"));
        Track longAuthor = new Track("Title", "あ".repeat(40), "", "", 0);
        assertFalse(DiscordPresence.activity(longAuthor, true, 0, null, false).has("state_url"));
    }

    @Test
    public void textsAreFilledInAndCut() throws JSONException {
        SharedYouTubeSettings.DISCORD_RPC_DETAILS_TEMPLATE.save("{song.name} by {artist.name} on {album.name}");
        SharedYouTubeSettings.DISCORD_RPC_STATE_TEMPLATE.save(" ");
        SharedYouTubeSettings.DISCORD_RPC_BUTTON_LABEL.save("x".repeat(40));
        SharedYouTubeSettings.DISCORD_RPC_SHOW_ALBUM.save(true);
        JSONObject activity = DiscordPresence.activity(TRACK, true, 0, "image", true);
        assertEquals("Title by Artist on Album", activity.getString("details"));
        assertEquals("A blank template uses the default", "Artist", activity.getString("state"));
        assertEquals(32, activity.getJSONArray("buttons").getJSONObject(0).getString("label").length());
        assertEquals("Album", activity.getJSONObject("assets").getString("large_text"));

        Track longTitle = new Track("x".repeat(200), "Artist", "", "", 0);
        assertEquals(128, DiscordPresence.activity(longTitle, true, 0, null, true).getString("details").length());
    }

    @Test
    public void presenceUpdate() throws JSONException {
        JSONObject update = new JSONObject(DiscordPresence.gatewayPresenceUpdate(new JSONObject().put("name", "a"), "idle"));
        assertEquals(3, update.getInt("op"));
        assertEquals("idle", update.getJSONObject("d").getString("status"));
        assertEquals(1, update.getJSONObject("d").getJSONArray("activities").length());
        assertEquals(0, new JSONObject(DiscordPresence.gatewayPresenceUpdate(null, "online"))
                .getJSONObject("d").getJSONArray("activities").length());
    }
}
