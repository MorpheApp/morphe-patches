/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5664
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.net.Uri;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTag;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTags;

/**
 * The extra tags (xtags) of a stream, which name its audio track.
 * <p>
 * A stream of a video with several audio tracks has tags such as {@code lang=ru} (the language)
 * and {@code acont=dubbed} (the kind of track: original, dubbed, dubbed-auto, descriptive or secondary).
 * Stable volume audio has {@code drc=1}, and the same itag as the stream without it.
 */
public final class AudioTrackTags {
    private static final String LANGUAGE = "lang";
    private static final String CONTENT = "acont";
    private static final String ORIGINAL_CONTENT = "original";
    private static final String STABLE_VOLUME = "drc";
    private static final String URL_TAGS_PARAMETER = "xtags";
    private static final String URL_STABLE_VOLUME_TAG = STABLE_VOLUME + "=1";

    private final Map<String, String> tags;

    private AudioTrackTags(Map<String, String> tags) {
        this.tags = tags;
    }

    /**
     * @param xtags Tags of a stream as the app keeps them: base64url of a {@link StreamTags} message.
     * @throws IllegalArgumentException If the tags are not such a message.
     */
    public static AudioTrackTags parse(@Nullable String xtags) {
        Map<String, String> tags = new LinkedHashMap<>();
        if (xtags != null && !xtags.isEmpty()) {
            try {
                for (StreamTag tag : StreamTags.parseFrom(Base64.getUrlDecoder().decode(xtags)).getTagsList()) {
                    tags.put(tag.getKey(), tag.getValue());
                }
            } catch (InvalidProtocolBufferException ex) {
                throw new IllegalArgumentException("Invalid xtags: " + xtags, ex);
            }
        }
        return new AudioTrackTags(tags);
    }

    /**
     * @return The language of the audio track, such as {@code ru}, {@code en-US} or {@code zh-Hans}, or null.
     */
    @Nullable
    public String getLanguage() {
        return tags.get(LANGUAGE);
    }

    /**
     * @param language Language such as {@code ru}, {@code pt-BR} or {@code zh-Hans}.
     * @return If the audio track is of the language. A language without a region or script matches every
     *         region and script of it, otherwise only the same region or script, or a track without one.
     */
    public boolean isLanguage(String language) {
        String trackLanguage = getLanguage();
        if (trackLanguage == null) {
            return false;
        }
        // Locale also matches the old and the new code of a language, such as "iw" and "he".
        Locale track = Locale.forLanguageTag(trackLanguage);
        Locale wanted = Locale.forLanguageTag(language.replace('_', '-'));
        if (wanted.getLanguage().isEmpty() || !wanted.getLanguage().equals(track.getLanguage())) {
            return false;
        }
        String wantedVariant = wanted.getScript() + wanted.getCountry();
        String trackVariant = track.getScript() + track.getCountry();
        return wantedVariant.isEmpty() || trackVariant.isEmpty() || wantedVariant.equals(trackVariant);
    }

    /**
     * @return If the track is the original audio of the video. The only track of a video usually has no tags,
     *         and is then not known to be the original.
     */
    public boolean isOriginal() {
        return ORIGINAL_CONTENT.equals(tags.get(CONTENT));
    }

    /**
     * @return How much the track is wanted among the tracks of its language, higher is better:
     *         the original first, then a human dub, then an automatic dub, and the descriptive
     *         audio (which narrates the picture) last.
     */
    public int getContentRank() {
        String content = tags.get(CONTENT);
        if (content == null) {
            return 4; // Usually the only track of the language.
        }
        return switch (content) {
            case ORIGINAL_CONTENT -> 5;
            case "dubbed" -> 3;
            case "dubbed-auto" -> 2;
            case "descriptive" -> 0;
            default -> 1;
        };
    }

    public boolean isStableVolume() {
        return tags.containsKey(STABLE_VOLUME);
    }

    /**
     * Stable volume audio is quieter, and the other audio stream of the same quality is used instead.
     *
     * @return If the stream is stable volume audio, by the tags in its url, such as {@code xtags=drc=1:lang=en}.
     */
    public static boolean isStableVolume(Format format) {
        if (!format.getMimeType().startsWith("audio/")) {
            return false;
        }
        @Nullable String xtags = Uri.parse(format.getUrl()).getQueryParameter(URL_TAGS_PARAMETER);
        if (xtags == null) {
            return false;
        }
        for (String tag : xtags.split(":")) {
            if (tag.equals(URL_STABLE_VOLUME_TAG)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The tags for the logs, such as {@code acont=dubbed lang=ru}.
     */
    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> tag : tags.entrySet()) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(tag.getKey()).append('=').append(tag.getValue());
        }
        return builder.toString();
    }
}
