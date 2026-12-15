/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.libass.AssSession;

/** Anonymous discovery through the same public-facing Cloud functions as the NekoCap client. */
public final class NekoCap {
    private static final String ENDPOINT = "https://meow.nekocap.com/parse/functions/";
    private static final int TIMEOUT_MS = 5000;
    private static final int MAX_TRACKS = 64;
    private static final int MAX_VIDEOS = 16;
    private static final long CACHE_NS = TimeUnit.MINUTES.toNanos(10);
    private static final Map<String, Discovery> cache = Utils.createSizeRestrictedMap(MAX_VIDEOS, true);
    @Nullable
    private static NekoCapPlayback.Session observed;
    @Nullable private static FutureTask<Void> discovery;
    @Nullable private static FutureTask<Void> load;
    private static boolean discoveryFailed;

    record Track(String id, String language, String author, boolean verified, int likes) {}
    enum Availability { INACTIVE, CHECKING, FOUND, EMPTY, UNSUPPORTED, FAILED }
    record Discovery(long time, List<Track> tracks, boolean unsupported) {
        Availability availability() {
            if (!tracks.isEmpty()) return Availability.FOUND;
            return unsupported ? Availability.UNSUPPORTED : Availability.EMPTY;
        }
    }

    record Choice(@Nullable NekoCapPlayback.Session session, @Nullable Track track, Availability availability, List<Track> tracks) {
        boolean canOpen() { return track != null || availability == Availability.FOUND || availability == Availability.FAILED; }

        boolean visible() { return canOpen() || availability == Availability.CHECKING; }

        String label() {
            if (track != null) return "morphe_community_captions_active";
            return switch (availability) {
                case CHECKING -> "morphe_community_captions_checking";
                case EMPTY -> "morphe_community_captions_confirmed_empty";
                case UNSUPPORTED -> "morphe_community_captions_unsupported";
                case FAILED -> "morphe_community_captions_retry";
                default -> "morphe_community_captions_provider";
            };
        }
    }

    /** Native actions and attached rows consume the same foreground discovery result. */
    static synchronized Choice choice() {
        var session = NekoCapPlayback.session();
        var track = NekoCapPlayback.currentTrack(session);
        if (session == null || !session.equals(observed)) return new Choice(session, track, Availability.INACTIVE, List.of());
        var found = cache.get(session.video());
        Availability state = discovery != null ? Availability.CHECKING : discoveryFailed ? Availability.FAILED
                : found == null ? Availability.INACTIVE : found.availability();
        return new Choice(session, track, state, found == null ? List.of() : found.tracks);
    }

    @Nullable private static volatile Runnable entryChanged;
    static void observeEntry(Runnable observer) { entryChanged = observer; }

    static void changed() {
        Runnable observer = entryChanged;
        if (observer != null) observer.run();
    }

    enum Rejection {
        SESSION, SERVICE_STATUS, TRACK_ID, VIDEO_ID, SOURCE, PRIVACY, RAW_FORMAT, CONTENT, EMPTY, CUE
    }

    static final class LoadRejected extends IOException {
        final Rejection reason;

        LoadRejected(Rejection reason) {
            this.reason = reason;
        }
    }

    static void trace(String stage) {
        Logger.printDebug(() -> "NekoCap load: " + stage);
    }

    private NekoCap() {}

    public static synchronized void observe(String id) {
        var current = NekoCapPlayback.session();
        if (current != null && !current.video().equals(id)) return;
        if (!Objects.equals(observed, current)) {
            var previous = observed;
            observed = current;
            if (discovery != null) discovery.cancel(true);
            discovery = null;
            if (load != null) load.cancel(true);
            load = null;
            NekoCapPlayback.retire(previous);
            discoveryFailed = false;
            changed();
        }
        if (observed == null || discovery != null || discoveryFailed) return;
        var cached = cache.get(id);
        if (cached == null || System.nanoTime() - cached.time >= CACHE_NS) discover(id);
    }

    /** Retry only a viewer-requested failure for the same installed playback. */
    static synchronized boolean retry(NekoCapPlayback.Session session) {
        if (!discoveryFailed || !session.equals(observed) || !NekoCapPlayback.owns(session)) return false;
        discover(session.video());
        return true;
    }

    private static void discover(String requested) {
        var owner = observed;
        discoveryFailed = false;
        cache.remove(requested);
        discovery = new FutureTask<>(() -> {
            synchronized (NekoCap.class) {
                if (owner != observed) return null;
                if (!NekoCapPlayback.owns(owner)) {
                    discovery = null;
                    return null;
                }
            }
            Discovery found = null;
            try {
                found = readTracks(call("findCaptions", new JSONObject().put("videoId", requested)
                        .put("videoSource", 0)).getJSONArray("result"), AssSession.isAvailable());
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not find community captions: " + ex.getClass().getSimpleName());
            }
            synchronized (NekoCap.class) {
                if (observed != owner) return null;
                discovery = null;
                if (Thread.currentThread().isInterrupted() || !NekoCapPlayback.owns(owner)) return null;
                discoveryFailed = found == null;
                if (found != null) cache.put(requested, found);
            }
            changed();
            return null;
        });
        changed();
        Utils.runOnBackgroundThread(discovery);
    }

    static synchronized void startLoad(FutureTask<Void> task, NekoCapPlayback.Session session) {
        if (!session.equals(observed) || !NekoCapPlayback.owns(session)) {
            task.cancel(false);
            return;
        }
        if (load != null) load.cancel(true);
        load = task;
        Utils.runOnBackgroundThread(task);
    }

    static synchronized boolean finishLoad(@Nullable FutureTask<Void> task, NekoCapPlayback.Session session) {
        if (task == null || task != load) return false;
        load = null;
        return !task.isCancelled() && session.equals(observed) && NekoCapPlayback.owns(session);
    }

    static synchronized void disable(NekoCapPlayback.Session session) {
        if (load != null && session.equals(observed)) {
            load.cancel(true);
            load = null;
        }
        NekoCapPlayback.retire(session);
    }

    static synchronized void clearLoad(FutureTask<Void> task) {
        if (load == task) load = null;
    }

    /**
     * @param advancedSupported If ASS/SSA can be rendered. Tracks marked advanced use a raw subtitle file.
     */
    static Discovery readTracks(JSONArray result, boolean advancedSupported) {
        boolean unsupported = false;
        var tracks = new LinkedHashMap<String, Track>();
        for (int i = 0; i < result.length() && tracks.size() < MAX_TRACKS; i++) {
            var row = result.optJSONObject(i);
            if (row == null || !isPublic(row)) continue;
            String id = row.optString("id");
            String language = row.optString("languageCode");
            String author = row.optString("captionerName");
            if (!id.matches("[A-Za-z0-9]{1,64}") || !language.matches("[A-Za-z0-9_-]{1,35}")
                    || author.length() > 128) continue;
            if (!advancedSupported && row.optBoolean("advanced")) {
                unsupported = true;
                continue;
            }
            tracks.putIfAbsent(id, new Track(id, language, author, row.optBoolean("verified"),
                    Math.max(0, row.optInt("likes"))));
        }
        return new Discovery(System.nanoTime(), List.copyOf(tracks.values()), unsupported);
    }

    record Loaded(@Nullable TimedCaptionCues plain, @Nullable NekoCapAssData ass) {}

    static Loaded load(NekoCapPlayback.Session session, Track track) throws IOException, JSONException {
        checkSession(session, track);
        String videoId = session.video();
        JSONObject result = call("loadCaption", new JSONObject().put("captionId", track.id)).getJSONObject("result");
        String rawUrl = result.optString("rawCaptionUrl");
        if (rawUrl.isEmpty()) return new Loaded(readCaption(result, videoId, track.id), null);
        validateCaption(result, videoId, track.id);
        URI uri;
        try {
            uri = URI.create(rawUrl);
        } catch (IllegalArgumentException ex) {
            throw new LoadRejected(Rejection.RAW_FORMAT);
        }
        String type = new JSONObject(result.getString("rawCaption")).optString("type");
        if (!("ass".equals(type) || "ssa".equals(type)) || !NekoCapAssData.allowedUrl(uri)) {
            throw new LoadRejected(Rejection.RAW_FORMAT);
        }
        // The raw file download is a second request, so the track can be stale by now.
        if (Thread.currentThread().isInterrupted()) throw new LoadRejected(Rejection.SESSION);
        checkSession(session, track);
        return new Loaded(null, download(uri));
    }

    private static void checkSession(NekoCapPlayback.Session session, Track track) throws LoadRejected {
        var choice = choice();
        if (!session.equals(choice.session) || !choice.tracks.contains(track)) {
            throw new LoadRejected(Rejection.SESSION);
        }
    }

    private static JSONObject validateCaption(JSONObject result, String videoId, String captionId)
            throws JSONException, LoadRejected {
        if (!"success".equals(result.optString("status"))) throw new LoadRejected(Rejection.SERVICE_STATUS);
        var caption = result.getJSONObject("caption");
        // Revalidate the anonymous discovery result before trusting the load response.
        if (!captionId.equals(caption.optString("objectId"))) throw new LoadRejected(Rejection.TRACK_ID);
        if (!videoId.equals(caption.optString("videoId"))) throw new LoadRejected(Rejection.VIDEO_ID);
        if (!"0".equals(caption.optString("videoSource"))) throw new LoadRejected(Rejection.SOURCE);
        if (!isPublic(caption)) throw new LoadRejected(Rejection.PRIVACY);
        return caption;
    }

    static TimedCaptionCues readCaption(JSONObject result, String videoId, String captionId)
            throws JSONException, LoadRejected {
        var caption = validateCaption(result, videoId, captionId);
        if (!result.optString("rawCaptionUrl").isEmpty()) throw new LoadRejected(Rejection.RAW_FORMAT);
        if (!(caption.opt("content") instanceof String content)) throw new LoadRejected(Rejection.CONTENT);
        var container = new JSONObject(content);
        var tracks = container.getJSONArray("tracks");
        var cues = new ArrayList<CaptionInterval.Text>();
        if (tracks.length() > 8) throw new LoadRejected(Rejection.CONTENT);
        for (int i = 0; i < tracks.length(); i++) {
            var entries = tracks.getJSONObject(i).getJSONArray("cues");
            for (int j = 0; j < entries.length(); j++) {
                if (cues.size() >= TimedCaptionCues.MAX_CUES) throw new LoadRejected(Rejection.CUE);
                var cue = entries.getJSONObject(j);
                if (!(cue.opt("start") instanceof Number startTime)
                        || !(cue.opt("end") instanceof Number endTime)
                        || !(cue.opt("text") instanceof String text)) throw new LoadRejected(Rejection.CUE);
                double start = startTime.doubleValue();
                double end = endTime.doubleValue();
                if (start != (long) start || end != (long) end) throw new LoadRejected(Rejection.CUE);
                cues.add(new CaptionInterval.Text((long) start, (long) end, text));
            }
        }
        if (cues.isEmpty()) throw new LoadRejected(Rejection.EMPTY);
        var file = TimedCaptionCues.fromCues(cues);
        if (file == null) throw new LoadRejected(Rejection.CUE);
        return file;
    }

    private static boolean isPublic(JSONObject caption) {
        // Older anonymous responses omit these fields. Explicit rejection wins at either stage.
        if (caption.has("privacy") && !"0".equals(caption.optString("privacy"))) return false;
        String rejected = caption.optString("rejected");
        return !caption.has("rejected") || "false".equalsIgnoreCase(rejected) || "0".equals(rejected);
    }

    private static NekoCapAssData download(URI uri) throws IOException {
        var connection = (HttpURLConnection) uri.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Cookie", "");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setUseCaches(false);
            long start = System.nanoTime();
            int status = connection.getResponseCode();
            if (status != 200 || connection.getHeaderField("Content-Range") != null)
                throw new IOException("Incomplete NekoCap download");
            String encoding = connection.getContentEncoding();
            if (encoding != null && !"identity".equalsIgnoreCase(encoding)) throw new IOException("Encoded ASS body");
            return NekoCapAssData.decode(readBody(connection, start), connection.getContentLengthLong());
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readBody(HttpURLConnection connection, long start) throws IOException {
        if (connection.getContentLengthLong() > TimedCaptionCues.MAX_BYTES) {
            throw new IOException("NekoCap response limit reached");
        }
        try (var input = connection.getInputStream()) {
            var bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int size;
            while ((size = input.read(buffer)) != -1) {
                if (size == 0 || bytes.size() + size > TimedCaptionCues.MAX_BYTES
                        || Thread.currentThread().isInterrupted()
                        || System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)) {
                    throw new IOException("NekoCap response limit reached");
                }
                bytes.write(buffer, 0, size);
            }
            return bytes.toByteArray();
        }
    }

    private static JSONObject call(String function, JSONObject params) throws IOException, JSONException {
        var connection = (HttpURLConnection) new URL(ENDPOINT + function).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("X-Parse-Application-Id", "nekocap042");
            connection.setRequestProperty("Cookie", "");
            connection.setUseCaches(false);
            connection.setDoOutput(true);
            byte[] payload = params.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            long start = System.nanoTime();
            try (var output = connection.getOutputStream()) {
                output.write(payload);
            }
            int status = connection.getResponseCode();
            if ("loadCaption".equals(function)) trace("http=" + status);
            if (status != 200) throw new IOException("NekoCap request failed");
            return new JSONObject(new String(readBody(connection, start), StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
    }
}
