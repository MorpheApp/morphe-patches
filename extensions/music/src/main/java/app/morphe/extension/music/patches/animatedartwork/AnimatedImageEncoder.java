/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import app.morphe.extension.shared.Logger;

/**
 * Turns an artwork video into a small square animated WebP image.
 */
final class AnimatedImageEncoder {

    private static final int IMAGE_SIZE = 320;
    private static final int IMAGE_QUALITY = 70;
    private static final int MAX_FRAMES_PER_SECOND = 15;
    /**
     * A longer video gets a lower frame rate instead of being cut, so it still loops seamlessly.
     */
    private static final int MAX_FRAMES = 150;

    private static final long CODEC_TIMEOUT_US = 10_000;
    /**
     * Frame times are rounded, so a frame can be slightly before the time it is needed.
     */
    private static final long FRAME_TIME_TOLERANCE_US = 5_000;

    private final AnimatedWebpWriter writer = new AnimatedWebpWriter(IMAGE_SIZE, IMAGE_SIZE);
    private final FrameReader frameReader = new FrameReader();
    private final Bitmap bitmap = Bitmap.createBitmap(IMAGE_SIZE, IMAGE_SIZE, Bitmap.Config.ARGB_8888);
    private final ByteArrayOutputStream encodedFrame = new ByteArrayOutputStream();

    /**
     * The last frame, which is written once the time of the next one is known.
     */
    @Nullable
    private byte[] pendingFrame;
    private long pendingFrameTimeUs;
    private int frameCount;

    private AnimatedImageEncoder() {
        // Otherwise each frame also has transparency data.
        bitmap.setHasAlpha(false);
    }

    /**
     * Blocks for a few seconds.
     *
     * @throws InterruptedIOException If the thread is interrupted.
     */
    static byte[] encode(File video) throws IOException {
        try {
            return new AnimatedImageEncoder().encodeVideo(video);
        } catch (IllegalStateException ex) {
            // Includes all exceptions of the codec.
            throw new IOException("Could not decode: " + video, ex);
        }
    }

    private byte[] encodeVideo(File video) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(video.getPath());
            MediaFormat format = selectVideoTrack(extractor);
            final long durationUs = readDurationUs(extractor);

            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec.configure(format, null, null, 0);
            codec.start();
            encodeFrames(extractor, codec, durationUs);

            byte[] image = writer.toByteArray();
            Logger.printDebug(() -> "Encoded " + frameCount + " frames of " + video.getName()
                    + " to " + image.length + " bytes");
            return image;
        } finally {
            if (codec != null) codec.release();
            extractor.release();
        }
    }

    private static MediaFormat selectVideoTrack(MediaExtractor extractor) throws IOException {
        for (int i = 0, count = extractor.getTrackCount(); i < count; i++) {
            MediaFormat format = extractor.getTrackFormat(i);
            String mimeType = format.getString(MediaFormat.KEY_MIME);
            if (mimeType != null && mimeType.startsWith("video/")) {
                extractor.selectTrack(i);
                return format;
            }
        }
        throw new IOException("No video track");
    }

    /**
     * Reads all frame times, as the joined segments of an HLS stream have no duration in the header.
     */
    private static long readDurationUs(MediaExtractor extractor) throws IOException {
        long lastFrameTimeUs = 0;
        int count = 0;
        do {
            lastFrameTimeUs = Math.max(lastFrameTimeUs, extractor.getSampleTime());
            count++;
        } while (extractor.advance());
        if (count < 2 || lastFrameTimeUs == 0) throw new IOException("Video has no frames");

        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
        // The last frame is shown as long as the others.
        return lastFrameTimeUs + lastFrameTimeUs / (count - 1);
    }

    private void encodeFrames(MediaExtractor extractor, MediaCodec codec, long durationUs) throws IOException {
        final long frameIntervalUs = Math.max(1_000_000 / MAX_FRAMES_PER_SECOND, durationUs / MAX_FRAMES);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false;
        boolean outputDone = false;

        while (!outputDone) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();

            if (!inputDone) {
                inputDone = queueInput(extractor, codec);
            }

            final int index = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US);
            if (index < 0) continue;

            outputDone = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            final long timeUs = info.presentationTimeUs;
            if (info.size > 0 && timeUs >= frameCount * frameIntervalUs - FRAME_TIME_TOLERANCE_US) {
                try (Image frame = codec.getOutputImage(index)) {
                    if (frame == null || frame.getFormat() != ImageFormat.YUV_420_888) {
                        throw new IOException("Unsupported frame format of " + codec.getName());
                    }
                    frameReader.read(frame, codec.getOutputFormat(index), bitmap);
                }
                writePendingFrame(timeUs);
                pendingFrame = encodeBitmap();
                pendingFrameTimeUs = timeUs;
                frameCount++;
            }
            codec.releaseOutputBuffer(index, false);
        }

        writePendingFrame(durationUs);
    }

    /**
     * @return If the end of the video was queued.
     */
    private static boolean queueInput(MediaExtractor extractor, MediaCodec codec) {
        final int index = codec.dequeueInputBuffer(CODEC_TIMEOUT_US);
        if (index < 0) return false;

        final int length = extractor.readSampleData(codec.getInputBuffer(index), 0);
        if (length < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            return true;
        }
        codec.queueInputBuffer(index, 0, length, extractor.getSampleTime(), 0);
        extractor.advance();
        return false;
    }

    // The replacement of the WEBP format needs Android 11.
    @SuppressWarnings("deprecation")
    private byte[] encodeBitmap() throws IOException {
        encodedFrame.reset();
        if (!bitmap.compress(Bitmap.CompressFormat.WEBP, IMAGE_QUALITY, encodedFrame)) {
            throw new IOException("Could not encode frame");
        }
        return encodedFrame.toByteArray();
    }

    private void writePendingFrame(long endTimeUs) throws IOException {
        if (pendingFrame == null) return;
        // Rounds the times and not the duration, so the rounding errors do not add up.
        writer.addFrame(pendingFrame, (int) (endTimeUs / 1000 - pendingFrameTimeUs / 1000));
    }

    /**
     * Reads the center square of a decoded frame, scaled down by averaging the pixels.
     */
    private static final class FrameReader {

        private static final int PIXEL_COUNT = IMAGE_SIZE * IMAGE_SIZE;

        private final int[] luma = new int[PIXEL_COUNT];
        private final int[] chromaBlue = new int[PIXEL_COUNT];
        private final int[] chromaRed = new int[PIXEL_COUNT];
        private final int[] pixels = new int[PIXEL_COUNT];
        private final int[] rowSums = new int[IMAGE_SIZE];
        private byte[] row = new byte[0];

        void read(Image frame, MediaFormat format, Bitmap bitmap) {
            Rect crop = frame.getCropRect();
            final int size = Math.min(crop.width(), crop.height());
            final int left = crop.left + (crop.width() - size) / 2;
            final int top = crop.top + (crop.height() - size) / 2;

            // The color planes have half the resolution.
            Image.Plane[] planes = frame.getPlanes();
            scalePlane(planes[0], left, top, size, luma);
            scalePlane(planes[1], left / 2, top / 2, size / 2, chromaBlue);
            scalePlane(planes[2], left / 2, top / 2, size / 2, chromaRed);

            convertToRgb(format);
            bitmap.setPixels(pixels, 0, IMAGE_SIZE, 0, 0, IMAGE_SIZE, IMAGE_SIZE);
        }

        private void scalePlane(Image.Plane plane, int left, int top, int size, int[] output) {
            ByteBuffer buffer = plane.getBuffer();
            final int rowStride = plane.getRowStride();
            final int pixelStride = plane.getPixelStride();
            final int rowLength = (size - 1) * pixelStride + 1;
            if (row.length < rowLength) row = new byte[rowLength];

            for (int y = 0; y < IMAGE_SIZE; y++) {
                final int startRow = y * size / IMAGE_SIZE;
                // A small video is scaled up, where a row can be used more than once.
                final int endRow = Math.max(startRow + 1, (y + 1) * size / IMAGE_SIZE);
                Arrays.fill(rowSums, 0);
                for (int sourceRow = startRow; sourceRow < endRow; sourceRow++) {
                    buffer.position((top + sourceRow) * rowStride + left * pixelStride);
                    buffer.get(row, 0, rowLength);
                    addScaledRow(size, pixelStride);
                }
                for (int x = 0; x < IMAGE_SIZE; x++) {
                    output[y * IMAGE_SIZE + x] = rowSums[x] / (endRow - startRow);
                }
            }
        }

        private void addScaledRow(int size, int pixelStride) {
            for (int x = 0; x < IMAGE_SIZE; x++) {
                final int start = x * size / IMAGE_SIZE;
                final int end = Math.max(start + 1, (x + 1) * size / IMAGE_SIZE);
                int sum = 0;
                for (int i = start; i < end; i++) {
                    sum += row[i * pixelStride] & 0xFF;
                }
                rowSums[x] += sum / (end - start);
            }
        }

        private void convertToRgb(MediaFormat format) {
            // HD video is BT.709 with limited range, unless the video has other values.
            final boolean bt601 = isFormatValue(format, MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_PAL)
                    || isFormatValue(format, MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC);
            final boolean fullRange = isFormatValue(format, MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL);

            final int black = fullRange ? 0 : 16;
            final float lumaScale = fullRange ? 1 : 255f / 219;
            final float chromaScale = fullRange ? 1 : 255f / 224;
            final float redFromRed = (bt601 ? 1.402f : 1.5748f) * chromaScale;
            final float greenFromBlue = (bt601 ? -0.3441f : -0.1873f) * chromaScale;
            final float greenFromRed = (bt601 ? -0.7141f : -0.4681f) * chromaScale;
            final float blueFromBlue = (bt601 ? 1.772f : 1.8556f) * chromaScale;

            for (int i = 0; i < PIXEL_COUNT; i++) {
                final float y = (luma[i] - black) * lumaScale;
                final int blue = chromaBlue[i] - 128;
                final int red = chromaRed[i] - 128;
                pixels[i] = 0xFF000000
                        | toColorValue(y + redFromRed * red) << 16
                        | toColorValue(y + greenFromBlue * blue + greenFromRed * red) << 8
                        | toColorValue(y + blueFromBlue * blue);
            }
        }

        private static boolean isFormatValue(MediaFormat format, String key, int value) {
            return format.containsKey(key) && format.getInteger(key) == value;
        }

        private static int toColorValue(float value) {
            return Math.max(0, Math.min(255, Math.round(value)));
        }
    }
}
