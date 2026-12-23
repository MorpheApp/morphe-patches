/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.patches.lyrics.DownloadLyricsSync;
import app.morphe.extension.music.patches.lyrics.LyricsAvailability;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.translation.DeepLClient;
import app.morphe.extension.shared.translation.TextTranslator;

public final class LyricsTranslator {

    /**
     * Not a single thread, because a reasoning model can take minutes to answer and the next
     * song's lyrics must not wait for it.
     */
    private static final ExecutorService executor = Executors.newCachedThreadPool();

    /**
     * A provider found nothing to translate, so the lyrics are already in the requested language.
     * Compared by identity.
     */
    private static final ProviderTranslation UNCHANGED =
            new ProviderTranslation(List.of(), false, false, null);

    private LyricsTranslator() {
    }

    /**
     * @return The key of the translation in the target language that the lyrics came with,
     *         or null if they have none for all lines.
     */
    @Nullable
    public static String embeddedTranslationKey(Lyrics lyrics, String target, int lineCount) {
        Map<String, List<LyricsLine>> byLang = lyrics.translations();
        if (byLang == null || byLang.isEmpty()) {
            return null;
        }
        String targetLang = LyricsRequests.primarySubtag(target);
        String targetScript = LyricsRequests.resolvedScript(target);
        for (Map.Entry<String, List<LyricsLine>> entry : byLang.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)
                    || !LyricsRequests.primarySubtag(key).equals(targetLang)
                    || !LyricsRequests.resolvedScript(key).equals(targetScript)) {
                continue;
            }
            List<LyricsLine> lines = entry.getValue();
            if (lines != null && lines.size() == lineCount && LyricsMerge.hasText(lines)) {
                return key;
            }
        }
        return null;
    }

    @Nullable
    static List<String> embeddedTranslation(Lyrics lyrics, String target, int lineCount) {
        String key = embeddedTranslationKey(lyrics, target, lineCount);
        if (key == null) {
            return null;
        }
        Map<String, List<LyricsLine>> byLang = lyrics.translations();
        return embeddedTranslationLines(lyrics, byLang.get(key), LyricsMerge.backgroundTrack(byLang, key));
    }

    /** For background lines without a translation of their own, fall back to the parent line. */
    private static List<String> embeddedTranslationLines(Lyrics lyrics, List<LyricsLine> lines,
                                                         @Nullable List<LyricsLine> backgroundLines) {
        List<String> out = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            String text = line.text();
            out.add(text == null ? "" : text);
        }
        List<LyricsLine> allLines = lyrics.lines();
        final boolean fallback = LyricsMerge.hasBackgroundTrack(lyrics, lyrics.translations());
        for (int i = 0; i < out.size() && i < allLines.size(); i++) {
            if (!allLines.get(i).isBG()) {
                continue;
            }
            String own = LyricsMerge.textAt(backgroundLines, i);
            if (!own.isEmpty()) {
                out.set(i, own);
                continue;
            }
            if (!fallback) {
                continue;
            }
            for (int j = i - 1; j >= 0; j--) {
                if (!allLines.get(j).isBG() && j < out.size()) {
                    String parentTrans = out.get(j);
                    if (parentTrans != null && !parentTrans.isEmpty()) {
                        out.set(i, parentTrans);
                    }
                    break;
                }
            }
        }
        return out;
    }

    public static void translate(TrackInfo track, Lyrics lyrics, String source, Callback callback) {
        Utils.verifyOnMainThread();
        // Translations of downloaded lyrics are saved with them, for offline playback.
        translate(track, lyrics, source,
                DownloadLyricsSync.isEnabled() ? LyricsManager.getInstance().getActiveVideoId() : null,
                Utils::runOnMainThread, callback);
    }

    /**
     * Translates lyrics that may not be of the playing song. The callback runs on a background
     * thread, and has to save the translation itself.
     */
    public static void translateInBackground(TrackInfo track, Lyrics lyrics, String source,
                                             Callback callback) {
        translate(track, lyrics, source, null, Runnable::run, callback);
    }

    /**
     * @param videoId          The download to save the translation with, or null to not save it.
     * @param callbackExecutor Runs the callback, unless the answer is known right away.
     */
    private static void translate(TrackInfo track, Lyrics lyrics, String source,
                                  @Nullable String videoId, Executor callbackExecutor,
                                  Callback callback) {
        List<String> lines = new ArrayList<>(lyrics.lines().size());
        for (LyricsLine line : lyrics.lines()) {
            lines.add(line.text());
        }

        String language = LyricsAvailability.translationLanguage();
        List<String> providers = ProcessingProviders.enabledProviders(
                Settings.LYRICS_TRANSLATION_PROVIDERS.get(),
                ProcessingProviders.TRANSLATION_ORDER);
        if (providers.isEmpty()) {
            callback.onTranslated(null, false, false, null, false, null);
            return;
        }

        // Nothing is sent and no failure is reported, since no provider was asked.
        if (!LyricsLanguageDetector.needsTranslation(lyrics.lines(), language)) {
            callback.onTranslated(null, false, false, null, true, null);
            return;
        }

        List<String> embedded = providers.contains(ProcessingProviders.EMBEDDED)
                ? embeddedTranslation(lyrics, language, lines.size())
                : null;

        // Embedded translation is already in memory, so keep the old synchronous result.
        if (ProcessingProviders.EMBEDDED.equals(providers.get(0)) && embedded != null) {
            callback.onTranslated(embedded, false, false, null, false, null);
            return;
        }

        executor.execute(() -> {
            try {
                // A later provider may still have a translation, so keep asking.
                boolean unchanged = false;
                String failureReason = null;
                for (String provider : providers) {
                    try {
                        ProviderTranslation result = ProcessingProviders.EMBEDDED.equals(provider)
                                ? (embedded == null ? null
                                   : new ProviderTranslation(embedded, false, false, null))
                                : translateWithProvider(
                                provider, track, source, language, lines);
                        if (result == UNCHANGED) {
                            unchanged = true;
                            continue;
                        }
                        if (result != null) {
                            if (!ProcessingProviders.EMBEDDED.equals(provider)) {
                                DownloadedLyricsStore.saveDerivedTranslation(videoId, lyrics,
                                        language, result.lines(), result.fromGoogle(),
                                        result.fromAI(), result.model());
                            }
                            ProviderTranslation delivered = result;
                            callbackExecutor.execute(() -> callback.onTranslated(
                                    delivered.lines(), delivered.fromGoogle(), delivered.fromAI(),
                                    delivered.model(), false, null));
                            return;
                        }
                        String error = OpenAIClient.consumeLastError();
                        if (error != null) {
                            failureReason = error;
                        }
                    } catch (Exception ex) {
                        Logger.printInfo(() -> "translation provider failed: " + provider, ex);
                    }
                }
                final boolean alreadyInLanguage = unchanged;
                String reason = alreadyInLanguage ? null : failureReason;
                callbackExecutor.execute(() -> callback.onTranslated(
                        null, false, false, null, alreadyInLanguage, reason));
            } catch (Exception ex) {
                Logger.printInfo(() -> "translate failure", ex);
                callbackExecutor.execute(() -> callback.onTranslated(
                        null, false, false, null, false, null));
            }
        });
    }

    @Nullable
    private static ProviderTranslation translateWithProvider(
            String provider, TrackInfo track, String source, String language,
            List<String> lines) {
        if (ProcessingProviders.GOOGLE.equals(provider)) {
            List<String> translated = LyricsCache.getTranslation(
                    track, source, language, lines);
            if (hasTranslation(translated, lines)) {
                return new ProviderTranslation(sanitizeTranslation(translated), true, false, null);
            }
            if (isSameAsSource(translated, lines)) {
                return UNCHANGED;
            }

            translated = translateOnline(lines, language);
            if (hasTranslation(translated, lines)) {
                translated = sanitizeTranslation(translated);
                LyricsCache.putTranslation(track, source, language, lines, translated);
                return new ProviderTranslation(translated, true, false, null);
            }
            if (isSameAsSource(translated, lines)) {
                // Cached as the source text, so the next play does not ask again.
                LyricsCache.putTranslation(track, source, language, lines, lines);
                return UNCHANGED;
            }
            return null;
        }

        final boolean deepl = ProcessingProviders.DEEPL.equals(provider);
        final boolean onDevice = ProcessingProviders.isOnDevice(provider);
        if (!deepl && !ProcessingProviders.isAi(provider) && !onDevice) {
            return null;
        }
        LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(
                LyricsAiEndpointConfig.Feature.TRANSLATION);
        // The on-device provider has no cloud endpoint; its cache key is derived from the
        // provider and model name in LyricsCache instead.
        String aiModel = onDevice
                ? app.morphe.extension.assistant.LyricsGenerativeAiBridge.modelName()
                : endpoint.model();

        List<String> aiCached = LyricsCache.getTranslationAI(
                track, source, language, lines, provider);
        if (hasTranslation(aiCached, lines)) {
            // The cache key includes the model that produced it; DeepL has no model.
            return new ProviderTranslation(sanitizeTranslation(aiCached), false, true,
                    deepl ? "DeepL" : aiModel);
        }
        if (isSameAsSource(aiCached, lines)) {
            return UNCHANGED;
        }

        ProcessingProviders.Result ai = deepl
                ? deepLTranslate(lines, language)
                : ProcessingProviders.mapLines(provider, endpoint, OpenAIClient.renderPrompt(
                Settings.LYRICS_AI_TRANSLATION_PROMPT.get(), "translation",
                language, track.title(), track.artist(), lines), lines);
        if (ai == null) {
            return null;
        }
        // DeepL sends back text that is already in the target language. An AI model is told
        // to answer SKIP instead, so the source text coming back from it is a failed answer.
        if (ai.skipsEveryLine() || deepl && isSameAsSource(ai.lines(), lines)) {
            // Cached as the source text, so the next play does not ask again.
            LyricsCache.putTranslationAI(track, source, language, lines, lines, provider);
            return UNCHANGED;
        }
        if (!hasTranslation(ai.lines(), lines)) {
            return null;
        }

        List<String> translated = sanitizeTranslation(ai.lines());
        LyricsCache.putTranslationAI(track, source, language, lines, translated, provider);
        return new ProviderTranslation(translated, false, true, ai.model());
    }

    static List<String> sanitizeTranslation(List<String> lines) {
        List<String> clean = new ArrayList<>(lines.size());
        for (String line : lines) {
            clean.add(line == null ? "" : line);
        }
        return clean;
    }

    /**
     * Whether a provider answered every line that has letters with its source text, which means
     * the lyrics are already written in the requested language. A line without letters, such as
     * a music note, can come back in any form. An empty line in place of text is an incomplete
     * answer.
     */
    static boolean isSameAsSource(@Nullable List<String> translated,
                                          List<String> source) {
        if (translated == null || translated.size() != source.size()) {
            return false;
        }
        boolean anyText = false;
        for (int i = 0; i < translated.size(); i++) {
            String original = source.get(i);
            if (OpenAIClient.isNoteOrEmptyLine(original)) {
                continue;
            }
            anyText = true;
            String text = translated.get(i);
            if (text == null || !text.trim().equals(original.trim())) {
                return false;
            }
        }
        return anyText;
    }

    /** A translation is usable if at least one line differs from the source. */
    static boolean hasTranslation(@Nullable List<String> translated,
                                          List<String> source) {
        if (translated == null || translated.size() != source.size()) {
            return false;
        }
        for (int i = 0; i < translated.size(); i++) {
            String text = translated.get(i);
            if (text != null) {
                text = text.trim();
                if (!text.isEmpty() && !text.equals(source.get(i).trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static ProcessingProviders.Result deepLTranslate(List<String> lines, String language) {
        String apiKey = Settings.LYRICS_DEEPL_API_KEY.get();
        if (apiKey.isEmpty()) {
            return null;
        }
        try {
            return new ProcessingProviders.Result(DeepLClient.translate(lines, language, apiKey), "DeepL");
        } catch (Exception ex) {
            Logger.printDebug(() -> "DeepL request failed", ex);
            return null;
        }
    }

    @Nullable
    private static List<String> translateOnline(List<String> lines, String language) {
        return LyricsMerge.mapLinesOnline(
                lines, b -> {
                    try {
                        return TextTranslator.translate(b, language);
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                });
    }

    public interface Callback {
        /**
         * @param skipped       The lyrics are already in the requested language, so a caller
         *                      reports nothing to do instead of a failure.
         * @param failureReason Why the AI endpoint refused, when it was asked and failed.
         */
        void onTranslated(@Nullable List<String> translatedLines,
                          boolean fromGoogle, boolean fromAI, @Nullable String aiModel,
                          boolean skipped, @Nullable String failureReason);
    }

    private record ProviderTranslation(List<String> lines, boolean fromGoogle,
                                       boolean fromAI, @Nullable String model) {
    }
}
