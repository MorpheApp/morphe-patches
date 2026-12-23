/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;

/**
 * A single lyrics line.
 *
 * @param startTimeMs Start time in milliseconds, or {@link #NO_TIME} for unsynced lyrics.
 * @param endTimeMs   End time in milliseconds, or {@link #NO_TIME} when unknown.
 * @param text        Concatenation of every {@link #words()} entry, so translation and
 *                    copy stay correct.
 * @param words       Word level timing, empty when only the line is synced.
 * @param agentId     Agent ID from {@code ttm:agent} or an enhanced LRC marker, or null.
 * @param isDuet      Right-aligned duet line, from agent alternation or number parity.
 * @param isBG        Background vocal line.
 * @param songPart    Song section label (e.g. "Verse", "Chorus"), or {@code null}.
 */
public record LyricsLine(long startTimeMs, long endTimeMs, String text, List<Word> words,
                         @Nullable String agentId, boolean isDuet, boolean isBG,
                         @Nullable String songPart) {

    public static final long NO_TIME = -1;

    public LyricsLine {
        words = words == null ? List.of() : words;
        text = text == null ? "" : text;
        if (words.size() > 1 && !ScriptDetector.contains(text, Character.UnicodeScript.HAN,
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)) {
            boolean hasEndedWithSpace = false;
            for (Word w : words) {
                if (w.endsWithSpace()) {
                    hasEndedWithSpace = true;
                    break;
                }
            }
            if (text.indexOf(' ') < 0) {
                if (hasEndedWithSpace) {
                    text = Word.join(words);
                }
            } else if (!hasEndedWithSpace) {
                List<Word> updated = new ArrayList<>(words.size());
                int cursor = 0;
                for (int i = 0; i < words.size(); i++) {
                    Word w = words.get(i);
                    int idx = text.indexOf(w.text(), cursor);
                    boolean sp;
                    if (idx >= 0) {
                        int end = idx + w.text().length();
                        sp = (end < text.length() && Character.isWhitespace(text.charAt(end)));
                        cursor = end;
                    } else {
                        // CJK words are written without spaces, so only other words can assume one.
                        sp = i < words.size() - 1 && !ScriptDetector.containsCjk(w.text());
                    }
                    updated.add(new Word(w.startMs(), w.endMs(), w.text(), w.romaji(), sp, w.ruby()));
                }
                words = updated;
            }
        }
        words = Collections.unmodifiableList(words);
    }

    public LyricsLine(long startTimeMs, String text, List<Word> words,
                      @Nullable String agentId, boolean isDuet, boolean isBG) {
        this(startTimeMs, NO_TIME, text, words, agentId, isDuet, isBG, null);
    }

    public LyricsLine(long startTimeMs, String text, List<Word> words) {
        this(startTimeMs, NO_TIME, text, words, null, false, false, null);
    }

    public LyricsLine(long startTimeMs, long endTimeMs, String text, List<Word> words) {
        this(startTimeMs, endTimeMs, text, words, null, false, false, null);
    }

    public LyricsLine(long startTimeMs, String text) {
        this(startTimeMs, NO_TIME, text, List.of(), null, false, false, null);
    }

    /**
     * @return The text of each line.
     */
    public static List<String> texts(List<LyricsLine> lines) {
        List<String> texts = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            texts.add(line.text());
        }
        return texts;
    }

    public LyricsLine withText(String text, List<Word> words) {
        return new LyricsLine(startTimeMs, endTimeMs, text, words, agentId, isDuet, isBG, songPart);
    }

    public LyricsLine withWords(List<Word> words) {
        return withText(text, words);
    }

    public LyricsLine withEndTimeMs(long endTimeMs) {
        return new LyricsLine(startTimeMs, endTimeMs, text, words, agentId, isDuet, isBG, songPart);
    }

    public LyricsLine withBG(boolean isBG) {
        return new LyricsLine(startTimeMs, endTimeMs, text, words, agentId, isDuet, isBG, songPart);
    }

    public LyricsLine withSongPart(@Nullable String songPart) {
        return new LyricsLine(startTimeMs, endTimeMs, text, words, agentId, isDuet, isBG, songPart);
    }

    public static boolean isCenteredAgentId(@Nullable String agentId) {
        if (agentId == null) {
            return false;
        }
        String id = agentId.trim();
        return "v1000".equalsIgnoreCase(id) || "v2000".equalsIgnoreCase(id);
    }

    private static String compactText(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            final char c = value.charAt(i);
            if (!Character.isWhitespace(c)) {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    public boolean hasWords() {
        return !words.isEmpty();
    }

    /** {@return the later of the line's end and its last word's end, or NO_TIME without either} */
    public long sungEndMs() {
        final long wordEnd = words.isEmpty() ? NO_TIME : words.get(words.size() - 1).endMs();
        if (wordEnd == NO_TIME) {
            return endTimeMs;
        }
        return endTimeMs == NO_TIME ? wordEnd : Math.max(wordEnd, endTimeMs);
    }

    /** Whether Apple's group/other vocal agent is centered instead of placed on a duet side. */
    public boolean isCentered() {
        return isCenteredAgentId(agentId);
    }

    /**
     * Whether the words say more than the line itself does.
     *
     * <p>A lone word covering the whole line, or one that never ends, is the line's own timing
     * written back out as a word. Counting it as word sync would have the line read as karaoke
     * while it can only ever be sung in one go, and would rank it above lyrics that really do
     * carry word timings.
     */
    public boolean hasWordTimings() {
        if (words.isEmpty()) {
            return false;
        }
        if (words.size() == 1) {
            Word single = words.get(0);
            if (single.endMs() <= single.startMs()) {
                return false;
            }
            if (compactText(single.text()).equalsIgnoreCase(compactText(text))) {
                // Same text: word sync only when the word carries its own span, not the line's.
                return single.startMs() != startTimeMs || single.endMs() != endTimeMs;
            }
            // Different text: the word covers only part of the line, so it is word sync.
            return true;
        }
        for (Word word : words) {
            if (word.endMs() <= word.startMs()) {
                continue;
            }
            if (word.startMs() != startTimeMs || word.endMs() != endTimeMs) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    @Override
    public String toString() {
        return "LyricsLine{" + startTimeMs + "-" + endTimeMs + ", '" + text + "', words=" + words.size()
                + ", agent=" + agentId + ", duet=" + isDuet + ", bg=" + isBG
                + ", songPart=" + songPart + "}";
    }
}
