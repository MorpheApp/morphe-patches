/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/4847
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The extra tags (xtags) of a stream, which name its audio track.
 * <p>
 * A stream of a video with several audio tracks has tags such as {@code lang=ru} (the language)
 * and {@code acont=original} (the kind of track: original, dubbed, dubbed-auto, descriptive, secondary).
 * The tags come in one of two forms:
 * <ul>
 *     <li>as in the stream URLs: {@code acont=dubbed:lang=ru}</li>
 *     <li>as in the player response: base64url of a protobuf message with one repeated field 1,
 *         each a pair of a key (field 1) and a value (field 2), for example {@code CggKA2RyYxIBMQ}
 *         is {@code drc=1}.</li>
 * </ul>
 */
public final class AudioTrackTags {

    public static final String LANGUAGE = "lang";
    public static final String CONTENT = "acont";

    private AudioTrackTags() {
    }

    /**
     * @return The tags of the stream, empty if there are none.
     * @throws IllegalArgumentException If the tags are in neither form.
     */
    public static Map<String, String> parse(@Nullable String xtags) {
        Map<String, String> tags = new LinkedHashMap<>();
        if (xtags == null || xtags.isEmpty()) {
            return tags;
        }
        if (isKeyValueText(xtags)) {
            for (String pair : xtags.split(":")) {
                final int split = pair.indexOf('=');
                if (split > 0) {
                    tags.put(pair.substring(0, split), pair.substring(split + 1));
                }
            }
            return tags;
        }
        readPairs(decodeBase64(xtags), tags);
        return tags;
    }

    /**
     * @return The language of the audio track of the stream, such as {@code ru} or {@code en-US}, or null.
     */
    @Nullable
    public static String language(@Nullable String xtags) {
        String language = parse(xtags).get(LANGUAGE);
        return language == null || language.isEmpty() ? null : language;
    }

    /**
     * @param preferred Preferred language, such as {@code ru}, {@code ru-RU} or {@code ru_RU}.
     * @return If the language of a track is the preferred language. A preferred language without
     *         a region matches every region of the language, a preferred language with a region
     *         matches that region or a track without a region.
     */
    public static boolean matchesLanguage(@Nullable String language, @Nullable String preferred) {
        String track = normalize(language);
        String wanted = normalize(preferred);
        if (track.isEmpty() || wanted.isEmpty()) {
            return false;
        }
        if (track.equals(wanted)) {
            return true;
        }
        String trackBase = baseLanguage(track);
        String wantedBase = baseLanguage(wanted);
        if (!trackBase.equals(wantedBase)) {
            return false;
        }
        // "ru" matches "ru-RU"; "ru-RU" matches "ru", but not "ru-UA".
        return wanted.equals(wantedBase) || track.equals(trackBase);
    }

    /**
     * @return How much a track of the preferred language is wanted, higher is better:
     *         the original track first, then a human dub, then an automatic dub, the descriptive
     *         audio (which narrates the picture) last.
     */
    public static int contentRank(@Nullable String xtags) {
        String content = parse(xtags).get(CONTENT);
        if (content == null) {
            return 3; // A track without the tag is usually the only track of the language.
        }
        return switch (content) {
            case "original" -> 4;
            case "dubbed" -> 2;
            case "dubbed-auto" -> 1;
            case "descriptive" -> -1;
            default -> 0;
        };
    }

    /**
     * @return The tags as text for the logs, such as {@code lang=ru acont=dubbed}, or {@code -}.
     */
    public static String describe(@Nullable String xtags) {
        Map<String, String> tags = parse(xtags);
        if (tags.isEmpty()) {
            return "-";
        }
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> tag : tags.entrySet()) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(tag.getKey()).append('=').append(tag.getValue());
        }
        return builder.toString();
    }

    private static String normalize(@Nullable String language) {
        return language == null
                ? ""
                : language.trim().replace('_', '-').toLowerCase(Locale.ROOT);
    }

    private static String baseLanguage(String language) {
        final int split = language.indexOf('-');
        return split < 0 ? language : language.substring(0, split);
    }

    /**
     * @return If the tags are in the URL form ("key=value" pairs). Base64 can only end with '=' (padding).
     */
    private static boolean isKeyValueText(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '=') {
            end--;
        }
        return text.lastIndexOf('=', end - 1) > 0;
    }

    private static byte[] decodeBase64(String text) {
        String base64 = text.trim().replace('+', '-').replace('/', '_');
        int end = base64.length();
        while (end > 0 && base64.charAt(end - 1) == '=') {
            end--;
        }
        base64 = base64.substring(0, end);
        return Base64.getUrlDecoder().decode(base64);
    }

    /**
     * Reads the pairs of field 1 of the message.
     */
    private static void readPairs(byte[] bytes, Map<String, String> tags) {
        int[] position = {0};
        while (position[0] < bytes.length) {
            final long key = readVarint(bytes, position);
            final int field = (int) (key >>> 3);
            final int wireType = (int) (key & 7);
            if (wireType == 2) {
                final int length = (int) readVarint(bytes, position);
                checkLength(bytes, position[0], length);
                if (field == 1) {
                    readPair(bytes, position[0], position[0] + length, tags);
                }
                position[0] += length;
            } else {
                skip(bytes, position, wireType);
            }
        }
    }

    private static void readPair(byte[] bytes, int start, int end, Map<String, String> tags) {
        String pairKey = null;
        String pairValue = "";
        int[] position = {start};
        while (position[0] < end) {
            final long key = readVarint(bytes, position);
            final int field = (int) (key >>> 3);
            final int wireType = (int) (key & 7);
            if (wireType == 2) {
                final int length = (int) readVarint(bytes, position);
                checkLength(bytes, position[0], length);
                if (position[0] + length > end) {
                    throw new IllegalArgumentException("Pair overruns its message");
                }
                String text = new String(bytes, position[0], length, StandardCharsets.UTF_8);
                if (field == 1) {
                    pairKey = text;
                } else if (field == 2) {
                    pairValue = text;
                }
                position[0] += length;
            } else {
                skip(bytes, position, wireType);
            }
        }
        if (pairKey != null && !pairKey.isEmpty()) {
            tags.put(pairKey, pairValue);
        }
    }

    private static long readVarint(byte[] bytes, int[] position) {
        long result = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (position[0] >= bytes.length) {
                throw new IllegalArgumentException("Truncated varint");
            }
            final byte b = bytes[position[0]++];
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
        }
        throw new IllegalArgumentException("Malformed varint");
    }

    private static void skip(byte[] bytes, int[] position, int wireType) {
        switch (wireType) {
            case 0 -> readVarint(bytes, position);
            case 1 -> position[0] += 8;
            case 5 -> position[0] += 4;
            default -> throw new IllegalArgumentException("Unsupported wire type " + wireType);
        }
        if (position[0] > bytes.length) {
            throw new IllegalArgumentException("Truncated field");
        }
    }

    private static void checkLength(byte[] bytes, int position, int length) {
        if (length < 0 || position + length > bytes.length) {
            throw new IllegalArgumentException("Length out of range");
        }
    }
}
