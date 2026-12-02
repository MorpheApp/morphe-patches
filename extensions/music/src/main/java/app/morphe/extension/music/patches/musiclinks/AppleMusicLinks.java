/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5713
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.musiclinks.MusicLinks.Item;
import app.morphe.extension.music.patches.musiclinks.MusicLinks.ItemType;
import app.morphe.extension.shared.requests.Requester;

/**
 * Apple Music links. The title and artist come from the public iTunes lookup endpoint.
 */
final class AppleMusicLinks {

    /**
     * A song, album or artist link, such as music.apple.com/fr/song/bohemian-rhapsody/6781024437.
     * The name in the path is optional. A song shared from an album is the album link with the
     * song ID in the "i" parameter: music.apple.com/fr/album/a-night-at-the-opera/6781024026?i=6781024437
     */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://music\\.apple\\.com/([a-z]{2})/(song|album|artist)/(?:[^/?#]+/)?(\\d+)"
                    + "(?:\\?(?:[^#]*&)?i=(\\d+))?");
    private static final int COUNTRY_GROUP = 1;
    private static final int TYPE_GROUP = 2;
    private static final int ID_GROUP = 3;
    private static final int ALBUM_SONG_ID_GROUP = 4;

    /** The country of the link is required, as the lookup only finds items sold in the given country. */
    private static final String LOOKUP_URL = "https://itunes.apple.com/lookup?id=%s&country=%s";

    private AppleMusicLinks() {
    }

    /**
     * @return Type, title and artist of the link. Null if it is not an Apple Music song, album or artist link.
     */
    @Nullable
    static Item read(String link) throws Exception {
        Matcher item = ITEM_LINK.matcher(link);
        if (!item.lookingAt()) return null;

        String path = item.group(TYPE_GROUP);
        String albumSongId = item.group(ALBUM_SONG_ID_GROUP);
        // Apple Music calls a track a song.
        ItemType type = path.equals("song") || albumSongId != null ? ItemType.TRACK : ItemType.fromPath(path);
        String id = albumSongId == null ? item.group(ID_GROUP) : albumSongId;

        JSONArray results = Requester.parseJSONObjectAndDisconnect(MusicLinks.openConnection(
                String.format(LOOKUP_URL, id, item.group(COUNTRY_GROUP)), MusicLinks.DESKTOP_USER_AGENT)
        ).getJSONArray("results");
        if (results.length() == 0) throw new IOException("Not found: " + link);
        JSONObject result = results.getJSONObject(0);

        String artist = result.getString("artistName");
        return switch (type) {
            case TRACK -> Item.of(type, result.getString("trackName"), artist);
            case ALBUM -> Item.of(type, result.getString("collectionName"), artist);
            case ARTIST -> Item.of(type, artist, null);
        };
    }
}
