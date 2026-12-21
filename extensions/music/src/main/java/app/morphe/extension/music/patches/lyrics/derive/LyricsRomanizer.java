/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.romanizers.HangulRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.IcuRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.JapaneseMoraSplitter;
import app.morphe.extension.music.patches.lyrics.romanizers.KanaRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.LocalRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.RimeDictionaryStore;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.translation.TextTranslator;

public final class LyricsRomanizer {

    private static final String RULE_BASED_DICTIONARY = "Local (Rule-based)";
    private static final String ICU_DICTIONARY = "ICU Transliterator";
    /** A provider reading must cover at least this share of the lyric to be usable. */
    private static final double MIN_READING_COVERAGE = 0.20;
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();

    private LyricsRomanizer() {
    }

    @Nullable
    public static List<LyricsLine> getEmbeddedRomanization(Lyrics lyrics) {
        if (lyrics == null) return null;
        final boolean allowTransliteration = Settings.LYRICS_ALLOW_TRANSLITERATION.get();
        final int lineCount = lyrics.lines() != null ? lyrics.lines().size() : 0;
        List<LyricsLine> embedded = lyrics.romanization();
        if (embedded != null && embedded.size() != lineCount) {
            embedded = null;
        }
        if (embedded == null || embedded.isEmpty()) {
            Map<String, List<LyricsLine>> romanizations = lyrics.romanizations();
            if (romanizations != null && !romanizations.isEmpty()) {
                embedded = collectMatchingRomanizations(romanizations, lyrics.lines(),
                        LyricsMerge.hasBackgroundTrack(lyrics, romanizations));
            }
        }
        // Kana and hangul are phonetic scripts, so a reading written in them is still a
        // romanization. Other non-Latin readings are transliterations and wait for the gate.
        embedded = normalizeReadingScripts(embedded);
        embedded = JapaneseMoraSplitter.normalizeMoraSplitLines(lyrics.lines(), embedded);
        if (LyricsMerge.hasText(embedded)) {
            return embedded;
        }
        // Otherwise the line reading is built from the readings of its words.
        if (lyrics.lines() != null && LyricsMerge.anyWordHasRomaji(lyrics.lines())) {
            List<LyricsLine> synthesized = new ArrayList<>(lyrics.lines().size());
            int totalWordChars = 0;
            int usableWordChars = 0;
            for (LyricsLine l : lyrics.lines()) {
                if (l.hasWords()) {
                    StringBuilder sb = new StringBuilder();
                    for (Word w : l.words()) {
                        String text = w.text() != null ? w.text().trim() : "";
                        final boolean counted = hasLetterOrDigit(text);
                        if (counted) {
                            totalWordChars += text.length();
                        }
                        String part = wordReading(w, allowTransliteration);
                        part = stripParentheses(part).trim();
                        if (!part.isEmpty() && (allowTransliteration || isReadingScript(part))) {
                            sb.append(part);
                            if (w.endsWithSpace() && !part.endsWith(" ")) {
                                sb.append(' ');
                            }
                            if (counted) {
                                usableWordChars += text.length();
                            }
                        }
                    }
                    synthesized.add(new LyricsLine(l.startTimeMs(), l.endTimeMs(), sb.toString().trim(),
                            Collections.emptyList(), l.agentId(), l.isDuet(), l.isBG(), l.songPart()));
                } else {
                    synthesized.add(new LyricsLine(l.startTimeMs(), l.endTimeMs(), "",
                            Collections.emptyList(), l.agentId(), l.isDuet(), l.isBG(), l.songPart()));
                }
            }
            // A word track that only covers a few particles is not a reading. Fall back to a
            // whole-line provider instead of showing mostly empty lines.
            if (totalWordChars > 0
                    && (double) usableWordChars / totalWordChars >= MIN_READING_COVERAGE
                    && LyricsMerge.hasText(synthesized)) {
                return synthesized;
            }
        }
        return null;
    }

    /**
     * The text to show for one word's shipped reading. Kana and hangul are romanized, a
     * non-Latin reading is kept only when the user allows transliteration, and a Latin reading
     * is kept unless it looks like a broken fragment.
     */
    public static String wordReading(Word word, boolean allowTransliteration) {
        String reading = word.romaji();
        if (reading != null && !reading.trim().isEmpty()) {
            reading = reading.trim();
            // A tilde is only an artifact when the written word does not have one.
            if (!isDegradedRomajiToken(reading, containsTilde(word.text()))) {
                if (ScriptDetector.contains(reading, Character.UnicodeScript.HAN)) {
                    if (allowTransliteration) {
                        return reading;
                    }
                    // Not allowed: fall through to the word itself, which may still have
                    // kana or hangul that can be romanized.
                } else if (ScriptDetector.contains(reading, Character.UnicodeScript.HANGUL)) {
                    reading = HangulRomanizer.romanize(reading).trim();
                } else if (ScriptDetector.containsKana(reading)) {
                    if (!allowTransliteration) {
                        reading = KanaRomanizer.romanize(reading).trim();
                    }
                }
                if (allowTransliteration || isReadingScript(reading)) {
                    return reading;
                }
            }
        }
        // Fall back to the word itself when it is a phonetic script with no reading.
        String original = word.text();
        if (original != null && !ScriptDetector.contains(original, Character.UnicodeScript.HAN)) {
            String fallback = null;
            if (ScriptDetector.contains(original, Character.UnicodeScript.HANGUL)) {
                fallback = HangulRomanizer.romanize(original).trim();
            } else if (ScriptDetector.containsKana(original)) {
                fallback = allowTransliteration ? original.trim() : KanaRomanizer.romanize(original).trim();
            }
            if (fallback != null && (allowTransliteration || isReadingScript(fallback))) {
                return fallback;
            }
        }
        return "";
    }

    /**
     * Romanizes provider readings written in kana or hangul. Only a line made up entirely of
     * that phonetic script is converted, so mixed text is never left half romanized.
     */
    @Nullable
    private static List<LyricsLine> normalizeReadingScripts(@Nullable List<LyricsLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return lines;
        }
        List<LyricsLine> out = null;
        for (int i = 0; i < lines.size(); i++) {
            LyricsLine line = lines.get(i);
            String text = line.text();
            if (text == null || text.isEmpty()) {
                continue;
            }
            String converted = text;
            if (isHangulOnly(text)) {
                String romanized = HangulRomanizer.romanize(text);
                if (!ScriptDetector.contains(romanized, Character.UnicodeScript.HANGUL)) {
                    converted = romanized;
                }
            } else if (isKanaOnly(text)) {
                String romanized = KanaRomanizer.romanize(text);
                if (!ScriptDetector.containsKana(romanized)) {
                    converted = romanized;
                }
            }
            if (!converted.equals(text)) {
                if (out == null) {
                    out = new ArrayList<>(lines);
                }
                // Word timings belong to the original line, so the converted reading keeps
                // only the line's own timing.
                out.set(i, new LyricsLine(line.startTimeMs(), line.endTimeMs(), converted,
                        Collections.emptyList(), line.agentId(), line.isDuet(), line.isBG(),
                        line.songPart()));
            }
        }
        return out != null ? out : lines;
    }

    private static boolean isKanaOnly(String text) {
        boolean hasKana = false;
        for (int i = 0; i < text.length(); ) {
            int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script == Character.UnicodeScript.HIRAGANA
                    || script == Character.UnicodeScript.KATAKANA) {
                hasKana = true;
                continue;
            }
            if (cp == 0x30FC || cp == 0x2014) {
                continue; // Prolonged sound mark and dash.
            }
            if (Character.isLetter(cp)) {
                return false;
            }
        }
        return hasKana;
    }

    private static boolean isHangulOnly(String text) {
        boolean hasHangul = false;
        for (int i = 0; i < text.length(); ) {
            int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HANGUL) {
                hasHangul = true;
                continue;
            }
            if (Character.isLetter(cp)) {
                return false;
            }
        }
        return hasHangul;
    }

    /** Whether any word ships a reading that the current setting allows. */
    private static boolean hasUsableWordReading(@Nullable List<LyricsLine> lines,
                                                boolean allowTransliteration) {
        if (lines == null) {
            return false;
        }
        for (LyricsLine line : lines) {
            for (Word word : line.words()) {
                if (!wordReading(word, allowTransliteration).isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether one line's word readings supply an allowed reading. */
    private static boolean hasUsableWordReadingForLine(LyricsLine line,
                                                       @Nullable LyricsLine original) {
        List<Word> words = line.words().isEmpty() && original != null
                ? original.words() : line.words();
        for (Word word : words) {
            if (!wordReading(word, false).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Whether a token has anything worth measuring, rather than only punctuation. */
    private static boolean hasLetterOrDigit(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsTilde(@Nullable String text) {
        return text != null && (text.contains("~") || text.contains("～"));
    }

    /** Runs inline for background work; posts to the main thread only for foreground callers. */
    private static void deliver(Runnable action, boolean background) {
        if (background || Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            Utils.runOnMainThread(action);
        }
    }

    public static void romanize(TrackInfo track, Lyrics lyrics, String source, Callback callback) {
        Utils.verifyOnMainThread();
        romanizeInternal(track, lyrics, source, false, callback);
    }

    /**
     * Background form used by the offline download sync: same providers and caching as the
     * foreground form, but callbacks run on the calling background thread.
     */
    public static void romanizeInBackground(TrackInfo track, Lyrics lyrics, String source,
                                            Callback callback) {
        romanizeInternal(track, lyrics, source, true, callback);
    }

    private static void romanizeInternal(TrackInfo track, Lyrics lyrics, String source,
                                         boolean background, Callback callback) {
        if (!background) {
            Utils.verifyOnMainThread();
        }

        if (LyricsRequests.isRomanizationOff()) {
            callback.onRomanized(null, false, false, null, false, null, false, true);
            return;
        }

        boolean anyLineHasWords = false;
        for (LyricsLine l : lyrics.lines()) {
            if (l.hasWords()) {
                anyLineHasWords = true;
                break;
            }
        }
        final boolean isWordSynced = anyLineHasWords;

        // The source can include its own reading; it is just another provider in the list.
        final boolean allowTransliteration = Settings.LYRICS_ALLOW_TRANSLITERATION.get();
        final List<String> providers = ProcessingProviders.enabledProviders(
                Settings.LYRICS_ROMANIZATION_PROVIDERS.get(),
                ProcessingProviders.ROMANIZATION_ORDER);
        if (providers.isEmpty()) {
            callback.onRomanized(null, false, false, null, false, null, false, false);
            return;
        }

        // Local readers cost no request and know for themselves whether they have a reading.
        // ICU does not count: it is on by default and would send Latin lyrics to Google first.
        final boolean hasLocalReader = providers.contains(ProcessingProviders.RIME)
                || providers.contains(ProcessingProviders.LOCAL);
        if (!hasLocalReader && !LyricsLanguageDetector.needsRomanization(lyrics.lines())) {
            callback.onRomanized(null, false, false, null, false, null, false, true);
            return;
        }

        final boolean sourceEnabled = providers.contains(ProcessingProviders.EMBEDDED);
        final boolean perWord = sourceEnabled && LyricsMerge.anyWordHasRomaji(lyrics.lines());
        final ProviderResult embedded = sourceEnabled
                ? embeddedRomanization(lyrics, isWordSynced, perWord, allowTransliteration)
                : null;

        // Embedded readings are already in memory, so keep the old synchronous result.
        if (ProcessingProviders.EMBEDDED.equals(providers.get(0)) && embedded != null) {
            List<LyricsLine> result = embedded.lines();
            boolean hasWordRomaji = (perWord
                    && hasUsableWordReading(lyrics.lines(), allowTransliteration))
                    || (isWordSynced && hasUsableWordReading(result, allowTransliteration));
            callback.onRomanized(result, false, false, null, hasWordRomaji, null, true, false);
            return;
        }

        List<String> lines = new ArrayList<>(lyrics.lines().size());
        for (LyricsLine line : lyrics.lines()) {
            lines.add(stripParentheses(line.text()));
        }

        executor.execute(() -> {
            try {
                for (String provider : providers) {
                    try {
                        final boolean fromSource = ProcessingProviders.EMBEDDED.equals(provider);
                        ProviderResult result = fromSource
                                ? embedded
                                : romanizeWithProvider(provider, track, lyrics, source, lines,
                                isWordSynced, allowTransliteration);
                        if (result == null || !LyricsMerge.hasText(result.lines())) {
                            continue;
                        }
                        if (!fromSource && !hasUsableRomanization(
                                result.lines(), lyrics, allowTransliteration)) {
                            continue;
                        }

                        final List<LyricsLine> finalResult = result.lines();
                        final boolean hasWordRomaji = (isWordSynced
                                && hasUsableWordReading(finalResult, allowTransliteration))
                                || (fromSource && perWord && hasUsableWordReading(
                                lyrics.lines(), allowTransliteration));
                        final ProviderResult delivered = result;
                        deliver(() -> callback.onRomanized(
                                finalResult, delivered.fromGoogle(), delivered.fromAI(),
                                delivered.model(),
                                hasWordRomaji, delivered.localDictionary(), fromSource, false),
                                background);
                        return;
                    } catch (Exception ex) {
                        Logger.printInfo(() -> "romanization provider failed: " + provider, ex);
                    }
                }

                deliver(() -> callback.onRomanized(
                        null, false, false, null, false, null, false, false), background);
            } catch (Exception ex) {
                Logger.printInfo(() -> "romanize failure", ex);
                deliver(() -> callback.onRomanized(
                        null, false, false, null, false, null, false, false), background);
            }
        });
    }

    /** Null when the lyrics source has no usable reading of its own. */
    @Nullable
    private static ProviderResult embeddedRomanization(Lyrics lyrics, boolean isWordSynced,
                                                       boolean perWord, boolean allowTransliteration) {
        List<LyricsLine> embedded = getEmbeddedRomanization(lyrics);
        if (!LyricsMerge.hasText(embedded)
                || isProviderRomajiDegraded(embedded, lyrics.lines(),
                perWord || LyricsMerge.anyWordHasRomaji(embedded),
                allowTransliteration)) {
            return null;
        }
        return new ProviderResult(alignIfWordSynced(lyrics, embedded, isWordSynced),
                false, false, null, null);
    }

    @Nullable
    private static ProviderResult romanizeWithProvider(
            String provider, TrackInfo track, Lyrics lyrics, String source,
            List<String> lines, boolean isWordSynced, boolean allowTransliteration) {
        if (ProcessingProviders.LOCAL.equals(provider)) {
            return romanizeLocal(lyrics, lines, isWordSynced);
        }
        if (ProcessingProviders.RIME.equals(provider)) {
            return romanizeRime(lyrics, lines, isWordSynced);
        }
        if (ProcessingProviders.ICU.equals(provider)) {
            return romanizeIcu(lyrics, lines, isWordSynced);
        }
        if (ProcessingProviders.isAi(provider) || ProcessingProviders.isOnDevice(provider)) {
            return romanizeAi(provider, track, lyrics, source, lines, isWordSynced,
                    allowTransliteration);
        }
        if (ProcessingProviders.GOOGLE.equals(provider)) {
            return romanizeGoogle(track, lyrics, source, lines, isWordSynced,
                    allowTransliteration);
        }
        return null;
    }

    /**
     * System ICU transliterator: no download, takes turn after offline dictionaries. Lyrics already
     * in Latin script have nothing to read, and transliterating them would only strip the accents.
     */
    @Nullable
    private static ProviderResult romanizeIcu(Lyrics lyrics, List<String> lines,
                                              boolean isWordSynced) {
        if (!LyricsLanguageDetector.needsRomanization(lyrics.lines())) {
            return null;
        }
        List<String> read = IcuRomanizer.romanize(lines);
        List<LyricsLine> result = read != null ? toLines(read) : null;
        if (!LyricsMerge.hasText(result)) {
            return null;
        }
        List<LyricsLine> aligned = alignIfWordSynced(lyrics, result, isWordSynced);
        return new ProviderResult(aligned, false, false, null, ICU_DICTIONARY);
    }

    /**
     * The Rime Wordlist provider: the Han characters of the language are read by its word table, and the
     * surrounding scripts by the same local dictionaries. Nothing is read when the language has no
     * word table, so the next provider is given the turn instead.
     */
    @Nullable
    private static ProviderResult romanizeRime(Lyrics lyrics, List<String> lines,
                                               boolean isWordSynced) {
        if (!RimeDictionaryStore.isActive()) {
            return null;
        }
        // Fetching happens only when the row is turned on or a choice is saved, never here.
        if (!RimeDictionaryStore.isReady()) {
            return null;
        }

        LocalRomanizer.Result local = LocalRomanizer.romanizeRime(lines);
        List<LyricsLine> result = local != null ? toLines(local.lines) : null;
        String dictionary = local != null ? local.dictionary : null;
        if (!LyricsMerge.hasText(result)) {
            return null;
        }
        List<LyricsLine> aligned = alignLocalWordSynced(lyrics, result, isWordSynced);
        return new ProviderResult(aligned, false, false, null, dictionary);
    }

    @Nullable
    private static List<LyricsLine> alignLocalWordSynced(
            Lyrics lyrics, @Nullable List<LyricsLine> result, boolean isWordSynced) {
        if (!isWordSynced || result == null) {
            return result;
        }
        List<LyricsLine> aligned = LocalRomanizer.alignWords(lyrics.lines(), result);
        if (aligned == null) {
            return alignLinesToWordSync(lyrics, result);
        }
        // Ensure aligned per-word lines still carry the full whole-line text from `result`
        // alongside per-word timings so both whole-line displays and syllable aligners agree.
        List<LyricsLine> merged = new ArrayList<>(aligned.size());
        for (int i = 0; i < aligned.size(); i++) {
            LyricsLine al = aligned.get(i);
            LyricsLine orig = i < lyrics.lines().size() ? lyrics.lines().get(i) : al;
            String wholeText = i < result.size() && result.get(i).text() != null
                    && !result.get(i).text().trim().isEmpty()
                    ? result.get(i).text() : al.text();
            merged.add(new LyricsLine(orig.startTimeMs(), orig.endTimeMs(), wholeText,
                    al.words(), orig.agentId(), orig.isDuet(), orig.isBG(), orig.songPart()));
        }
        return merged;
    }

    @Nullable
    private static ProviderResult romanizeLocal(Lyrics lyrics, List<String> lines,
                                                boolean isWordSynced) {
        // The Han characters of a language with a Rime word table are the Rime Wordlist provider's to
        // read. Reading them here as well would give the line the Mandarin reading, and since
        // this provider usually comes first the word table would never be used at all. The whole
        // lyric is left to that provider, which reads the scripts around the Han the same way.
        if (rimeMapEnabled() && RimeDictionaryStore.isActive()) {
            return null;
        }

        // Reading is rule-based until the dictionaries the user asked for are on disk; fetching
        // happens only when the row is turned on or a choice is saved, never from playback. A
        // store that is running keeps feeding readings in as it goes.
        List<LyricsLine> originalLines = lyrics.lines();
        boolean[] background = new boolean[lines.size()];
        if (originalLines != null) {
            for (int i = 0; i < background.length; i++) {
                background[i] = i < originalLines.size() && originalLines.get(i).isBG();
            }
        }
        LocalRomanizer.Result local = LocalRomanizer.romanize(lines, background);
        List<LyricsLine> result = local != null ? toLines(local.lines) : null;
        String dictionary = local != null ? local.dictionary : null;
        if (!LyricsMerge.hasText(result)) {
            result = ruleBased(lines);
            dictionary = result != null ? RULE_BASED_DICTIONARY : null;
        }
        if (!LyricsMerge.hasText(result)) {
            return null;
        }
        List<LyricsLine> aligned = alignLocalWordSynced(lyrics, result, isWordSynced);
        return new ProviderResult(aligned, false, false, null, dictionary);
    }

    /** Whether the Rime Wordlist provider is switched on in the stored list. */
    private static boolean rimeMapEnabled() {
        return ProcessingProviders.enabledProviders(Settings.LYRICS_ROMANIZATION_PROVIDERS.get(),
                ProcessingProviders.ROMANIZATION_ORDER).contains(ProcessingProviders.RIME);
    }

    @Nullable
    private static ProviderResult romanizeAi(String provider, TrackInfo track, Lyrics lyrics,
                                             String source, List<String> lines,
                                             boolean isWordSynced, boolean allowTransliteration) {
        final LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(
                LyricsAiEndpointConfig.Feature.ROMANIZATION);
        final String aiModel = ProcessingProviders.isOnDevice(provider)
                ? app.morphe.extension.assistant.LyricsGenerativeAiBridge.modelName()
                : endpoint.model();
        List<LyricsLine> aiCached = LyricsCache.getRomanizationAI(
                track, source, lines, provider);
        if (hasUsableRomanization(aiCached, lyrics, allowTransliteration)) {
            // The cache key includes the model that produced it.
            return new ProviderResult(
                    alignIfWordSynced(lyrics, aiCached, isWordSynced),
                    false, true, aiModel, null);
        }

        String prompt = OpenAIClient.renderPrompt(
                Settings.LYRICS_AI_ROMANIZATION_PROMPT.get(), "romanization",
                LyricsRequests.romanizationLanguage(), track.title(), track.artist(), lines);
        ProcessingProviders.Result ai = ProcessingProviders.mapLines(provider, endpoint, prompt, lines);
        if (ai == null || ai.lines() == null || ai.lines().isEmpty()) {
            return null;
        }

        List<LyricsLine> aiRaw = toLines(ai.lines());
        if (lyrics.lines() == null || aiRaw.size() != lyrics.lines().size()) {
            // Reject short answers before word-sync padding, so the next provider can try.
            return null;
        }
        List<LyricsLine> aiLines = alignIfWordSynced(lyrics, aiRaw, isWordSynced);
        if (!hasUsableRomanization(aiLines, lyrics, allowTransliteration)) {
            return null;
        }
        LyricsCache.putRomanizationAI(track, source, lines, aiLines, provider);
        return new ProviderResult(aiLines, false, true, ai.model(), null);
    }

    @Nullable
    private static ProviderResult romanizeGoogle(TrackInfo track, Lyrics lyrics, String source,
                                                 List<String> lines, boolean isWordSynced,
                                                 boolean allowTransliteration) {
        List<LyricsLine> result;
        if (isWordSynced) {
            result = LyricsCache.getWordRomanization(track, source, lines, lyrics.lines());
            if (result == null || !hasUsableRomanization(result, lyrics, allowTransliteration)) {
                result = romanizeWordSynced(lyrics);
                if (result == null) {
                    return null;
                }
                if (hasUsableRomanization(result, lyrics, allowTransliteration)) {
                    LyricsCache.putWordRomanization(track, source, lines, result);
                }
            }
        } else {
            result = LyricsCache.getRomanization(track, source, lines);
            if (result == null || !hasUsableRomanization(result, lyrics, allowTransliteration)) {
                result = romanizeLineSynced(lyrics);
                if (result == null) {
                    return null;
                }
                if (hasUsableRomanization(result, lyrics, allowTransliteration)) {
                    LyricsCache.putRomanization(track, source, lines, result);
                }
            }
        }

        if (!hasUsableRomanization(result, lyrics, allowTransliteration)) {
            return null;
        }
        List<LyricsLine> aligned = alignIfWordSynced(lyrics, result, isWordSynced);
        return new ProviderResult(aligned, true, false, null, null);
    }

    /**
     * Rejects a reading that is only the original line, which older versions could store after
     * a failed online request. With transliteration off, a non-Latin line is usable only when
     * word-synced readings replace it with Latin text.
     */
    private static boolean hasUsableRomanization(@Nullable List<LyricsLine> result, Lyrics lyrics,
                                                 boolean allowTransliteration) {
        if (!LyricsMerge.hasText(result)) {
            return false;
        }
        List<LyricsLine> original = lyrics.lines();
        if (original == null) {
            return true;
        }
        if (result.size() != original.size()) {
            return false;
        }
        if (!allowTransliteration) {
            for (int i = 0; i < result.size(); i++) {
                String reading = result.get(i).text();
                reading = reading != null ? reading.trim() : "";
                if (reading.isEmpty() || isReadingScript(reading)) {
                    continue;
                }
                // Word-synced requests can leave the line text unchanged when only the syllable
                // request succeeded. The per-word readings are still a usable romanization.
                boolean usable = false;
                if (original.get(i).hasWords() && !result.get(i).words().isEmpty()) {
                    for (Word word : result.get(i).words()) {
                        String romaji = wordReading(word, false);
                        String written = word.text() == null ? "" : word.text().trim();
                        if (!romaji.isEmpty() && !romaji.equals(written)
                                && isReadingScript(romaji)) {
                            usable = true;
                            break;
                        }
                    }
                }
                if (!usable) {
                    return false;
                }
            }
            return true;
        }
        boolean nonLatin = false;
        for (int i = 0; i < result.size(); i++) {
            String source = original.get(i).text();
            if (source == null || source.isEmpty()) {
                continue;
            }
            // Compare against the same text the online request sends, so an outer parenthetical
            // wrapper does not look like a reading.
            source = stripParentheses(source).trim();
            if (source.isEmpty() || isPurelyLatinScript(source)) {
                continue;
            }
            nonLatin = true;
            String reading = result.get(i).text();
            if (reading != null) {
                reading = reading.trim();
                if (!reading.isEmpty() && !reading.equals(source)) {
                    return true;
                }
            }
            // Word-synced requests can leave the line text unchanged when only the syllable
            // request succeeded. The per-word readings are still a usable romanization.
            for (Word word : result.get(i).words()) {
                String romaji = wordReading(word, true);
                String written = word.text() == null ? "" : word.text().trim();
                if (!romaji.isEmpty() && !romaji.equals(written)) {
                    return true;
                }
            }
        }
        return !nonLatin;
    }

    /**
     * Romanizes kana and hangul by rule, with no dictionary, for when nothing better is
     * available. Null if no line has either.
     */
    @Nullable
    private static List<LyricsLine> ruleBased(List<String> lines) {
        List<String> result = new ArrayList<>(lines.size());
        boolean applied = false;
        for (String line : lines) {
            String rom = line;
            if (ScriptDetector.containsKana(line)) {
                rom = KanaRomanizer.romanize(line);
            } else if (ScriptDetector.contains(line, Character.UnicodeScript.HANGUL)) {
                rom = HangulRomanizer.romanize(line);
            }
            applied |= !rom.equals(line);
            result.add(rom);
        }
        return applied ? toLines(result) : null;
    }

    @Nullable
    private static List<LyricsLine> alignIfWordSynced(Lyrics lyrics, @Nullable List<LyricsLine> lines,
                                                      boolean isWordSynced) {
        return isWordSynced && lines != null ? alignLinesToWordSync(lyrics, lines) : lines;
    }

    @Nullable
    private static List<LyricsLine> romanizeWordSynced(Lyrics lyrics) {
        if (lyrics.lines() == null) {
            return Collections.emptyList();
        }

        List<LyricsLine> origLines = lyrics.lines();
        List<String> allLines = new ArrayList<>(origLines.size());
        List<String> allSyllables = new ArrayList<>();
        int[] lineStructure = new int[origLines.size()];

        for (int i = 0; i < origLines.size(); i++) {
            LyricsLine line = origLines.get(i);
            String text = line.text() != null ? stripParentheses(line.text()).trim() : "";
            allLines.add(text);
            List<Word> words = line.words();
            lineStructure[i] = words.size();
            for (Word w : words) {
                allSyllables.add(w.text() != null ? w.text() : "");
            }
        }

        TextRomanization full = romanizeTexts(allLines);
        TextRomanization isolated = !allSyllables.isEmpty()
                ? romanizeTexts(allSyllables)
                : new TextRomanization(Collections.emptyList(), true);
        final boolean useFull = full.complete();
        final boolean useIsolated = isolated.complete();
        if (!useFull && !useIsolated) {
            // Both requests failed. Tell the caller so the next provider can run instead of
            // passing the original script off as a reading.
            return null;
        }

        List<String> fullLineResults = full.lines();
        List<String> isolatedResults = isolated.lines();

        List<LyricsLine> resultLines = new ArrayList<>(origLines.size());
        int globalSyllableIndex = 0;

        for (int i = 0; i < origLines.size(); i++) {
            LyricsLine line = origLines.get(i);
            String fullLineRom = useFull
                    && i < fullLineResults.size() && fullLineResults.get(i) != null
                    ? fullLineResults.get(i) : allLines.get(i);
            int count = lineStructure[i];
            List<Word> origWords = line.words();

            if (count == 0 || !line.hasWords()) {
                resultLines.add(new LyricsLine(line.startTimeMs(), line.endTimeMs(),
                        fullLineRom, Collections.emptyList(), line.agentId(), line.isDuet(), line.isBG(), line.songPart()));
                continue;
            }

            int endSyllableIndex = useIsolated
                    ? Math.min(globalSyllableIndex + count, isolatedResults.size())
                    : globalSyllableIndex;
            List<String> romanizedGuides = useIsolated && globalSyllableIndex < isolatedResults.size()
                    ? new ArrayList<>(isolatedResults.subList(globalSyllableIndex, endSyllableIndex))
                    : new ArrayList<>();
            while (romanizedGuides.size() < count) {
                romanizedGuides.add("");
            }

            globalSyllableIndex += count;

            List<String> alignedChunks = List.of(LocalRomanizer.allocateReading(
                    fullLineRom, count, romanizedGuides, LocalRomanizer.hasCjkWord(origWords)));

            List<Word> romanizedWords = new ArrayList<>(count);
            StringBuilder lineRomBuilder = new StringBuilder();

            for (int wIdx = 0; wIdx < count; wIdx++) {
                Word w = origWords.get(wIdx);
                String rom = (wIdx < alignedChunks.size() && alignedChunks.get(wIdx) != null) ? alignedChunks.get(wIdx) : "";
                romanizedWords.add(new Word(w.startMs(), w.endMs(), w.text(), rom, w.endsWithSpace(), w.ruby()));
                if (Utils.isNotEmpty(lineRomBuilder) && lineRomBuilder.charAt(lineRomBuilder.length() - 1) != ' ') {
                    lineRomBuilder.append(' ');
                }
                lineRomBuilder.append(rom);
                if (w.endsWithSpace()) {
                    lineRomBuilder.append(' ');
                }
            }

            String finalLineRom = !fullLineRom.isEmpty() ? fullLineRom : lineRomBuilder.toString().trim();

            resultLines.add(new LyricsLine(line.startTimeMs(), line.endTimeMs(),
                    finalLineRom, romanizedWords, line.agentId(), line.isDuet(), line.isBG(), line.songPart()));
        }

        return resultLines;
    }

    @Nullable
    private static List<LyricsLine> romanizeLineSynced(Lyrics lyrics) {
        if (lyrics.lines() == null) {
            return Collections.emptyList();
        }

        List<LyricsLine> origLines = lyrics.lines();
        List<String> texts = new ArrayList<>(origLines.size());
        for (LyricsLine l : origLines) {
            String text = l.text();
            texts.add(text != null ? stripParentheses(text).trim() : "");
        }

        TextRomanization romanizedResults = romanizeTexts(texts);
        if (!romanizedResults.complete()) {
            return null;
        }
        List<String> fetched = romanizedResults.lines();

        List<LyricsLine> result = new ArrayList<>(origLines.size());
        for (int i = 0; i < origLines.size(); i++) {
            LyricsLine origLine = origLines.get(i);
            String origText = texts.get(i);
            String roma = (i < fetched.size() && fetched.get(i) != null)
                    ? fetched.get(i) : origText;
            if (roma.isEmpty()) {
                roma = origText;
            }

            result.add(new LyricsLine(origLine.startTimeMs(), origLine.endTimeMs(),
                    roma, Collections.emptyList(), origLine.agentId(), origLine.isDuet(), origLine.isBG(), origLine.songPart()));
        }
        return result;
    }

    /** Romanizes non-Latin lines; an incomplete result lets the caller try the next provider. */
    private static TextRomanization romanizeTexts(List<String> texts) {
        List<Integer> indices = new ArrayList<>();
        List<String> toFetch = new ArrayList<>();
        List<String> result = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            String text = texts.get(i) != null ? texts.get(i) : "";
            result.add(text);
            if (!isPurelyLatinScript(text)) {
                indices.add(i);
                toFetch.add(text);
            }
        }
        if (toFetch.isEmpty()) {
            return new TextRomanization(result, true);
        }

        final String language = Settings.LYRICS_ROMANIZE_LANGUAGE.get();
        List<String> fetched = LyricsMerge.mapLinesOnline(toFetch, batch -> {
            try {
                return TextTranslator.romanize(batch, language);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
        if (fetched == null || fetched.size() != indices.size()) {
            return new TextRomanization(result, false);
        }
        for (int k = 0; k < indices.size(); k++) {
            result.set(indices.get(k), fetched.get(k));
        }
        return new TextRomanization(result, true);
    }

    private static List<LyricsLine> collectMatchingRomanizations(
            Map<String, List<LyricsLine>> romanizations, List<LyricsLine> allLines,
            boolean fallbackToSungLine) {
        // Keys are XML:lang from the file, with "romaji" standing in for a sidecar that named none.
        String langTag = LyricsRequests.isDefaultRomanizationLanguage()
                ? Requester.getAppLocale().toLanguageTag()
                : LyricsRequests.romanizationLanguage();
        String langCode = LyricsRequests.primarySubtag(langTag);

        List<String> matchedKeys = new ArrayList<>();
        for (String key : romanizations.keySet()) {
            if (key.startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)) continue;
            if (key.equals(langTag) || key.equals(langCode)
                    || key.startsWith(langCode + "-") || key.startsWith(langCode + "_")) {
                matchedKeys.add(key);
            }
        }

        if (matchedKeys.isEmpty()) {
            for (String key : romanizations.keySet()) {
                if (!key.startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)) {
                    matchedKeys.add(key);
                }
            }
        }

        if (matchedKeys.isEmpty()) {
            return null;
        }

        final int lineCount;
        {
            List<LyricsLine> first = romanizations.get(matchedKeys.get(0));
            lineCount = (first != null) ? first.size() : 0;
        }
        if (lineCount == 0) {
            return null;
        }

        List<LyricsLine> result = new ArrayList<>(lineCount);
        for (int i = 0; i < lineCount; i++) {
            final boolean background = allLines != null && i < allLines.size() && allLines.get(i).isBG();
            if (background) {
                // Main-vocal readings are not readings of a different-language background vocal.
                result.add(new LyricsLine(LyricsLine.NO_TIME, ""));
                continue;
            }
            StringBuilder merged = new StringBuilder();
            for (String key : matchedKeys) {
                List<LyricsLine> langLines = romanizations.get(key);
                if (langLines == null || i >= langLines.size()) continue;
                String text = langLines.get(i).text();
                if (text == null) continue;
                text = stripParentheses(text).trim();
                if (!text.isEmpty()) {
                    if (Utils.isNotEmpty(merged)) merged.append('\n');
                    merged.append(text);
                }
            }
            result.add(new LyricsLine(LyricsLine.NO_TIME, merged.toString()));
        }

        if (allLines != null) {
            for (int i = 0; i < result.size() && i < allLines.size(); i++) {
                final LyricsLine backgroundLine = allLines.get(i);
                if (!backgroundLine.isBG()) {
                    continue;
                }
                final String own = backgroundReadingAt(romanizations, i, backgroundLine.text(),
                        matchedKeys, langTag, langCode);
                if (!own.isEmpty()) {
                    result.set(i, new LyricsLine(LyricsLine.NO_TIME, own));
                    continue;
                }
                if (!fallbackToSungLine) {
                    continue;
                }
                String bgRoma = result.get(i).text();
                if (bgRoma == null || bgRoma.isEmpty()) {
                    for (int j = i - 1; j >= 0; j--) {
                        if (!allLines.get(j).isBG() && j < result.size()) {
                            String parentRoma = result.get(j).text();
                            if (parentRoma != null && !parentRoma.isEmpty()
                                    && canFallBackToSungReading(backgroundLine, allLines.get(j))) {
                                result.set(i, new LyricsLine(LyricsLine.NO_TIME, parentRoma));
                            }
                            break;
                        }
                    }
                }
            }
        }

        if (allLines == null || result.size() != allLines.size()) {
            return null;
        }
        return result;
    }

    /** The best background-language reading at {@code index}, independently of the main tracks. */
    private static String backgroundReadingAt(Map<String, List<LyricsLine>> romanizations, int index,
                                              @Nullable String backgroundText, List<String> preferredKeys,
                                              String langTag, String langCode) {
        String best = "";
        int bestScore = Integer.MIN_VALUE;
        for (Map.Entry<String, List<LyricsLine>> entry : romanizations.entrySet()) {
            final String fullKey = entry.getKey();
            if (fullKey == null || !fullKey.startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)) continue;
            final String key = fullKey.substring(LyricsMerge.BACKGROUND_TRACK_PREFIX.length());
            if (key.isEmpty()) continue;
            final String text = LyricsMerge.textAt(entry.getValue(), index);
            if (text.isEmpty()) continue;
            final int score = backgroundKeyScore(key, backgroundText, preferredKeys, langTag, langCode);
            if (score > bestScore) {
                best = text;
                bestScore = score;
            }
        }
        return best;
    }

    private static int backgroundKeyScore(String key, @Nullable String backgroundText,
                                          List<String> preferredKeys,
                                          String langTag, String langCode) {
        int score = 1;
        if (preferredKeys.contains(key)) score += 10;
        if (key.equals(langTag) || key.equals(langCode)) score += 20;
        if (key.startsWith(langCode + "-") || key.startsWith(langCode + "_")) score += 15;

        final String primary = LyricsRequests.primarySubtag(key).toLowerCase(Locale.ROOT);
        final ScriptDetector.Script script = ScriptDetector.detect(backgroundText);
        if (script == ScriptDetector.Script.JAPANESE) {
            if ("ja".equals(primary)) score += 100;
        } else if (script == ScriptDetector.Script.KOREAN) {
            if ("ko".equals(primary)) score += 100;
        } else if (script == ScriptDetector.Script.HAN) {
            if ("zh".equals(primary) || "cmn".equals(primary) || "yue".equals(primary)) {
                score += 100;
            } else if ("ja".equals(primary)) {
                score -= 20;
            }
        }
        return score;
    }

    /** Fall back only when a background line has no reading of its own and cannot be cross-language. */
    private static boolean canFallBackToSungReading(LyricsLine background, LyricsLine parent) {
        final String bgText = background.text().trim();
        final String parentText = parent.text().trim();
        if (bgText.isEmpty() || parentText.isEmpty()) return false;
        if (bgText.equals(parentText)) return true;
        if (isPurelyLatinScript(bgText)) return false;

        final ScriptDetector.Script bgScript = ScriptDetector.detect(bgText);
        final ScriptDetector.Script parentScript = ScriptDetector.detect(parentText);
        if (bgScript == ScriptDetector.Script.HAN && parentScript != ScriptDetector.Script.HAN) return false;
        if (bgScript == ScriptDetector.Script.JAPANESE && parentScript != ScriptDetector.Script.JAPANESE) return false;
        if (bgScript == ScriptDetector.Script.KOREAN && parentScript != ScriptDetector.Script.KOREAN) return false;
        return true;
    }

    private static String stripParentheses(@Nullable String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        boolean stripped = true;
        while (stripped && trimmed.length() >= 2) {
            stripped = false;
            char first = trimmed.charAt(0);
            char last = trimmed.charAt(trimmed.length() - 1);
            if ((first == '(' && last == ')')
                    || (first == '（' && last == '）')
                    || (first == '[' && last == ']')
                    || (first == '【' && last == '】')) {
                trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
                stripped = true;
            }
        }
        return trimmed;
    }

    private static boolean isMandarinPinyinToken(@Nullable String t) {
        if (t == null || t.isEmpty()) return false;
        String s = t.trim().toLowerCase(Locale.ROOT);
        if (s.contains(" ")) {
            for (String part : s.split("\\s+")) {
                if (isMandarinPinyinToken(part)) return true;
            }
            return false;
        }
        if (s.startsWith("zh") || s.startsWith("x") || s.startsWith("q")) {
            return true;
        }
        if (s.endsWith("ng") && !s.equals("ng")) {
            return true; // e.g. chang, zeng, zhang, zhong, etc.
        }
        if (s.endsWith("ian") || s.endsWith("iao") || s.endsWith("uang") || s.endsWith("iang")
                || s.endsWith("ong") || s.endsWith("eng") || s.endsWith("ang") || s.endsWith("uan")
                || s.endsWith("iong")) {
            return true;
        }
        return s.equals("ceng") || s.equals("cuan") || s.equals("zuan") || s.equals("zhe")
                || s.equals("dong") || s.equals("sheng") || s.equals("chuang")
                || s.equals("xian") || s.equals("qian") || s.equals("tian") || s.equals("lian")
                || s.equals("jian") || s.equals("bian") || s.equals("pian") || s.equals("mian")
                || s.equals("dian") || s.equals("nian") || s.equals("huan") || s.equals("guan")
                || s.equals("kuan") || s.equals("duan") || s.equals("tuan") || s.equals("luan")
                || s.equals("ruan") || s.equals("xuan") || s.equals("quan") || s.equals("juan")
                || s.equals("yang") || s.equals("ying") || s.equals("yong") || s.equals("wang")
                || s.equals("weng") || s.equals("xi");
    }

    /**
     * @param allowTilde Whether the written word already has a tilde. A tilde in the reading
     *                   is then part of the lyric, not a broken mora marker.
     */
    private static boolean isDegradedRomajiToken(@Nullable String t, boolean allowTilde) {
        if (t == null || t.isEmpty()) return false;
        String s = t.trim().toLowerCase(Locale.ROOT);
        if (s.contains(" ")) {
            for (String part : s.split("\\s+")) {
                if (isDegradedRomajiToken(part, allowTilde)) return true;
            }
            return false;
        }
        // A symbol or punctuation mark on its own.
        if (s.equals("-") || s.equals("^") || s.equals("_")
                || (!allowTilde && (s.equals("~") || s.equals("～")))) {
            return true;
        }
        // A doubled consonant on its own, which is a sokuon split from its mora.
        return s.equals("pp") || s.equals("tt") || s.equals("kk") || s.equals("ss")
                || s.equals("cc") || s.equals("dd") || s.equals("bb") || s.equals("ff")
                || s.equals("gg") || s.equals("hh") || s.equals("jj") || s.equals("mm")
                || s.equals("rr") || s.equals("ww") || s.equals("yy") || s.equals("zz");
    }

    /**
     * Whether a reading shipped by the provider is too broken to use.
     *
     * <p>Checks that say the data itself is wrong, such as mora fragments, stray symbols or
     * missing lines, always apply. With transliteration off, a non-Latin reading passes only
     * if its word readings supply the text.
     */
    public static boolean isProviderRomajiDegraded(@Nullable List<LyricsLine> embedded,
                                                   @Nullable List<LyricsLine> originalLines,
                                                   boolean perWord,
                                                   boolean allowTransliteration) {
        if (!perWord && (embedded == null || embedded.isEmpty())) {
            return true;
        }

        int totalTokens = 0;
        int totalChars = 0;
        int totalChecked = 0;
        int allSingleLetterTokens = 0;
        int japaneseLatinTokens = 0;
        int pinyinTokens = 0;

        if (embedded != null && !embedded.isEmpty()) {
            for (int li = 0; li < embedded.size(); li++) {
                LyricsLine line = embedded.get(li);
                String text = line.text();
                if (text == null || text.trim().isEmpty()) {
                    continue;
                }

                LyricsLine origLine = (originalLines != null && li < originalLines.size()) ? originalLines.get(li) : null;
                if (!allowTransliteration && !isPurelyLatinScript(text)
                        && (!perWord || !hasUsableWordReadingForLine(line, origLine))) {
                    return true;
                }
                totalChecked++;

                String origText = origLine != null ? origLine.text() : null;
                final boolean japaneseSource = ScriptDetector.containsKana(origText);

                // A pure kana or hangul reading was romanized above. Either script left in
                // the line means the provider sent mixed or unreadable text rather than a
                // reading, as does Han characters left alongside Latin romaji.
                if (ScriptDetector.containsKana(text)
                        || ScriptDetector.contains(text, Character.UnicodeScript.HANGUL)
                        || (ScriptDetector.contains(text, Character.UnicodeScript.HAN)
                                && ScriptDetector.contains(text, Character.UnicodeScript.LATIN)
                                && origText != null && !ScriptDetector.contains(origText, Character.UnicodeScript.LATIN))) {
                    return true;
                }

                // A tilde the lyric does not have is an artifact of the reading.
                for (int ci = 0; ci < text.length(); ci++) {
                    char c = text.charAt(ci);
                    if (c == '~' || c == '～') {
                        if (origText == null || (!origText.contains("~") && !origText.contains("～"))) {
                            return true; // symbol artifact like 3 ~ 6
                        }
                    }
                }

                int singleLetterTokens = 0;
                String[] tokens = text.trim().split("\\s+");
                for (String t : tokens) {
                    if (t.isEmpty()) {
                        continue;
                    }
                    if (isDegradedRomajiToken(t, containsTilde(origText))) {
                        return true; // trigger for pp 1-ri etc
                    }
                    // The length checks below were written for Latin readings. A Chinese
                    // character is one UTF-16 unit and `Character.isLetter`, so counting it
                    // would reject every transliteration as a line of single letters.
                    if (ScriptDetector.containsCjk(t)) {
                        continue;
                    }
                    if (!hasLetterOrDigit(t)) {
                        continue;
                    }
                    totalTokens++;
                    totalChars += t.length();
                    if (t.length() == 1 && Character.isLetter(t.charAt(0))
                            && !(japaneseSource && isJapaneseSingleLetterMora(t.charAt(0)))) {
                        singleLetterTokens++;
                        allSingleLetterTokens++;
                    }
                    if (japaneseSource && ScriptDetector.contains(t, Character.UnicodeScript.LATIN)) {
                        japaneseLatinTokens++;
                        if (isMandarinPinyinToken(t)) {
                            pinyinTokens++;
                        }
                    }
                }
                // Several lone letters mean the morae were split apart.
                if (singleLetterTokens >= 3 && japaneseSource) {
                    return true;
                }
            }
            if (totalChecked == 0) return true;
            // A pinyin reading against Japanese lyrics is the wrong song. Two syllables are
            // required so that one English word ending in "ng" cannot trigger it.
            if (pinyinTokens >= 2 && pinyinTokens * 2 >= japaneseLatinTokens) {
                return true;
            }
            if (originalLines != null) {
                int origNonEmpty = 0;
                for (LyricsLine l : originalLines) {
                    if (l.text() != null && !l.text().trim().isEmpty()) {
                        origNonEmpty++;
                    }
                }
                if (origNonEmpty > 0
                        && (double) totalChecked / origNonEmpty < MIN_READING_COVERAGE) {
                    return true;
                }
            }
        }

        // The per word readings are checked the same way.
        if (perWord && originalLines != null) {
            int totalWordTokens = 0;
            int charWordTokens = 0;
            int allSingleWordTokens = 0;
            int japaneseWordLatinTokens = 0;
            int pinyinWordTokens = 0;
            final int checkCount = Math.max(
                    embedded != null ? embedded.size() : 0,
                    originalLines.size());
            for (int li = 0; li < checkCount; li++) {
                LyricsLine origLine = li < originalLines.size() ? originalLines.get(li) : null;
                LyricsLine embLine = (embedded != null && li < embedded.size()) ? embedded.get(li) : null;
                List<Word> wordsToCheck = (embLine != null && !embLine.words().isEmpty())
                        ? embLine.words()
                        : (origLine != null ? origLine.words() : Collections.emptyList());
                if (wordsToCheck.isEmpty()) continue;

                String embText = embLine != null && embLine.text() != null ? embLine.text().trim() : "";
                String origLineText = origLine != null && origLine.text() != null ? origLine.text().trim() : "";
                final boolean hasValidWholeLine = !embText.isEmpty()
                        && !embText.equalsIgnoreCase(origLineText)
                        && isPurelyLatinScript(embText);
                final String lineSourceText = !origLineText.isEmpty() ? origLineText : embText;
                final boolean japaneseSource = ScriptDetector.containsKana(lineSourceText);
                int singleWordTokens = 0;
                boolean hasAnyWordRomaji = false;
                boolean hasMissingNonLatinWord = false;
                for (Word w : wordsToCheck) {
                    String origWord = w.text();
                    String r = w.romaji();
                    if (r != null && !r.trim().isEmpty()) {
                        hasAnyWordRomaji = true;
                        if (ScriptDetector.containsKana(r)
                                || ScriptDetector.contains(r, Character.UnicodeScript.HANGUL)) {
                            return true;
                        }
                        for (int ci = 0; ci < r.length(); ci++) {
                            char c = r.charAt(ci);
                            if (c == '~' || c == '～') {
                                if (origWord == null || (!origWord.contains("~") && !origWord.contains("～"))) {
                                    return true;
                                }
                            }
                        }

                        String[] tokens = r.trim().split("\\s+");
                        for (String t : tokens) {
                            if (t.isEmpty()) {
                                continue;
                            }
                            if (isDegradedRomajiToken(t, containsTilde(origWord))) {
                                return true; // trigger for 1-ri pp etc
                            }
                            if (ScriptDetector.containsCjk(t)) {
                                continue;
                            }
                            if (!hasLetterOrDigit(t)) {
                                continue;
                            }
                            totalWordTokens++;
                            charWordTokens += t.length();
                            if (t.length() == 1 && Character.isLetter(t.charAt(0))
                                    && !(japaneseSource && isJapaneseSingleLetterMora(t.charAt(0)))) {
                                singleWordTokens++;
                                allSingleWordTokens++;
                            }
                            if (japaneseSource && ScriptDetector.contains(t, Character.UnicodeScript.LATIN)) {
                                japaneseWordLatinTokens++;
                                if (isMandarinPinyinToken(t)) {
                                    pinyinWordTokens++;
                                }
                            }
                        }
                    } else if (origWord != null && hasLetterOrDigit(origWord) && !isPurelyLatinScript(origWord)) {
                        hasMissingNonLatinWord = true;
                    }
                }
                if (!hasValidWholeLine && hasAnyWordRomaji && hasMissingNonLatinWord) {
                    return true;
                }
                if (singleWordTokens >= 3 && japaneseSource) {
                    return true;
                }
            }
            if (pinyinWordTokens >= 2 && pinyinWordTokens * 2 >= japaneseWordLatinTokens) {
                return true;
            }
            if (totalWordTokens >= 2) {
                double avgWordLen = (double) charWordTokens / totalWordTokens;
                double singleLetterRatio = (double) allSingleWordTokens / totalWordTokens;
                if (avgWordLen < 1.4 || singleLetterRatio > 0.5) {
                    return true;
                }
            }
        }

        // Readings made of single letter tokens are mora fragments, not words.
        if (totalTokens >= 2) {
            double avgLen = (double) totalChars / totalTokens;
            double singleLetterRatio = (double) allSingleLetterTokens / totalTokens;
            return avgLen < 1.4 || singleLetterRatio > 0.5;
        }

        return false;
    }

    private static boolean isJapaneseSingleLetterMora(char c) {
        return switch (Character.toLowerCase(c)) {
            case 'a', 'i', 'u', 'e', 'o', 'n' -> true;
            default -> false;
        };
    }

    private static List<LyricsLine> alignLinesToWordSync(@Nullable Lyrics lyrics, @Nullable List<LyricsLine> rLines) {
        if (lyrics == null || lyrics.lines() == null || rLines == null) {
            return rLines;
        }
        List<LyricsLine> origLines = lyrics.lines();
        List<LyricsLine> out = new ArrayList<>(origLines.size());
        for (int i = 0; i < origLines.size(); i++) {
            LyricsLine orig = origLines.get(i);
            LyricsLine rLine = (i < rLines.size()) ? rLines.get(i) : null;
            if (rLine == null) {
                out.add(new LyricsLine(orig.startTimeMs(), ""));
                continue;
            }
            if (!orig.hasWords() || (rLine.hasWords() && rLine.words().size() == orig.words().size())) {
                out.add(rLine);
                continue;
            }
            String fullRoma = rLine.text() != null ? rLine.text().trim() : "";
            if (fullRoma.isEmpty()) {
                out.add(rLine);
                continue;
            }
            List<Word> origWords = orig.words();
            List<String> alignedChunks = List.of(LocalRomanizer.allocateReading(
                    fullRoma, origWords.size(), guidesForWords(origWords, fullRoma),
                    LocalRomanizer.hasCjkWord(origWords)));
            boolean allNonLatinCovered = true;
            List<Word> rWords = new ArrayList<>(origWords.size());
            for (int w = 0; w < origWords.size(); w++) {
                Word ow = origWords.get(w);
                String chunk = (w < alignedChunks.size()) ? alignedChunks.get(w) : "";
                String owText = ow.text() != null ? ow.text().trim() : "";
                if (!owText.isEmpty() && hasLetterOrDigit(owText) && !isPurelyLatinScript(owText)
                        && chunk.trim().isEmpty()) {
                    allNonLatinCovered = false;
                    break;
                }
                rWords.add(new Word(ow.startMs(), ow.endMs(), ow.text(), chunk, ow.endsWithSpace(), ow.ruby()));
            }
            out.add(new LyricsLine(orig.startTimeMs(), orig.endTimeMs(), fullRoma,
                    allNonLatinCovered ? rWords : Collections.emptyList(),
                    orig.agentId(), orig.isDuet(), orig.isBG(), orig.songPart()));
        }
        return out;
    }

    private static List<LyricsLine> toLines(List<String> texts) {
        List<LyricsLine> result = new ArrayList<>(texts.size());
        for (String text : texts) {
            if (text == null || text.equals("null")) {
                text = "";
            }
            result.add(new LyricsLine(LyricsLine.NO_TIME, stripParentheses(text).trim()));
        }
        return result;
    }

    public static boolean isPurelyLatinScript(@Nullable CharSequence text) {
        if (Utils.isEmpty(text)) return true;
        for (int i = 0; i < text.length(); ) {
            int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isDigit(cp)) continue;
            int type = Character.getType(cp);
            if (type == Character.DASH_PUNCTUATION || type == Character.START_PUNCTUATION
                    || type == Character.END_PUNCTUATION || type == Character.CONNECTOR_PUNCTUATION
                    || type == Character.OTHER_PUNCTUATION || type == Character.MATH_SYMBOL
                    || type == Character.CURRENCY_SYMBOL || type == Character.MODIFIER_SYMBOL
                    || type == Character.OTHER_SYMBOL) {
                continue;
            }
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script != Character.UnicodeScript.LATIN && script != Character.UnicodeScript.COMMON
                    && script != Character.UnicodeScript.INHERITED) {
                return false;
            }
        }
        return true;
    }

    /**
     * Scripts that can serve as a reading without the transliteration gate: Latin letters, and the
     * phonetic script kana, whose symbols say how a character sounds. Text that still
     * holds Han characters is not a reading of them, but the written line itself.
     */
    private static boolean isReadingScript(String text) {
        if (text == null || text.isEmpty()) return true;
        if (isPurelyLatinScript(text)) return true;
        return ScriptDetector.containsKana(text)
                && !ScriptDetector.contains(text, Character.UnicodeScript.HAN);
    }

    /** A local reading per word, used only to choose which whole tokens belong together. */
    private static List<String> guidesForWords(List<Word> words, String fullText) {
        final boolean allowTransliteration = Settings.LYRICS_ALLOW_TRANSLITERATION.get();
        final boolean targetHasCjk = ScriptDetector.containsCjk(fullText);
        List<String> guides = new ArrayList<>(words.size());
        for (Word w : words) {
            String text = w.text() != null ? w.text() : "";
            String guide = wordReading(w, allowTransliteration);
            // A Han word reading cannot guide a Latin line reading.
            if (!targetHasCjk && ScriptDetector.containsCjk(guide)) {
                guide = wordReading(w, false);
            }
            if (guide.isEmpty() && isPurelyLatinScript(text)) {
                guide = text.trim();
            }
            guides.add(guide);
        }
        return guides;
    }

    public interface Callback {
        // @param fromEmbedded source reading was the provider; @param skipped nothing was asked
        void onRomanized(@Nullable List<LyricsLine> romanizedLines,
                         boolean fromGoogle, boolean fromAI, @Nullable String aiModel,
                         boolean perWord, @Nullable String localDictionary,
                         boolean fromEmbedded, boolean skipped);

    }

    private record ProviderResult(List<LyricsLine> lines, boolean fromGoogle,
                                  boolean fromAI, @Nullable String model,
                                  @Nullable String localDictionary) {
    }

    /** The result of romanizing text online, and whether every non-Latin line was fetched. */
    private record TextRomanization(List<String> lines, boolean complete) {
    }
}
