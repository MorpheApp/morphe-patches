/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6095
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import java.nio.ByteBuffer;

/**
 * What the first bytes of a coded frame of the video tell about it.
 * <p>
 * A scene cut is coded as a key frame in most videos, and a video has only a few key frames a minute
 * that are no cut. The size of a frame alone tells a cut far worse.
 */
final class CodedFrame {
    /** A codec whose frames are not read here. */
    static final int UNKNOWN = 0;
    static final int OTHER = 1;
    /** A frame that does not build on the frames before it. */
    static final int KEY = 2;

    private static final String VP9 = "video/x-vnd.on2.vp9";
    private static final String AV1 = "video/av01";
    private static final String AVC = "video/avc";
    private static final String HEVC = "video/hevc";
    /** How far into an AV1 frame the unit with the kind of the frame is looked for. */
    private static final int AV1_BYTES_READ = 64;
    /** How far into an AVC/HEVC frame NAL units are scanned (past AUD/SEI/SPS/PPS headers). */
    private static final int NAL_BYTES_READ = 256;

    private CodedFrame() {
    }

    static boolean canRead(String mime) {
        return VP9.equals(mime) || AV1.equals(mime) || AVC.equals(mime) || HEVC.equals(mime);
    }

    /**
     * @param data The coded frame, read with absolute positions only.
     */
    static int kind(String mime, ByteBuffer data, int offset, int size) {
        if (size < 2 || offset < 0 || offset + size > data.limit()) return UNKNOWN;
        if (VP9.equals(mime)) return vp9(data, offset);
        if (AV1.equals(mime)) return av1(data, offset, size);
        if (AVC.equals(mime)) return avc(data, offset, size);
        if (HEVC.equals(mime)) return hevc(data, offset, size);
        return UNKNOWN;
    }

    /**
     * The uncompressed header: frame marker (2 bits), profile (2 bits, and a reserved bit for
     * profile 3), show_existing_frame, frame_type (0 is a key frame).
     */
    private static int vp9(ByteBuffer data, int offset) {
        final int bits = (data.get(offset) & 0xFF) << 8 | (data.get(offset + 1) & 0xFF);
        if (bits >> 14 != 2) return UNKNOWN;
        final int profile = ((bits >> 12) & 1) << 1 | ((bits >> 13) & 1);
        final int showExisting = profile == 3 ? 10 : 11;
        if (((bits >> showExisting) & 1) != 0) return OTHER;
        return ((bits >> (showExisting - 1)) & 1) == 0 ? KEY : OTHER;
    }

    /**
     * The units of the frame, each with a header byte (type in bits 3 to 6, extension flag,
     * size flag) and a size. A sequence header comes with a key frame. A frame header starts with
     * show_existing_frame and frame_type (2 bits, 0 is a key frame).
     */
    private static int av1(ByteBuffer data, int offset, int size) {
        final int end = offset + Math.min(size, AV1_BYTES_READ);
        int at = offset;
        while (at < end) {
            final int header = data.get(at) & 0xFF;
            // The forbidden bit, or a unit without a size.
            if ((header & 0x80) != 0 || (header & 0x02) == 0) return UNKNOWN;
            final int type = (header >> 3) & 0xF;
            at += 1 + ((header >> 2) & 1);
            long length = 0;
            for (int shift = 0; at < end && shift < 35; shift += 7) {
                final int part = data.get(at++) & 0xFF;
                length |= (long) (part & 0x7F) << shift;
                if ((part & 0x80) == 0) break;
            }
            if (type == 1) return KEY;
            if (type == 3 || type == 6) {
                if (at >= end) return OTHER;
                final int start = data.get(at) & 0xFF;
                return (start & 0x80) == 0 && ((start >> 5) & 3) == 0 ? KEY : OTHER;
            }
            if (length > AV1_BYTES_READ) return OTHER;
            at += (int) length;
        }
        return OTHER;
    }

    /**
     * H.264/AVC NAL units in Annex-B (00 00 01 / 00 00 00 01 start codes) or 4-byte length-prefixed
     * AVCC format. NAL type 5 is an IDR key frame; type 1 is a non-IDR coded slice; type 7 is SPS.
     */
    private static int avc(ByteBuffer data, int offset, int size) {
        final int scanEnd = offset + Math.min(size, NAL_BYTES_READ);
        if (hasAnnexBStartCode(data, offset, scanEnd)) {
            boolean sawSps = false;
            int at = offset;
            while (at + 3 < scanEnd) {
                final int headerPos = findNextAnnexBNal(data, at, scanEnd);
                if (headerPos < 0) break;
                final int header = data.get(headerPos) & 0xFF;
                if ((header & 0x80) != 0) return UNKNOWN;
                final int nalType = header & 0x1F;
                if (nalType == 5) return KEY;
                if (nalType == 1) return OTHER;
                if (nalType == 7) sawSps = true;
                at = headerPos + 1;
            }
            return sawSps ? KEY : OTHER;
        }
        // Fallback: 4-byte big-endian AVCC length-prefixed NAL units.
        final int fullEnd = offset + size;
        boolean sawSps = false;
        int at = offset;
        while (at + 5 <= fullEnd && at < scanEnd) {
            final int nalLen = ((data.get(at) & 0xFF) << 24)
                    | ((data.get(at + 1) & 0xFF) << 16)
                    | ((data.get(at + 2) & 0xFF) << 8)
                    | (data.get(at + 3) & 0xFF);
            if (nalLen <= 0 || nalLen > fullEnd - (at + 4)) return UNKNOWN;
            final int header = data.get(at + 4) & 0xFF;
            if ((header & 0x80) != 0) return UNKNOWN;
            final int nalType = header & 0x1F;
            if (nalType == 5) return KEY;
            if (nalType == 1) return OTHER;
            if (nalType == 7) sawSps = true;
            at += 4 + nalLen;
        }
        return sawSps ? KEY : OTHER;
    }

    /**
     * H.265/HEVC NAL units in Annex-B format. NAL types 16..21 are IRAP (BLA/IDR/CRA) key frames;
     * types 0..9 are non-IRAP trailing/leading coded slices; types 32..34 are VPS/SPS/PPS.
     */
    private static int hevc(ByteBuffer data, int offset, int size) {
        final int scanEnd = offset + Math.min(size, NAL_BYTES_READ);
        if (!hasAnnexBStartCode(data, offset, scanEnd)) return UNKNOWN;
        boolean sawVpsOrSps = false;
        int at = offset;
        while (at + 3 < scanEnd) {
            final int headerPos = findNextAnnexBNal(data, at, scanEnd);
            if (headerPos < 0) break;
            final int header = data.get(headerPos) & 0xFF;
            if ((header & 0x80) != 0) return UNKNOWN;
            final int nalType = (header >> 1) & 0x3F;
            if (nalType >= 16 && nalType <= 21) return KEY;
            if (nalType <= 9) return OTHER;
            if (nalType == 32 || nalType == 33) sawVpsOrSps = true;
            at = headerPos + 1;
        }
        return sawVpsOrSps ? KEY : OTHER;
    }

    private static boolean hasAnnexBStartCode(ByteBuffer data, int offset, int end) {
        if (offset + 3 >= end) return false;
        final int b0 = data.get(offset) & 0xFF;
        final int b1 = data.get(offset + 1) & 0xFF;
        final int b2 = data.get(offset + 2) & 0xFF;
        if (b0 == 0 && b1 == 0 && b2 == 1) return true;
        return offset + 4 < end && b0 == 0 && b1 == 0 && b2 == 0 && (data.get(offset + 3) & 0xFF) == 1;
    }

    private static int findNextAnnexBNal(ByteBuffer data, int from, int end) {
        for (int i = from; i + 3 < end; i++) {
            if ((data.get(i) & 0xFF) == 0 && (data.get(i + 1) & 0xFF) == 0) {
                final int b2 = data.get(i + 2) & 0xFF;
                if (b2 == 1) return i + 3;
                if (b2 == 0 && i + 4 < end && (data.get(i + 3) & 0xFF) == 1) return i + 4;
            }
        }
        return -1;
    }
}
