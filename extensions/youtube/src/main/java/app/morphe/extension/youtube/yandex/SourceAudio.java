/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerResponse;
import app.morphe.extension.shared.patches.AudioTrackTags;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;
import app.morphe.extension.shared.patches.StreamDownloader;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest.StreamData;

/**
 * The original audio of a video, which Yandex needs to translate a video for the first time.
 */
final class SourceAudio {

    private static final String ORIGINAL_TRACK_SUFFIX = ".4";
    private static final String TEMP_FILE_PREFIX = "morphe_yandex_";
    private static final String TEMP_FILE_SUFFIX = ".audio";

    interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes) throws IOException;
    }

    private SourceAudio() {
    }

    /**
     * Blocks the calling thread. The caller deletes the file.
     */
    static File download(String videoId, ProgressListener listener) throws IOException {
        IOException failure = new IOException("No client has the audio of: " + videoId);
        // The streams of a client can be refused while those of the next client work.
        for (ClientType client : BaseInAppDownloadsPatch.DOWNLOAD_CLIENTS) {
            StreamData streams = StreamingDataRequest.fetchRequestForDownload(
                    videoId, List.of(client), client).getStream();
            if (streams == null) {
                continue;
            }
            Format format = pickSmallestOriginal(PlayerResponse.parseFrom(streams.streamingData())
                    .getStreamingData().getAdaptiveFormatsList());
            if (format == null) {
                Logger.printDebug(() -> "No original audio from: " + client);
                continue;
            }

            final long length = format.getContentLength();
            File file = File.createTempFile(TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX, Utils.getContext().getCacheDir());
            boolean complete = false;
            try {
                long[] downloaded = {0};
                StreamDownloader.download(format.getUrl(), client.getUserAgent(), length, file, count -> {
                    downloaded[0] += count;
                    listener.onProgress(downloaded[0], length);
                });
                complete = true;
                return file;
            } catch (StreamDownloader.CanceledException ex) {
                throw ex;
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not download the audio with: " + client, ex);
                failure = ex;
            } finally {
                if (!complete) {
                    delete(file);
                }
            }
        }
        throw failure;
    }

    static void delete(File file) {
        if (!file.delete()) {
            Logger.printInfo(() -> "Could not delete: " + file);
        }
    }

    /**
     * A dub is never used, as its translation would be given to everybody who watches the video with Yandex.
     *
     * @return The smallest audio, which is enough to recognize speech, or null if there is none.
     */
    @Nullable
    static Format pickSmallestOriginal(List<Format> formats) {
        Format smallest = null;
        for (Format format : formats) {
            if (!format.getMimeType().startsWith("audio/")
                    || format.getUrl().isEmpty() || format.getContentLength() <= 0
                    || !isOriginal(format.getAudioTrack().getId())
                    || AudioTrackTags.isStableVolume(format)) {
                continue;
            }
            if (smallest == null || format.getContentLength() < smallest.getContentLength()) {
                smallest = format;
            }
        }
        return smallest;
    }

    static boolean isOriginal(String trackId) {
        // Videos with a single audio track do not name it.
        return trackId.isEmpty() || trackId.endsWith(ORIGINAL_TRACK_SUFFIX);
    }
}
