/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6218
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.text.format.Formatter;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.AudioTrack;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerResponse;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.ThumbnailEntry;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.VideoDetails;
import app.morphe.extension.shared.patches.OfflineVideoExporter.ExportCanceledException;
import app.morphe.extension.shared.patches.OfflineVideoExporter.ExportNotification;
import app.morphe.extension.shared.patches.OfflineVideoExporter.ExportResult;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Downloads a video to a file in the export folder, as an external downloader app does,
 * with the stream urls of the clients the in-app downloads use. Nothing is saved in the app.
 * <p>
 * A dialog picks the quality, format and audio language, and remembers the last choices.
 * Each stream is downloaded to a temporary file, because the muxer reads the streams in the order
 * of their samples. The streams are then written to the export folder, as an export of a saved video is.
 */
public final class ExportVideoDownloader {

    /**
     * Codecs of the streams that can be downloaded.
     */
    public enum Codec {
        H264("H.264 (MP4)", true),
        VP9("VP9 (WebM)", true),
        AV1("AV1 (MP4)", true),
        AAC("AAC (M4A)", false),
        OPUS("Opus", false);

        final String label;
        final boolean video;

        Codec(String label, boolean video) {
            this.label = label;
            this.video = video;
        }

        /**
         * @return The audio codec that can be muxed into the same file as this video codec.
         */
        Codec audioCodec() {
            return this == VP9 ? OPUS : AAC;
        }

        /**
         * @param codecs The codecs of a stream, such as "avc1.640028" or "opus".
         * @return The codec, or null if it is not one that can be downloaded.
         */
        @Nullable
        static Codec of(String codecs) {
            if (codecs.startsWith("avc1")) return H264;
            if (codecs.startsWith("vp09") || codecs.startsWith("vp9")) return VP9;
            // MediaMuxer can write AV1 to MP4 files starting with Android 14.
            if (codecs.startsWith("av01")) return Build.VERSION.SDK_INT >= AV1_MUXER_MIN_SDK ? AV1 : null;
            if (codecs.startsWith("mp4a")) return AAC;
            if (codecs.startsWith("opus")) return OPUS;
            return null;
        }
    }

    private static final int AV1_MUXER_MIN_SDK = 34;

    /**
     * The order video codecs are picked in, if the codec picked last is not available.
     * H.264 plays on every device.
     */
    private static final List<Codec> VIDEO_CODEC_ORDER = List.of(Codec.H264, Codec.VP9, Codec.AV1);
    private static final List<Codec> AUDIO_CODEC_ORDER = List.of(Codec.AAC, Codec.OPUS);

    /**
     * Saved quality of the dialog choice of audio only.
     */
    private static final int AUDIO_ONLY_QUALITY = 0;

    private static final Pattern CODECS_PATTERN = Pattern.compile("codecs=\"([^\"]+)\"");
    private static final Pattern QUALITY_LABEL_PATTERN = Pattern.compile("^(\\d+)p");
    /**
     * Url parameter with the tags of a stream, such as "drc=1" for audio with dynamic range compression.
     */
    private static final String XTAGS_PARAMETER = "xtags";
    private static final String DRC_TAG = "drc=1";
    /**
     * The id of the audio track of the original language ends with this, such as "en.4".
     */
    private static final String ORIGINAL_AUDIO_TRACK_SUFFIX = ".4";

    private static final String TEMP_FOLDER = "morphe_downloads";
    private static final String TEMP_FILE_SUFFIX = ".tmp";
    /**
     * Size of each range request. The server can send larger ranges slowly.
     */
    private static final long CHUNK_BYTES = 8L * 1024 * 1024;
    /**
     * Times a range request is tried before the download fails.
     */
    private static final int CHUNK_ATTEMPTS = 3;
    private static final int HTTP_TIMEOUT_MILLISECONDS = 20_000;
    private static final int BUFFER_SIZE = 64 * 1024;
    /**
     * Largest thumbnail downloaded as the cover of an audio file.
     */
    private static final int MAX_THUMBNAIL_BYTES = 5 * 1024 * 1024;
    /**
     * The channels of the songs of YouTube Music are named such as "Artist - Topic".
     */
    private static final String TOPIC_CHANNEL_SUFFIX = " - Topic";

    /**
     * Videos being downloaded. A video is not downloaded twice at the same time.
     */
    private static final Set<String> downloading = Collections.synchronizedSet(new HashSet<>());

    private ExportVideoDownloader() {
    }

    /**
     * Fetches the streams of the video and shows the dialog that picks what to download.
     * Must be called from the main thread.
     */
    public static void download(String videoId) {
        try {
            if (downloading.contains(videoId)) {
                Utils.showToastShort(str("morphe_export_video_download_in_progress"));
                return;
            }

            Utils.runOnBackgroundThread(() -> {
                Video video = null;
                try {
                    video = Video.fetch(videoId);
                } catch (NoStreamsException ex) {
                    Logger.printInfo(() -> "No streams to download: " + videoId, ex);
                } catch (Exception ex) {
                    Logger.printException(() -> "download fetch failure: " + videoId, ex);
                }

                final Video fetched = video;
                Utils.runOnMainThread(() -> {
                    Activity activity = Utils.getActivity();
                    if (fetched == null || activity == null) {
                        Utils.showToastLong(str("morphe_export_video_download_load_failed"));
                        return;
                    }
                    new PickerDialog(activity, fetched).show();
                });
            });
        } catch (Exception ex) {
            Logger.printException(() -> "download failure", ex);
        }
    }

    /**
     * The video has no streams that can be downloaded, such as a live stream.
     */
    private static final class NoStreamsException extends Exception {
        NoStreamsException(String message) {
            super(message);
        }
    }

    /**
     * @param quality Such as 1080 for 1080p. The short side of the video, so a portrait video
     *                of 1080 by 1920 is 1080p, as YouTube names it.
     * @param hdr     10-bit HDR video, which looks washed out on SDR screens.
     */
    private record Quality(int quality, int fps, boolean hdr) {
        String label() {
            // 60 fps and 50 fps videos are named such as 1080p60.
            return quality + "p" + (fps > 30 ? String.valueOf(fps) : "") + (hdr ? " HDR" : "");
        }

        /**
         * @return If this quality is the same or lower than the quality picked last.
         */
        boolean isAtMost(int savedQuality, int savedFps) {
            return quality < savedQuality || (quality == savedQuality && fps <= savedFps);
        }
    }

    /**
     * @param trackId Id of the audio track of an audio stream, or empty if the video has a single audio track.
     */
    private record Stream(int itag, String url, Codec codec, @Nullable Quality quality, long contentLength,
                          int bitrate, String trackId) {
    }

    /**
     * An audio track of a video with more than one.
     *
     * @param language Such as "en" or "es-US".
     */
    private record Track(String id, String name, String language, boolean original) {
        String label() {
            return original ? str("morphe_export_video_download_original_audio", name) : name;
        }
    }

    private static final class Video {
        final String videoId;
        final String title;
        @Nullable
        final String author;
        final String userAgent;
        /**
         * The largest thumbnail, the cover of an audio file. Null if the video has none.
         */
        @Nullable
        final String thumbnailUrl;
        /**
         * Video streams, highest quality first.
         */
        final List<Stream> videoStreams = new ArrayList<>();
        /**
         * Audio streams, highest bitrate first.
         */
        final List<Stream> audioStreams = new ArrayList<>();
        /**
         * Audio tracks, original first. Empty if the video has a single audio track.
         */
        final List<Track> tracks = new ArrayList<>();
        /**
         * Qualities of the video streams, highest first.
         */
        final List<Quality> qualities = new ArrayList<>();

        private Video(String videoId, String title, @Nullable String author, String userAgent,
                      @Nullable String thumbnailUrl) {
            this.videoId = videoId;
            this.title = title;
            this.author = author;
            this.userAgent = userAgent;
            this.thumbnailUrl = thumbnailUrl;
        }

        /**
         * Fetches the streams like the in-app downloads do. Blocks the calling thread.
         */
        static Video fetch(String videoId) throws IOException, NoStreamsException {
            StreamingDataRequest.StreamData data = StreamingDataRequest.fetchRequestForDownload(
                    videoId,
                    BaseInAppDownloadsPatch.DOWNLOAD_CLIENTS,
                    BaseInAppDownloadsPatch.DOWNLOAD_CLIENTS.get(0)
            ).getStream();
            if (data == null) {
                throw new NoStreamsException("No client answered with streams");
            }

            PlayerResponse response = PlayerResponse.parseFrom(data.streamingData());
            VideoDetails details = response.getVideoDetails();
            String title = details.getTitle();
            String author = details.getOwnerChannelName();
            if (author.endsWith(TOPIC_CHANNEL_SUFFIX)) {
                author = author.substring(0, author.length() - TOPIC_CHANNEL_SUFFIX.length());
            }
            ThumbnailEntry thumbnail = null;
            for (ThumbnailEntry entry : details.getThumbnail().getThumbnailsList()) {
                if (!entry.getUrl().isEmpty() && (thumbnail == null || entry.getWidth() > thumbnail.getWidth())) {
                    thumbnail = entry;
                }
            }
            Video video = new Video(videoId, title.isEmpty() ? videoId : title,
                    author.isEmpty() ? null : author, data.client().getUserAgent(),
                    thumbnail == null ? null : thumbnail.getUrl());

            List<Track> tracks = new ArrayList<>();
            Set<String> trackIds = new HashSet<>();
            for (Format format : response.getStreamingData().getAdaptiveFormatsList()) {
                // Live streams have no urls, only manifests.
                if (format.getUrl().isEmpty() || format.getContentLength() <= 0 || isDrcAudio(format)) {
                    continue;
                }
                String mime = format.getMimeType();
                Matcher matcher = CODECS_PATTERN.matcher(mime);
                @Nullable Codec codec = Codec.of(matcher.find() ? matcher.group(1) : "");
                if (codec == null || codec.video != mime.startsWith("video/")) {
                    continue;
                }

                if (codec.video) {
                    String codecs = matcher.group(1);
                    Quality quality = new Quality(quality(format), format.getFps(),
                            BaseInAppDownloadsPatch.isHdrCodec(codecs));
                    video.videoStreams.add(new Stream(format.getItag(), format.getUrl(), codec, quality,
                            format.getContentLength(), format.getBitrate(), ""));
                    if (!video.qualities.contains(quality)) {
                        video.qualities.add(quality);
                    }
                } else {
                    AudioTrack track = format.getAudioTrack();
                    String trackId = track.getId();
                    video.audioStreams.add(new Stream(format.getItag(), format.getUrl(), codec, null,
                            format.getContentLength(), format.getBitrate(), trackId));
                    if (!trackId.isEmpty() && trackIds.add(trackId)) {
                        final int dot = trackId.lastIndexOf('.');
                        String language = dot < 0 ? trackId : trackId.substring(0, dot);
                        String name = track.getDisplayName().isEmpty() ? language : track.getDisplayName();
                        tracks.add(new Track(trackId, name, language, trackId.endsWith(ORIGINAL_AUDIO_TRACK_SUFFIX)));
                    }
                }
            }
            if (video.audioStreams.isEmpty()) {
                throw new NoStreamsException("No audio streams with a url");
            }

            if (tracks.size() > 1) {
                tracks.sort(Comparator.comparing((Track track) -> !track.original())
                        .thenComparing(Track::name));
                video.tracks.addAll(tracks);
            }
            video.videoStreams.sort(Comparator.comparingInt((Stream stream) -> stream.bitrate).reversed());
            video.audioStreams.sort(Comparator.comparingInt((Stream stream) -> stream.bitrate).reversed());
            video.qualities.sort(Comparator.comparingInt(Quality::quality)
                    .thenComparingInt(Quality::fps)
                    // SDR before HDR of the same quality.
                    .thenComparing(Quality::hdr, Comparator.reverseOrder())
                    .reversed());
            return video;
        }

        /**
         * Wide videos are named by their width, such as 2160p for 3840 by 1608,
         * so the quality label of the stream is used.
         */
        private static int quality(Format format) {
            Matcher matcher = QUALITY_LABEL_PATTERN.matcher(format.getQualityLabel());
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
            final int width = format.getWidth();
            final int height = format.getHeight();
            return width > 0 && height > 0 ? Math.min(width, height) : height;
        }

        /**
         * @return If the stream is audio with dynamic range compression, which is quieter.
         *         The other audio stream of the same quality is downloaded instead.
         */
        private static boolean isDrcAudio(Format format) {
            if (!format.getMimeType().startsWith("audio/")) {
                return false;
            }
            @Nullable String xtags = Uri.parse(format.getUrl()).getQueryParameter(XTAGS_PARAMETER);
            if (xtags == null) {
                return false;
            }
            for (String tag : xtags.split(":")) {
                if (tag.equals(DRC_TAG)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * @return The video codecs of the quality, in the order they are picked in.
         */
        List<Codec> videoCodecs(Quality quality) {
            List<Codec> codecs = new ArrayList<>();
            for (Codec codec : VIDEO_CODEC_ORDER) {
                if (videoStream(quality, codec) != null) {
                    codecs.add(codec);
                }
            }
            return codecs;
        }

        /**
         * @return The audio codecs of the track, in the order they are picked in.
         */
        List<Codec> audioCodecs(@Nullable Track track) {
            List<Codec> codecs = new ArrayList<>();
            for (Codec codec : AUDIO_CODEC_ORDER) {
                if (audioStream(track, codec) != null) {
                    codecs.add(codec);
                }
            }
            return codecs;
        }

        @Nullable
        Stream videoStream(Quality quality, Codec codec) {
            for (Stream stream : videoStreams) {
                if (stream.codec == codec && quality.equals(stream.quality)) {
                    return stream;
                }
            }
            return null;
        }

        /**
         * @param track The audio track, or null if the video has a single audio track.
         * @return The highest bitrate stream of the track and codec.
         */
        @Nullable
        Stream audioStream(@Nullable Track track, Codec codec) {
            for (Stream stream : audioStreams) {
                if (stream.codec == codec && (track == null || track.id().equals(stream.trackId))) {
                    return stream;
                }
            }
            return null;
        }

        /**
         * @return The audio stream to mux with the video codec, or a stream of another codec
         *         if the track has none of that codec.
         */
        @Nullable
        Stream audioStreamFor(Codec videoCodec, @Nullable Track track) {
            Stream stream = audioStream(track, videoCodec.audioCodec());
            if (stream != null) {
                return stream;
            }
            for (Codec codec : AUDIO_CODEC_ORDER) {
                stream = audioStream(track, codec);
                if (stream != null) {
                    return stream;
                }
            }
            return null;
        }
    }

    /**
     * Picks the quality, format and audio language of the download.
     * Starts with the choices picked last, or the closest ones the video has.
     */
    private static final class PickerDialog {
        private final Context context;
        private final Video video;
        private final int textColor;

        private final RadioGroup qualityGroup;
        private final RadioGroup formatGroup;
        @Nullable
        private final RadioGroup trackGroup;

        /**
         * The picked quality, or null for audio only.
         */
        @Nullable
        private Quality quality;
        private Codec videoCodec;
        private Codec audioCodec;
        /**
         * The picked audio track, or null if the video has a single audio track.
         */
        @Nullable
        private Track track;
        /**
         * Set while the radio buttons are changed by code, so the change listeners do nothing.
         */
        private boolean updating;

        PickerDialog(Context context, Video video) {
            this.context = context;
            this.video = video;
            textColor = ThemeUtils.getDialogTextColor();

            videoCodec = SharedYouTubeSettings.DOWNLOAD_EXPORT_VIDEO_CODEC.get();
            if (!videoCodec.video) {
                videoCodec = Codec.H264;
            }
            audioCodec = SharedYouTubeSettings.DOWNLOAD_EXPORT_AUDIO_CODEC.get();
            if (audioCodec.video) {
                audioCodec = Codec.AAC;
            }
            quality = savedQuality();
            track = savedTrack();

            qualityGroup = new RadioGroup(context);
            formatGroup = new RadioGroup(context);
            trackGroup = video.tracks.isEmpty() ? null : new RadioGroup(context);
        }

        @Nullable
        private Quality savedQuality() {
            final int savedQuality = SharedYouTubeSettings.DOWNLOAD_EXPORT_QUALITY.get();
            if (savedQuality == AUDIO_ONLY_QUALITY || video.qualities.isEmpty()) {
                return null;
            }
            final int savedFps = SharedYouTubeSettings.DOWNLOAD_EXPORT_FPS.get();
            final boolean savedHdr = SharedYouTubeSettings.DOWNLOAD_EXPORT_HDR.get();

            Quality closest = null;
            for (Quality option : video.qualities) {
                if (option.isAtMost(savedQuality, savedFps)) {
                    if (option.hdr() == savedHdr) {
                        return option;
                    }
                    if (closest == null) {
                        closest = option;
                    }
                }
            }
            // Every quality is higher than the one picked last.
            return closest != null ? closest : video.qualities.get(video.qualities.size() - 1);
        }

        /**
         * @return The track of the language picked last, else the original track.
         */
        @Nullable
        private Track savedTrack() {
            if (video.tracks.isEmpty()) {
                return null;
            }
            String language = SharedYouTubeSettings.DOWNLOAD_EXPORT_AUDIO_LANGUAGE.get();
            if (!language.isEmpty()) {
                for (Track option : video.tracks) {
                    if (!option.original() && option.language().equals(language)) {
                        return option;
                    }
                }
            }
            // The original track is first.
            return video.tracks.get(0);
        }

        void show() {
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);

            addHeader(content, str("morphe_export_video_download_quality"), false);
            for (Quality option : video.qualities) {
                addButton(qualityGroup, option, "");
            }
            addButton(qualityGroup, null, "");
            content.addView(qualityGroup);

            addHeader(content, str("morphe_export_video_download_format"), true);
            content.addView(formatGroup);

            if (trackGroup != null) {
                addHeader(content, str("morphe_export_video_download_audio_language"), true);
                for (Track option : video.tracks) {
                    addButton(trackGroup, option, option.label());
                }
                content.addView(trackGroup);
                check(trackGroup, track);
                trackGroup.setOnCheckedChangeListener((group, id) -> {
                    View button = group.findViewById(id);
                    if (!updating && button != null) {
                        track = (Track) button.getTag();
                        updateFormats();
                    }
                });
            }

            check(qualityGroup, quality);
            qualityGroup.setOnCheckedChangeListener((group, id) -> {
                View button = group.findViewById(id);
                if (!updating && button != null) {
                    quality = (Quality) button.getTag();
                    updateFormats();
                }
            });
            formatGroup.setOnCheckedChangeListener((group, id) -> {
                View button = group.findViewById(id);
                if (!updating && button != null) {
                    Codec codec = (Codec) button.getTag();
                    if (codec.video) {
                        videoCodec = codec;
                    } else {
                        audioCodec = codec;
                    }
                    updateQualityLabels();
                }
            });
            updateFormats();

            ScrollView scroll = new ScrollView(context);
            scroll.addView(content);

            new CustomDialog.Builder(context)
                    .setTitle(video.title)
                    .addContent(scroll)
                    .setOkButton(str("morphe_export_video_download_button"), this::startDownload)
                    .setCancelButton()
                    .show();
        }

        private void addHeader(LinearLayout content, String text, boolean topMargin) {
            TextView header = new TextView(context);
            header.setText(text);
            header.setTextColor(textColor);
            header.setTextSize(16);
            header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.topMargin = topMargin ? Dim.dp16 : 0;
            params.bottomMargin = Dim.dp4;
            content.addView(header, params);
        }

        private void addButton(RadioGroup group, @Nullable Object tag, String label) {
            RadioButton button = new RadioButton(context);
            button.setId(View.generateViewId());
            button.setTag(tag);
            button.setText(label);
            button.setTextColor(textColor);
            button.setMinHeight(Dim.dp36);
            group.addView(button, new RadioGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        private void check(RadioGroup group, @Nullable Object tag) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View button = group.getChildAt(i);
                if (Objects.equals(button.getTag(), tag)) {
                    updating = true;
                    group.check(button.getId());
                    updating = false;
                    return;
                }
            }
        }

        /**
         * Shows the formats of the picked quality and track, and picks the format picked last
         * if it is one of them.
         */
        private void updateFormats() {
            List<Codec> codecs = quality == null ? video.audioCodecs(track) : video.videoCodecs(quality);
            Codec picked = quality == null ? audioCodec : videoCodec;
            if (!codecs.contains(picked) && !codecs.isEmpty()) {
                picked = codecs.get(0);
                if (quality == null) {
                    audioCodec = picked;
                } else {
                    videoCodec = picked;
                }
            }

            updating = true;
            formatGroup.removeAllViews();
            updating = false;
            for (Codec codec : codecs) {
                addButton(formatGroup, codec, codec.label);
            }
            check(formatGroup, picked);
            updateQualityLabels();
        }

        /**
         * Shows the size of each quality, with the picked format if the quality has it,
         * else with the format that is picked for it.
         */
        private void updateQualityLabels() {
            for (int i = 0, count = qualityGroup.getChildCount(); i < count; i++) {
                RadioButton button = (RadioButton) qualityGroup.getChildAt(i);
                Quality option = (Quality) button.getTag();
                List<Stream> streams = streamsFor(option);
                String label = option == null ? str("morphe_export_video_download_audio_only") : option.label();
                if (!streams.isEmpty()) {
                    long size = 0;
                    for (Stream stream : streams) {
                        size += stream.contentLength;
                    }
                    label += "  (" + Formatter.formatShortFileSize(context, size) + ")";
                }
                button.setText(label);
            }
        }

        /**
         * @param option A quality, or null for audio only.
         * @return The streams downloaded for the quality with the picked format and track,
         *         video first. Empty if the quality has no stream to download.
         */
        private List<Stream> streamsFor(@Nullable Quality option) {
            if (option == null) {
                Stream audio = video.audioStream(track, audioCodec);
                if (audio == null) {
                    List<Codec> codecs = video.audioCodecs(track);
                    audio = codecs.isEmpty() ? null : video.audioStream(track, codecs.get(0));
                }
                return audio == null ? List.of() : List.of(audio);
            }

            List<Codec> codecs = video.videoCodecs(option);
            if (codecs.isEmpty()) {
                return List.of();
            }
            Codec codec = codecs.contains(videoCodec) ? videoCodec : codecs.get(0);
            Stream videoStream = Objects.requireNonNull(video.videoStream(option, codec));
            Stream audio = video.audioStreamFor(codec, track);
            return audio == null ? List.of() : List.of(videoStream, audio);
        }

        private void startDownload() {
            try {
                List<Stream> streams = streamsFor(quality);
                if (streams.isEmpty()) {
                    Utils.showToastLong(str("morphe_export_video_download_load_failed"));
                    return;
                }

                if (quality == null) {
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_QUALITY.save(AUDIO_ONLY_QUALITY);
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_AUDIO_CODEC.save(audioCodec);
                } else {
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_QUALITY.save(quality.quality());
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_FPS.save(quality.fps());
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_HDR.save(quality.hdr());
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_VIDEO_CODEC.save(videoCodec);
                }
                if (track != null) {
                    // A dubbed track is only picked again for videos with a track of the same language.
                    SharedYouTubeSettings.DOWNLOAD_EXPORT_AUDIO_LANGUAGE.save(
                            track.original() ? "" : track.language());
                }

                if (!downloading.add(video.videoId)) {
                    Utils.showToastShort(str("morphe_export_video_download_in_progress"));
                    return;
                }
                Utils.showToastShort(str("morphe_export_video_download_started"));
                Utils.runOnBackgroundThread(() -> downloadStreams(video, streams));
            } catch (Exception ex) {
                Logger.printException(() -> "startDownload failure", ex);
            }
        }
    }

    /**
     * Downloads the streams and writes them to the export folder. Its notification shows the progress
     * and the result. Blocks the calling thread.
     */
    private static void downloadStreams(Video video, List<Stream> streams) {
        ExportNotification notification = null;
        List<File> files = new ArrayList<>();
        List<FileSource> sources = new ArrayList<>();
        List<MediaExtractor> extractors = new ArrayList<>();
        try {
            long total = 0;
            for (Stream stream : streams) {
                total += stream.contentLength;
            }
            final long length = total;
            // The progress counts the download, then the writing of the file.
            notification = new ExportNotification(video.videoId.hashCode(), video.title, length * 2,
                    "morphe_export_video_download_progress");

            File folder = new File(Utils.getContext().getCacheDir(), TEMP_FOLDER);
            if (!folder.isDirectory() && !folder.mkdirs()) {
                throw new IOException("Could not create folder: " + folder);
            }
            AtomicLong downloaded = new AtomicLong();
            notification.setProgress(downloaded::get);
            for (Stream stream : streams) {
                File file = new File(folder, video.videoId + "." + stream.itag + TEMP_FILE_SUFFIX);
                files.add(file);
                downloadStream(video.userAgent, stream, file, downloaded, notification);
            }

            List<MediaFormat> formats = new ArrayList<>();
            for (File file : files) {
                FileSource source = new FileSource(file);
                sources.add(source);

                MediaExtractor extractor = new MediaExtractor();
                extractors.add(extractor);
                extractor.setDataSource(source);
                if (extractor.getTrackCount() == 0) {
                    throw new IOException("No track in stream: " + file.getName());
                }
                extractor.selectTrack(0);
                formats.add(extractor.getTrackFormat(0));
            }
            notification.setProgress(() -> {
                long read = length;
                for (FileSource source : sources) {
                    read += source.getReadEnd();
                }
                return read;
            });

            ExportResult result = OfflineVideoExporter.writeStreams(sources, extractors, formats, video.title,
                    null, () -> new AudioTagWriter.Tags(video.title, video.author, null, getArtwork(video)),
                    video.videoId.hashCode(), notification);
            String text = str("morphe_export_download_saved", result.location());
            notification.showResult(text, result.uri(), result.mimeType());
            Utils.showToastLong(text);
        } catch (ExportCanceledException ex) {
            Logger.printDebug(() -> "Download canceled: " + video.videoId);
            notification.dismiss();
            Utils.showToastShort(str("morphe_export_video_download_canceled"));
        } catch (Exception ex) {
            Logger.printException(() -> "downloadStreams failure: " + video.videoId, ex);
            String text = str("morphe_export_video_download_failed");
            if (notification != null) {
                notification.showResult(text, null, null);
            }
            Utils.showToastLong(text);
        } finally {
            for (MediaExtractor extractor : extractors) {
                extractor.release();
            }
            for (FileSource source : sources) {
                try {
                    source.close();
                } catch (IOException ex) {
                    Logger.printException(() -> "Could not close: " + source, ex);
                }
            }
            for (File file : files) {
                if (file.exists() && !file.delete()) {
                    Logger.printInfo(() -> "Could not delete: " + file);
                }
            }
            downloading.remove(video.videoId);
        }
    }

    /**
     * @return The thumbnail of the video as the cover of an audio file, or null if it can't be downloaded.
     */
    @Nullable
    private static AudioTagWriter.Artwork getArtwork(Video video) {
        String url = video.thumbnailUrl;
        if (url == null) {
            return null;
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(HTTP_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(HTTP_TIMEOUT_MILLISECONDS);
            final int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                Logger.printInfo(() -> "Thumbnail response code: " + code + " of: " + video.videoId);
                return null;
            }
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER_SIZE];
            try (InputStream input = connection.getInputStream()) {
                int read;
                while ((read = input.read(buffer)) > 0) {
                    data.write(buffer, 0, read);
                    if (data.size() > MAX_THUMBNAIL_BYTES) {
                        Logger.printInfo(() -> "Thumbnail is too large: " + url);
                        return null;
                    }
                }
            }
            return OfflineVideoExporter.toArtwork(data.toByteArray(), url);
        } catch (IOException ex) {
            // The file is still saved, only without a cover.
            Logger.printInfo(() -> "Could not download the thumbnail of: " + video.videoId, ex);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Downloads a stream with range requests.
     *
     * @param downloaded The size downloaded of all streams of the download, which this adds to.
     */
    private static void downloadStream(String userAgent, Stream stream, File file, AtomicLong downloaded,
                                       ExportNotification notification) throws IOException {
        final long length = stream.contentLength;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.setLength(0);
            long position = 0;
            int failures = 0;
            while (position < length) {
                final long chunkStart = position;
                final long chunkEnd = Math.min(length, position + CHUNK_BYTES) - 1;
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(stream.url).openConnection();
                    connection.setConnectTimeout(HTTP_TIMEOUT_MILLISECONDS);
                    connection.setReadTimeout(HTTP_TIMEOUT_MILLISECONDS);
                    connection.setRequestProperty("User-Agent", userAgent);
                    connection.setRequestProperty("Range", "bytes=" + chunkStart + "-" + chunkEnd);
                    final int code = connection.getResponseCode();
                    if (code != HttpURLConnection.HTTP_PARTIAL
                            && (code != HttpURLConnection.HTTP_OK || chunkStart != 0)) {
                        throw new IOException("Response code: " + code + " of itag: " + stream.itag);
                    }

                    output.seek(chunkStart);
                    try (InputStream input = connection.getInputStream()) {
                        int read;
                        while (position < length && (read = input.read(buffer)) > 0) {
                            final int count = (int) Math.min(read, length - position);
                            output.write(buffer, 0, count);
                            position += count;
                            downloaded.addAndGet(count);
                            notification.showProgress();
                        }
                    }
                    if (position == chunkStart) {
                        throw new IOException("Empty response of itag: " + stream.itag);
                    }
                    failures = 0;
                } catch (ExportCanceledException ex) {
                    throw ex;
                } catch (IOException ex) {
                    if (++failures >= CHUNK_ATTEMPTS) {
                        throw ex;
                    }
                    final long failedPosition = position;
                    Logger.printInfo(() -> "Retrying download of itag: " + stream.itag
                            + " at: " + failedPosition, ex);
                } finally {
                    if (connection != null) {
                        connection.disconnect();
                    }
                }
            }
        }
    }

    /**
     * A downloaded stream, read by the extractor and the file writers.
     */
    private static final class FileSource extends MediaDataSource {
        private final File path;
        private final RandomAccessFile file;
        private final long size;
        /**
         * The furthest position read, for the progress of the export.
         */
        private volatile long readEnd;

        FileSource(File path) throws IOException {
            this.path = path;
            file = new RandomAccessFile(path, "r");
            size = file.length();
        }

        @Override
        public synchronized int readAt(long position, byte[] buffer, int offset, int count) throws IOException {
            if (position >= size) {
                return -1;
            }
            file.seek(position);
            final int read = file.read(buffer, offset, (int) Math.min(count, size - position));
            if (read > 0 && position + read > readEnd) {
                readEnd = position + read;
            }
            return read;
        }

        @Override
        public long getSize() {
            return size;
        }

        long getReadEnd() {
            return readEnd;
        }

        @Override
        public void close() throws IOException {
            file.close();
        }

        @Override
        public String toString() {
            return path.getName();
        }
    }
}
