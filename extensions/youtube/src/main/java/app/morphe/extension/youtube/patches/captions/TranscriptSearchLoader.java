/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.translation.TextTranslator;

/**
 * Loads the transcript of a video to search in.
 */
final class TranscriptSearchLoader {

    /**
     * @param sources All languages the transcript is available in.
     * @param source  The loaded language.
     */
    record Transcript(List<TranscriptExportSource> sources, TranscriptExportSource source,
                      TranscriptSearchIndex index) {
    }

    private static final int CACHE_SIZE = 3;

    private static final Map<String, CaptionTrackRequest.Captions> captionsCache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(CACHE_SIZE, true));

    /**
     * Key is the video ID and the label of the source, because the url of a source expires.
     */
    private static final Map<String, TranscriptSearchIndex> indexCache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(CACHE_SIZE, true));

    private TranscriptSearchLoader() {
    }

    /**
     * Must be called off the main thread.
     *
     * @param sourceLabel Label of the source to load, or null for the default source.
     * @param isCurrent   If the transcript is still needed.
     * @return The transcript, or null if the video has none.
     */
    @Nullable
    static Transcript load(String videoId, @Nullable String sourceLabel, BooleanSupplier isCurrent) throws Exception {
        try {
            CaptionTrackRequest.Captions captions = captionsCache.get(videoId);
            if (captions == null) {
                captions = CaptionTrackRequest.fetchCaptions(videoId);
                // Automatic captions can be added to a new video later.
                if (captions.tracks().isEmpty()) return null;
                captionsCache.put(videoId, captions);
            }

            List<TranscriptExportSource> sources = getSources(videoId, captions);
            if (sources.isEmpty()) return null;

            TranscriptExportSource source = chooseSource(sources, sourceLabel);
            return new Transcript(sources, source, loadIndex(videoId, source, isCurrent));
        } catch (Exception ex) {
            // The urls of the tracks can be expired.
            captionsCache.remove(videoId);
            throw ex;
        }
    }

    /**
     * @return The sources of the preferred language, and a translation to the app language
     *         if no track has that language.
     */
    private static List<TranscriptExportSource> getSources(String videoId, CaptionTrackRequest.Captions captions) {
        String appLanguage = Requester.getAppLocale().toLanguageTag();
        String preferredLanguage = CopyTranscriptPatch.preferredLanguage(videoId);
        if (preferredLanguage == null) return TranscriptExportSource.choices(videoId, captions, appLanguage);

        List<TranscriptExportSource> sources = TranscriptExportSource.choices(videoId, captions, preferredLanguage);
        List<TranscriptExportSource> appSources = TranscriptExportSource.choices(videoId, captions, appLanguage);
        // A translation is always the first source.
        if (!appSources.isEmpty() && appSources.get(0).target() != null && !sources.contains(appSources.get(0))) {
            sources.add(appSources.get(0));
        }
        return sources;
    }

    private static TranscriptExportSource chooseSource(List<TranscriptExportSource> sources,
                                                       @Nullable String sourceLabel) {
        for (TranscriptExportSource source : sources) {
            if (source.label().equals(sourceLabel)) return source;
        }
        // The first source can be a translation. Use its original, so a translation is only
        // requested after it is selected.
        TranscriptExportSource first = sources.get(0);
        for (TranscriptExportSource source : sources) {
            if (source.target() == null && source.track().equals(first.track())) return source;
        }
        return first;
    }

    private static TranscriptSearchIndex loadIndex(String videoId, TranscriptExportSource source,
                                                   BooleanSupplier isCurrent) throws Exception {
        String key = videoId + '|' + source.label();
        TranscriptSearchIndex index = indexCache.get(key);
        if (index == null) {
            index = source.target() == null
                    ? fetchIndex(source, null)
                    : loadTranslation(videoId, source, isCurrent);
            if (!index.isEmpty()) indexCache.put(key, index);
        }
        return index;
    }

    private static TranscriptSearchIndex fetchIndex(TranscriptExportSource source, @Nullable String cookies)
            throws IOException, JSONException {
        return TranscriptSearchIndex.parse(CaptionTrackRequest.fetchEvents(source.url(), cookies));
    }

    private static TranscriptSearchIndex loadTranslation(String videoId, TranscriptExportSource source,
                                                         BooleanSupplier isCurrent) throws Exception {
        // YouTube rejects translation requests without cookies.
        String cookies = CaptionCookiesPatch.getCookiesForRequest(source.url());
        if (cookies != null) {
            try {
                TranscriptSearchIndex index = fetchIndex(source, cookies);
                if (!index.isEmpty()) return index;
            } catch (IOException | JSONException ex) {
                Logger.printInfo(() -> "Could not load translated captions, using Google Translate", ex);
            }
        }

        TranscriptSearchIndex original = loadIndex(videoId,
                new TranscriptExportSource(source.track(), source.name(), source.variant(), null), isCurrent);
        List<String> texts = new ArrayList<>(original.cues().size());
        for (TranscriptSearchIndex.Cue cue : original.cues()) {
            texts.add(cue.text());
        }

        String language = TextTranslator.resolveLanguage(source.target());
        List<String> translated = new ArrayList<>(texts.size());
        for (List<String> batch : TextTranslator.splitByCharacterBudget(
                texts, TextTranslator.MAXIMUM_BATCH_CHARACTERS)) {
            if (!isCurrent.getAsBoolean()) throw new CancellationException();
            for (TextTranslator.Translation translation : TextTranslator.translateTexts(batch, language)) {
                translated.add(translation.text());
            }
        }
        return original.withTranslatedTexts(translated);
    }
}
