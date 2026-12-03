/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.translation.TextTranslator;

/**
 * Aligns a provider's embedded auxiliary lines (romanization) to the original lyrics lines,
 * the way the upstream scripts do it: every original line is matched with the auxiliary line
 * whose start time falls inside its window. The result always has one entry per original line
 * so it can be rendered by index, with an empty string where no auxiliary line lines up.
 */
public final class LyricsMerge {

    /**
     * Only TTML states background lines separately, so only there does the prefix mean anything.
     */
    public static final String BACKGROUND_TRACK_PREFIX = "bg:";

    /**
     * A sung line matches anywhere before the next one starts, which would let a background line
     * take the following line's own.
     */
    private static final long BACKGROUND_MATCH_WINDOW_MS = 300L;

    private LyricsMerge() {
    }

    @Nullable
    public static List<LyricsLine> backgroundTrack(
            @Nullable Map<String, List<LyricsLine>> tracks, String languageKey) {
        return tracks == null ? null : tracks.get(BACKGROUND_TRACK_PREFIX + languageKey);
    }

    public static boolean hasBackgroundTrack(Lyrics lyrics,
                                             @Nullable Map<String, List<LyricsLine>> tracks) {
        if ("ttml".equals(lyrics.formatType())) {
            return true;
        }
        if (tracks == null) {
            return false;
        }
        for (String key : tracks.keySet()) {
            if (key.startsWith(BACKGROUND_TRACK_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    public static String textAt(@Nullable List<LyricsLine> track, int index) {
        if (track == null || index < 0 || index >= track.size()) {
            return "";
        }
        final String text = track.get(index).text();
        return text == null ? "" : text.trim();
    }

    public static boolean hasText(@Nullable List<LyricsLine> lines) {
        if (lines == null) {
            return false;
        }
        for (LyricsLine line : lines) {
            if (line.text() != null && !line.text().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public static boolean anyWordHasRomaji(@Nullable List<LyricsLine> lines) {
        if (lines == null) {
            return false;
        }
        for (LyricsLine line : lines) {
            for (Word word : line.words()) {
                if (word.romaji() != null && !word.romaji().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    public static Map<String, List<LyricsLine>> singleLanguageTranslations(
            @Nullable List<LyricsLine> lines, String lang) {
        if (!hasText(lines)) {
            return null;
        }
        Map<String, List<LyricsLine>> map = new HashMap<>();
        map.put(lang, lines);
        return map;
    }

    @Nullable
    public static List<String> mapLinesOnline(List<String> lines,
                                              Function<List<String>, List<String>> batch) {
        if (!Utils.isNetworkConnected()) {
            return null;
        }

        List<String> toMap = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (!line.isEmpty()) {
                toMap.add(line);
            }
        }

        List<String> mapped = new ArrayList<>(toMap.size());
        try {
            for (List<String> b : TextTranslator.splitByCharacterBudget(
                    toMap, TextTranslator.MAXIMUM_BATCH_CHARACTERS)) {
                List<String> r = batch.apply(b);
                // A mismatched count cannot be mapped back safely, and showing lines under the
                // wrong lyrics is worse than showing no result at all.
                if (r.size() != b.size()) {
                    return null;
                }
                mapped.addAll(r);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "mapLinesOnline failure", ex);
            return null;
        }

        List<String> result = new ArrayList<>(lines.size());
        int next = 0;
        for (String line : lines) {
            result.add(line.isEmpty() ? "" : mapped.get(next++));
        }
        return result;
    }

    /**
     * The lyric with one more credit line on it, or unchanged when it already carries that exact
     * line or either half is missing.
     */
    @Nullable
    public static Lyrics addCredit(@Nullable Lyrics lyrics, @Nullable String entry) {
        if (lyrics == null || entry == null) {
            return lyrics;
        }
        List<String> credits = new ArrayList<>();
        List<String> existing = lyrics.credits();
        if (existing != null) {
            credits.addAll(existing);
        }
        if (credits.contains(entry)) {
            return lyrics;
        }
        credits.add(entry);
        return new Lyrics(lyrics.lines(), lyrics.providerName(), lyrics.synced(),
                lyrics.romanization(), lyrics.translations(), lyrics.romanizations(),
                lyrics.songwriters(), dedupeCredits(credits), lyrics.rawFormat(), lyrics.formatType(),
                lyrics.sourceUrl(), lyrics.about(), lyrics.agentNames());
    }

    public static List<String> dedupeCredits(@Nullable List<String> credits) {
        if (credits == null || credits.size() < 2) {
            return credits;
        }
        final Map<String, Integer> bestByField = new HashMap<>();
        final List<String> out = new ArrayList<>(credits.size());
        for (String credit : credits) {
            if (credit == null) {
                continue;
            }
            final int colon = credit.indexOf(':');
            if (colon <= 0) {
                // Unkeyed line: keep it, but strip any exact duplicates of itself.
                if (!out.contains(credit)) {
                    out.add(credit);
                }
                continue;
            }
            String field = credit.substring(0, colon).trim().toLowerCase(java.util.Locale.ROOT);
            // Sources differ on singular/plural for the same field ("Artist" vs "artists").
            if (field.endsWith("s")) {
                field = field.substring(0, field.length() - 1);
            }
            final Integer at = bestByField.get(field);
            if (at == null) {
                bestByField.put(field, out.size());
                out.add(credit);
            } else {
                final String kept = out.get(at);
                if (credit.substring(colon + 1).trim().length()
                        > kept.substring(kept.indexOf(':') + 1).trim().length()) {
                    out.set(at, credit);
                }
            }
        }
        return out;
    }

    public static List<LyricsLine> mergeRomanization(List<LyricsLine> original,
                                                     @Nullable List<LyricsLine> auxiliary) {
        List<LyricsLine> result = new ArrayList<>(original.size());
        if (auxiliary == null || auxiliary.isEmpty()) {
            for (LyricsLine line : original) {
                result.add(new LyricsLine(line.startTimeMs(), ""));
            }
            return result;
        }

        List<LyricsLine> sorted = new ArrayList<>(auxiliary);
        sorted.sort(Comparator.comparingLong(LyricsLine::startTimeMs));
        int auxIdx = 0;
        final int auxCount = sorted.size();

        for (int i = 0, size = original.size(); i < size; i++) {
            LyricsLine orig = original.get(i);

            final long winStart = orig.startTimeMs();
            final long winEnd;
            if (orig.isBG()) {
                winEnd = winStart + BACKGROUND_MATCH_WINDOW_MS;
            } else {
                long foundEnd = Long.MAX_VALUE;
                for (int nextIdx = i + 1; nextIdx < size; nextIdx++) {
                    LyricsLine nextOrig = original.get(nextIdx);
                    if (!nextOrig.isBG() && nextOrig.startTimeMs() > winStart + 50L) {
                        foundEnd = nextOrig.startTimeMs();
                        break;
                    }
                }
                winEnd = foundEnd;
            }

            LyricsLine matchedLine = null;
            int bestIdx = -1;
            long bestDiff = Long.MAX_VALUE;
            for (int k = auxIdx; k < auxCount; k++) {
                LyricsLine cand = sorted.get(k);
                long auxStart = cand.startTimeMs();
                if (auxStart < winStart - 500L) {
                    if (k == auxIdx) {
                        auxIdx++;
                    }
                    continue;
                }
                if (auxStart >= winEnd) {
                    break;
                }
                long diff = Math.abs(auxStart - winStart);
                if (diff < bestDiff && diff <= 2500L) {
                    bestDiff = diff;
                    bestIdx = k;
                    matchedLine = cand;
                }
                if (auxStart >= winStart && diff <= 150L) {
                    break;
                }
            }
            if (bestIdx >= 0) {
                auxIdx = bestIdx + 1;
            }
            String matched = matchedLine != null ? matchedLine.text() : "";
            if (matchedLine != null && matchedLine.hasWords()) {
                result.add(new LyricsLine(winStart, matchedLine.endTimeMs(), matched == null ? "" : matched,
                        matchedLine.words(), orig.agentId(), orig.isDuet(), orig.isBG(), orig.songPart()));
            } else {
                result.add(new LyricsLine(winStart, matched == null ? "" : matched));
            }
        }
        return result;
    }
}
