/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.derive.LyricsRomanizer;
import app.morphe.extension.music.patches.lyrics.model.LyricsBracketSplitter;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.JapaneseMoraSplitter;
import app.morphe.extension.music.patches.lyrics.romanizers.KanaRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.KoreanReadingAligner;
import app.morphe.extension.music.patches.lyrics.romanizers.LocalRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.ReadingSlotAligner;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.patches.lyrics.utils.TextTrim;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * The reading a line is drawn with: the whole-line romanization, the provider's per-word one, and
 * the ruby of its words. Works on plain lyrics models, so it stays free of any view or span.
 */
final class LyricsReadingCalc {

    private LyricsReadingCalc() {
    }

    /**
     * The reading shown for a line, and where each word's own reading sits inside it.
     *
     * <p>Reading it off the words rather than off the stored reading keeps the two the same
     * string, so the highlight can follow the words without having to guess where a reading
     * of its own would land.
     */
    record Reading(@Nullable String text, @Nullable List<WordTiming> spans) {
    }

    /**
     * A background vocal that is drawn with its brackets, seen without them. Readings are always
     * made for this form, so they are the same if the brackets are kept or not.
     *
     * @param line    The line without brackets.
     * @param text    The drawn text without brackets.
     * @param timings The word timings, with their offsets in {@code text}.
     */
    private record Unbracketed(LyricsLine line, String text, @Nullable List<WordTiming> timings) {

        /** {@return null if the line is drawn without any brackets} */
        @Nullable
        static Unbracketed of(LyricsLine line, String drawnText, @Nullable List<WordTiming> drawnTimings) {
            if (!Settings.preserveBackgroundBrackets() || !LyricsTextUtils.isSecondaryLine(line)) {
                return null;
            }
            String text = LyricsBracketSplitter.stripAllBrackets(drawnText);
            if (text.length() == drawnText.length()) {
                return null;
            }

            List<WordTiming> timings = null;
            if (drawnTimings != null) {
                timings = new ArrayList<>(drawnTimings.size());
                for (WordTiming timing : drawnTimings) {
                    if (!holdsOnlyBrackets(timing, drawnText)) {
                        timings.add(withOffsets(timing, offsetWithoutBrackets(drawnText, timing.start()),
                                offsetWithoutBrackets(drawnText, timing.end())));
                    }
                }
            }

            LyricsLine unbracketed = new LyricsLine(line.startTimeMs(), line.endTimeMs(),
                    LyricsBracketSplitter.stripAllBrackets(line.text()), line.words(),
                    line.agentId(), line.isDuet(), true, line.songPart());
            return new Unbracketed(unbracketed, text, timings);
        }

        private static int offsetWithoutBrackets(String drawnText, int offset) {
            return LyricsBracketSplitter.stripAllBrackets(
                    drawnText.substring(0, Math.min(offset, drawnText.length()))).length();
        }
    }

    private static boolean holdsOnlyBrackets(WordTiming timing, String text) {
        final int end = Math.min(timing.end(), text.length());
        return LyricsBracketSplitter.stripAllBrackets(
                text.substring(Math.min(timing.start(), end), end)).trim().isEmpty();
    }

    private static WordTiming withOffsets(WordTiming timing, int start, int end) {
        return new WordTiming(start, end, timing.startMs(), timing.endMs(), timing.romaji(),
                timing.hasTrailingSpace(), timing.ruby(), timing.averaged(), timing.wordGroup());
    }

    private static WordTiming withRomaji(WordTiming timing, String romaji) {
        return new WordTiming(timing.start(), timing.end(), timing.startMs(), timing.endMs(), romaji,
                timing.hasTrailingSpace(), timing.ruby(), timing.averaged(), timing.wordGroup());
    }

    /**
     * @param timings Null when the caller wants the reading's text alone: they are what a
     *                whole-line reading is spread over.
     */
    static Reading readingFor(LyricsLine line, int index,
                              @Nullable List<LyricsLine> romanizedLines, boolean perWordRomaji,
                              @Nullable List<WordTiming> timings) {
        Unbracketed unbracketed = Unbracketed.of(line, LyricsTextUtils.displayLineText(line), timings);
        if (unbracketed != null) {
            return withBracketsOf(line, readingFor(unbracketed.line(), index, romanizedLines,
                    perWordRomaji, unbracketed.timings()));
        }
        String orig = LyricsTextUtils.displayLineText(line).trim();
        if (orig.isEmpty() || LyricsRomanizer.isPurelyLatinScript(orig)) {
            return new Reading(null, null);
        }
        if (perWordRomaji) {
            List<Word> words = readingWords(line, index, romanizedLines);
            String wholeLine = lineRomanizationAt(line, index, romanizedLines);
            // Only join per-word readings when every non-Latin token is covered cleanly without
            // leaking source script or distorting the line's whole reading.
            if (!words.isEmpty() && anyReading(words) && !shouldPreferWholeLine(words, wholeLine)) {
                StringBuilder text = new StringBuilder();
                List<WordTiming> spans = new ArrayList<>(words.size());
                String original = LyricsTextUtils.displayLineText(line);
                // A background vocal is drawn without its brackets, so its readings lose them too.
                final boolean secondary = LyricsTextUtils.isSecondaryLine(line);
                int at = 0;
                String previous = null;
                final boolean avg = timings != null && isEntirelyAveraged(timings);
                for (int wIdx = 0; wIdx < words.size(); wIdx++) {
                    Word word = words.get(wIdx);
                    // The line's own spacing tells a word handed over in pieces from one written whole; an
                    // unplaced word keeps the gap.
                    String own = LyricsTextUtils.stripBidiControls(
                            secondary ? LyricsBracketSplitter.stripAllBrackets(word.text()) : word.text()).trim();
                    String reading;
                    if (word.romaji() != null && !word.romaji().trim().isEmpty()) {
                        reading = word.romaji();
                    } else {
                        reading = word.text().trim();
                    }
                    if (secondary) {
                        reading = LyricsBracketSplitter.stripAllBrackets(reading);
                    }
                    // Strip bidi controls so a Latin reading keeps its direction.
                    reading = LyricsTextUtils.stripBidiControls(reading).trim();
                    if (reading.isEmpty()) {
                        continue;
                    }
                    final int found = own.isEmpty() ? -1 : original.indexOf(own, at);
                    if (Utils.isNotEmpty(text) && !sameWrittenWord(at, found, previous, own)) {
                        text.append(' ');
                    }
                    final int start = text.length();
                    text.append(reading);
                    int[][] subTokens = LocalRomanizer.readingTokens(reading);
                    long wStart = word.startMs();
                    long wEnd = windowEndFor(words, wIdx, word.endMs());
                    if (subTokens.length > 1 && wStart != LyricsLine.NO_TIME && wEnd > wStart) {
                        int[][] shiftedTokens = new int[subTokens.length][2];
                        for (int st = 0; st < subTokens.length; st++) {
                            shiftedTokens[st][0] = start + subTokens[st][0];
                            shiftedTokens[st][1] = start + subTokens[st][1];
                        }
                        spreadWordWindow(spans, shiftedTokens, 0, shiftedTokens.length, wStart, wEnd, avg);
                    } else {
                        spans.add(new WordTiming(start, text.length(), wStart, word.endMs(),
                                null, false, null, avg));
                    }
                    if (found >= 0) {
                        at = found + own.length();
                        previous = own;
                    }
                }
                String builtReading = text.toString();
                int totalTokens = LocalRomanizer.readingTokens(builtReading).length;
                if (!spans.isEmpty() && (spans.size() > 1 || totalTokens <= 1 || timings == null || timings.size() <= 1)) {
                    return new Reading(builtReading, closeReadingGaps(spans, line));
                }
            }
        }
        return wholeLineReading(line, index, romanizedLines, timings);
    }

    /** The brackets of the reading are lit with the words next to them. */
    private static Reading withBracketsOf(LyricsLine line, Reading reading) {
        if (reading.text() == null) {
            return reading;
        }
        String text = LyricsBracketSplitter.withBracketsOf(line.text(), reading.text());
        List<WordTiming> spans = reading.spans();
        if (spans == null || spans.isEmpty() || text.equals(reading.text())) {
            return new Reading(text, spans);
        }
        List<WordTiming> shifted = new ArrayList<>(LyricsSpanBuilder.shiftSpans(spans, 1));
        shifted.set(0, withOffsets(shifted.get(0), 0, shifted.get(0).end()));
        final int last = shifted.size() - 1;
        shifted.set(last, withOffsets(shifted.get(last), shifted.get(last).start(), text.length()));
        return new Reading(text, shifted);
    }

    /**
     * Puts the readings on the timings of the drawn text, with the brackets of the line around the
     * first and last reading.
     */
    private static List<WordTiming> withBracketsOf(LyricsLine line, String drawnText,
                                                   List<WordTiming> drawnTimings,
                                                   List<WordTiming> readings) {
        List<WordTiming> out = new ArrayList<>(drawnTimings.size());
        int first = -1;
        int last = -1;
        int next = 0;
        for (WordTiming drawn : drawnTimings) {
            if (holdsOnlyBrackets(drawn, drawnText)) {
                out.add(withRomaji(drawn, null)); // The brackets go around the readings below.
                continue;
            }
            WordTiming reading = readings.get(next++);
            if (reading.romaji() != null) {
                last = out.size();
                if (first < 0) {
                    first = last;
                }
            }
            out.add(withOffsets(reading, drawn.start(), drawn.end()));
        }
        if (first >= 0) {
            String brackets = LyricsBracketSplitter.withBracketsOf(line.text(), "");
            if (!brackets.isEmpty()) {
                WordTiming opening = out.get(first);
                out.set(first, withRomaji(opening, brackets.charAt(0)
                        + LyricsBracketSplitter.stripAllBrackets(opening.romaji())));
                WordTiming closing = out.get(last);
                String tail = closing.romaji();
                while (tail.length() > 1) { // Keep a leading bracket just added above.
                    tail = TextTrim.stripTrailing(tail);
                    if (tail.isEmpty()) {
                        break;
                    }
                    char c = tail.charAt(tail.length() - 1);
                    if (!LyricsBracketSplitter.isOpen(c) && !LyricsBracketSplitter.isClose(c)) {
                        break;
                    }
                    tail = tail.substring(0, tail.length() - 1);
                }
                out.set(last, withRomaji(closing, tail
                        + brackets.charAt(1) + (closing.hasTrailingSpace() ? " " : "")));
            }
        }
        return out;
    }

    /**
     * The line's word timings, each carrying the reading of its own syllable to be drawn under it.
     * Words already in Latin letters read as written and carry none.
     *
     * @return Null when the line has no reading to split up this way.
     */
    @Nullable
    @SuppressWarnings("DataFlowIssue")
    static List<WordTiming> buildSyllableRomanizedTimings(
            LyricsLine line, int index,
            @Nullable List<LyricsLine> romanizedLines,
            boolean perWordRomaji,
            @Nullable List<WordTiming> timings,
            String mainText,
            boolean embeddedReading) {
        if (timings == null || timings.isEmpty() || mainText.isEmpty()) {
            return null;
        }
        Unbracketed unbracketed = Unbracketed.of(line, mainText, timings);
        if (unbracketed != null) {
            List<WordTiming> readings = buildSyllableRomanizedTimings(unbracketed.line(), index,
                    romanizedLines, perWordRomaji, unbracketed.timings(), unbracketed.text(), embeddedReading);
            return readings == null ? null : withBracketsOf(line, mainText, timings, readings);
        }
        final boolean wantRoman = romanizedLines != null || perWordRomaji;
        final boolean lineHasRuby = hasAnyRuby(timings);
        if (!lineHasRuby && isEntirelyAveraged(timings) && !Settings.LYRICS_WORD_SYNC.get()) {
            return null;
        }
        if (!wantRoman && !lineHasRuby) {
            return null;
        }
        String cleanMain = LyricsTextUtils.stripBidiControls(mainText).trim();
        if (!lineHasRuby) {
            // Syllable-wise romanization cannot be shifted apart on joining scripts: their
            // clusters stay at the main syllables' x positions and overlap when wider. Such
            // lines keep the whole-line romanization instead, which flows naturally.
            if (cleanMain.isEmpty() || ScriptDetector.containsRtl(cleanMain)
                    || LyricsTextUtils.containsJoiningScript(cleanMain)
                    || (ScriptDetector.detect(cleanMain) == ScriptDetector.Script.OTHER
                    && !ScriptDetector.containsCjk(cleanMain))
                    || LyricsRomanizer.isPurelyLatinScript(cleanMain)) {
                return null;
            }
        } else if (cleanMain.isEmpty() || ScriptDetector.containsRtl(cleanMain)) {
            return null;
        }

        String wholeRoman = wantRoman ? lineRomanizationAt(line, index, romanizedLines) : null;
        if (!lineHasRuby && wholeRoman != null && LyricsTextUtils.stripBidiControls(wholeRoman).trim().equalsIgnoreCase(cleanMain)) {
            return null;
        }

        final int n = timings.size();
        String[] ownWords = new String[n];
        boolean[] isLatinWord = new boolean[n];
        for (int i = 0; i < n; i++) {
            WordTiming wt = timings.get(i);
            final int s = Math.max(0, Math.min(wt.start(), mainText.length()));
            final int e = Math.max(s, Math.min(wt.end(), mainText.length()));
            String own = LyricsTextUtils.stripBidiControls(mainText.substring(s, e)).trim();
            ownWords[i] = own;
            isLatinWord[i] = LyricsRomanizer.isPurelyLatinScript(own);
        }

        // Pre-compute ruby per word so ruby==original can be filtered before alignment.
        String[] ownRuby = new String[n];
        boolean[] rubyIsOriginal = new boolean[n];
        for (int i = 0; i < n; i++) {
            String ruby = timings.get(i).ruby();
            ownRuby[i] = ruby;
            rubyIsOriginal[i] = ruby != null && !ruby.isEmpty()
                    && ruby.equalsIgnoreCase(ownWords[i]);
        }

        String[] romTexts = new String[n];
        boolean[] romTrailingSpaces = new boolean[n];
        boolean populated = false;

        final boolean allowTransliteration = Settings.LYRICS_ALLOW_TRANSLITERATION.get();
        boolean hasNativeTimingRomaji = wantRoman;
        boolean anyNativeNonEmpty = false;
        if (wantRoman) {
            for (int i = 0; i < n; i++) {
                if (isLatinWord[i]) {
                    continue;
                }
                String tr = timings.get(i).romaji();
                if (tr != null && !tr.trim().isEmpty()
                        && (allowTransliteration || !ScriptDetector.containsCjk(tr))) {
                    anyNativeNonEmpty = true;
                } else {
                    hasNativeTimingRomaji = false;
                }
            }
        }
        final boolean hasWholeRoman = wholeRoman != null && !wholeRoman.trim().isEmpty();
        if (wantRoman && anyNativeNonEmpty && (hasNativeTimingRomaji || (embeddedReading && !hasWholeRoman))) {
            for (int i = 0; i < n; i++) {
                if (isLatinWord[i]) {
                    romTexts[i] = "";
                    romTrailingSpaces[i] = false;
                } else {
                    String r = timings.get(i).romaji();
                    r = r != null ? LyricsTextUtils.stripBidiControls(LyricsTextUtils.isSecondaryLine(line) ? LyricsBracketSplitter.stripAllBrackets(r) : r) : "";
                    String trimmed = r.trim();
                    if (trimmed.isEmpty() || (!allowTransliteration && ScriptDetector.containsCjk(trimmed))
                            || trimmed.equalsIgnoreCase(ownWords[i])) {
                        // Fill holes left after slicing mixed Han/Kana ruby words using the slot guide.
                        String fallback = !hasNativeTimingRomaji ? phoneticGuideFor(ownWords[i], mainText) : "";
                        fallback = fallback != null ? fallback.trim() : "";
                        romTexts[i] = (!fallback.isEmpty() && (allowTransliteration || !ScriptDetector.containsCjk(fallback))
                                && !fallback.equalsIgnoreCase(ownWords[i])) ? fallback : "";
                        romTrailingSpaces[i] = !romTexts[i].isEmpty() && timings.get(i).hasTrailingSpace();
                    } else {
                        romTrailingSpaces[i] = r.endsWith(" ") || timings.get(i).hasTrailingSpace();
                        romTexts[i] = trimmed;
                    }
                }
            }
            populated = true;
        }

        // If romanizedLines itself already carries per-word readings (for example Kuromoji-aligned
        // words) matching these timing slots 1-to-1, use them directly rather than joining and
        // re-guessing. Only bypass wholeRoman when all readable non-Latin slots are already covered.
        if (wantRoman && !populated && tryPopulateAlignedWordReadings(
                line, index, romanizedLines, timings, mainText, ownWords, isLatinWord,
                ownRuby, rubyIsOriginal, allowTransliteration, hasWholeRoman,
                romTexts, romTrailingSpaces)) {
            populated = true;
        }

        // Otherwise the line's whole reading, or one joined up from its words, is cut into pieces that
        // best match a reading worked out locally for each syllable.
        if (wantRoman && !populated) {
            if (wholeRoman == null || wholeRoman.trim().isEmpty()) {
                List<Word> rWords = readingWords(line, index, romanizedLines);
                if (!rWords.isEmpty() && anyReading(rWords)) {
                    StringBuilder sb = new StringBuilder();
                    for (Word rw : rWords) {
                        String r = rw.romaji();
                        // Skip romaji that equals the original, as it is not a reading.
                        if (r != null && !r.trim().isEmpty() && !r.trim().equalsIgnoreCase(rw.text().trim())
                                && (allowTransliteration || !ScriptDetector.containsCjk(r))) {
                            if (LyricsTextUtils.isSecondaryLine(line)) {
                                r = LyricsBracketSplitter.stripAllBrackets(r);
                            }
                            if (Utils.isNotEmpty(sb) && sb.charAt(sb.length() - 1) != ' ') {
                                sb.append(' ');
                            }
                            sb.append(r.trim());
                            if (rw.endsWithSpace() || r.endsWith(" ")) {
                                sb.append(' ');
                            }
                        }
                    }
                    String built = sb.toString().trim();
                    if (!built.isEmpty()) {
                        wholeRoman = built;
                    }
                }
            }

            List<String> guides = buildSlotGuides(mainText, timings, ownWords, isLatinWord, ownRuby, rubyIsOriginal);

            // Han in wholeRoman is original text, not a reading; replace with spaces.
            if (wholeRoman != null) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < wholeRoman.length(); i++) {
                    sb.append(ScriptDetector.isHan(wholeRoman.charAt(i)) ? ' ' : wholeRoman.charAt(i));
                }
                String filtered = sb.toString().trim();
                wholeRoman = filtered.isEmpty() ? null : filtered;
            }

            if (wholeRoman != null && !wholeRoman.trim().isEmpty()) {
                String strippedWhole = LyricsTextUtils.stripBidiControls(wholeRoman).trim();
                ReadingSlotAligner.AlignedChunk[] jaAligned =
                        JapaneseMoraSplitter.alignJapaneseLineToSlots(
                                strippedWhole, ownWords, isLatinWord, guides);
                ReadingSlotAligner.AlignedChunk[] koAligned = (jaAligned == null
                        && KoreanReadingAligner.hasKoreanScript(ownWords))
                        ? KoreanReadingAligner.alignKoreanLineToSlots(
                                strippedWhole, ownWords, isLatinWord, guides)
                        : null;
                ReadingSlotAligner.AlignedChunk[] scriptAligned =
                        jaAligned != null ? jaAligned : koAligned;
                String readingKey = readingKey(wholeRoman);
                if (scriptAligned != null && scriptAligned.length == n) {
                    for (int i = 0; i < n; i++) {
                        if (isLatinWord[i]) {
                            romTexts[i] = "";
                            romTrailingSpaces[i] = false;
                            continue;
                        }
                        String chunk = scriptAligned[i] != null && scriptAligned[i].text() != null
                                ? scriptAligned[i].text().trim() : "";
                        boolean trailingSpace = scriptAligned[i] != null && scriptAligned[i].trailingSpace();
                        final boolean hole = chunk.isEmpty();
                        if (hole || (!allowTransliteration && ScriptDetector.containsCjk(chunk))
                                || chunk.equalsIgnoreCase(ownWords[i])) {
                            String guide = guides.get(i);
                            String guideTrim = guide != null ? guide.trim() : "";
                            if (koAligned != null) {
                                chunk = (!guideTrim.isEmpty() && !guideTrim.equalsIgnoreCase(ownWords[i]))
                                        ? guideTrim : "";
                            } else {
                                chunk = embeddedReading || guideTrim.isEmpty()
                                        || (hole && readingKey.contains(readingKey(guideTrim)))
                                        ? "" : guideTrim;
                            }
                            if (!chunk.isEmpty() && hole && i > 0) {
                                for (int prev = i - 1; prev >= 0; prev--) {
                                    if (!romTexts[prev].isEmpty()) {
                                        romTrailingSpaces[prev] = true;
                                        break;
                                    }
                                }
                            }
                        }
                        romTexts[i] = chunk;
                        romTrailingSpaces[i] = !chunk.isEmpty() && trailingSpace;
                    }
                } else {
                    String[] aligned = LocalRomanizer.allocateReading(
                            strippedWhole, n, guides,
                            LocalRomanizer.hasCjkWord(ownWords));
                    for (int i = 0; i < n; i++) {
                        if (isLatinWord[i]) {
                            romTexts[i] = "";
                            romTrailingSpaces[i] = false;
                            continue;
                        }
                        String chunk = i < aligned.length && aligned[i] != null ? aligned[i] : "";
                        final boolean chunkTrailingSpace = chunk.endsWith(" ");
                        chunk = chunk.trim();
                        final boolean hole = chunk.isEmpty();
                        if (hole || (!allowTransliteration && ScriptDetector.containsCjk(chunk))
                                || chunk.equalsIgnoreCase(ownWords[i])) {
                            String guide = guides.get(i);
                            // A hole stays a hole when the line's reading already says this syllable somewhere:
                            // the guide is then a tail of a word the allocator placed in another slot.
                            chunk = embeddedReading || (hole && readingKey.contains(readingKey(guide)))
                                    ? "" : guide;
                        }
                        // Korean without spaces reads as one word
                        if (!ownWords[i].contains(" ") && chunk.contains(" ")
                                && ScriptDetector.contains(ownWords[i], Character.UnicodeScript.HANGUL)) {
                            chunk = chunk.replace(" ", "");
                        }
                        romTexts[i] = chunk;
                        romTrailingSpaces[i] = chunkTrailingSpace;
                    }
                    // Single-token reading can't wrap; spread over syllables so the line can
                    // break instead of running off the right edge.
                    if (!embeddedReading && n > 1 && countFilledChunks(aligned) <= 1) {
                        spreadSingleReading(strippedWhole,
                                romTexts, romTrailingSpaces, isLatinWord, guides, ownWords);
                    }
                }
                populated = true;
            } else {
                // No reading to cut up, so the local one is all there is.
                boolean anyGuide = false;
                for (int i = 0; i < n; i++) {
                    if (isLatinWord[i]) {
                        romTexts[i] = "";
                    } else {
                        String g = guides.get(i);
                        romTexts[i] = (g != null && !g.equalsIgnoreCase(ownWords[i]) && (allowTransliteration || !ScriptDetector.containsCjk(g)))
                                ? g.trim() : "";
                        if (!romTexts[i].isEmpty()) {
                            anyGuide = true;
                        }
                    }
                }
                populated = anyGuide;
            }
        }

        if (!populated && !lineHasRuby) {
            return null;
        }

        boolean anyRoman = false;
        boolean anyRuby = false;
        List<WordTiming> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            WordTiming wt = timings.get(i);
            final int s = Math.max(0, Math.min(wt.start(), mainText.length()));
            final int e = Math.max(s, Math.min(wt.end(), mainText.length()));
            String own = ownWords[i];

            String r = (isLatinWord[i] || romTexts[i] == null) ? "" : romTexts[i].trim();
            if (!r.isEmpty() && (r.equalsIgnoreCase(own) || (!allowTransliteration && ScriptDetector.containsCjk(r)))) {
                r = "";
            }

            final boolean mainHasTrailingSpace = wt.hasTrailingSpace()
                    || (e < mainText.length() && Character.isWhitespace(mainText.charAt(e)))
                    || (e > s && Character.isWhitespace(mainText.charAt(e - 1)))
                    || (i + 1 < n && timings.get(i + 1).start() > e
                    && mainText.substring(e, Math.min(mainText.length(), timings.get(i + 1).start())).indexOf(' ') >= 0);

            final boolean trailSpace = !r.isEmpty() && (mainHasTrailingSpace || romTrailingSpaces[i]);
            if (!r.isEmpty()) {
                anyRoman = true;
                r = r + (trailSpace ? " " : "");
            }
            String ruby = lineHasRuby && ownRuby[i] != null && !ownRuby[i].isEmpty()
                    ? ownRuby[i] : null;
            // Skip ruby that repeats the word as written, since the original already shows it.
            String drawnRuby = ruby != null && !ruby.equalsIgnoreCase(own) ? ruby : null;
            if (drawnRuby != null) {
                anyRuby = true;
            }
            out.add(new WordTiming(wt.start(), wt.end(), wt.startMs(), wt.endMs(),
                    r.isEmpty() ? null : r, trailSpace, drawnRuby, wt.averaged(), wt.wordGroup()));
        }

        return (anyRoman || anyRuby) ? out : null;
    }

    static int countFilledChunks(String[] chunks) {
        int filled = 0;
        for (String chunk : chunks) {
            if (chunk != null && !chunk.trim().isEmpty()) {
                filled++;
            }
        }
        return filled;
    }

    /** Spreads a reading the tokenizer couldn't split over its syllables so it can wrap. */
    static void spreadSingleReading(
            String reading, String[] romTexts, boolean[] romTrailingSpaces,
            boolean[] isLatinWord, List<String> guides, String[] ownWords) {
        final int n = romTexts.length;
        if (reading.isEmpty() || n < 2) {
            return;
        }
        int readingSlots = 0;
        for (int i = 0; i < n; i++) {
            if (!isLatinWord[i] && hasReadableText(ownWords[i])) {
                readingSlots++;
            }
        }
        if (readingSlots < 2) {
            return;
        }

        // Each syllable's own local reading splits the line the way it is said, when known.
        boolean allGuided = true;
        for (int i = 0; i < n; i++) {
            if (isLatinWord[i] || !hasReadableText(ownWords[i])) {
                continue;
            }
            String guide = guides.get(i);
            if (guide == null || guide.trim().isEmpty() || guide.equalsIgnoreCase(ownWords[i])) {
                allGuided = false;
                break;
            }
        }
        if (allGuided) {
            for (int i = 0; i < n; i++) {
                romTexts[i] = isLatinWord[i] ? "" : guides.get(i).trim();
                romTrailingSpaces[i] = false;
            }
            return;
        }

        // Shorter reading = one syllable's, leave where the allocator put it
        if (reading.codePointCount(0, reading.length()) <= readingSlots) {
            return;
        }

        // Split Japanese single-token romaji by moras rather than raw code-point offsets so
        // syllables never cut mid-consonant (e.g. "Kag" + "irin" or "t" + "ok" + "i").
        if (JapaneseMoraSplitter.hasJapaneseScript(ownWords)) {
            spreadJapaneseMoras(reading, readingSlots, romTexts, romTrailingSpaces, isLatinWord, guides, ownWords);
            return;
        }

        // Otherwise cut it by how much of the line each syllable is written with.
        int[] weights = new int[n];
        int totalWeight = 0;
        for (int i = 0; i < n; i++) {
            if (isLatinWord[i] || !hasReadableText(ownWords[i])) {
                continue;
            }
            final int weight = ownWords[i].codePointCount(0, ownWords[i].length());
            weights[i] = weight;
            totalWeight += weight;
        }
        if (totalWeight <= 0) {
            return;
        }
        final int codePoints = reading.codePointCount(0, reading.length());
        int previous = 0;
        int seenWeight = 0;
        int lastSlot = -1;
        for (int i = 0; i < n; i++) {
            if (isLatinWord[i] || weights[i] <= 0) {
                romTexts[i] = "";
                romTrailingSpaces[i] = false;
                continue;
            }
            lastSlot = i;
            seenWeight += weights[i];
            final int cutCodePoint = Math.min(codePoints,
                    Math.max(0, Math.round((float) codePoints * seenWeight / totalWeight)));
            final int cut = reading.offsetByCodePoints(0, cutCodePoint);
            romTexts[i] = reading.substring(previous, cut).trim();
            romTrailingSpaces[i] = false;
            previous = Math.max(previous, cut);
        }
        if (lastSlot >= 0 && previous < reading.length()) {
            romTexts[lastSlot] = (romTexts[lastSlot] + reading.substring(previous)).trim();
        }
    }

    private static void spreadJapaneseMoras(
            String reading,
            int readingSlots,
            String[] romTexts,
            boolean[] romTrailingSpaces,
            boolean[] isLatinWord,
            List<String> guides,
            String[] ownWords) {
        int[] slotIndices = new int[readingSlots];
        String[] slotTexts = new String[readingSlots];
        List<String> slotGuides = new ArrayList<>(readingSlots);
        int k = 0;
        for (int i = 0; i < romTexts.length; i++) {
            if (!isLatinWord[i] && hasReadableText(ownWords[i])) {
                slotIndices[k] = i;
                slotTexts[k] = ownWords[i];
                slotGuides.add(guides != null && i < guides.size() ? guides.get(i) : "");
                k++;
            } else {
                romTexts[i] = "";
                romTrailingSpaces[i] = false;
            }
        }
        List<String> moras = JapaneseMoraSplitter.partitionMorasToSlots(
                reading, readingSlots, slotGuides, slotTexts);
        for (int s = 0; s < readingSlots && s < moras.size(); s++) {
            romTexts[slotIndices[s]] = moras.get(s) != null ? moras.get(s).trim() : "";
            romTrailingSpaces[slotIndices[s]] = false;
        }
    }

    /** Normalized so a guide can be matched against a reading without spacing, case or punctuation. */
    static String readingKey(@Nullable String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            final int cp = text.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                out.appendCodePoint(Character.toLowerCase(cp));
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    /** Whether a slot is written with something a reading can belong to, not just punctuation. */
    static boolean hasReadableText(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            final int cp = text.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    static boolean isEntirelyAveraged(List<WordTiming> timings) {
        for (WordTiming timing : timings) {
            if (!timing.averaged()) {
                return false;
            }
        }
        return true;
    }

    /**
     * A local reading of one syllable, so the alignment compares Latin letters with Latin letters
     * and never with the script being read.
     */
    private static boolean tryPopulateAlignedWordReadings(
            LyricsLine line,
            int index,
            @Nullable List<LyricsLine> romanizedLines,
            List<WordTiming> timings,
            String mainText,
            String[] ownWords,
            boolean[] isLatinWord,
            String[] ownRuby,
            boolean[] rubyIsOriginal,
            boolean allowTransliteration,
            boolean hasWholeRoman,
            String[] romTexts,
            boolean[] romTrailingSpaces) {
        if (romanizedLines == null || index >= romanizedLines.size()) {
            return false;
        }
        final int n = ownWords.length;
        List<Word> rWords = romanizedLines.get(index).words();
        boolean secondaryLine = LyricsTextUtils.isSecondaryLine(line);
        if (rWords.size() != n || !anyReading(rWords)
                || !wordsMatchSlots(rWords, ownWords, secondaryLine)) {
            return false;
        }
        if (hasWholeRoman && !allNonLatinWordsHaveReading(
                rWords, ownWords, isLatinWord, allowTransliteration, secondaryLine)) {
            return false;
        }
        List<String> fallbackGuides = null;
        boolean anyFilled = false;
        for (int i = 0; i < n; i++) {
            if (isLatinWord[i]) {
                romTexts[i] = "";
                romTrailingSpaces[i] = false;
                continue;
            }
            Word rw = rWords.get(i);
            String trimmed = cleanWordRomanization(rw.romaji(), secondaryLine);
            if (trimmed.isEmpty() || (!allowTransliteration && ScriptDetector.containsCjk(trimmed))
                    || trimmed.equalsIgnoreCase(ownWords[i])) {
                if (fallbackGuides == null) {
                    fallbackGuides = buildSlotGuides(mainText, timings, ownWords, isLatinWord, ownRuby, rubyIsOriginal);
                }
                String fallback = (!rubyIsOriginal[i] && i < fallbackGuides.size()) ? fallbackGuides.get(i) : "";
                romTexts[i] = (!fallback.isEmpty() && (allowTransliteration || !ScriptDetector.containsCjk(fallback))
                        && !fallback.equalsIgnoreCase(ownWords[i])) ? fallback : "";
                romTrailingSpaces[i] = !romTexts[i].isEmpty() && (rw.endsWithSpace() || timings.get(i).hasTrailingSpace());
            } else {
                String rawRom = rw.romaji() != null ? rw.romaji() : "";
                romTexts[i] = trimmed;
                romTrailingSpaces[i] = rawRom.endsWith(" ") || rw.endsWithSpace() || timings.get(i).hasTrailingSpace();
            }
            if (!romTexts[i].isEmpty()) {
                anyFilled = true;
            }
        }
        return anyFilled;
    }

    private static String cleanWordRomanization(@Nullable String raw, boolean secondary) {
        if (raw == null) {
            return "";
        }
        return LyricsTextUtils.stripBidiControls(
                secondary ? LyricsBracketSplitter.stripAllBrackets(raw) : raw).trim();
    }

    private static boolean allNonLatinWordsHaveReading(
            List<Word> rWords,
            String[] ownWords,
            boolean[] isLatinWord,
            boolean allowTransliteration,
            boolean secondary) {
        for (int i = 0; i < ownWords.length; i++) {
            if (isLatinWord[i] || !hasReadableText(ownWords[i])) {
                continue;
            }
            String trimmed = cleanWordRomanization(rWords.get(i).romaji(), secondary);
            if (trimmed.isEmpty()
                    || (!allowTransliteration && ScriptDetector.containsCjk(trimmed))
                    || trimmed.equalsIgnoreCase(ownWords[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean wordsMatchSlots(List<Word> rWords, String[] ownWords, boolean secondary) {
        if (rWords.size() != ownWords.length) {
            return false;
        }
        for (int i = 0; i < ownWords.length; i++) {
            String raw = rWords.get(i).text();
            if (raw == null) {
                raw = "";
            }
            String clean = LyricsTextUtils.stripBidiControls(
                    secondary ? LyricsBracketSplitter.stripAllBrackets(raw) : raw).trim();
            if (!clean.equals(ownWords[i])) {
                return false;
            }
        }
        return true;
    }

    private static List<String> buildSlotGuides(
            String mainText,
            List<WordTiming> timings,
            String[] ownWords,
            boolean[] isLatinWord,
            String[] ownRuby,
            boolean[] rubyIsOriginal) {
        final int n = timings.size();
        int[] starts = new int[n];
        int[] ends = new int[n];
        for (int i = 0; i < n; i++) {
            WordTiming wt = timings.get(i);
            starts[i] = Math.max(0, Math.min(wt.start(), mainText.length()));
            ends[i] = Math.max(starts[i], Math.min(wt.end(), mainText.length()));
        }
        String[] contextual = LocalRomanizer.syllableReadingsInContext(mainText, starts, ends);
        List<String> guides = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (rubyIsOriginal[i]) {
                guides.add("");
                continue;
            }
            if (isLatinWord[i]) {
                guides.add(ownWords[i]);
                continue;
            }
            String g = (contextual != null && i < contextual.length) ? contextual[i] : "";
            if (Utils.isEmpty(g)) {
                g = guideFromRubyOrSlot(ownWords[i], ownRuby[i], mainText);
            }
            guides.add(g);
        }
        return guides;
    }

    private static String guideFromRubyOrSlot(String ownWord, @Nullable String ruby, String fullLineText) {
        if (ruby != null && !ruby.trim().isEmpty() && !ruby.equalsIgnoreCase(ownWord)) {
            String cleanRuby = ruby.trim();
            if (ScriptDetector.containsKana(cleanRuby)
                    && !ScriptDetector.contains(cleanRuby, Character.UnicodeScript.HAN)) {
                String kanaRom = KanaRomanizer.romanize(cleanRuby);
                if (!kanaRom.isEmpty()) {
                    return kanaRom;
                }
            }
        }
        return phoneticGuideFor(ownWord, fullLineText);
    }

    static String phoneticGuideFor(String ownWord, String fullLineText) {
        if (Utils.isEmpty(ownWord)) {
            return "";
        }
        String reading = LocalRomanizer.syllableReading(ownWord, fullLineText);
        return reading != null ? reading : "";
    }

    /**
     * The stored string stays the one drawn, so the words are measured against it and not
     * against the original.
     */
    static Reading wholeLineReading(LyricsLine line, int index,
                                    @Nullable List<LyricsLine> romanizedLines, @Nullable List<WordTiming> timings) {
        String whole = lineRomanizationAt(line, index, romanizedLines);
        if (whole == null || timings == null || timings.isEmpty()) {
            return new Reading(whole, null);
        }
        List<Word> words = wordsAt(LyricsTextUtils.displayLineText(line), timings);
        if (words.isEmpty()) {
            return new Reading(whole, null);
        }
        // Keep the returned text identical to the string whose offsets `spreadOverWords` measured.
        String effective = LocalRomanizer.readingForWords(words, whole);
        List<WordTiming> spans = spreadOverWords(words, effective, isEntirelyAveraged(timings));
        return new Reading(effective, spans != null && !spans.isEmpty() ? closeReadingGaps(spans, line) : null);
    }

    private static boolean shouldPreferWholeLine(List<Word> words, @Nullable String wholeLine) {
        if (wholeLine == null) {
            return false;
        }
        String trimmedWhole = wholeLine.trim();
        if (trimmedWhole.isEmpty() || !LyricsRomanizer.isPurelyLatinScript(trimmedWhole)) {
            return false;
        }
        StringBuilder romajiLetters = new StringBuilder();
        for (Word word : words) {
            String own = word.text() != null ? word.text().trim() : "";
            String roma = word.romaji() != null ? word.romaji().trim() : "";
            if (roma.isEmpty()) {
                if (!own.isEmpty() && !LyricsRomanizer.isPurelyLatinScript(own)) {
                    return true;
                }
                appendNormalizedLetters(romajiLetters, own);
            } else {
                appendNormalizedLetters(romajiLetters, roma);
            }
        }
        StringBuilder wholeLetters = new StringBuilder();
        appendNormalizedLetters(wholeLetters, trimmedWhole);
        return Utils.isNotEmpty(wholeLetters) && !romajiLetters.toString().equals(wholeLetters.toString());
    }

    private static void appendNormalizedLetters(StringBuilder out, String source) {
        for (int i = 0; i < source.length(); i++) {
            final char c = source.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(Character.toLowerCase(c));
            }
        }
    }

    static boolean anyReading(List<Word> words) {
        for (Word word : words) {
            String romaji = word.romaji();
            if (romaji != null && !romaji.trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether two written pieces are one word, which is the case only when the line has them side by
     * side. Han, Hangul and kana keep their gap either way, being a syllable each; letters are the
     * word they spell and must not be read apart.
     */
    static boolean sameWrittenWord(int from, int start,
                                   @Nullable String previous, String current) {
        if (previous == null || previous.isEmpty() || current.isEmpty() || start != from) {
            return false;
        }
        return !spellsSyllable(previous) && !spellsSyllable(current);
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    static boolean spellsSyllable(String piece) {
        return !piece.isEmpty() && (isCjkAt(piece, 0) || isCjkAt(piece, piece.length() - 1));
    }

    static boolean isCjkAt(String text, int index) {
        final char c = text.charAt(index);
        if (Character.isHighSurrogate(c) && index + 1 < text.length()
                && Character.isLowSurrogate(text.charAt(index + 1))) {
            return LyricsWordBoundaries.isCjkCodePoint(Character.toCodePoint(c, text.charAt(index + 1)));
        }
        return LyricsWordBoundaries.isCjkCodePoint(c);
    }

    /**
     * An aligned reading rides in the romanization's own lines; the lyric's own words are read
     * only when they already carry one, as a provider's ruby does.
     */
    static List<Word> readingWords(LyricsLine line, int index,
                                   @Nullable List<LyricsLine> romanizedLines) {
        if (romanizedLines != null && index < romanizedLines.size()) {
            List<Word> words = romanizedLines.get(index).words();
            if (!words.isEmpty()) {
                return words;
            }
        }
        return line.words();
    }

    static List<WordTiming> closeReadingGaps(List<WordTiming> spans, LyricsLine line) {
        List<Word> words = line.words();
        List<WordTiming> closed = new ArrayList<>(spans.size());
        for (int i = 0; i < spans.size(); i++) {
            WordTiming span = spans.get(i);
            long end = i + 1 < spans.size() ? spans.get(i + 1).startMs() : -1L;
            if (end < 0 && !words.isEmpty()) {
                end = words.get(words.size() - 1).endMs();
            }
            closed.add(end > span.endMs()
                    ? new WordTiming(span.start(), span.end(), span.startMs(), end,
                    span.romaji(), span.hasTrailingSpace(), span.ruby(), span.averaged(),
                    span.wordGroup())
                    : span);
        }
        return closed;
    }

    /** The ruby of a line's words, leaving out ruby that repeats the word as written. */
    @Nullable
    static String wholeLineRuby(LyricsLine line) {
        StringBuilder ruby = new StringBuilder();
        for (Word word : line.words()) {
            if (word.ruby() != null && !word.ruby().isEmpty()
                    && !word.ruby().equalsIgnoreCase(word.text().trim())) {
                ruby.append(word.ruby());
            }
            if (word.endsWithSpace()) {
                ruby.append(' ');
            }
        }
        String trimmed = ruby.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** The line's own romanization, without falling back to the per-word one. */
    @Nullable
    static String lineRomanizationAt(LyricsLine line, int index,
                                     @Nullable List<LyricsLine> romanizedLines) {
        if (romanizedLines == null || index >= romanizedLines.size()) {
            return null;
        }
        String origTrimmed = LyricsTextUtils.displayLineText(line).trim();
        if (origTrimmed.isEmpty() || LyricsRomanizer.isPurelyLatinScript(origTrimmed)) {
            return null;
        }
        String roma = romanizedLines.get(index).text();
        if (roma == null) {
            return null;
        }
        if (LyricsTextUtils.isSecondaryLine(line)) {
            roma = LyricsBracketSplitter.stripAllBrackets(roma);
            // The lead's reading carried down onto a far shorter background vocal is not its own.
            if (index > 0) {
                String prevRoma = romanizedLines.get(index - 1).text();
                if (prevRoma != null && prevRoma.trim().equalsIgnoreCase(roma.trim())
                        && prevRoma.trim().length() > origTrimmed.length() * 2 + 4) {
                    return null;
                }
            }
        }
        roma = roma.trim();
        return !roma.isEmpty() && !roma.equalsIgnoreCase(origTrimmed) ? roma : null;
    }

    static boolean hasAnyRuby(LyricsLine line) {
        for (Word word : line.words()) {
            if (word.ruby() != null && !word.ruby().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static boolean hasAnyRuby(List<WordTiming> timings) {
        for (WordTiming timing : timings) {
            if (timing.ruby() != null && !timing.ruby().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Text and words come back as one, so no word is lit at an offset from another string. */
    record Romanized(@Nullable String text, @Nullable List<WordTiming> spans) {
    }

    static Romanized romanizedWithTimings(LyricsLine line, int index,
                                          @Nullable List<LyricsLine> romanizedLines,
                                          @Nullable List<WordTiming> lineTimings) {
        // The provider's own per-word reading comes first: it has already said which syllable
        // belongs to which word, and only a reading left whole is spread by syllable count.
        Reading reading = readingFor(line, index, romanizedLines, true, lineTimings);
        return new Romanized(reading.text(), reading.spans());
    }

    /**
     * The words a whole-line reading is said with, measured against that reading. Needed where the
     * source left the reading whole: the line is then drawn word by word and nothing on it can be lit.
     * The timings are the karaoke pass's own, per character where the source gave none, so the
     * reading lands one syllable at a time.
     */
    @Nullable
    private static List<WordTiming> spreadOverWords(List<Word> words, String effective, boolean averaged) {
        int[][] tokens = LocalRomanizer.readingTokens(effective);
        if (tokens.length == 0) {
            return null;
        }
        int[][] spread = LocalRomanizer.spreadReading(words, effective);
        if (spread == null) {
            return spreadTokensProportionally(words, tokens, averaged);
        }
        List<WordTiming> spans = new ArrayList<>(tokens.length);
        for (int i = 0; i < words.size(); i++) {
            Word word = words.get(i);
            final int from = spread[i][0];
            final int to = Math.min(spread[i][1], tokens.length);
            if (to <= from) {
                continue;
            }
            spreadWordWindow(spans, tokens, from, to, word.startMs(),
                    windowEndFor(words, i, word.endMs()), averaged);
        }
        return spans.isEmpty() ? null : spans;
    }

    /**
     * Proportional fallback when the romanized token count differs from the spoken word count
     * (e.g. Arabic clitics like al-/wa- or compound transliterations). Guarantees that every
     * romanized token receives a monotonic karaoke timing window.
     */
    @Nullable
    private static List<WordTiming> spreadTokensProportionally(
            List<Word> words, int[][] tokens, boolean averaged) {
        if (words.isEmpty() || tokens.length == 0) {
            return null;
        }
        List<Integer> spokenIdx = new ArrayList<>(words.size());
        int totalWeight = 0;
        for (int i = 0; i < words.size(); i++) {
            String wText = words.get(i).text();
            if (hasReadableText(wText)) {
                spokenIdx.add(i);
                totalWeight += Math.max(1, spokenWeight(wText));
            }
        }
        if (spokenIdx.isEmpty()) {
            for (int i = 0; i < words.size(); i++) {
                spokenIdx.add(i);
                totalWeight += 1;
            }
        }
        final int M = spokenIdx.size();
        final int T = tokens.length;
        List<WordTiming> spans = new ArrayList<>(T);

        if (T >= M) {
            int remainingTokens = T - M;
            int remainingWeight = totalWeight;
            int tokenCursor = 0;
            for (int k = 0; k < M; k++) {
                int wordIndex = spokenIdx.get(k);
                Word word = words.get(wordIndex);
                int w = Math.max(1, spokenWeight(word.text()));
                int extra = (k == M - 1 || remainingWeight <= 0)
                        ? remainingTokens
                        : Math.min(remainingTokens, Math.round((float) remainingTokens * w / remainingWeight));
                int countHere = 1 + Math.max(0, extra);
                remainingTokens -= (countHere - 1);
                remainingWeight -= w;
                int from = tokenCursor;
                int to = (k == M - 1) ? T : Math.min(T, from + countHere);
                tokenCursor = to;
                if (to > from) {
                    spreadWordWindow(spans, tokens, from, to, word.startMs(),
                            windowEndFor(words, wordIndex, word.endMs()), averaged);
                }
            }
        } else {
            for (int t = 0; t < T; t++) {
                int kStart = (t * M) / T;
                int kEnd = Math.max(kStart + 1, ((t + 1) * M) / T);
                int firstWordIdx = spokenIdx.get(Math.min(M - 1, kStart));
                int lastWordIdx = spokenIdx.get(Math.min(M - 1, kEnd - 1));
                long startMs = words.get(firstWordIdx).startMs();
                long endMs = windowEndFor(words, lastWordIdx, words.get(lastWordIdx).endMs());
                spans.add(new WordTiming(tokens[t][0], tokens[t][1], startMs,
                        Math.max(endMs, startMs + 1), null, false, null, averaged));
            }
        }
        return spans.isEmpty() ? null : spans;
    }

    private static int spokenWeight(@Nullable String text) {
        if (text == null) return 1;
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    /**
     * Runs to the next word's start: a silence is swept rather than stalled on, and two words
     * whose timings overlap cannot light out of order.
     */
    static long windowEndFor(List<Word> words, int index, long wordEndMs) {
        if (index + 1 >= words.size()) {
            return wordEndMs;
        }
        Word word = words.get(index);
        final long nextStart = words.get(index + 1).startMs();
        if (nextStart > word.startMs() && nextStart != wordEndMs) {
            return nextStart;
        }
        return wordEndMs;
    }

    /**
     * Divided by how much each syllable spells: one window for all of them lights them at once,
     * and the lit edge, being the furthest, jumps to the word's last syllable.
     */
    static void spreadWordWindow(List<WordTiming> out, int[][] tokens,
                                 int from, int to, long startMs, long endMs,
                                 boolean averaged) {
        int spelling = 0;
        for (int at = from; at < to; at++) {
            spelling += tokens[at][1] - tokens[at][0];
        }
        final long window = endMs - startMs;
        if (spelling <= 0 || window <= 0) {
            // Nothing to divide by, so the syllables share what there is.
            final long end = Math.max(endMs, startMs + 1);
            for (int at = from; at < to; at++) {
                out.add(new WordTiming(tokens[at][0], tokens[at][1], startMs, end,
                        null, false, null, averaged));
            }
            return;
        }
        int said = 0;
        long cursor = startMs;
        for (int at = from; at < to; at++) {
            said += tokens[at][1] - tokens[at][0];
            final long share = at + 1 == to
                    ? Math.max(endMs, cursor + 1)
                    : Math.max(startMs + window * said / spelling, cursor + 1);
            out.add(new WordTiming(tokens[at][0], tokens[at][1], cursor, share,
                    null, false, null, averaged));
            cursor = share;
        }
    }

    /** One word per timing, which is all the placement needs to know about the line. */
    static List<Word> wordsAt(String text, List<WordTiming> lineTimings) {
        List<Word> words = new ArrayList<>(lineTimings.size());
        for (WordTiming timing : lineTimings) {
            final int start = timing.start();
            final int end = Math.min(timing.end(), text.length());
            if (start < 0 || start >= end) {
                continue;
            }
            words.add(new Word(timing.startMs(), timing.endMs(), text.substring(start, end),
                    timing.romaji(), timing.hasTrailingSpace(), timing.ruby()));
        }
        return words;
    }

    /** What a romanization-only line shows: its own, else the per-word one joined up. */
    @Nullable
    public static String romanizationForOnlyMode(LyricsLine line, int index,
                                                 @Nullable List<LyricsLine> romanizedLines) {
        return romanizedWithTimings(line, index, romanizedLines, null).text();
    }

    /**
     * Resolves clean line-level romanization text for Share Lyrics cards and clipboard copy,
     * preferring aligned syllable readings or whole-line romanization so incomplete per-word
     * arrays never leak raw source script characters into the romanization row.
     */
    @Nullable
    static String shareRomanization(
            LyricsLine line,
            int index,
            @Nullable List<LyricsLine> romanizedLines,
            boolean perWordRomaji,
            @Nullable List<WordTiming> timings,
            String mainText) {
        Unbracketed unbracketed = Unbracketed.of(line, mainText, timings);
        if (unbracketed != null) {
            String reading = shareRomanization(unbracketed.line(), index, romanizedLines, perWordRomaji,
                    unbracketed.timings(), unbracketed.text());
            return reading == null ? null : LyricsBracketSplitter.withBracketsOf(line.text(), reading);
        }
        final boolean embeddedReading = perWordRomaji
                && (romanizedLines == null || index >= romanizedLines.size());
        if (timings != null && !timings.isEmpty() && !mainText.isEmpty()
                && (romanizedLines != null || perWordRomaji)) {
            List<WordTiming> syl = buildSyllableRomanizedTimings(
                    line, index, romanizedLines, true, timings, mainText, embeddedReading);
            if (syl != null && !syl.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                boolean prevNeedsSpaceAfter = false;
                for (int i = 0; i < syl.size(); i++) {
                    WordTiming wt = syl.get(i);
                    int s = Math.max(0, Math.min(wt.start(), mainText.length()));
                    int e = Math.max(s, Math.min(wt.end(), mainText.length()));
                    String slice = mainText.substring(s, e).trim();
                    String piece = wt.romaji() != null ? wt.romaji().trim() : "";
                    boolean latinSlice = LyricsRomanizer.isPurelyLatinScript(slice);
                    if (piece.isEmpty() && latinSlice) {
                        piece = slice;
                    }
                    if (piece.isEmpty()) {
                        if (wt.hasTrailingSpace() && Utils.isNotEmpty(sb)) {
                            prevNeedsSpaceAfter = true;
                        }
                        continue;
                    }
                    if (Utils.isNotEmpty(sb) && (prevNeedsSpaceAfter || !latinSlice)) {
                        sb.append(' ');
                    }
                    sb.append(piece);
                    prevNeedsSpaceAfter = wt.hasTrailingSpace() || !latinSlice;
                }
                String joined = sb.toString().trim();
                if (!joined.isEmpty() && !joined.equalsIgnoreCase(mainText.trim())) {
                    return joined;
                }
            }
        }
        String whole = lineRomanizationAt(line, index, romanizedLines);
        if (whole != null && !whole.isEmpty()) {
            return whole;
        }
        if (perWordRomaji) {
            String fallback = readingFor(line, index, romanizedLines, true, timings).text();
            if (fallback != null) {
                String clean = fallback.trim();
                if (!clean.isEmpty() && !clean.equalsIgnoreCase(mainText.trim())) {
                    return clean;
                }
            }
        }
        return null;
    }
}
