/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5484
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;


import static app.morphe.extension.shared.patches.ForceOriginalAudioPatch.ORIGINAL_AUDIO_TRACK_ID_SUFFIX;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.AudioTrack;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.CaptionTrack;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerResponse;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.VideoDetails;
import app.morphe.extension.shared.patches.AudioTrackTags;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;

/**
 * The DASH streams of a video, as the download clients answer with them.
 * Each stream is a single file with an index, so any part of it can be fetched with a range request.
 */
final class CastStreams {

    static final class Stream {
        final int itag;
        final String url;
        /**
         * Such as video/mp4 or audio/webm.
         */
        final String mimeType;
        final String codecs;
        final int width;
        final int height;
        /**
         * Quality of the video, such as 1080 for 1080p. The short side of the video, so a portrait video
         * of 1080 by 1920 is 1080p, as YouTube names it.
         */
        final int quality;
        /**
         * 10-bit HDR video, which looks washed out on SDR screens and which not every device decodes.
         */
        final boolean hdr;
        final int fps;
        final int bitrate;
        final long contentLength;
        final long initEnd;
        final long indexStart;
        final long indexEnd;
        final int audioSampleRate;

        Stream(Format format) {
            itag = format.getItag();
            url = format.getUrl();
            String mime = format.getMimeType();
            final int separator = mime.indexOf(';');
            mimeType = (separator < 0 ? mime : mime.substring(0, separator)).trim();
            Matcher matcher = CODECS_PATTERN.matcher(mime);
            codecs = matcher.find() ? matcher.group(1) : "";
            width = format.getWidth();
            height = format.getHeight();
            quality = quality(format.getQualityLabel(), width, height);
            hdr = BaseInAppDownloadsPatch.isHdrCodec(codecs);
            fps = format.getFps();
            bitrate = format.getBitrate();
            contentLength = format.getContentLength();
            initEnd = format.getInitRange().getEnd();
            indexStart = format.getIndexRange().getStart();
            indexEnd = format.getIndexRange().getEnd();
            audioSampleRate = (int) format.getAudioSampleRate();
        }

        boolean isVideo() {
            return mimeType.startsWith("video/");
        }

        /**
         * @param qualityLabel Such as "1080p60" or "2160p HDR". Wide videos are named by their width,
         *                     such as 2160p for 3840 by 1608.
         */
        private static int quality(String qualityLabel, int width, int height) {
            Matcher matcher = QUALITY_LABEL_PATTERN.matcher(qualityLabel);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
            return width > 0 && height > 0 ? Math.min(width, height) : height;
        }

        boolean isMp4() {
            return mimeType.endsWith("/mp4");
        }

        boolean isH264() {
            return codecs.startsWith("avc1");
        }

        boolean isAac() {
            return codecs.startsWith("mp4a");
        }

        @Override
        public String toString() {
            return itag + " " + mimeType + " " + codecs + (isVideo() ? " " + quality + "p" + fps : "") + " " + bitrate;
        }
    }

    /**
     * The video has no streams that can be cast, such as a live stream.
     */
    static final class NoStreamsException extends Exception {
        NoStreamsException(String message) {
            super(message);
        }
    }

    private static final Pattern CODECS_PATTERN = Pattern.compile("codecs=\"([^\"]+)\"");
    private static final Pattern QUALITY_LABEL_PATTERN = Pattern.compile("^(\\d+)p");
    /**
     * Highest H.264 stream YouTube offers, and what every Cast device decodes.
     */
    static final int MAX_H264_HEIGHT = 1080;
    private static final int TITLE_TIMEOUT_MILLISECONDS = 1_000;

    final String videoId;
    final String title;
    final double durationSeconds;
    final String userAgent;
    /**
     * Streams with a url and index, video highest quality first, then audio highest bitrate first.
     */
    final List<Stream> streams;
    /**
     * Captions of the video, in the order of the app.
     */
    final List<Captions> captions;

    /**
     * A caption track.
     *
     * @param vssId Such as ".en", or "a.en" for captions made by speech recognition.
     */
    record Captions(String vssId, String languageCode, String url) {
    }

    CastStreams(String videoId, String title, double durationSeconds, String userAgent, List<Stream> streams,
                List<Captions> captions) {
        this.videoId = videoId;
        this.title = title;
        this.durationSeconds = durationSeconds;
        this.userAgent = userAgent;
        this.streams = streams;
        this.captions = captions;
    }

    /**
     * Fetches the streams like the in-app downloads do. Blocks the calling thread.
     */
    static CastStreams fetch(String videoId) throws IOException, NoStreamsException {
        StreamingDataRequest.StreamData data = BaseInAppDownloadsPatch.fetchDownloadStreams(videoId);
        if (data == null) {
            throw new NoStreamsException("No client answered with streams");
        }

        PlayerResponse response = PlayerResponse.parseFrom(data.streamingData());
        List<Format> formats = response.getStreamingData().getAdaptiveFormatsList();
        String audioTrackId = audioTrackId(formats);
        List<Stream> streams = new ArrayList<>();
        Set<Integer> itags = new HashSet<>();
        double duration = response.getVideoDetails().getLengthSeconds();
        for (Format format : formats) {
            // Live streams have no urls or indexes, only manifests.
            if (format.getUrl().isEmpty() || !format.hasIndexRange() || format.getContentLength() <= 0
                    || AudioTrackTags.isStableVolume(format)
                    || (format.getMimeType().startsWith("audio/") && !format.getAudioTrack().getId().equals(audioTrackId))
                    || !itags.add(format.getItag())) {
                continue;
            }
            if (format.getApproxDurationMs() > 0) {
                duration = Math.max(duration, format.getApproxDurationMs() / 1000.0);
            }
            streams.add(new Stream(format));
        }
        if (streams.stream().noneMatch(Stream::isVideo) || streams.stream().allMatch(Stream::isVideo)) {
            throw new NoStreamsException("No video and audio streams with an index");
        }
        streams.sort(Comparator.comparing((Stream stream) -> !stream.isVideo())
                .thenComparing(Comparator.comparingInt((Stream stream) -> stream.quality).reversed())
                .thenComparing(Comparator.comparingInt((Stream stream) -> stream.bitrate).reversed()));

        String title = title(videoId, response.getVideoDetails(), data.client());
        List<Captions> captions = new ArrayList<>();
        for (CaptionTrack track : response.getCaptions().getPlayerCaptionsTracklistRenderer().getCaptionTracksList()) {
            if (!track.getBaseUrl().isEmpty()) {
                captions.add(new Captions(track.getVssId(), track.getLanguageCode(), track.getBaseUrl()));
            }
        }
        return new CastStreams(videoId, title.isEmpty() ? videoId : title, duration,
                data.client().getUserAgent(), Collections.unmodifiableList(streams),
                Collections.unmodifiableList(captions));
    }

    /**
     * The TV client answers without a title, so another client is asked, which must not delay the cast for long.
     * The app still has the title of the previous video when it casts the next one.
     */
    private static String title(String videoId, VideoDetails details, ClientType streamsClient) {
        if (!details.getTitle().isEmpty()) {
            return details.getTitle();
        }
        Future<String> title = Utils.submitOnBackgroundThread(
                () -> BaseInAppDownloadsPatch.detailsWithTitle(videoId, details, streamsClient).getTitle());
        try {
            return title.get(TITLE_TIMEOUT_MILLISECONDS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ex) {
            Logger.printInfo(() -> "No title for: " + videoId, ex);
        }
        return "";
    }

    /**
     * @param vssId Captions the app shows, or empty for none.
     * @return Index of the captions in {@link #captions}, or -1 for none. Captions of the same language are used
     * if the exact captions are not there.
     */
    int captionsIndex(String vssId) {
        if (vssId.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < captions.size(); i++) {
            if (captions.get(i).vssId().equals(vssId)) {
                return i;
            }
        }
        // Such as "a.en" for "en".
        String language = vssId.substring(vssId.indexOf('.') + 1);
        for (int i = 0; i < captions.size(); i++) {
            if (captions.get(i).languageCode().equals(language)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The audio track to cast, of videos with more than one. Every stream of a track has the same id, and
     * streams of other tracks can have the same itag.
     *
     * @return The original audio if original audio is forced, else the default audio of the app, else the original
     * audio. Empty if the video has one audio track.
     */
    private static String audioTrackId(List<Format> formats) {
        String originalId = "";
        String defaultId = "";
        for (Format format : formats) {
            AudioTrack track = format.getAudioTrack();
            if (track.getId().endsWith(ORIGINAL_AUDIO_TRACK_ID_SUFFIX)) {
                originalId = track.getId();
            }
            if (track.getAudioIsDefault()) {
                defaultId = track.getId();
            }
        }

        String id = SharedYouTubeSettings.FORCE_ORIGINAL_AUDIO.get() || defaultId.isEmpty()
                ? originalId
                : defaultId;
        if (!id.isEmpty()) {
            Logger.printDebug(() -> "Audio track: " + id);
            return id;
        }
        // No track is marked: cast the first track.
        for (Format format : formats) {
            if (format.getMimeType().startsWith("audio/")) {
                return format.getAudioTrack().getId();
            }
        }
        return "";
    }

    /**
     * Highest H.264 video in MP4 up to the height, for receivers that only play a single file.
     */
    @Nullable
    Stream progressiveVideo(int maxHeight) {
        final int limit = Math.min(maxHeight, MAX_H264_HEIGHT);
        for (Stream stream : streams) {
            if (stream.isVideo() && stream.isMp4() && stream.isH264() && stream.quality <= limit) {
                return stream;
            }
        }
        return null;
    }

    @Nullable
    Stream progressiveAudio() {
        for (Stream stream : streams) {
            if (!stream.isVideo() && stream.isMp4() && stream.isAac()) {
                return stream;
            }
        }
        return null;
    }

    /**
     * MPEG-DASH manifest with the selected video qualities and all audio streams. The receiver switches
     * between qualities by bandwidth. Stream urls are relative to the manifest.
     */
    String dashManifest(int maxHeight, CastCodecs codecs, int minHeight) {
        List<Stream> videos = dashVideos(maxHeight, codecs, minHeight);
        Logger.printDebug(() -> "Cast DASH video streams: " + videos);
        return dashManifest(videos);
    }

    /**
     * MPEG-DASH manifest with only the audio streams, for devices without a screen.
     */
    String audioManifest() {
        return dashManifest(Collections.emptyList());
    }

    private String dashManifest(List<Stream> videos) {
        StringBuilder mpd = new StringBuilder()
                .append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\"")
                .append(" type=\"static\" minBufferTime=\"PT2S\" mediaPresentationDuration=\"")
                .append(String.format(Locale.US, "PT%.3fS", durationSeconds)).append("\">\n<Period>\n");
        int adaptationSet = 0;
        // One adaptation set per media type, container and codec family, as players do not switch between them.
        for (String type : new String[]{"video", "audio"}) {
            List<Stream> candidates = type.equals("video") ? videos : streams;
            List<String> groups = new ArrayList<>();
            for (Stream stream : candidates) {
                if (stream.mimeType.startsWith(type)) {
                    String group = group(stream);
                    if (!groups.contains(group)) {
                        groups.add(group);
                    }
                }
            }
            for (String group : groups) {
                String mimeType = group.substring(0, group.indexOf(' '));
                mpd.append("<AdaptationSet id=\"").append(adaptationSet++).append("\" contentType=\"").append(type)
                        .append("\" mimeType=\"").append(mimeType).append("\" subsegmentAlignment=\"true\">\n");
                for (Stream stream : candidates) {
                    if (!group.equals(group(stream))) {
                        continue;
                    }
                    mpd.append(" <Representation id=\"").append(stream.itag).append("\" codecs=\"").append(stream.codecs)
                            .append("\" bandwidth=\"").append(stream.bitrate).append('"');
                    if (stream.isVideo()) {
                        mpd.append(" width=\"").append(stream.width).append("\" height=\"").append(stream.height).append('"');
                        if (stream.fps > 0) {
                            mpd.append(" frameRate=\"").append(stream.fps).append('"');
                        }
                    } else if (stream.audioSampleRate > 0) {
                        mpd.append(" audioSamplingRate=\"").append(stream.audioSampleRate).append('"');
                    }
                    mpd.append(">\n  <BaseURL>").append(CastStreamServer.streamPath(stream.itag)).append("</BaseURL>\n")
                            .append("  <SegmentBase indexRange=\"").append(stream.indexStart).append('-').append(stream.indexEnd)
                            .append("\"><Initialization range=\"0-").append(stream.initEnd).append("\"/></SegmentBase>\n")
                            .append(" </Representation>\n");
                }
                mpd.append("</AdaptationSet>\n");
            }
        }
        return mpd.append("</Period>\n</MPD>\n").toString();
    }

    /**
     * Use the container and codec family with the highest allowed quality. On a tie prefer H.264,
     * then VP9, then AV1. With both H.264 and VP9, LG webOS stays at the lowest H.264 quality.
     */
    private List<Stream> dashVideos(int maxHeight, CastCodecs codecs, int minHeight) {
        List<Stream> videos = new ArrayList<>();
        @Nullable Stream best = null;
        for (Stream stream : streams) {
            if (!stream.isVideo() || stream.quality > maxHeight || stream.hdr || !codecs.allows(stream.codecs)) {
                continue;
            }
            videos.add(stream);
            if (best == null || stream.quality > best.quality
                    || (stream.quality == best.quality && codecRank(stream.codecs) < codecRank(best.codecs))) {
                best = stream;
            }
        }
        if (best != null) {
            // Keep the best stream under the cap even if none reach the requested minimum.
            final int minimum = Math.min(minHeight, best.quality);
            String videoGroup = group(best);
            videos.removeIf(stream -> stream.quality < minimum || !group(stream).equals(videoGroup));
        }
        return videos;
    }

    private static int codecRank(String codecs) {
        if (codecs.startsWith("avc1")) {
            return 0;
        }
        if (codecs.startsWith("vp9") || codecs.startsWith("vp09")) {
            return 1;
        }
        return 2;
    }

    private static String group(Stream stream) {
        return stream.mimeType + " " + codecFamily(stream.codecs);
    }

    private static String codecFamily(String codecs) {
        final int dot = codecs.indexOf('.');
        return dot < 0 ? codecs : codecs.substring(0, dot);
    }
}
