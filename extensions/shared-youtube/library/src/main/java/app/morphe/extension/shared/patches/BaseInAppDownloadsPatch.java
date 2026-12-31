/*
 * Copyright 2026 Morphe.
 *
 * https://github.com/MorpheApp/morphe-patches/pull/1881
 * https://github.com/MorpheApp/morphe-patches/pull/4698
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import android.media.MediaCodecList;
import android.media.MediaFormat;

import androidx.annotation.Nullable;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptionTrack;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptionTracklist;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptions;
import app.morphe.extension.shared.innertube.Offline.OfflineCommand;
import app.morphe.extension.shared.innertube.Offline.OfflineFormat;
import app.morphe.extension.shared.innertube.Offline.OfflineFormatAvailability;
import app.morphe.extension.shared.innertube.Offline.OfflineFormatLabel;
import app.morphe.extension.shared.innertube.Offline.OfflineFormatType;
import app.morphe.extension.shared.innertube.Offline.OfflinePlayerConfig;
import app.morphe.extension.shared.innertube.Offline.OfflinePlayerResponse;
import app.morphe.extension.shared.innertube.Offline.OfflinePlaylistAction;
import app.morphe.extension.shared.innertube.Offline.OfflinePlaylistEndpoint;
import app.morphe.extension.shared.innertube.Offline.OfflineStreamFormat;
import app.morphe.extension.shared.innertube.Offline.OfflineStreamingData;
import app.morphe.extension.shared.innertube.Offline.OfflineUpsellCommand;
import app.morphe.extension.shared.innertube.Offline.OfflineUpsellResponse;
import app.morphe.extension.shared.innertube.Offline.OfflineVideoAction;
import app.morphe.extension.shared.innertube.Offline.OfflineVideoEndpoint;
import app.morphe.extension.shared.innertube.Offline.OfflineabilityContainer;
import app.morphe.extension.shared.innertube.Offline.OfflineabilityRenderer;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerGestureConfig;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.VideoDetails;
import app.morphe.extension.shared.innertube.SavedVideo.OfflineState;
import app.morphe.extension.shared.innertube.SavedVideo.OfflineStateAction;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.sponsorblock.SponsorBlockOfflineStorage;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;

/**
 * Saves videos and songs with the offline downloads of the app, for both YouTube and YouTube Music.
 */
@SuppressWarnings("unused")
public class BaseInAppDownloadsPatch {

    /**
     * Qualities offered when the server does not list any, highest first.
     */
    protected static final OfflineFormatType[] DEFAULT_FORMAT_TYPES = {
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_1080,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_SD_480,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_SD,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_LD,
    };

    protected static final String[] DEFAULT_FORMAT_LABELS = {
            "1080p", "720p", "480p", "360p", "144p"
    };

    /**
     * Clients that answer with stream urls, which the app can save.
     * visionOS is not used: without attestation the server sends only about the first minute
     * of its streams, then answers with an attestation required status (403 without UMP),
     * and the transfer of a longer video never gets past 0%.
     */
    public static final List<ClientType> DOWNLOAD_CLIENTS = List.of(
            ClientType.TV_DASH,
            ClientType.ANDROID_VR_DASH,
            ClientType.ANDROID_CREATOR,
            ClientType.TV_SIMPLY
    );

    /**
     * Fetches the streams of the download clients. Blocks the calling thread.
     *
     * @return The streams, or null if no client answered with streams.
     */
    @Nullable
    public static StreamingDataRequest.StreamData fetchDownloadStreams(String videoId) {
        return StreamingDataRequest.fetchRequestForDownload(videoId, DOWNLOAD_CLIENTS, DOWNLOAD_CLIENTS.get(0))
                .getStream();
    }

    /**
     * Value of {@link SharedYouTubeSettings#DOWNLOAD_AUDIO_LANGUAGE} that saves the original audio track
     * of the video, whatever its language is.
     */
    public static final String ORIGINAL_AUDIO_LANGUAGE = "original";

    /**
     * How long a saved video stays valid before the app asks the server about it again.
     */
    protected static final int OFFLINE_POLICY_LIFETIME_SECONDS = (int) TimeUnit.DAYS.toSeconds(365);

    /**
     * MIME prefix of the WebM audio formats, which contain Opus.
     * <p>
     * YouTube does not save them and keeps the AAC audio. The app selects the audio with an itag
     * whitelist from the player response, and the download client responses only whitelist the AAC
     * itags. See {@link #savableStreamingData} for how YouTube Music saves Opus audio instead.
     */
    protected static final String UNSAVABLE_AUDIO_MIME_TYPE_PREFIX = "audio/webm";

    /**
     * Format of the caption urls of the app. The caption urls of visionOS have no format, and the server
     * then answers with a legacy format whose text is escaped twice, so the saved captions show
     * entities such as {@code &#39;} instead of an apostrophe.
     * The format is not a signed parameter, so the url stays valid.
     */
    protected static final String CAPTION_URL_FORMAT = "&fmt=srv3";

    /**
     * Height of the highest download quality.
     */
    private static final int HIGHEST_QUALITY_HEIGHT = 2160;

    /**
     * Prefix of the names of {@link OfflineFormatType}, which the format type enum of the app has
     * without the prefix.
     */
    private static final String FORMAT_TYPE_NAME_PREFIX = "OFFLINE_FORMAT_TYPE_";

    /**
     * Names of the constants of the format type enum of the app.
     */
    private static final String QUAD_HD_FORMAT_TYPE_NAME = "HD_1440";
    private static final String ULTRA_HD_FORMAT_TYPE_NAME = "HD_2160";

    /**
     * Labels of the quality setting for the qualities above 1080p, which the app has no labels for.
     */
    private static final int QUAD_HD_LABEL_ID = ResourceUtils.getIdentifier(
            ResourceType.STRING, "morphe_offline_video_quality_1440p");
    private static final int ULTRA_HD_LABEL_ID = ResourceUtils.getIdentifier(
            ResourceType.STRING, "morphe_offline_video_quality_2160p");

    /**
     * Height of the highest quality that every device is given, if it has the stream and the device
     * can decode it.
     */
    private static final int FULL_HD_HEIGHT = 1080;

    /**
     * Sides of the qualities, as the app sorts streams into them.
     * A stream has the quality of the smallest of these it fits in, either way around.
     */
    private static final int[] QUALITY_LONG_SIDES = {256, 428, 640, 854, 1280, 1920, 2560, 3840, 5120, 7680};
    private static final int[] QUALITY_SHORT_SIDES = {144, 240, 360, 480, 720, 1080, 1440, 2160, 2880, 4320};

    /**
     * Codecs of the stream a quality is forced to, in the order they are tried after the codec
     * the app picked for the other qualities. AV1 is last, as the fewest devices can decode it.
     */
    private static final String[] FORCED_STREAM_CODECS = {"vp9", "vp09", "avc1", "av01"};

    /**
     * Same as MediaFormat.MIMETYPE_VIDEO_AV1, which is only available with Android 10 and newer.
     */
    private static final String MIMETYPE_VIDEO_AV1 = "video/av01";

    protected static boolean isInAppDownloadMode() {
        return SharedYouTubeSettings.DOWNLOAD_MODE.get() == DownloadMode.IN_APP;
    }

    /**
     * Implemented by the app class of the streaming data of a video.
     */
    public interface StreamingDataInterface {
        /**
         * @return Every stream of the video.
         */
        List<FormatStreamInterface> patch_getFormatStreams();
    }

    /**
     * Implemented by the app class of a stream.
     */
    public interface FormatStreamInterface {
        int patch_getItag();

        /**
         * @return The ID of the video of the stream.
         */
        @Nullable
        String patch_getVideoId();

        int patch_getWidth();

        int patch_getHeight();

        @Nullable
        String patch_getMimeType();

        /**
         * @return The extra tags of the stream, such as its audio track. The streams of an audio
         *         track have the same tags in each codec.
         */
        @Nullable
        String patch_getXtags();
    }

    /**
     * Injection point.
     * <p>
     * Called once when the offline settings are created. The app hides the download qualities
     * that are taller than the shorter side of the screen, so a 720p screen can only save 720p.
     * Every screen is offered the qualities up to 2160p.
     *
     * @param maxHeight Height of the highest download quality the app offers.
     */
    public static int getMaxDownloadQualityHeight(int maxHeight) {
        return isInAppDownloadMode()
                ? Math.max(maxHeight, HIGHEST_QUALITY_HEIGHT)
                : maxHeight;
    }

    /**
     * Injection point.
     * <p>
     * Called for the label of a download quality, which the app has only up to 1080p.
     *
     * @param formatType Format type of the quality.
     * @return Resource id of the label, or 0 to keep the label of the app.
     */
    public static int getDownloadQualityLabel(@Nullable Object formatType) {
        if (!isInAppDownloadMode() || !(formatType instanceof Enum<?> type)) {
            return 0;
        }
        return switch (type.name()) {
            case QUAD_HD_FORMAT_TYPE_NAME -> QUAD_HD_LABEL_ID;
            case ULTRA_HD_FORMAT_TYPE_NAME -> ULTRA_HD_LABEL_ID;
            default -> 0;
        };
    }

    /**
     * @param formatType A constant of the format type enum of the app.
     * @param types      Format types to return the constants of.
     * @return The constants of the format type enum of the app, in the order of the types.
     */
    protected static List<Object> appFormatTypes(Enum<?> formatType, OfflineFormatType[] types) {
        Object[] constants = Objects.requireNonNull(formatType.getDeclaringClass().getEnumConstants());
        List<Object> formatTypes = new ArrayList<>(types.length);
        for (OfflineFormatType type : types) {
            formatTypes.add(appFormatType(constants, type));
        }
        return formatTypes;
    }

    /**
     * @return The constant of the format type enum of the app, which has the name without the prefix.
     */
    private static Object appFormatType(Object[] constants, OfflineFormatType type) {
        String name = type.name().substring(FORMAT_TYPE_NAME_PREFIX.length());
        for (Object constant : constants) {
            if (((Enum<?>) constant).name().equals(name)) {
                return constant;
            }
        }
        throw new IllegalArgumentException("No format type: " + name);
    }

    /**
     * Injection point.
     * <p>
     * Called when a download starts, for the video stream it saves. The app picks a lower quality
     * if the device or server checks rule out the stream of the quality. These are the same checks
     * as playback, such as which codecs the device can decode.
     *
     * @param stream        Video stream the app picked, or null.
     * @param quality       Height of the quality of the download.
     * @param streamingData Streaming data of the video.
     * @return The stream of the quality, or the stream the app picked.
     */
    @Nullable
    public static FormatStreamInterface selectDownloadVideoStream(@Nullable FormatStreamInterface stream, int quality,
                                                                  StreamingDataInterface streamingData) {
        try {
            return getDownloadVideoStream(quality, Integer.MAX_VALUE, streamingData, stream);
        } catch (Exception ex) {
            Logger.printException(() -> "selectDownloadVideoStream failure", ex);
            return stream;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when a download starts, for the audio stream it saves with the video stream.
     * The audio track of the preferred download language is saved if the video has one.
     * The app can also pair a WebM video stream, such as VP9, with an MP4 audio stream (AAC).
     * Android has no muxer for a file with both, so the export of the download would be two files.
     * The audio stream is then replaced with the stream of the same audio track in the
     * container of the video stream, with about the same bitrate.
     *
     * @param audioStream   Audio stream the app picked, or null.
     * @param videoStream   Video stream that is saved, or null if the download is audio only.
     * @param streamingData Streaming data of the video.
     * @return An audio stream in the container of the video stream, or the stream the app picked.
     */
    @Nullable
    public static FormatStreamInterface selectDownloadAudioStream(@Nullable FormatStreamInterface audioStream,
                                                                  @Nullable FormatStreamInterface videoStream,
                                                                  StreamingDataInterface streamingData) {
        if (audioStream == null || !isInAppDownloadMode()) {
            return audioStream;
        }
        FormatStreamInterface languageStream = selectLanguageAudioStream(audioStream, streamingData);
        try {
            if (videoStream == null || isWebm(languageStream) == isWebm(videoStream)) {
                return languageStream;
            }

            String xtags = languageStream.patch_getXtags();
            List<FormatStreamInterface> streams = streamingData.patch_getFormatStreams();
            for (int itag : otherContainerAudioItags(languageStream.patch_getItag())) {
                for (FormatStreamInterface stream : streams) {
                    if (stream.patch_getItag() == itag && Objects.equals(xtags, stream.patch_getXtags())) {
                        Logger.printDebug(() -> "Replacing audio itag " + languageStream.patch_getItag()
                                + " with itag " + itag + " to match the container of video " + describe(videoStream));
                        return stream;
                    }
                }
            }

            Logger.printDebug(() -> "No audio stream matches the container of video " + describe(videoStream)
                    + ", audio itag " + languageStream.patch_getItag() + " is saved");
            return languageStream;
        } catch (Exception ex) {
            Logger.printException(() -> "selectDownloadAudioStream failure", ex);
            return languageStream;
        }
    }

    /**
     * The app saves the default audio track, which is usually the original or a dub in the language
     * of the account. A video can have more tracks, such as dubs in other languages.
     *
     * @return A stream of the audio track of the preferred download language, or of the original audio track
     *         if the setting is {@link #ORIGINAL_AUDIO_LANGUAGE}, or the stream the app picked
     *         if no language is set or the video has no such track. Of the tracks of the language,
     *         the original is preferred, then a human dub, then an automatic dub. Of the streams of the track,
     *         the one most like the stream the app picked: the same stable volume, itag and container.
     */
    private static FormatStreamInterface selectLanguageAudioStream(FormatStreamInterface picked,
                                                                   StreamingDataInterface streamingData) {
        String language = SharedYouTubeSettings.DOWNLOAD_AUDIO_LANGUAGE.get().trim();
        if (language.isEmpty()) {
            return picked;
        }
        final boolean useOriginal = ORIGINAL_AUDIO_LANGUAGE.equals(language);
        try {
            AudioTrackTags pickedTags = AudioTrackTags.parse(picked.patch_getXtags());
            FormatStreamInterface languageStream = null;
            int bestScore = -1;
            for (FormatStreamInterface stream : streamingData.patch_getFormatStreams()) {
                if (!isAudio(stream)) {
                    continue;
                }
                AudioTrackTags tags = AudioTrackTags.parse(stream.patch_getXtags());
                if (!(useOriginal ? tags.isOriginal() : tags.isLanguage(language))) {
                    continue;
                }
                // Each check outweighs all the checks after it.
                final int score = (tags.getContentRank() << 3)
                        | (tags.isStableVolume() == pickedTags.isStableVolume() ? 4 : 0)
                        | (stream.patch_getItag() == picked.patch_getItag() ? 2 : 0)
                        | (isWebm(stream) == isWebm(picked) ? 1 : 0);
                if (score > bestScore) {
                    bestScore = score;
                    languageStream = stream;
                }
            }

            if (languageStream == null) {
                Logger.printDebug(() -> "No audio track matches: " + language + ", saving audio itag "
                        + picked.patch_getItag() + " " + pickedTags);
                return picked;
            }
            FormatStreamInterface chosen = languageStream;
            Logger.printDebug(() -> "Saving audio itag " + chosen.patch_getItag() + " "
                    + AudioTrackTags.parse(chosen.patch_getXtags()) + ", the app picked itag "
                    + picked.patch_getItag() + " " + pickedTags);
            return chosen;
        } catch (Exception ex) {
            Logger.printException(() -> "selectLanguageAudioStream failure", ex);
            return picked;
        }
    }

    /**
     * @return Itags of the audio streams in the other container with about the same bitrate,
     *         Opus for AAC and AAC for Opus, in the order they are preferred.
     */
    private static int[] otherContainerAudioItags(int itag) {
        return switch (itag) {
            case 139 -> new int[]{249, 250};
            case 140 -> new int[]{251, 250};
            case 141 -> new int[]{774, 251};
            case 249 -> new int[]{139};
            case 250 -> new int[]{139, 140};
            case 251 -> new int[]{140};
            case 774 -> new int[]{141, 140};
            default -> new int[0];
        };
    }

    private static boolean isWebm(FormatStreamInterface stream) {
        String mimeType = stream.patch_getMimeType();
        return mimeType != null && mimeType.contains("/webm");
    }

    /**
     * @param stream Video stream the app picked, or null.
     * @return A stream of the quality if the app picked none, and the quality is forced,
     *         otherwise the stream the app picked.
     */
    @Nullable
    protected static FormatStreamInterface getDownloadVideoStream(int quality, int maxHeight,
                                                                  StreamingDataInterface streamingData,
                                                                  @Nullable FormatStreamInterface stream) {
        // A quality of 0 is audio only, which saves no video stream.
        if (quality <= 0 || !isInAppDownloadMode()) {
            return stream;
        }

        if (stream != null && qualityOf(stream) == quality) {
            return stream;
        }

        List<FormatStreamInterface> qualityStreams = new ArrayList<>();
        for (FormatStreamInterface formatStream : streamingData.patch_getFormatStreams()) {
            if (isVideo(formatStream) && qualityOf(formatStream) == quality) {
                qualityStreams.add(formatStream);
            }
        }
        if (qualityStreams.isEmpty()) {
            Logger.printDebug(() -> quality + "p is not available, the video has no stream of it");
            return stream;
        }

        Logger.printDebug(() -> {
            String picked = stream == null
                    ? "no stream"
                    : qualityOf(stream) + "p (" + describe(stream) + ")";
            return quality + "p streams " + describeStreams(qualityStreams)
                    + " are ruled out by the device or server checks. The app picked " + picked;
        });

        final boolean isFullHd = quality == FULL_HD_HEIGHT;
        final boolean isForced = isFullHd
                ? SharedYouTubeSettings.DOWNLOAD_FORCE_1080P.get()
                : quality > FULL_HD_HEIGHT && SharedYouTubeSettings.DOWNLOAD_FORCE_4K.get();
        if (!isForced || quality > maxHeight) {
            return stream;
        }

        if (isFullHd) {
            // The app checks the decoder of only one codec, such as an AV1 decoder that stops at 720p,
            // while the device can decode 1080p with another codec.
            qualityStreams.removeIf(formatStream -> !canDecode(formatStream));
            if (qualityStreams.isEmpty()) {
                Logger.printDebug(() -> "The device cannot decode any " + quality + "p stream");
                return stream;
            }
        }

        // The codec the app picked is the one that is ruled out for 1080p.
        FormatStreamInterface forcedStream = preferredStream(qualityStreams, isFullHd ? null : stream);
        Logger.printDebug(() -> "Forcing " + quality + "p stream: " + describe(forcedStream));
        return forcedStream;
    }

    private static boolean isVideo(FormatStreamInterface stream) {
        String mimeType = stream.patch_getMimeType();
        return mimeType != null && mimeType.startsWith("video/");
    }

    private static boolean isAudio(FormatStreamInterface stream) {
        String mimeType = stream.patch_getMimeType();
        return mimeType != null && mimeType.startsWith("audio/");
    }

    /**
     * @return The quality the app sorts the stream into, or -1 if it is larger than every quality.
     */
    private static int qualityOf(FormatStreamInterface stream) {
        int width = stream.patch_getWidth();
        int height = stream.patch_getHeight();
        int longSide = Math.max(width, height);
        int shortSide = Math.min(width, height);
        for (int i = 0; i < QUALITY_SHORT_SIDES.length; i++) {
            if (longSide <= QUALITY_LONG_SIDES[i] && shortSide <= QUALITY_SHORT_SIDES[i]) {
                return QUALITY_SHORT_SIDES[i];
            }
        }
        return -1;
    }

    /**
     * @return The codec of the stream, such as "vp9" or "av01.0.12M.08", or an empty string.
     */
    private static String codecOf(FormatStreamInterface stream) {
        String mimeType = stream.patch_getMimeType();
        int start = mimeType == null ? -1 : mimeType.indexOf("codecs=\"");
        if (start < 0) {
            return "";
        }
        start += "codecs=\"".length();
        int end = mimeType.indexOf('"', start);
        return end < 0 ? mimeType.substring(start) : mimeType.substring(start, end);
    }

    /**
     * @return If the codec is a 10-bit HDR codec, which more devices cannot decode.
     */
    public static boolean isHdrCodec(String codec) {
        return codec.startsWith("vp9.2") || codec.startsWith("vp09.02")
                || (codec.startsWith("av01") && codec.contains(".10"));
    }

    /**
     * @param pickedStream Stream the app picked, whose codec is tried first, or null.
     * @return The stream with the codec the app picked, or else the first codec of
     *         {@link #FORCED_STREAM_CODECS}. Streams that are not HDR come first.
     */
    private static FormatStreamInterface preferredStream(List<FormatStreamInterface> streams,
                                                         @Nullable FormatStreamInterface pickedStream) {
        List<String> codecs = new ArrayList<>();
        if (pickedStream != null) {
            String pickedCodec = codecOf(pickedStream);
            int end = pickedCodec.indexOf('.');
            codecs.add(end < 0 ? pickedCodec : pickedCodec.substring(0, end));
        }
        codecs.addAll(List.of(FORCED_STREAM_CODECS));

        for (boolean allowHdr : new boolean[]{false, true}) {
            for (String codecPrefix : codecs) {
                for (FormatStreamInterface stream : streams) {
                    String codec = codecOf(stream);
                    if (codec.startsWith(codecPrefix) && (allowHdr || !isHdrCodec(codec))) {
                        return stream;
                    }
                }
            }
        }
        return streams.get(0);
    }

    /**
     * @return If the stream is not HDR, and a decoder of the device supports its codec and size.
     */
    private static boolean canDecode(FormatStreamInterface stream) {
        String codec = codecOf(stream);
        String mimeType;
        if (isHdrCodec(codec)) {
            return false;
        } else if (codec.startsWith("vp9") || codec.startsWith("vp09")) {
            mimeType = MediaFormat.MIMETYPE_VIDEO_VP9;
        } else if (codec.startsWith("avc1")) {
            mimeType = MediaFormat.MIMETYPE_VIDEO_AVC;
        } else if (codec.startsWith("av01")) {
            mimeType = MIMETYPE_VIDEO_AV1;
        } else {
            return false;
        }
        return new MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(
                MediaFormat.createVideoFormat(mimeType, stream.patch_getWidth(), stream.patch_getHeight())
        ) != null;
    }

    private static String describe(FormatStreamInterface stream) {
        return "itag " + stream.patch_getItag() + " " + stream.patch_getWidth() + "x"
                + stream.patch_getHeight() + " " + codecOf(stream);
    }

    private static String describeStreams(List<FormatStreamInterface> streams) {
        StringBuilder builder = new StringBuilder("[");
        for (FormatStreamInterface stream : streams) {
            if (builder.length() > 1) {
                builder.append(", ");
            }
            builder.append(describe(stream));
        }
        return builder.append(']').toString();
    }

    /**
     * Injection point.
     * <p>
     * Called before a video or playlist is saved, or before the quality picker is shown.
     *
     * @param offlineability Offlineability renderer of the video or playlist.
     * @return The renderer with every quality available, or null to keep the original.
     */
    @Nullable
    public static byte[] unlockOfflineability(@Nullable Object offlineability) {
        try {
            if (!isInAppDownloadMode()) {
                return null;
            }

            OfflineabilityRenderer renderer = offlineability instanceof MessageLite message
                    ? OfflineabilityRenderer.parseFrom(message.toByteArray())
                    : OfflineabilityRenderer.getDefaultInstance();
            if (renderer.getOfflineable()
                    && renderer.getFormatsCount() > 0
                    && !hasLockedFormat(renderer.getFormatsList())) {
                return null;
            }

            Logger.printDebug(() -> "Unlocking offlineability, offlineable: " + renderer.getOfflineable());
            return renderer.toBuilder()
                    .setOfflineable(true)
                    .clearNotOfflineableDialog()
                    .clearFormats()
                    .addAllFormats(unlockedFormats(renderer.getFormatsList()))
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "unlockOfflineability failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called with the response of the offline upsell endpoint, which offers Premium instead of saving the video.
     *
     * @param command  Command of the offline upsell endpoint.
     * @param response Response of the endpoint.
     * @return A response that saves the video instead, or null to keep the original.
     */
    @Nullable
    public static byte[] replaceOfflineUpsell(@Nullable MessageLite command, @Nullable Object response) {
        try {
            if (!isInAppDownloadMode()
                    || command == null
                    || !(response instanceof MessageLite responseMessage)) {
                return null;
            }

            OfflineUpsellResponse upsellResponse = OfflineUpsellResponse.parseFrom(responseMessage.toByteArray());
            if (!upsellResponse.getContent().hasOfflineUpsellRenderer()) {
                return null;
            }

            String videoId = OfflineUpsellCommand.parseFrom(command.toByteArray())
                    .getOfflineUpsellEndpoint().getVideoId();
            if (videoId.isEmpty()) {
                Logger.printDebug(() -> "Offline upsell command has no video id");
                return null;
            }

            Logger.printDebug(() -> "Replacing offline upsell with saving the video: " + videoId);
            return upsellResponse.toBuilder()
                    .clearContent()
                    .setCommand(saveVideoCommand(videoId,
                            upsellResponse.getContent().getOfflineUpsellRenderer().getFormatsList()))
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "replaceOfflineUpsell failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called off the main thread with the player response the app saves a video with.
     * If the server declines to save the video, or allows it but has no formats the app can save,
     * the streams are fetched with another client.
     *
     * @param playerResponse Player response proto of the video.
     * @param saveStoryboards If the saved video needs the storyboards, which the seekbar thumbnails are made of.
     * @return A player response that can be saved, or null to keep the original.
     */
    @Nullable
    public static byte[] replaceDeclinedOfflinePlayerResponse(@Nullable Object playerResponse,
                                                               boolean saveStoryboards) {
        return replaceDeclinedOfflinePlayerResponse(playerResponse, saveStoryboards, null);
    }

    @Nullable
    protected static byte[] replaceDeclinedOfflinePlayerResponse(@Nullable Object playerResponse,
            boolean saveStoryboards, @Nullable BiConsumer<String, OfflineCaptionTracklist.Builder> addCaptions) {
        try {
            if (!isInAppDownloadMode()
                    || !(playerResponse instanceof MessageLite message)) {
                return null;
            }

            OfflinePlayerResponse original = OfflinePlayerResponse.parseFrom(message.toByteArray());
            if (!original.hasOfflineState()) {
                return null;
            }

            String videoId = original.hasVideoDetails()
                    ? original.getVideoDetails().getVideoId()
                    : "";

            final boolean allowed = original.getOfflineState().getActionValue()
                    == OfflineStateAction.OFFLINE_STATE_ACTION_OK_VALUE;
            final int adaptiveFormatsCount = original.getStreamingData().getAdaptiveFormatsCount();
            final int savableFormatsCount = countSavableFormats(original.getStreamingData());
            if (allowed && adaptiveFormatsCount > 0 && savableFormatsCount > 0) {
                if (!videoId.isEmpty()) {
                    SponsorBlockOfflineStorage.fetchAndSaveSegments(videoId);
                }
                return null;
            }
            if (allowed && adaptiveFormatsCount > 0) {
                Logger.printDebug(() -> "Allowed offline player response has no savable formats, replacing: " + videoId);
            }

            if (videoId.isEmpty()) {
                Logger.printDebug(() -> "Declined offline player response has no video id");
                return null;
            }

            StreamingDataRequest.StreamData streams = fetchDownloadStreams(videoId);
            if (streams == null) {
                Logger.printDebug(() -> "No streams to save the video with: " + videoId);
                return null;
            }

            // The declined response lacks the parts the app needs to select the streams to save,
            // such as the player config. The response of the other client is used instead,
            // and only the offline state token, video details and player config are kept from the declined response.
            OfflinePlayerResponse.Builder builder = OfflinePlayerResponse.parseFrom(streams.streamingData()).toBuilder();
            builder.setStreamingData(savableStreamingData(builder.getStreamingData()))
                    .setOfflineState(playableOfflineState(original.getOfflineState().getToken()));

            // The video details of other clients lack the music video type, and YouTube Music
            // then shows a black player background instead of the colors of the album artwork.
            // The video details of the app's own response are kept, including the fields the proto does not declare.
            // YouTube Music declines with only the video id, and fills in the rest of the video details itself.
            VideoDetails details = original.getVideoDetails();
            final int replacementLength = builder.getVideoDetails().getLengthSeconds();
            if (details.getLengthSeconds() <= 0 && replacementLength > 0) {
                details = details.toBuilder().setLengthSeconds(replacementLength).build();
            }
            // YouTube also declines with only the video id, but does not fill in the title and channel,
            // and the minimal miniplayer then has no text while the saved video plays.
            if (!IS_YOUTUBE_MUSIC && details.getTitle().isEmpty()) {
                VideoDetails titleDetails = detailsWithTitle(videoId, builder.getVideoDetails(), streams.client());
                VideoDetails.Builder detailsBuilder = details.toBuilder()
                        .setTitle(titleDetails.getTitle());
                if (details.getOwnerChannelName().isEmpty()) {
                    detailsBuilder.setOwnerChannelName(titleDetails.getOwnerChannelName());
                }
                if (details.getChannelId().isEmpty()) {
                    detailsBuilder.setChannelId(titleDetails.getChannelId());
                }
                details = detailsBuilder.build();
            }
            builder.setVideoDetails(details);
            if (builder.hasCaptions()) {
                builder.setCaptions(srv3Captions(builder.getCaptions(), videoId, addCaptions));
            }

            // Without storyboards the saved video has no seekbar thumbnails, so they are taken from another client.
            if (saveStoryboards && !builder.hasStoryboards()) {
                ByteString storyboards = fetchStoryboards(videoId, streams.client());
                if (storyboards != null) {
                    builder.setStoryboards(storyboards);
                }
            }

            // Without the ExoPlayer config the app only looks at the progressive formats, which are not savable,
            // and the playback speed menu is unavailable.
            // The player config of the app's own response fits the device, so it's kept if there is one.
            OfflinePlayerConfig playerConfig = original.hasPlayerConfig()
                    ? original.getPlayerConfig()
                    : builder.getPlayerConfig();
            PlayerGestureConfig.Builder gestures = playerConfig.getPlayerGestureConfig().toBuilder();
            if (!gestures.hasDownAndOutPortraitAllowed()) {
                gestures.setDownAndOutPortraitAllowed(true);
            }
            if (!gestures.hasDownAndOutLandscapeAllowed()) {
                gestures.setDownAndOutLandscapeAllowed(true);
            }
            builder.setPlayerConfig(playerConfig.toBuilder()
                    .setPlayerGestureConfig(gestures)
                    .setExoPlayerConfig(playerConfig.getExoPlayerConfig().toBuilder()
                            .setUseExoPlayer(true)
                            .setEnableVariableSpeedPlayback(true)));

            SponsorBlockOfflineStorage.fetchAndSaveSegments(videoId);

            Logger.printDebug(() -> "Replaced declined offline player response of: " + videoId
                    + " savable formats: " + countSavableFormats(builder.getStreamingData())
                    + " of: " + builder.getStreamingData().getAdaptiveFormatsCount());
            return builder.build().toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "replaceDeclinedOfflinePlayerResponse failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called off the main thread with the offline state the server gives a saved video when the app
     * refreshes its saved videos, which the server schedules about every 12 hours.
     * The server disables saved videos that need Premium to be saved, such as music videos,
     * and the app then shows an error instead of playing them.
     * The server can also accept a saved video with a lifetime that expires before the app
     * refreshes it again, and then the app shows the video as unavailable.
     *
     * @param offlineState New offline state of a saved video.
     * @return An offline state that keeps the video playable, or null to keep the original.
     */
    @Nullable
    public static byte[] replaceDisabledOfflineState(@Nullable MessageLite offlineState) {
        try {
            if (!isInAppDownloadMode() || offlineState == null) {
                return null;
            }

            OfflineState state = OfflineState.parseFrom(offlineState.toByteArray());
            if (!needsPlayableState(state)) {
                return null;
            }

            String token = state.getToken();
            if (token.isEmpty()) {
                // A state without a token would break the saved video instead of keeping it playable.
                Logger.printDebug(() -> "Offline state without a token, action: " + state.getAction());
                return null;
            }

            Logger.printDebug(() -> "Replacing offline state with action: " + state.getAction()
                    + " lifetime seconds: " + state.getPolicyLifetimeSeconds()
                    + " disabled reason: " + state.getDisabledReason());
            return playableOfflineState(token).toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "replaceDisabledOfflineState failure", ex);
            return null;
        }
    }

    /**
     * @return If the state can make the app show the saved video as unavailable: a non-OK action,
     *         or an OK action with a lifetime shorter than {@link #OFFLINE_POLICY_LIFETIME_SECONDS}.
     */
    private static boolean needsPlayableState(OfflineState state) {
        return state.getAction() != OfflineStateAction.OFFLINE_STATE_ACTION_OK
                || state.getPolicyLifetimeSeconds() < OFFLINE_POLICY_LIFETIME_SECONDS;
    }

    /**
     * Injection point.
     * <p>
     * Called after the player response model is created from the replaced player response.
     *
     * @param playerResponseModel The created model, or null if the app could not parse the replaced player response.
     */
    public static void onOfflinePlayerResponseReplaced(@Nullable Object playerResponseModel) {
        SpoofVideoStreamsPatch.setKeepStreamsOnThread(false);
        if (playerResponseModel == null) {
            Logger.printException(() -> "Could not create the player response model of the replaced player response");
        }
    }

    /**
     * @return Storyboards of the first download client that answers with them, other than the client
     *         whose streams are saved, or null if none does.
     */
    @Nullable
    private static ByteString fetchStoryboards(String videoId, ClientType savedClient) {
        return fetchFromNextClients(videoId, savedClient, "storyboards", playerResponse -> {
            OfflinePlayerResponse response = OfflinePlayerResponse.parseFrom(playerResponse);
            return response.hasStoryboards() ? response.getStoryboards() : null;
        });
    }

    /**
     * The TV clients answer without the title and channel of the video,
     * so they are then taken from another download client. Blocks the calling thread.
     *
     * @param details       Video details of the response the streams are of.
     * @param streamsClient Client of {@link #fetchDownloadStreams(String)}.
     * @return The video details, without a title if no download client answers with one.
     */
    public static VideoDetails detailsWithTitle(String videoId, VideoDetails details, ClientType streamsClient) {
        if (!details.getTitle().isEmpty()) {
            return details;
        }

        VideoDetails otherDetails = fetchFromNextClients(videoId, streamsClient, "video details", playerResponse -> {
            VideoDetails clientDetails = OfflinePlayerResponse.parseFrom(playerResponse).getVideoDetails();
            return clientDetails.getTitle().isEmpty() ? null : clientDetails;
        });
        return otherDetails == null ? details : otherDetails;
    }

    /**
     * Reads a part of a player response.
     */
    interface PlayerResponseReader<T> {
        /**
         * @return The part, or null if the player response does not have it.
         */
        @Nullable
        T read(byte[] playerResponse) throws InvalidProtocolBufferException;
    }

    /**
     * Fetches a part of the player response that the client of the streams answers without.
     * The clients before it are not asked, because they already failed to answer with streams.
     * Blocks the calling thread.
     *
     * @param streamsClient Client of {@link #fetchDownloadStreams(String)}.
     * @param partName      Name of the part in the log.
     * @return The part of the first client that answers with it, or null if none does.
     */
    @Nullable
    static <T> T fetchFromNextClients(String videoId, ClientType streamsClient, String partName,
                                      PlayerResponseReader<T> reader) {
        List<ClientType> nextClients = DOWNLOAD_CLIENTS.subList(
                DOWNLOAD_CLIENTS.indexOf(streamsClient) + 1, DOWNLOAD_CLIENTS.size());
        for (ClientType client : nextClients) {
            try {
                StreamingDataRequest.StreamData streams = StreamingDataRequest.fetchRequestForDownload(
                        videoId, List.of(client), client).getStream();
                if (streams == null) {
                    continue;
                }

                T part = reader.read(streams.streamingData());
                if (part != null) {
                    Logger.printDebug(() -> "Using the " + partName + " of: " + client + " for: " + videoId);
                    return part;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "fetchFromNextClients failure: " + partName + " of: " + client, ex);
            }
        }

        Logger.printDebug(() -> "No client has the " + partName + " of: " + videoId);
        return null;
    }

    /**
     * @return Offline state that keeps a saved video playable, without asking the server again for a long time.
     */
    protected static OfflineState playableOfflineState(String token) {
        return OfflineState.newBuilder()
                .setToken(token)
                .setPolicyLifetimeSeconds(OFFLINE_POLICY_LIFETIME_SECONDS)
                .setAction(OfflineStateAction.OFFLINE_STATE_ACTION_OK)
                .build();
    }

    /**
     * @return A command of the offline video endpoint that saves the video with the formats.
     */
    protected static OfflineCommand saveVideoCommand(String videoId, List<OfflineFormat> formats) {
        OfflineVideoEndpoint endpoint = OfflineVideoEndpoint.newBuilder()
                .setVideoId(videoId)
                .setAction(OfflineVideoAction.OFFLINE_VIDEO_ACTION_ADD)
                .setOfflineability(offlineability(formats))
                .build();
        return OfflineCommand.newBuilder().setOfflineVideoEndpoint(endpoint).build();
    }

    /**
     * @return A command of the offline playlist endpoint that saves the playlist with the formats.
     */
    protected static OfflineCommand savePlaylistCommand(
            String playlistId,
            List<OfflineFormat> formats
    ) {
        String normalizedId = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        OfflinePlaylistEndpoint endpoint = OfflinePlaylistEndpoint.newBuilder()
                .setPlaylistId(normalizedId)
                .setAction(OfflinePlaylistAction.OFFLINE_PLAYLIST_ACTION_ADD)
                .setOfflineability(offlineability(formats))
                .build();
        return OfflineCommand.newBuilder().setOfflinePlaylistEndpoint(endpoint).build();
    }

    /**
     * @return Offlineability that saves with the formats.
     */
    protected static OfflineabilityContainer offlineability(List<OfflineFormat> formats) {
        OfflineabilityRenderer renderer = OfflineabilityRenderer.newBuilder()
                .setOfflineable(true)
                .addAllFormats(unlockedFormats(formats))
                .build();
        return OfflineabilityContainer.newBuilder()
                .setOfflineabilityRenderer(renderer)
                .build();
    }

    protected static boolean hasLockedFormat(List<OfflineFormat> formats) {
        for (OfflineFormat format : formats) {
            if (isLocked(format)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The formats with the Premium formats available, or the default formats if there are none.
     */
    protected static List<OfflineFormat> unlockedFormats(List<OfflineFormat> formats) {
        List<OfflineFormat> unlocked = new ArrayList<>();
        if (formats.isEmpty()) {
            for (int i = 0; i < DEFAULT_FORMAT_TYPES.length; i++) {
                unlocked.add(OfflineFormat.newBuilder()
                        .setName(OfflineFormatLabel.newBuilder().setSimpleText(DEFAULT_FORMAT_LABELS[i]))
                        .setFormatType(DEFAULT_FORMAT_TYPES[i])
                        .setAvailability(OfflineFormatAvailability.OFFLINE_FORMAT_AVAILABILITY_FREE)
                        .build());
            }
            return unlocked;
        }

        for (OfflineFormat format : formats) {
            unlocked.add(isLocked(format)
                    ? format.toBuilder()
                            .setAvailability(OfflineFormatAvailability.OFFLINE_FORMAT_AVAILABILITY_FREE)
                            .build()
                    : format);
        }
        return unlocked;
    }

    /**
     * @param types  Format types to offer, highest first.
     * @param labels Labels of the format types.
     * @return The formats with the types added that the server omitted, sorted highest first,
     * or null if the server already lists every type.
     */
    @Nullable
    protected static List<OfflineFormat> mergeMissingFormatTypes(List<OfflineFormat> formats,
                                                                 OfflineFormatType[] types,
                                                                 String[] labels) {
        boolean hasMissingType = false;
        for (OfflineFormatType type : types) {
            if (indexOfFormatType(formats, type) < 0) {
                hasMissingType = true;
                break;
            }
        }
        if (!hasMissingType) {
            return null;
        }

        List<OfflineFormat> merged = new ArrayList<>(formats.size() + types.length);
        List<OfflineFormat> remaining = new ArrayList<>(formats);
        for (int i = 0; i < types.length; i++) {
            OfflineFormatType type = types[i];
            int index = indexOfFormatType(remaining, type);
            if (index >= 0) {
                merged.add(remaining.remove(index));
            } else {
                merged.add(OfflineFormat.newBuilder()
                        .setName(OfflineFormatLabel.newBuilder().setSimpleText(labels[i]))
                        .setFormatType(type)
                        .setAvailability(OfflineFormatAvailability.OFFLINE_FORMAT_AVAILABILITY_FREE)
                        .build());
            }
        }
        // Types the server gives that are not part of the ladder, such as audio only.
        merged.addAll(remaining);
        return merged;
    }

    private static int indexOfFormatType(List<OfflineFormat> formats, OfflineFormatType type) {
        for (int i = 0; i < formats.size(); i++) {
            if (formats.get(i).getFormatType() == type) {
                return i;
            }
        }
        return -1;
    }

    protected static boolean isLocked(OfflineFormat format) {
        return format.getAvailability() == OfflineFormatAvailability.OFFLINE_FORMAT_AVAILABILITY_PREMIUM_LOCKED;
    }

    protected static int countSavableFormats(OfflineStreamingData streamingData) {
        int count = 0;
        for (OfflineStreamFormat format : streamingData.getAdaptiveFormatsList()) {
            if (format.getOfflineEligible()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Marks the formats the app can save.
     * <p>
     * YouTube Music saves songs with Opus audio like the stock app. When the response has WebM
     * audio, the AAC formats are removed so the app falls back to the Opus format of the chosen
     * download quality. Responses without WebM audio keep their AAC formats.
     */
    protected static OfflineStreamingData savableStreamingData(OfflineStreamingData streamingData) {
        OfflineStreamingData.Builder builder = streamingData.toBuilder();

        boolean saveOpusAudio = false;
        if (IS_YOUTUBE_MUSIC) {
            for (OfflineStreamFormat format : builder.getAdaptiveFormatsList()) {
                if (format.getMimeType().startsWith(UNSAVABLE_AUDIO_MIME_TYPE_PREFIX)) {
                    saveOpusAudio = true;
                    break;
                }
            }
        }

        int removedCount = 0;
        for (int i = builder.getAdaptiveFormatsCount() - 1; i >= 0; i--) {
            OfflineStreamFormat format = builder.getAdaptiveFormats(i);
            String mimeType = format.getMimeType();
            if (saveOpusAudio && mimeType.startsWith("audio/")
                    && !mimeType.startsWith(UNSAVABLE_AUDIO_MIME_TYPE_PREFIX)) {
                builder.removeAdaptiveFormats(i);
                removedCount++;
                continue;
            }
            if (!mimeType.isEmpty()
                    && (saveOpusAudio || !mimeType.startsWith(UNSAVABLE_AUDIO_MIME_TYPE_PREFIX))) {
                builder.setAdaptiveFormats(i, format.toBuilder().setOfflineEligible(true));
            }
        }

        if (removedCount > 0) {
            final int removedCountFinal = removedCount;
            Logger.printDebug(() -> "Saving Opus audio, removed: " + removedCountFinal
                    + " non-WebM audio formats");
        }
        return builder.build();
    }

    private static OfflineCaptions srv3Captions(OfflineCaptions captions, String videoId,
            @Nullable BiConsumer<String, OfflineCaptionTracklist.Builder> addCaptions) {
        OfflineCaptionTracklist.Builder tracklist = captions.getPlayerCaptionsTracklistRenderer().toBuilder();
        for (int i = 0, count = tracklist.getCaptionTracksCount(); i < count; i++) {
            OfflineCaptionTrack track = tracklist.getCaptionTracks(i);
            String baseUrl = track.getBaseUrl().replaceAll("&fmt=[^&]*", "") + CAPTION_URL_FORMAT;
            tracklist.setCaptionTracks(i, track.toBuilder().setBaseUrl(baseUrl));
        }
        if (addCaptions != null) addCaptions.accept(videoId, tracklist);
        return captions.toBuilder().setPlayerCaptionsTracklistRenderer(tracklist).build();
    }
}
