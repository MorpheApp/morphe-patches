/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.AUDIO_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.PLAYER_URL;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.VIDEO_TYPE;

import android.net.Uri;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.musiclinks.MusicLinks.Item;
import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.requests.Requester;

/**
 * Finds the link of a YouTube Music song on another music service. Spotify, Deezer and Apple Music
 * links open the song, or a search of it if none is found. TIDAL links always open a search, as
 * finding the song itself needs an account.
 */
final class MusicServiceLinks {

    enum Service {
        SPOTIFY("Spotify"),
        APPLE_MUSIC("Apple Music"),
        DEEZER("Deezer"),
        TIDAL("TIDAL");

        final String displayName;

        Service(String displayName) {
            this.displayName = displayName;
        }
    }

    /** A YouTube Music, YouTube or youtu.be link of a video. */
    private static final Pattern VIDEO_LINK = Pattern.compile(
            "https?://(?:(?:music|www|m)\\.)?(?:youtube\\.com/watch\\?(?:\\S*&)?v=|youtu\\.be/)([\\w-]{11})");

    /** Words of a music video title that are not the song title, such as "(Official Music Video)". */
    private static final Pattern VIDEO_TITLE_EXTRA = Pattern.compile(
            "\\s*[(\\[][^)\\]]*\\b(?:official|video|audio|lyrics?|visuali[sz]er|clip)\\b[^)\\]]*[)\\]]",
            Pattern.CASE_INSENSITIVE);

    private record Song(String title, String artist) {
    }

    private MusicServiceLinks() {
    }

    /**
     * @return ID of the video of the first YouTube Music or YouTube link in the text, or null if
     *         there is none.
     */
    @Nullable
    static String findVideoId(@Nullable CharSequence text) {
        if (text == null) return null;
        Matcher video = VIDEO_LINK.matcher(text);
        return video.find() ? video.group(1) : null;
    }

    /**
     * @return Link of the song on the service, or null if the video is not a song or a music video,
     *         such as a podcast episode.
     */
    @Nullable
    static String findLink(Service service, String videoId) throws Exception {
        Song song = readSong(videoId);
        if (song == null) return null;

        String query = Uri.encode(Item.query(song.title(), song.artist()));
        return switch (service) {
            case SPOTIFY -> {
                String link = SpotifyLinks.findSong(song.title(), song.artist());
                // The mobile website of Spotify only searches the segment after "results", while the
                // desktop one searches "results". Links shared from a phone are mostly opened on one.
                yield link != null ? link : "https://open.spotify.com/search/results/" + query;
            }
            case TIDAL -> "https://tidal.com/search?q=" + query;
            case DEEZER -> {
                String link = DeezerLinks.findSong(song.title(), song.artist());
                yield link != null ? link : "https://www.deezer.com/search/" + query;
            }
            case APPLE_MUSIC -> {
                String country = Requester.getAppLocale().getCountry().toLowerCase(Locale.ROOT);
                if (country.isEmpty()) country = "us";
                String link = AppleMusicLinks.findSong(song.title(), song.artist(), country);
                yield link != null ? link : "https://music.apple.com/" + country + "/search?term=" + query;
            }
        };
    }

    @Nullable
    private static Song readSong(String videoId) throws Exception {
        JSONObject details = WebRequests.requestWebRemix(PLAYER_URL, new JSONObject().put("videoId", videoId))
                .getJSONObject("videoDetails");
        String type = details.optString("musicVideoType");
        if (!type.equals(AUDIO_TYPE) && !type.equals(VIDEO_TYPE)) return null;

        String title = VIDEO_TITLE_EXTRA.matcher(details.getString("title")).replaceAll("").trim();
        return new Song(title, details.getString("author"));
    }
}
