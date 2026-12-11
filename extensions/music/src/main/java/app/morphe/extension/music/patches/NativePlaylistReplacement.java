package app.morphe.extension.music.patches;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

/** Validates and persists target renderers used by playlist display and native queue commands. */
public final class NativePlaylistReplacement {
    static final int MAX_RENDERER = 128 * 1024;
    private static final int WATCH = 48_687_757;
    private static final int NAV = 7, ID = 10;
    private static final int SOURCE = 500_000_031;
    private NativePlaylistReplacement() {}

    static boolean validRenderer(String id, byte[] bytes) {
        if (!GlobalSongMappings.validId(id) || bytes == null || bytes.length == 0 || bytes.length > MAX_RENDERER)
            return false;
        try {
            var row = new ProtoMessage(bytes);
            return id.equals(row.stringField(ID))
                    && id.equals(row.messagePath(NAV, WATCH).stringField(1))
                    && row.messageField(9).isEmpty()
                    && row.messageField(SOURCE).isEmpty();
        } catch (IllegalArgumentException malformed) { return false; }
    }

    static boolean hasMenu(byte[] renderer) {
        if (renderer == null) return false;
        try {
            return !new ProtoMessage(renderer).messagePath(19, 66_439_850).repeatedMessageField(1).isEmpty();
        } catch (IllegalArgumentException malformed) { return false; }
    }

    static String encode(String id, byte[] bytes) {
        return validRenderer(id, bytes) ? Base64.getEncoder().encodeToString(bytes) : null;
    }

    static byte[] decode(String id, String encoded) {
        if (encoded == null || encoded.length() > ((MAX_RENDERER + 2) / 3) * 4) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            return validRenderer(id, bytes) ? bytes : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    /** Standalone B endpoint for the explicit play-single-track action. */
    static byte[] watchAt(byte[] targetRenderer) {
        byte[] watch = new ProtoMessage(targetRenderer).messagePath(NAV, WATCH).serializedBytes();
        return without(watch, 2, 3, 5, 7, 9, 13, 26, 79_857_908);
    }

    /** Reuse the queue's native artwork on playlist layouts with a different renderer. */
    static PlaylistDisplay.Track withNativeArtwork(PlaylistDisplay.Track track, byte[] renderer) {
        if (renderer == null) return track;
        try {
            String artwork = "";
            long width = 0;
            String fallback = track.artwork();
            for (var image : new ProtoMessage(renderer).messageField(3).repeatedMessageField(1)) {
                String url = image.stringField(1);
                if (!ReplacementMetadata.artwork(url)) continue;
                long candidateWidth = image.varintField(2);
                if (candidateWidth > width && candidateWidth <= 512) {
                    width = candidateWidth;
                    artwork = url;
                }
                if (fallback.equals(track.artwork())) fallback = url;
            }
            return new PlaylistDisplay.Track(track.title(), track.artist(),
                    artwork.isEmpty() ? fallback : artwork, track.seconds());
        } catch (IllegalArgumentException malformed) {
            return track;
        }
    }

    static byte[] without(byte[] bytes, int... excluded) {
        return filter(bytes, excluded, false);
    }
    private static byte[] appendFields(byte[] base, byte[] source, int[] fields) {
        byte[] kept = filter(source, fields, true);
        var out = new ByteArrayOutputStream(base.length + kept.length);
        out.write(base, 0, base.length);
        out.write(kept, 0, kept.length);
        return out.toByteArray();
    }
    private static byte[] filter(byte[] bytes, int[] fields, boolean keep) {
        var in = CodedInputStream.newInstance(bytes);
        var out = new ByteArrayOutputStream(bytes.length);
        try {
            while (!in.isAtEnd()) {
                int start = in.getTotalBytesRead();
                int tag = in.readTag();
                boolean match = false;
                for (int field : fields) if (tag >>> 3 == field) { match = true; break; }
                if (!in.skipField(tag)) throw new IllegalArgumentException("Invalid field");
                if (match == keep) out.write(bytes, start, in.getTotalBytesRead() - start);
            }
            return out.toByteArray();
        } catch (IOException malformed) { throw new IllegalArgumentException(malformed); }
    }
    static byte[] appendBytes(byte[] base, int field, byte[] value) {
        try {
            var out = new ByteArrayOutputStream(base.length + value.length + 10);
            out.write(base);
            var coded = CodedOutputStream.newInstance(out);
            coded.writeByteArray(field, value);
            coded.flush();
            return out.toByteArray();
        } catch (IOException impossible) { throw new IllegalArgumentException(impossible); }
    }
}
