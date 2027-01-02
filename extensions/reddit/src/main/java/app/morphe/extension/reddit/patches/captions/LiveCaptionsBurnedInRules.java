/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class LiveCaptionsBurnedInRules {

    static final String FOUND_NONE = "none";
    static final String FOUND_SPOKEN = "spoken";
    static final String FOUND_BAND = "band";

    private static final float CENTER_X_MIN_FRACTION = 0.10f;
    private static final float CENTER_X_MAX_FRACTION = 0.90f;
    private static final float MIN_LINE_HEIGHT_FRACTION = 0.022f;
    private static final float MIN_LINE_CENTER_Y_FRACTION = 0.30f;
    private static final float SAME_PLACE_TOLERANCE = 0.06f;
    private static final float REPLACED_PLACE_TOLERANCE = 0.03f;

    private static final int STATIC_MIN_SAMPLES = 9;
    private static final int MISSING_CLOSE_SAMPLES = 3;
    private static final int MIN_SPOKEN_WORD_LETTERS = 3;
    private static final long SPOKEN_BEFORE_MS = 6000L;
    private static final long SPOKEN_AFTER_MS = 3000L;
    private static final long SPOKEN_HISTORY_MAX_AGE_MS = 30000L;
    private static final int SPOKEN_MATCH_MIN_WORDS = 4;
    private static final int SPOKEN_MATCH_MIN_EVENTS = 2;
    private static final int BAND_MIN_EVENTS = 4;
    private static final int BAND_MIN_WORDS = 2;
    private static final int BAND_MAX_SAMPLE_SPAN = 14;
    private static final int OCR_FUZZY_MIN_LETTERS = 5;

    static final class Line {
        final String text;
        final float centerX;
        final float centerY;
        final float height;

        Line(String text, float centerX, float centerY, float height) {
            this.text = text;
            this.centerX = centerX;
            this.centerY = centerY;
            this.height = height;
        }
    }

    private final ArrayDeque<SpokenEntry> spokenHistory = new ArrayDeque<>();
    private final List<PendingLine> pendingLines = new ArrayList<>();
    private final List<List<String>> closedTexts = new ArrayList<>();
    private final Map<Integer, ChangedEvent> changedEventsBySample = new HashMap<>();

    private int sampleIndex;
    private String foundReason = FOUND_NONE;

    void reset() {
        spokenHistory.clear();
        pendingLines.clear();
        closedTexts.clear();
        changedEventsBySample.clear();
        sampleIndex = 0;
        foundReason = FOUND_NONE;
    }

    String getFoundReason() {
        return foundReason;
    }

    void onSpoken(String text, long nowMs) {
        if (!FOUND_NONE.equals(foundReason) || text == null || text.isEmpty()) {
            return;
        }
        Set<String> words = extractWords(text, MIN_SPOKEN_WORD_LETTERS);
        if (words.isEmpty()) {
            return;
        }
        pruneSpoken(nowMs);
        spokenHistory.addLast(new SpokenEntry(nowMs, words));

        for (int i = 0; i < pendingLines.size(); i++) {
            PendingLine p = pendingLines.get(i);
            if (nowMs >= p.firstSeenMs - SPOKEN_BEFORE_MS
                    && nowMs <= p.lastSeenMs + SPOKEN_AFTER_MS) {
                recordMatches(p.threeLetterWords, words, p.heardWords);
            }
        }
        for (ChangedEvent ev : changedEventsBySample.values()) {
            for (int i = 0; i < ev.lines.size(); i++) {
                EventLine line = ev.lines.get(i);
                if (nowMs >= line.firstSeenMs - SPOKEN_BEFORE_MS
                        && nowMs <= line.lastSeenMs + SPOKEN_AFTER_MS) {
                    recordMatches(line.threeLetterWords, words, line.heardWords);
                }
            }
        }
        if (isSpokenFound()) {
            foundReason = FOUND_SPOKEN;
        }
    }

    String onSample(List<Line> lines, long nowMs) {
        if (!FOUND_NONE.equals(foundReason)) {
            return foundReason;
        }
        sampleIndex++;
        pruneSpoken(nowMs);

        List<AcceptedLine> accepted = new ArrayList<>();
        if (lines != null) {
            for (int i = 0; i < lines.size(); i++) {
                Line line = lines.get(i);
                if (line == null || line.text == null) {
                    continue;
                }
                if (line.centerX < CENTER_X_MIN_FRACTION || line.centerX > CENTER_X_MAX_FRACTION) {
                    continue;
                }
                if (line.height < MIN_LINE_HEIGHT_FRACTION) {
                    continue;
                }
                if (line.centerY < MIN_LINE_CENTER_Y_FRACTION) {
                    continue;
                }
                List<String> words = normalizeWords(line.text);
                if (words.isEmpty()) {
                    continue;
                }
                accepted.add(new AcceptedLine(words, line.centerY));
            }
        }

        boolean[] matchedPending = new boolean[pendingLines.size()];
        boolean[] matchedAccepted = new boolean[accepted.size()];

        for (int i = 0; i < pendingLines.size(); i++) {
            PendingLine p = pendingLines.get(i);
            for (int j = 0; j < accepted.size(); j++) {
                if (matchedAccepted[j]) {
                    continue;
                }
                AcceptedLine a = accepted.get(j);
                if (isSamePlace(p.centerY, a.centerY) && isSameText(p.words, a.words)) {
                    matchedPending[i] = true;
                    matchedAccepted[j] = true;
                    final long prevLastSeenMs = p.lastSeenMs;
                    p.sampleCount++;
                    p.lastSeenMs = nowMs;
                    p.missedSamples = 0;
                    if (nowMs > prevLastSeenMs + SPOKEN_AFTER_MS) {
                        for (SpokenEntry entry : spokenHistory) {
                            if (entry.timeMs > prevLastSeenMs + SPOKEN_AFTER_MS
                                    && entry.timeMs <= p.lastSeenMs + SPOKEN_AFTER_MS) {
                                recordMatches(p.threeLetterWords, entry.words, p.heardWords);
                            }
                        }
                    }
                    break;
                }
            }
        }

        for (int i = pendingLines.size() - 1; i >= 0; i--) {
            if (!matchedPending[i]) {
                PendingLine p = pendingLines.get(i);
                boolean replaced = false;
                for (int j = 0; j < accepted.size(); j++) {
                    if (matchedAccepted[j]) {
                        continue;
                    }
                    AcceptedLine a = accepted.get(j);
                    if (Math.abs(p.centerY - a.centerY) <= REPLACED_PLACE_TOLERANCE
                            && !isSameText(p.words, a.words)) {
                        replaced = true;
                        break;
                    }
                }
                if (replaced) {
                    pendingLines.remove(i);
                    closePending(p);
                } else {
                    p.missedSamples++;
                    if (p.missedSamples >= MISSING_CLOSE_SAMPLES) {
                        pendingLines.remove(i);
                        closePending(p);
                    }
                }
            }
        }

        for (int j = 0; j < accepted.size(); j++) {
            if (matchedAccepted[j]) {
                continue;
            }
            AcceptedLine a = accepted.get(j);
            PendingLine p = new PendingLine(sampleIndex, nowMs, a.centerY, a.words);
            if (matchesClosedText(a.words)) {
                p.knownStatic = true;
                markStaticRetroactively(a.words);
            } else {
                for (SpokenEntry entry : spokenHistory) {
                    if (entry.timeMs >= p.firstSeenMs - SPOKEN_BEFORE_MS
                            && entry.timeMs <= p.lastSeenMs + SPOKEN_AFTER_MS) {
                        recordMatches(p.threeLetterWords, entry.words, p.heardWords);
                    }
                }
            }
            pendingLines.add(p);
        }

        if (isSpokenFound()) {
            foundReason = FOUND_SPOKEN;
            return foundReason;
        }
        if (isBandFound()) {
            foundReason = FOUND_BAND;
            return foundReason;
        }
        return FOUND_NONE;
    }

    private void closePending(PendingLine p) {
        final boolean isStatic = p.knownStatic || p.sampleCount >= STATIC_MIN_SAMPLES || matchesClosedText(p.words);
        closedTexts.add(p.words);
        if (isStatic) {
            markStaticRetroactively(p.words);
            return;
        }

        EventLine line = new EventLine(p.centerY, p.firstSeenMs, p.lastSeenMs, p.words,
                p.threeLetterWords, p.heardWords);
        for (SpokenEntry entry : spokenHistory) {
            if (entry.timeMs >= line.firstSeenMs - SPOKEN_BEFORE_MS
                    && entry.timeMs <= line.lastSeenMs + SPOKEN_AFTER_MS) {
                recordMatches(line.threeLetterWords, entry.words, line.heardWords);
            }
        }

        ChangedEvent ev = changedEventsBySample.get(p.firstSampleIndex);
        if (ev == null) {
            ev = new ChangedEvent(p.firstSampleIndex, line);
            changedEventsBySample.put(p.firstSampleIndex, ev);
        } else {
            ev.lines.add(line);
        }
    }

    private void markStaticRetroactively(List<String> words) {
        Iterator<ChangedEvent> it = changedEventsBySample.values().iterator();
        while (it.hasNext()) {
            ChangedEvent ev = it.next();
            for (int i = ev.lines.size() - 1; i >= 0; i--) {
                if (isSameText(ev.lines.get(i).words, words)) {
                    ev.lines.remove(i);
                }
            }
            if (ev.lines.isEmpty()) {
                it.remove();
            }
        }
    }

    private boolean matchesClosedText(List<String> words) {
        for (int i = 0; i < closedTexts.size(); i++) {
            if (isSameText(words, closedTexts.get(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean isSpokenFound() {
        // Also count still-pending replacement lines so spoken subtitles resolve before the second line closes.
        Map<Integer, SpokenEvent> events = new HashMap<>();
        for (ChangedEvent ev : changedEventsBySample.values()) {
            SpokenEvent spoken = new SpokenEvent();
            for (int i = 0; i < ev.lines.size(); i++) {
                EventLine line = ev.lines.get(i);
                spoken.add(line.centerY, line.threeLetterWords, line.heardWords);
            }
            events.put(ev.firstSampleIndex, spoken);
        }
        for (int i = 0; i < pendingLines.size(); i++) {
            PendingLine p = pendingLines.get(i);
            if (p.knownStatic || p.firstSampleIndex <= 1 || !replacesChangedEvent(p.centerY)) {
                continue;
            }
            SpokenEvent spoken = events.get(p.firstSampleIndex);
            if (spoken == null) {
                spoken = new SpokenEvent();
                events.put(p.firstSampleIndex, spoken);
            }
            spoken.add(p.centerY, p.threeLetterWords, p.heardWords);
        }
        List<SpokenEvent> counted = new ArrayList<>();
        for (SpokenEvent ev : events.values()) {
            final int total = ev.threeLetterWords.size();
            if (total == 0) {
                continue;
            }
            final int heard = ev.heardWords.size();
            if (heard * 2 >= total) {
                counted.add(ev);
            }
        }
        if (counted.size() < SPOKEN_MATCH_MIN_EVENTS) {
            return false;
        }
        Set<String> allHeard = new HashSet<>();
        for (int i = 0; i < counted.size(); i++) {
            SpokenEvent ev = counted.get(i);
            final float y = ev.centerY();
            boolean hasSamePlacePeer = false;
            for (int j = 0; j < counted.size(); j++) {
                if (i != j && isSamePlace(y, counted.get(j).centerY())) {
                    hasSamePlacePeer = true;
                    break;
                }
            }
            if (hasSamePlacePeer) {
                allHeard.addAll(ev.heardWords);
            }
        }
        return allHeard.size() >= SPOKEN_MATCH_MIN_WORDS;
    }

    private boolean replacesChangedEvent(float centerY) {
        for (ChangedEvent ev : changedEventsBySample.values()) {
            for (int i = 0; i < ev.lines.size(); i++) {
                if (Math.abs(ev.lines.get(i).centerY - centerY) <= REPLACED_PLACE_TOLERANCE) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isBandFound() {
        if (changedEventsBySample.size() < BAND_MIN_EVENTS) {
            return false;
        }
        List<ChangedEvent> qualifying = new ArrayList<>();
        for (ChangedEvent ev : changedEventsBySample.values()) {
            if (ev.wordCount() >= BAND_MIN_WORDS) {
                qualifying.add(ev);
            }
        }
        if (qualifying.size() < BAND_MIN_EVENTS) {
            return false;
        }
        Collections.sort(qualifying, Comparator.comparingInt(e -> e.firstSampleIndex));

        for (int i = 0; i < qualifying.size(); i++) {
            final float anchorY = qualifying.get(i).centerY();
            List<ChangedEvent> chain = new ArrayList<>();
            Set<String> prevWords = null;
            for (int j = 0; j < qualifying.size(); j++) {
                ChangedEvent cur = qualifying.get(j);
                if (!isSamePlace(cur.centerY(), anchorY)) {
                    continue;
                }
                Set<String> curWords = cur.wordSet();
                if (!chain.isEmpty()) {
                    if (sharedWordCount(prevWords, curWords) * 2 >= curWords.size()) {
                        continue;
                    }
                }
                chain.add(cur);
                prevWords = curWords;
                while (!chain.isEmpty()
                        && cur.firstSampleIndex - chain.get(0).firstSampleIndex >= BAND_MAX_SAMPLE_SPAN) {
                    chain.remove(0);
                }
                if (chain.size() >= BAND_MIN_EVENTS) {
                    return true;
                }
            }
        }
        return false;
    }

    private void pruneSpoken(long nowMs) {
        while (!spokenHistory.isEmpty()) {
            SpokenEntry first = spokenHistory.peekFirst();
            if (first == null || nowMs - first.timeMs > SPOKEN_HISTORY_MAX_AGE_MS) {
                spokenHistory.pollFirst();
            } else {
                break;
            }
        }
    }

    private static boolean isSamePlace(float y1, float y2) {
        return Math.abs(y1 - y2) <= SAME_PLACE_TOLERANCE;
    }

    static boolean isSameText(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        List<String> longer = a.size() >= b.size() ? a : b;
        List<String> shorter = a.size() >= b.size() ? b : a;
        boolean[] used = new boolean[shorter.size()];
        int matched = 0;
        for (int i = 0; i < longer.size(); i++) {
            String w = longer.get(i);
            for (int j = 0; j < shorter.size(); j++) {
                if (!used[j] && wordsMatch(w, shorter.get(j))) {
                    used[j] = true;
                    matched++;
                    break;
                }
            }
        }
        if (matched * 5 >= longer.size() * 3) {
            return true;
        }
        String sa = joinWords(a);
        String sb = joinWords(b);
        final int longerLen = Math.max(sa.length(), sb.length());
        final int dist = levenshtein(sa, sb);
        return (longerLen - dist) * 10 >= longerLen * 7;
    }

    private static String joinWords(List<String> words) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(words.get(i));
        }
        return sb.toString();
    }

    private static int levenshtein(String a, String b) {
        final int la = a.length();
        final int lb = b.length();
        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];
        for (int j = 0; j <= lb; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            final char ca = a.charAt(i - 1);
            for (int j = 1; j <= lb; j++) {
                final int cost = ca == b.charAt(j - 1) ? 0 : 1;
                final int del = prev[j] + 1;
                final int ins = cur[j - 1] + 1;
                final int sub = prev[j - 1] + cost;
                cur[j] = Math.min(sub, Math.min(del, ins));
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[lb];
    }

    private static int sharedWordCount(Set<String> prev, Set<String> cur) {
        int shared = 0;
        for (String w : cur) {
            if (prev.contains(w)) {
                shared++;
            } else {
                for (String p : prev) {
                    if (wordsMatch(w, p)) {
                        shared++;
                        break;
                    }
                }
            }
        }
        return shared;
    }

    private static void recordMatches(Set<String> lineWords, Set<String> spokenWords, Set<String> out) {
        for (String lw : lineWords) {
            if (out.contains(lw)) {
                continue;
            }
            if (spokenWords.contains(lw)) {
                out.add(lw);
                continue;
            }
            if (countLetters(lw) >= OCR_FUZZY_MIN_LETTERS) {
                for (String sw : spokenWords) {
                    if (wordsMatch(lw, sw)) {
                        out.add(lw);
                        break;
                    }
                }
            }
        }
    }

    private static boolean wordsMatch(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        if (Math.max(countLetters(a), countLetters(b)) < OCR_FUZZY_MIN_LETTERS) {
            return false;
        }
        return editDistanceAtMostOne(a, b);
    }

    private static boolean editDistanceAtMostOne(String a, String b) {
        final int la = a.length();
        final int lb = b.length();
        if (Math.abs(la - lb) > 1) {
            return false;
        }
        if (la == lb) {
            int diffs = 0;
            for (int i = 0; i < la; i++) {
                if (a.charAt(i) != b.charAt(i)) {
                    diffs++;
                    if (diffs > 1) {
                        return false;
                    }
                }
            }
            return true;
        }
        String shorter = la < lb ? a : b;
        String longer = la < lb ? b : a;
        int i = 0;
        int j = 0;
        boolean skipped = false;
        while (i < shorter.length() && j < longer.length()) {
            if (shorter.charAt(i) == longer.charAt(j)) {
                i++;
                j++;
            } else if (skipped) {
                return false;
            } else {
                skipped = true;
                j++;
            }
        }
        return true;
    }

    private static List<String> normalizeWords(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder current = new StringBuilder();
        final int len = lower.length();
        for (int i = 0; i < len; ) {
            final int cp = lower.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                current.appendCodePoint(cp);
            } else if (current.length() > 0) {
                out.add(current.toString());
                current.setLength(0);
            }
            i += Character.charCount(cp);
        }
        if (current.length() > 0) {
            out.add(current.toString());
        }
        return out;
    }

    private static Set<String> extractWords(String text, int minLetters) {
        List<String> words = normalizeWords(text);
        Set<String> set = new HashSet<>();
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (countLetters(w) >= minLetters) {
                set.add(w);
            }
        }
        return set;
    }

    private static Set<String> filterMinLetters(List<String> words, int minLetters) {
        Set<String> set = new HashSet<>();
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (countLetters(w) >= minLetters) {
                set.add(w);
            }
        }
        return set;
    }

    private static int countLetters(String word) {
        int count = 0;
        for (int i = 0; i < word.length(); ) {
            final int cp = word.codePointAt(i);
            if (Character.isLetter(cp)) {
                count++;
            }
            i += Character.charCount(cp);
        }
        return count;
    }

    private static final class SpokenEntry {
        final long timeMs;
        final Set<String> words;

        SpokenEntry(long timeMs, Set<String> words) {
            this.timeMs = timeMs;
            this.words = words;
        }
    }

    private static final class AcceptedLine {
        final List<String> words;
        final float centerY;

        AcceptedLine(List<String> words, float centerY) {
            this.words = words;
            this.centerY = centerY;
        }
    }

    private static final class PendingLine {
        final int firstSampleIndex;
        final long firstSeenMs;
        final float centerY;
        final List<String> words;
        final Set<String> threeLetterWords;
        final Set<String> heardWords = new HashSet<>();
        long lastSeenMs;
        int sampleCount = 1;
        int missedSamples;
        boolean knownStatic;

        PendingLine(int firstSampleIndex, long firstSeenMs, float centerY, List<String> words) {
            this.firstSampleIndex = firstSampleIndex;
            this.firstSeenMs = firstSeenMs;
            this.lastSeenMs = firstSeenMs;
            this.centerY = centerY;
            this.words = words;
            this.threeLetterWords = filterMinLetters(words, MIN_SPOKEN_WORD_LETTERS);
        }
    }

    private static final class EventLine {
        final float centerY;
        final long firstSeenMs;
        final long lastSeenMs;
        final List<String> words;
        final Set<String> threeLetterWords;
        final Set<String> heardWords;

        EventLine(
                float centerY,
                long firstSeenMs,
                long lastSeenMs,
                List<String> words,
                Set<String> threeLetterWords,
                Set<String> heardWords) {
            this.centerY = centerY;
            this.firstSeenMs = firstSeenMs;
            this.lastSeenMs = lastSeenMs;
            this.words = words;
            this.threeLetterWords = threeLetterWords;
            this.heardWords = new HashSet<>(heardWords);
        }
    }

    private static final class ChangedEvent {
        final int firstSampleIndex;
        final List<EventLine> lines = new ArrayList<>();

        ChangedEvent(int firstSampleIndex, EventLine firstLine) {
            this.firstSampleIndex = firstSampleIndex;
            this.lines.add(firstLine);
        }

        float centerY() {
            float sum = 0f;
            for (int i = 0; i < lines.size(); i++) {
                sum += lines.get(i).centerY;
            }
            return lines.isEmpty() ? 0f : sum / lines.size();
        }

        int wordCount() {
            int count = 0;
            for (int i = 0; i < lines.size(); i++) {
                count += lines.get(i).words.size();
            }
            return count;
        }

        Set<String> wordSet() {
            Set<String> set = new HashSet<>();
            for (int i = 0; i < lines.size(); i++) {
                set.addAll(lines.get(i).words);
            }
            return set;
        }
    }

    private static final class SpokenEvent {
        final Set<String> threeLetterWords = new HashSet<>();
        final Set<String> heardWords = new HashSet<>();
        float centerYSum;
        int lineCount;

        void add(float centerY, Set<String> three, Set<String> heard) {
            centerYSum += centerY;
            lineCount++;
            threeLetterWords.addAll(three);
            heardWords.addAll(heard);
        }

        float centerY() {
            return lineCount == 0 ? 0f : centerYSum / lineCount;
        }
    }
}
