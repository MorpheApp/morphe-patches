/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.captionParameters;
import static app.morphe.extension.youtube.patches.captions.CaptionLanguage.getLanguageKey;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.shared.requests.Requester;

/** One source in the independent player response. The signed URL stays in process. */
record TranscriptExportSource(CaptionTrackRequest.Track track, String name, String variant, @Nullable String target) {
    private static final Pattern TAG = Pattern.compile("[a-zA-Z]{2,8}(-[a-zA-Z0-9]{1,8})*");

    String label() {
        String label = trackName(track);
        if (!name().isEmpty()) label += " · " + name();
        if (!variant().isEmpty()) label += " · " + variant();
        if (target() == null) return label;
        String target = Locale.forLanguageTag(target()).getDisplayName(Requester.getAppLocale());
        return str("morphe_export_transcript_translation", target, label);
    }

    /**
     * @return Name of the track language in the app language, such as "English (auto-generated)".
     */
    static String trackName(CaptionTrackRequest.Track track) {
        Locale appLocale = Requester.getAppLocale();
        String language = Locale.forLanguageTag(track.languageCode()).getDisplayName(appLocale);
        if (language.isEmpty()) {
            language = track.languageCode();
        } else {
            // Such as "español", which the app shows as "Español".
            language = language.substring(0, 1).toUpperCase(appLocale) + language.substring(1);
        }
        return track.automatic()
                ? str("morphe_copy_transcript_auto_generated", language)
                : language;
    }

    String url() {
        return target == null ? track.url() : track.url() + "&tlang=" + target;
    }

    /** The preferred language orders choices. A click confirms a concrete track and optional translation. */
    static List<TranscriptExportSource> choices(String video, CaptionTrackRequest.Captions catalog,
                                                @Nullable String preferred) {
        List<TranscriptExportSource> sources = new ArrayList<>();
        TranscriptExportSource defaultSource = null;
        TranscriptExportSource best = null;
        int bestRank = 0;
        for (int i = 0; i < catalog.tracks().size(); i++) {
            var track = catalog.tracks().get(i);
            Map<String, String> fields = captionParameters(track.url());
            if (fields == null || !video.equals(fields.get("v")) || track.url().indexOf('#') >= 0
                    || !TAG.matcher(track.languageCode()).matches()
                    || !TAG.matcher(fields.getOrDefault("lang", "")).matches()
                    || !CaptionLanguage.normalizeLanguageCode(track.languageCode()).equals(
                            CaptionLanguage.normalizeLanguageCode(fields.get("lang")))
                    || fields.containsKey("tlang")) continue;
            String kind = fields.getOrDefault("kind", "");
            if (!(track.automatic() ? "asr".equals(kind) : kind.isEmpty())) continue;
            var source = new TranscriptExportSource(track, fields.getOrDefault("name", ""),
                    fields.getOrDefault("variant", ""), null);
            sources.add(source);
            // Without audio metadata only a single track is an unambiguous translation source.
            if (i == catalog.defaultIndex() || catalog.tracks().size() == 1) defaultSource = source;
            final int rank = rank(track.languageCode(), preferred);
            if (rank > bestRank || rank > 0 && rank == bestRank && source.priority() > best.priority()) {
                best = source;
                bestRank = rank;
            }
        }
        if (defaultSource != null && defaultSource.track.translatable() && bestRank == 0) {
            String target = null;
            int targetRank = 0;
            for (String code : catalog.translationLanguages()) {
                if (!TAG.matcher(code).matches()) continue;
                final int score = rank(code, preferred);
                if (score > targetRank) {
                    targetRank = score;
                    target = code;
                }
            }
            if (target != null) {
                best = new TranscriptExportSource(defaultSource.track, defaultSource.name, defaultSource.variant, target);
            }
        }
        if (best == null) best = defaultSource;
        if (best != null) {
            sources.remove(best);
            sources.add(0, best);
        }
        return sources;
    }

    private int priority() {
        return !track.automatic() ? 2 : "gemini".equals(variant) ? 0 : 1;
    }

    private static int rank(String code, @Nullable String preferred) {
        if (preferred == null) return 0;
        Locale target = Locale.forLanguageTag(preferred);
        if (!target.getScript().isEmpty() && Locale.forLanguageTag(code).getScript().isEmpty()
                && !("zh".equals(target.getLanguage()) && getLanguageKey(code).equals(getLanguageKey(preferred)))) {
            return 0;
        }
        return CaptionLanguage.matchRank(code, preferred);
    }
}
