/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerResponse;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;

/** audio stream of a track the player plays, what the analysis needs to know */
final class TrackStream {
    /** retrying soon wouldnt change anything */
    static final class Skipped extends Exception {
        Skipped(String message) {
            super(message);
        }
    }

    private static final long MAX_BYTES = 32L * 1024 * 1024;
    static final long MAX_DURATION_MS = 15 * 60_000;
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    final String videoId;
    final int itag;
    // lmt, the player's media cache keys streams by it
    final long lastModified;
    final long length;
    final long durationMs;
    // only from the bytes the player took in, may not be all
    final boolean fromBytes;

    private TrackStream(String videoId, int itag, long lastModified, long length, long durationMs, boolean fromBytes)
            throws Skipped {
        if (durationMs > MAX_DURATION_MS) throw new Skipped("longer than a song");
        if (length > MAX_BYTES) throw new Skipped("too large");
        this.videoId = videoId;
        this.itag = itag;
        this.lastModified = lastModified;
        this.length = length;
        this.durationMs = durationMs;
        this.fromBytes = fromBytes;
    }

    static TrackStream fromAppRequest(String videoId, int itag, long lastModified) throws Exception {
        requireId(videoId);
        StreamingDataRequest request = StreamingDataRequest.getRequestForVideoId(videoId);
        if (request == null) throw new IllegalStateException("The app made no player request yet");
        StreamingDataRequest.StreamData stream = request.getStream();
        if (stream == null) throw new IllegalStateException("No streams resolved");
        PlayerResponse response = PlayerResponse.parseFrom(stream.streamingData());
        Format format = null;
        if (itag > 0) {
            for (Format f : response.getStreamingData().getAdaptiveFormatsList()) {
                if (f.getItag() == itag && !f.getUrl().isBlank()
                        && (lastModified <= 0 || lastModifiedOf(f.getUrl()) == lastModified)) {
                    format = f;
                    break;
                }
            }
        }
        if (format == null) format = bestAudio(response);
        if (format == null) throw new Skipped("no audio format with a url");
        if (format.getApproxDurationMs() <= 0) throw new Skipped("no duration, a live stream");
        if (format.getContentLength() <= 0) throw new Skipped("unknown length");
        return new TrackStream(videoId, format.getItag(), lastModifiedOf(format.getUrl()), format.getContentLength(),
                format.getApproxDurationMs(), false);
    }

    // throws Skipped when not worth analyzing, like a long mix
    static TrackStream fromPlayerDownload(String videoId, int itag, long lastModified, long length, long durationMs)
            throws Skipped {
        return new TrackStream(videoId, itag, lastModified, length, durationMs, true);
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "itag %d, %.1f MB, %d:%02d", itag, length / 1048576.0,
                durationMs / 60_000, durationMs / 1000 % 60);
    }

    private static void requireId(String videoId) {
        if (!VIDEO_ID.matcher(videoId).matches()) throw new IllegalArgumentException("Bad id " + videoId);
    }

    private static long lastModifiedOf(String url) {
        String value = Uri.parse(url).getQueryParameter("lmt");
        try {
            return value == null ? 0 : Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    @Nullable
    private static Format bestAudio(PlayerResponse response) {
        return response.getStreamingData()
                .getAdaptiveFormatsList()
                .stream()
                .filter(format -> format.getMimeType().startsWith("audio/")
                        && !format.getUrl().isBlank())
                .max(Comparator.comparingInt(Format::getBitrate))
                .orElse(null);
    }
}
