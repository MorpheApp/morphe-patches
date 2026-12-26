/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.patches.BaseVideoInformation.isVideoId;

import static app.morphe.extension.shared.patches.ForceOriginalAudioPatch.ORIGINAL_AUDIO_TRACK_ID_SUFFIX;
import static app.morphe.extension.youtube.patches.captions.CaptionLanguage.normalizeLanguageCode;

import androidx.annotation.Nullable;

import java.util.IllformedLocaleException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.VideoFormat;
import app.morphe.extension.youtube.settings.Settings;

/** Original audio language from the same video response as the adaptive stream catalog. */
public final class CaptionOriginalLanguage {
    /** Added to the native format alongside the existing VideoFormat interface. */
    public interface Format {
        @Nullable String patch_getCaptionAudioTrackId();
        boolean patch_isCaptionAudioAutoDubbed();
    }

    enum Evidence {
        NO_TRACK_IDS, NO_ORIGINAL_TRACK_ID, AUTO_DUB_FLAG, INVALID_LANGUAGE, CONFLICTING_LANGUAGES, VERIFIED,
        READ_ERROR
    }

    record Resolution(@Nullable String language, Evidence evidence) {}

    private CaptionOriginalLanguage() {}

    public static boolean isPatchIncluded() {
        return false; // Modified during patching on supported versions.
    }

    /** Observes already loaded format metadata and leaves the catalog unchanged. */
    public static List<VideoFormat.FormatInterface> onFormats(
            String videoId, List<VideoFormat.FormatInterface> formats) {
        if (!CaptionsActive.captions()) return formats;
        final boolean originalSecondary = CaptionLanguage.isVideoLanguage(Settings.SECONDARY_CAPTION_LANGUAGE.get());
        // The player menu can enable bilingual captions after the formats have been read.
        final boolean usedForSelection = CaptionLanguageChoices.wantsOriginalLanguage() || originalSecondary;
        boolean usedForKnownAudio = !Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty();
        boolean trace = CaptionPlaybackTrace.enabled();
        if (!usedForSelection && !usedForKnownAudio && !trace) return formats;
        Resolution resolution;
        try {
            resolution = fromFormats(formats);
        } catch (Exception ex) {
            resolution = new Resolution(null, Evidence.READ_ERROR);
            Logger.printException(() -> "onFormats original caption language failure", ex);
        }
        if (trace) CaptionPlaybackTrace.audioCatalog(formats.size(), resolution.language(), resolution.evidence());
        if (!usedForSelection && !usedForKnownAudio) return formats;
        boolean changed = Catalog.record(videoId, resolution);
        if (changed && usedForKnownAudio) KnownCaptionLanguages.onAudioCatalogChanged(videoId);
        if (Logger.isDebugEnabled()) {
            Evidence evidence = resolution.evidence();
            String effectiveLanguage = forVideo(videoId);
            Logger.printDebug(() -> "Original caption language evidence=" + evidence + " effective=" + effectiveLanguage);
        }
        if (changed && originalSecondary && CaptionChannelMemory.isBilingualEnabledForVideo(videoId)) {
            var owner = CaptionTracks.selectionForVideo(videoId);
            if (owner == null) return formats;
            Utils.runOnMainThread(() -> {
                if (CaptionChannelMemory.isBilingualEnabledForVideo(videoId)
                        && CaptionLanguage.isVideoLanguage(Settings.SECONDARY_CAPTION_LANGUAGE.get())) {
                    CaptionTracks.refreshCaptionSelection(owner);
                }
            });
        }
        return formats;
    }

    static Resolution fromFormats(List<?> formats) {
        String original = null;
        String previousId = null;
        boolean hasTrackId = false;
        boolean unlabelledDub = false;
        for (Object item : formats) {
            if (!(item instanceof Format format)) continue;
            String id = format.patch_getCaptionAudioTrackId();
            if (id == null || id.isEmpty()) {
                unlabelledDub |= format.patch_isCaptionAudioAutoDubbed();
                continue;
            }
            hasTrackId = true;
            if (!id.endsWith(ORIGINAL_AUDIO_TRACK_ID_SUFFIX)) continue;
            if (format.patch_isCaptionAudioAutoDubbed()) return new Resolution(null, Evidence.AUTO_DUB_FLAG);
            if (id.equals(previousId)) continue;
            String language = languageFromOriginalId(id);
            if (language == null) return new Resolution(null, Evidence.INVALID_LANGUAGE);
            if (original != null && !original.equals(language)) return new Resolution(null, Evidence.CONFLICTING_LANGUAGES);
            original = language;
            previousId = id;
        }
        if (original != null) return new Resolution(original, Evidence.VERIFIED);
        if (hasTrackId) return new Resolution(null, Evidence.NO_ORIGINAL_TRACK_ID);
        return new Resolution(null, unlabelledDub ? Evidence.AUTO_DUB_FLAG : Evidence.NO_TRACK_IDS);
    }

    @Nullable
    private static String languageFromOriginalId(String id) {
        String tag = id.substring(0, id.length() - ORIGINAL_AUDIO_TRACK_ID_SUFFIX.length());
        if (tag.length() > 35) return null;
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag).build();
            String language = locale.getLanguage();
            if (language.length() < 2 || language.length() > 3
                    || "und".equals(language) || "mul".equals(language) || "zxx".equals(language)
                    || "mis".equals(language) || !locale.getExtensionKeys().isEmpty()) return null;
            return normalizeLanguageCode(locale.toLanguageTag());
        } catch (IllformedLocaleException ex) {
            Logger.printDebug(() -> "Invalid original caption language tag");
            return null;
        }
    }

    @Nullable
    static String videoId(@Nullable Object track) {
        if (!(track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input)) return null;
        Map<String, String> parameters = AutoTranslateCaptionsPatch.captionParameters(input.patch_getUrl());
        String id = parameters == null ? null : parameters.get("v");
        return isVideoId(id) ? id : null;
    }

    @Nullable
    static String secondaryVideoId(@Nullable Object track, String preference,
            PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        // YouTube can offer translation even when the current audio has no default caption track.
        if (track == null && CaptionLanguage.isVideoLanguage(preference)) {
            track = manager.patch_getCaptionTranslationSource();
        }
        return videoId(track);
    }

    @Nullable
    static String forVideo(@Nullable String videoId) {
        return videoId == null ? null : Catalog.get(videoId);
    }

    @Nullable
    static String forSecondaryCaption(@Nullable String videoId,
                                      @Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        if (videoId == null) return null;
        // A single unlabelled audio association belongs to the calling manager, not the video.
        String verified = Catalog.get(videoId);
        return verified != null || manager == null ? verified : associatedAudioAsr(videoId, manager);
    }

    @Nullable
    static String associatedAudioAsr(String videoId, PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        return Catalog.allowsAssociatedAsr(videoId) && manager.patch_hasSingleUnlabelledCaptionAudio()
                ? singleAssociatedAsr(videoId, manager.patch_getDirectCaptionTracks()) : null;
    }

    /** Direct tracks are the native list for the sole audio entry. Accept one validated ASR source. */
    @Nullable
    static String singleAssociatedAsr(String videoId,
            @Nullable List<PreferredCaptionLanguagePatch.CaptionTrackInterface> tracks) {
        if (tracks == null) return null;
        String language = null;
        for (var item : tracks) {
            if (!(item instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)
                    || track.patch_getVssId() == null || !track.patch_getVssId().startsWith("a.")) continue;
            Map<String, String> fields = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            if (language != null || fields == null || !videoId.equals(fields.get("v"))
                    || !"asr".equals(fields.get("kind")) || fields.containsKey("tlang")
                    || AutoTranslateCaptionsPatch.sourceIdentity(track, fields) == null) return null;
            language = normalizeLanguageCode(track.patch_getLanguageCode());
        }
        return language;
    }

    static final class Catalog {
        private static final int CAPACITY = 16;
        private static final Map<String, Resolution> languages = new LinkedHashMap<>();

        /** Returns whether language evidence or the secondary fallback eligibility changed. */
        static synchronized boolean record(@Nullable String videoId, @Nullable Resolution resolution) {
            if (!isVideoId(videoId)) return false;
            Resolution previous = languages.remove(videoId);
            if (resolution == null) return previous != null;
            Resolution current = resolution;
            if (previous != null) {
                if (previous.equals(resolution) || previous.evidence() == Evidence.CONFLICTING_LANGUAGES
                        || (!incomplete(previous.evidence()) && incomplete(resolution.evidence()))) current = previous;
                else if (resolution.language() != null && previous.language() != null) {
                    current = new Resolution(null, Evidence.CONFLICTING_LANGUAGES);
                }
            }
            languages.put(videoId, current);
            if (languages.size() > CAPACITY) languages.remove(languages.keySet().iterator().next());
            return !current.equals(previous);
        }

        private static boolean incomplete(Evidence evidence) {
            return evidence == Evidence.NO_TRACK_IDS || evidence == Evidence.NO_ORIGINAL_TRACK_ID
                    || evidence == Evidence.READ_ERROR;
        }

        @Nullable
        static synchronized String get(String videoId) {
            Resolution entry = languages.get(videoId);
            return entry == null ? null : entry.language();
        }

        static synchronized String evidence(String videoId) {
            Resolution entry = languages.get(videoId);
            return entry == null ? "unknown" : entry.evidence().name();
        }

        static synchronized boolean allowsAssociatedAsr(String videoId) {
            Resolution entry = languages.get(videoId);
            return entry != null && entry.evidence() == Evidence.NO_TRACK_IDS;
        }
    }
}
