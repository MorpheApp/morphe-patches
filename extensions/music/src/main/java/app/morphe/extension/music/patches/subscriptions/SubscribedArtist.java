/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import androidx.annotation.GuardedBy;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import app.morphe.extension.music.patches.subscriptions.FeedItem.Release;
import app.morphe.extension.music.patches.subscriptions.FeedItem.Video;
import app.morphe.extension.music.patches.subscriptions.FeedRequests.ArtistPage;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * An artist or channel the user subscribed to, with what it published last.
 */
final class SubscribedArtist {

    private static final long VIDEOS_LIFETIME_MILLISECONDS = 5 * 60 * 1000L;
    private static final long RELEASES_LIFETIME_MILLISECONDS = 3 * 60 * 60 * 1000L;
    /**
     * If the server left out the releases each time.
     */
    private static final long INCOMPLETE_RELEASES_LIFETIME_MILLISECONDS = 30 * 60 * 1000L;

    /**
     * Older releases are left out, as the time of each release needs a request.
     */
    private static final int MAX_RELEASE_AGE_YEARS = 1;
    private static final int MAX_RELEASES = 30;

    /**
     * Id of the artist page.
     */
    final String id;

    @GuardedBy("this")
    private String name = "";
    /**
     * Channel with the videos of the artist, empty if not known yet.
     */
    @GuardedBy("this")
    private String channelId = "";
    @GuardedBy("this")
    private List<Video> videos = Collections.emptyList();
    /**
     * The newest albums and the newest singles first.
     */
    @GuardedBy("this")
    private List<Release> releases = Collections.emptyList();
    @GuardedBy("this")
    private long videosExpireTime;
    @GuardedBy("this")
    private long releasesExpireTime;

    SubscribedArtist(String id) {
        this.id = id;
    }

    synchronized String getName() {
        return name;
    }

    /**
     * @return Everything the artist published, of which the time is known.
     */
    synchronized List<FeedItem> getItems() {
        List<FeedItem> items = new ArrayList<>(videos);
        for (Release release : releases) {
            if (release.time() != 0) items.add(release);
        }
        return items;
    }

    /**
     * Fetches the releases and the videos if they are out of date. If a request fails the last result is kept,
     * and the next update tries it again.
     *
     * @param lastAttempt If the releases are not requested again now if the server leaves them out.
     * @return True if the server left out the releases, and sends them if this is called again.
     */
    boolean update(int currentYear, boolean lastAttempt) {
        final long now = System.currentTimeMillis();
        boolean incomplete = false;
        // First, as the page has the channel of the videos.
        if (isExpired(getReleasesExpireTime(), RELEASES_LIFETIME_MILLISECONDS, now)) {
            try {
                ArtistPage page = FeedRequests.fetchArtistPage(id);
                incomplete = !page.complete() && !lastAttempt;
                setArtistPage(page, currentYear, incomplete ? now : now + (page.complete()
                        ? RELEASES_LIFETIME_MILLISECONDS
                        : INCOMPLETE_RELEASES_LIFETIME_MILLISECONDS));
            } catch (Exception ex) {
                logFailure(ex);
            }
        }
        String channel = getChannelId();
        if (!channel.isEmpty() && isExpired(getVideosExpireTime(), VIDEOS_LIFETIME_MILLISECONDS, now)) {
            try {
                setVideos(FeedRequests.fetchVideos(channel), now + VIDEOS_LIFETIME_MILLISECONDS);
            } catch (Exception ex) {
                logFailure(ex);
            }
        }
        return incomplete;
    }

    /**
     * Each release needs a request, which is why only releases that can be in the feed are requested.
     *
     * @param oldestTime Time of the oldest item in the feed.
     * @param count      Number of the albums, and of the other releases.
     * @param requested  Ids of all releases requested by this update, also if their time was not found.
     * @return The newest releases without a time, up to the first one that is older than the feed.
     */
    synchronized List<Release> getReleasesWithoutTime(long oldestTime, int count, Set<String> requested) {
        List<Release> newestReleases = new ArrayList<>();
        for (boolean albums : new boolean[]{true, false}) {
            int remaining = count;
            for (Release release : releases) {
                if ((release.type() == Release.Type.ALBUM) != albums) continue;
                if (release.time() != 0) {
                    if (release.time() < oldestTime) break;
                } else if (requested.add(release.id())) {
                    newestReleases.add(release);
                    if (--remaining == 0) break;
                }
            }
        }
        return newestReleases;
    }

    void updateReleaseTime(Release release) {
        try {
            setReleaseTime(release, FeedRequests.fetchReleaseTime(release));
        } catch (Exception ex) {
            logFailure(ex);
        }
    }

    private void logFailure(Exception ex) {
        RequestErrors.log("Subscribed artist " + id, ex);
    }

    private static boolean isExpired(long expireTime, long lifetime, long now) {
        // Also expired if the clock was set back.
        return now >= expireTime || expireTime - now > lifetime;
    }

    private synchronized long getReleasesExpireTime() {
        return releasesExpireTime;
    }

    private synchronized long getVideosExpireTime() {
        return videosExpireTime;
    }

    private synchronized String getChannelId() {
        return channelId;
    }

    /**
     * @param page Its releases are added to the known ones, as the server can leave out releases.
     */
    synchronized void setArtistPage(ArtistPage page, int currentYear, long expireTime) {
        if (!page.name().isEmpty()) name = page.name();
        channelId = page.channelId();
        releasesExpireTime = expireTime;

        Map<String, Release> known = new LinkedHashMap<>();
        for (Release release : releases) known.put(release.id(), release);
        List<Release> newReleases = new ArrayList<>();
        for (Release release : page.releases()) {
            if (release.year() != 0 && release.year() < currentYear - MAX_RELEASE_AGE_YEARS) continue;
            Release knownRelease = known.remove(release.id());
            newReleases.add(knownRelease == null ? release : release.withTime(knownRelease.time()));
        }
        // The other ones are older, as the page has the newest releases.
        newReleases.addAll(known.values());
        releases = newReleases.size() > MAX_RELEASES
                ? new ArrayList<>(newReleases.subList(0, MAX_RELEASES))
                : newReleases;
    }

    synchronized void setVideos(List<Video> newVideos, long expireTime) {
        videos = newVideos;
        videosExpireTime = expireTime;
    }

    synchronized void setReleaseTime(Release release, long time) {
        releases = releases.stream()
                .map(known -> known.id().equals(release.id()) ? known.withTime(time) : known)
                .collect(Collectors.toList());
    }

    synchronized JSONObject toJson() throws JSONException {
        JSONArray videosJson = new JSONArray();
        for (Video video : videos) {
            videosJson.put(new JSONObject()
                    .put("id", video.id())
                    .put("title", video.title())
                    .put("time", video.time()));
        }
        JSONArray releasesJson = new JSONArray();
        for (Release release : releases) {
            releasesJson.put(new JSONObject()
                    .put("id", release.id())
                    .put("browseId", release.browseId())
                    .put("title", release.title())
                    .put("type", release.type().name())
                    .put("year", release.year())
                    .put("thumbnailUrl", release.thumbnailUrl())
                    .put("time", release.time()));
        }
        return new JSONObject()
                .put("id", id)
                .put("name", name)
                .put("channelId", channelId)
                .put("videos", videosJson)
                .put("videosExpireTime", videosExpireTime)
                .put("releases", releasesJson)
                .put("releasesExpireTime", releasesExpireTime);
    }

    static SubscribedArtist fromJson(JSONObject json) throws JSONException {
        SubscribedArtist artist = new SubscribedArtist(json.getString("id"));
        List<Video> videos = new ArrayList<>();
        for (JSONObject video : JsonUtils.objects(json.getJSONArray("videos"))) {
            videos.add(new Video(video.getString("id"), video.getString("title"), video.getLong("time")));
        }
        List<Release> releases = new ArrayList<>();
        for (JSONObject release : JsonUtils.objects(json.getJSONArray("releases"))) {
            releases.add(new Release(release.getString("id"), release.getString("browseId"),
                    release.getString("title"), Release.Type.valueOf(release.getString("type")),
                    release.getInt("year"), release.getString("thumbnailUrl"), release.getLong("time")));
        }
        synchronized (artist) {
            artist.name = json.getString("name");
            artist.channelId = json.getString("channelId");
            artist.videos = videos;
            artist.videosExpireTime = json.getLong("videosExpireTime");
            artist.releases = releases;
            artist.releasesExpireTime = json.getLong("releasesExpireTime");
        }
        return artist;
    }
}
