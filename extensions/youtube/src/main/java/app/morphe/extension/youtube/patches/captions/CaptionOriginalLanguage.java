/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.patches.ForceOriginalAudioPatch.ORIGINAL_AUDIO_TRACK_ID_SUFFIX;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.normalizeLanguageCode;

import androidx.annotation.Nullable;

import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;

/**
 * Audio languages of a video, from the audio tracks of its caption track list.
 * An audio track ID is the language and a type, such as "en.4" for the original audio.
 */
public final class CaptionOriginalLanguage {
    /**
     * Caption language preference for the original language of the video.
     */
    public static final String VIDEO_LANGUAGE = "video";

    private CaptionOriginalLanguage() {
    }

    static boolean isVideoLanguage(@Nullable String preference) {
        return VIDEO_LANGUAGE.equalsIgnoreCase(preference);
    }

    /**
     * @return Video ID of the url of a caption track, or null if it has none.
     */
    @Nullable
    static String videoId(@Nullable Object track) {
        if (!(track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input)) return null;
        Map<String, String> parameters = AutoTranslateCaptionsPatch.captionParameters(input.patch_getUrl());
        String id = parameters == null ? null : parameters.get("v");
        return VideoInformation.isVideoId(id) ? id : null;
    }

    /**
     * @return Language of the original audio of the video, or null if it is not known.
     */
    @Nullable
    static String originalLanguage(SubtitleManagerInterface manager, @Nullable String videoId) {
        List<String> ids = manager.patch_getCaptionAudioTrackIds();
        if (ids == null) return null;

        String original = null;
        boolean labelled = false;
        for (String id : ids) {
            if (id == null || id.isEmpty()) continue;
            labelled = true;
            if (!id.endsWith(ORIGINAL_AUDIO_TRACK_ID_SUFFIX)) continue;
            String language = trackLanguage(id);
            if (language == null || (original != null && !original.equals(language))) return null;
            original = language;
        }
        if (labelled) return original;
        return ids.size() == 1 ? speechRecognitionLanguage(videoId, manager.patch_getDirectCaptionTracks()) : null;
    }

    /**
     * @return Language of the audio track that is playing, or null if it is not known.
     */
    @Nullable
    static String currentAudioLanguage(SubtitleManagerInterface manager, @Nullable String videoId) {
        String id = manager.patch_getCurrentCaptionAudioTrackId();
        if (id == null) return null;
        if (!id.isEmpty()) return trackLanguage(id);

        List<String> ids = manager.patch_getCaptionAudioTrackIds();
        return ids != null && ids.size() == 1
                ? speechRecognitionLanguage(videoId, manager.patch_getDirectCaptionTracks())
                : null;
    }

    /**
     * @return Language of an audio track ID such as "en.4" or "pt-BR.3", or null if it is not valid.
     */
    @Nullable
    static String trackLanguage(String id) {
        int separator = id.lastIndexOf('.');
        // Language tags are at most 35 characters.
        if (separator <= 0 || separator > 35 || separator == id.length() - 1) return null;
        for (int i = separator + 1; i < id.length(); i++) {
            char character = id.charAt(i);
            if (character < '0' || character > '9') return null;
        }

        String tag = id.substring(0, separator).replace('_', '-');
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag).build();
            String language = locale.getLanguage();
            if (language.length() < 2 || language.length() > 3 || "und".equals(language)
                    || "mul".equals(language) || "zxx".equals(language) || "mis".equals(language)
                    || !locale.getExtensionKeys().isEmpty()) {
                return null;
            }
            return normalizeLanguageCode(locale.toLanguageTag());
        } catch (IllformedLocaleException ex) {
            Logger.printDebug(() -> "Invalid audio track id: " + id, ex);
            return null;
        }
    }

    /**
     * A video with a single audio track that has no ID still has the speech recognition track
     * of its audio. The direct caption tracks are the tracks of that audio track.
     *
     * @return Language of the only speech recognition track, or null if there is not exactly one.
     */
    @Nullable
    static String speechRecognitionLanguage(@Nullable String videoId, @Nullable List<CaptionTrackInterface> tracks) {
        if (videoId == null || tracks == null) return null;

        String language = null;
        for (CaptionTrackInterface item : tracks) {
            if (!(item instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)
                    || !track.patch_getVssId().startsWith("a.")) continue;
            Map<String, String> fields = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            if (language != null || fields == null || !videoId.equals(fields.get("v"))
                    || !"asr".equals(fields.get("kind")) || fields.containsKey("tlang")
                    || CaptionTracks.sourceIdentity(track, fields) == null) return null;
            language = normalizeLanguageCode(track.patch_getLanguageCode());
        }
        return language;
    }
}
