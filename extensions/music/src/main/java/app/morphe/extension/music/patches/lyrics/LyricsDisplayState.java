/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.music.patches.lyrics.model.CreditInfo;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.RubyGenerator;

/**
 * What the lyrics panel shows: the lyrics, their translation and romanization, and which of them
 * are visible. The panel changes it on the main thread, and every other place that shows or saves
 * the lyrics reads it with {@link #snapshot()}, which can be called from any thread.
 */
public final class LyricsDisplayState {

    public interface Listener {
        void onDisplayStateChanged();
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    /** Does nothing if the listener is already added. */
    public void addListener(Listener listener) {
        listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /**
     * @param loadedLyrics  The lyrics of {@link LyricsManager} that are shown.
     * @param sourceLyrics  The loaded lyrics with the lines of the panel, which can have background
     *                      vocals on lines of their own, before any ruby is added.
     * @param displayLyrics The lyrics on screen, without ruby while it is hidden.
     * @param exportLyrics  The lyrics to write to a file, which keep the hidden ruby.
     */
    public record Snapshot(
            @Nullable Lyrics loadedLyrics,
            @Nullable Lyrics sourceLyrics,
            @Nullable Lyrics displayLyrics,
            @Nullable Lyrics exportLyrics,
            @Nullable List<String> translatedLines,
            @Nullable String translatedLang,
            @Nullable List<LyricsLine> romanizedLines,
            @Nullable String romanizedLang,
            boolean perWordRomaji,
            boolean rubyHidden,
            @Nullable String appliedRubyLanguage,
            boolean translatedFromGoogle,
            boolean translatedFromAI,
            @Nullable String translatedAiModel,
            boolean romanizedFromGoogle,
            boolean romanizedFromAI,
            boolean romanizedFromEmbedded,
            @Nullable String romanizedAiModel,
            @Nullable String romanizedLocalDictionary,
            @Nullable CreditInfo creditInfo,
            String onlyMode,
            boolean translationShown,
            boolean romanizationShown,
            boolean swapTransRoma) {
    }

    private record StashedTranslation(
            @Nullable List<String> lines,
            boolean fromGoogle,
            boolean fromAI,
            @Nullable String aiModel,
            @Nullable Lyrics sourceLyrics,
            @Nullable String cacheSignature) {
    }

    private record StashedRomanization(
            @Nullable List<LyricsLine> lines,
            boolean perWord,
            boolean fromGoogle,
            boolean fromAI,
            boolean fromEmbedded,
            @Nullable String aiModel,
            @Nullable String localDictionary,
            @Nullable String appliedRubyLanguage,
            @Nullable Lyrics rubyAppliedLyrics,
            @Nullable Lyrics sourceLyrics,
            @Nullable String cacheSignature) {
    }

    private static final class State {
        @Nullable Lyrics loadedLyrics;
        @Nullable Lyrics sourceLyrics;
        @Nullable Lyrics displayLyrics;
        @Nullable Lyrics exportLyrics;
        @Nullable List<String> translatedLines;
        @Nullable String translatedLang;
        @Nullable List<LyricsLine> romanizedLines;
        @Nullable String romanizedLang;
        boolean perWordRomaji;
        boolean rubyHidden;
        @Nullable String appliedRubyLanguage;
        boolean translatedFromGoogle;
        boolean translatedFromAI;
        @Nullable String translatedAiModel;
        boolean romanizedFromGoogle;
        boolean romanizedFromAI;
        boolean romanizedFromEmbedded;
        @Nullable String romanizedAiModel;
        @Nullable String romanizedLocalDictionary;
        @Nullable StashedTranslation stashedTranslation;
        @Nullable StashedRomanization stashedRomanization;
        String onlyMode = "NONE";
        boolean translationShown;
        boolean romanizationShown;
        boolean swapTransRoma;
    }

    private final State state = new State();
    private volatile Snapshot published;

    public LyricsDisplayState() {
        publish();
    }

    public Snapshot snapshot() {
        return published;
    }

    private void publish() {
        published = new Snapshot(
                state.loadedLyrics, state.sourceLyrics, state.displayLyrics, state.exportLyrics,
                state.translatedLines, state.translatedLang,
                state.romanizedLines, state.romanizedLang,
                state.perWordRomaji, state.rubyHidden, state.appliedRubyLanguage,
                state.translatedFromGoogle, state.translatedFromAI, state.translatedAiModel,
                state.romanizedFromGoogle, state.romanizedFromAI, state.romanizedFromEmbedded,
                state.romanizedAiModel, state.romanizedLocalDictionary,
                creditInfo(state), state.onlyMode, state.translationShown,
                state.romanizationShown, state.swapTransRoma);
        for (Listener listener : listeners) {
            listener.onDisplayStateChanged();
        }
    }

    @Nullable
    private static CreditInfo creditInfo(State state) {
        return creditInfo(
                creditOf(state.translatedFromGoogle, state.translatedFromAI,
                        state.translatedAiModel, null),
                creditOf(state.romanizedFromGoogle, state.romanizedFromAI,
                        state.romanizedAiModel, state.romanizedLocalDictionary));
    }

    @Nullable
    static CreditInfo creditInfo(@Nullable String translator, @Nullable String romanizer) {
        return translator == null && romanizer == null ? null : new CreditInfo(translator, romanizer);
    }

    /** Who a file credits for a translation or romanization, null when it came with the lyrics. */
    @Nullable
    static String creditOf(boolean fromGoogle, boolean fromAI, @Nullable String aiModel,
                           @Nullable String localDictionary) {
        if (fromGoogle) {
            return "Google";
        }
        if (fromAI) {
            return "AI:" + (aiModel != null ? aiModel : "");
        }
        return localDictionary != null && !localDictionary.isEmpty()
                ? "Local:" + localDictionary : null;
    }

    /** Other lyrics are shown, so everything made for the previous lyrics is dropped. */
    public void loaded(@Nullable Lyrics loadedLyrics, @Nullable Lyrics lyrics) {
        state.loadedLyrics = loadedLyrics;
        state.sourceLyrics = lyrics;
        state.displayLyrics = lyrics;
        state.exportLyrics = lyrics;
        state.translatedLines = null;
        state.romanizedLines = null;
        state.perWordRomaji = false;
        state.rubyHidden = false;
        state.appliedRubyLanguage = null;
        state.translatedFromGoogle = false;
        state.translatedFromAI = false;
        state.translatedAiModel = null;
        state.romanizedFromGoogle = false;
        state.romanizedFromAI = false;
        state.romanizedFromEmbedded = false;
        state.romanizedAiModel = null;
        state.romanizedLocalDictionary = null;
        state.stashedTranslation = null;
        state.stashedRomanization = null;
        publish();
    }

    /** The same lyrics with other section labels, so the translation and romanization still apply. */
    public void rebuilt(@Nullable Lyrics loadedLyrics, @Nullable Lyrics lyrics) {
        state.loadedLyrics = loadedLyrics;
        state.sourceLyrics = lyrics;
        state.exportLyrics = lyrics;
        state.displayLyrics = state.rubyHidden && lyrics != null
                ? RubyGenerator.stripRuby(lyrics) : lyrics;
        publish();
    }

    public void applyRuby(@Nullable Lyrics lyrics, @Nullable String language) {
        state.displayLyrics = lyrics;
        state.exportLyrics = lyrics;
        state.rubyHidden = false;
        state.appliedRubyLanguage = lyrics != null && hasRuby(lyrics) ? language : null;
        publish();
    }

    public void rubyResult(@Nullable Lyrics lyrics) {
        state.displayLyrics = lyrics;
        state.exportLyrics = lyrics;
        state.rubyHidden = false;
        publish();
    }

    public void hideRuby() {
        if (state.exportLyrics != null) {
            state.displayLyrics = RubyGenerator.stripRuby(state.exportLyrics);
        }
        state.rubyHidden = true;
        state.appliedRubyLanguage = null;
        publish();
    }

    public void clearAppliedRubyLanguage() {
        state.appliedRubyLanguage = null;
        publish();
    }

    /** Whether any word in the lyrics carries a ruby reading. */
    public static boolean hasRuby(Lyrics lyrics) {
        for (LyricsLine line : lyrics.lines()) {
            for (Word word : line.words()) {
                if (word.ruby() != null && !word.ruby().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static List<String> alignedTranslation(@Nullable List<String> lines,
                                                   @Nullable Lyrics active) {
        if (lines == null || active == null) {
            return null;
        }
        final List<LyricsLine> originals = active.lines();
        final int size = Math.min(lines.size(), originals.size());
        for (int i = 0; i < size; i++) {
            final String text = lines.get(i);
            if (text != null && !text.isEmpty() && !text.equals(originals.get(i).text())) {
                return lines;
            }
        }
        return null;
    }

    public void setTranslation(@Nullable List<String> lines, boolean fromGoogle, boolean fromAI,
                               @Nullable String model, @Nullable Lyrics active,
                               @Nullable String language) {
        state.translatedLines = alignedTranslation(lines, active);
        state.translatedFromGoogle = state.translatedLines != null && fromGoogle;
        state.translatedFromAI = state.translatedLines != null && fromAI;
        if (state.translatedFromAI && model != null) {
            state.translatedAiModel = model;
        }
        state.stashedTranslation = null;
        state.translatedLang = language;
        publish();
    }

    public void clearTranslation() {
        state.translatedLines = null;
        state.translatedFromGoogle = false;
        state.translatedFromAI = false;
        state.translatedAiModel = null;
        publish();
    }

    public void stashTranslation(@Nullable String cacheSignature) {
        if (state.translatedLines == null || state.displayLyrics == null) {
            return;
        }
        state.stashedTranslation = new StashedTranslation(state.translatedLines,
                state.translatedFromGoogle, state.translatedFromAI, state.translatedAiModel,
                state.displayLyrics, cacheSignature);
    }

    public void dropStashedTranslation() {
        state.stashedTranslation = null;
    }

    public boolean restoreTranslation(@Nullable Lyrics current, @Nullable String cacheSignature) {
        final StashedTranslation stashed = state.stashedTranslation;
        if (stashed == null || stashed.sourceLyrics() == null || current == null
                || linesDiffer(stashed.sourceLyrics(), current)
                || !Objects.equals(stashed.cacheSignature(), cacheSignature)) {
            return false;
        }
        state.translatedLines = stashed.lines();
        state.translatedFromGoogle = stashed.fromGoogle();
        state.translatedFromAI = stashed.fromAI();
        state.translatedAiModel = stashed.aiModel();
        state.stashedTranslation = null;
        publish();
        return true;
    }

    public void setRomanization(@Nullable List<LyricsLine> lines, boolean fromGoogle,
                                boolean fromAI, @Nullable String model, boolean perWord,
                                @Nullable String localDictionary, boolean fromEmbedded,
                                @Nullable String language) {
        final boolean ok = LyricsMerge.hasText(lines);
        state.romanizedLines = ok ? lines : null;
        state.romanizedFromGoogle = ok && fromGoogle;
        state.romanizedFromAI = ok && fromAI;
        state.romanizedFromEmbedded = ok && fromEmbedded;
        if (state.romanizedFromAI && model != null) {
            state.romanizedAiModel = model;
        }
        state.romanizedLocalDictionary = ok ? localDictionary : null;
        state.perWordRomaji = perWord;
        state.romanizedLang = language;
        state.stashedRomanization = null;
        publish();
    }

    public void clearRomanization() {
        state.romanizedLines = null;
        state.perWordRomaji = false;
        state.romanizedFromGoogle = false;
        state.romanizedFromAI = false;
        state.romanizedFromEmbedded = false;
        state.romanizedAiModel = null;
        state.romanizedLocalDictionary = null;
        state.appliedRubyLanguage = null;
        publish();
    }

    public void stashRomanization(@Nullable String cacheSignature) {
        if ((state.romanizedLines == null && !state.perWordRomaji) || state.displayLyrics == null) {
            return;
        }
        state.stashedRomanization = new StashedRomanization(state.romanizedLines,
                state.perWordRomaji, state.romanizedFromGoogle, state.romanizedFromAI,
                state.romanizedFromEmbedded, state.romanizedAiModel, state.romanizedLocalDictionary,
                state.appliedRubyLanguage, hasRuby(state.displayLyrics) ? state.displayLyrics : null,
                state.displayLyrics, cacheSignature);
    }

    public void dropStashedRomanization() {
        state.stashedRomanization = null;
    }

    public boolean restoreRomanization(@Nullable Lyrics current, @Nullable String cacheSignature) {
        final StashedRomanization stashed = state.stashedRomanization;
        if (stashed == null || stashed.sourceLyrics() == null || current == null
                || linesDiffer(stashed.sourceLyrics(), current)
                || !Objects.equals(stashed.cacheSignature(), cacheSignature)) {
            return false;
        }
        state.romanizedLines = stashed.lines();
        state.perWordRomaji = stashed.perWord();
        state.romanizedFromGoogle = stashed.fromGoogle();
        state.romanizedFromAI = stashed.fromAI();
        state.romanizedFromEmbedded = stashed.fromEmbedded();
        state.romanizedAiModel = stashed.aiModel();
        state.romanizedLocalDictionary = stashed.localDictionary();
        state.appliedRubyLanguage = stashed.appliedRubyLanguage();
        if (stashed.rubyAppliedLyrics() != null) {
            state.displayLyrics = copySectionLabels(stashed.rubyAppliedLyrics(), current);
            state.exportLyrics = state.displayLyrics;
        }
        state.rubyHidden = false;
        state.stashedRomanization = null;
        publish();
        return true;
    }

    /** Restores a stashed ruby snapshot with the current section labels of the live lyrics. */
    static Lyrics copySectionLabels(Lyrics target, @Nullable Lyrics sectionSource) {
        if (sectionSource == null || target.lines().size() != sectionSource.lines().size()) {
            return target;
        }
        final List<LyricsLine> base = target.lines();
        final List<LyricsLine> sec = sectionSource.lines();
        List<LyricsLine> updated = null;
        for (int i = 0; i < base.size(); i++) {
            final LyricsLine b = base.get(i);
            final String part = sec.get(i).songPart();
            if (Objects.equals(b.songPart(), part)) {
                if (updated != null) {
                    updated.add(b);
                }
                continue;
            }
            if (updated == null) {
                updated = new ArrayList<>(base.size());
                for (int j = 0; j < i; j++) {
                    updated.add(base.get(j));
                }
            }
            updated.add(new LyricsLine(b.startTimeMs(), b.endTimeMs(), b.text(), b.words(),
                    b.agentId(), b.isDuet(), b.isBG(), part));
        }
        return updated != null ? target.withLines(updated) : target;
    }

    /** Whether the lyrics have other lines, so what was made for one does not fit the other. */
    public static boolean linesDiffer(@Nullable Lyrics left, @Nullable Lyrics right) {
        if (left == right) {
            return false;
        }
        if (left == null || right == null || left.lines().size() != right.lines().size()) {
            return true;
        }
        for (int i = 0; i < left.lines().size(); i++) {
            final LyricsLine l = left.lines().get(i);
            final LyricsLine r = right.lines().get(i);
            if (!Objects.equals(l.text(), r.text()) || l.words().size() != r.words().size()) {
                return true;
            }
        }
        return false;
    }

    public void renderMode(String onlyMode, boolean translationShown,
                           boolean romanizationShown, boolean swapTransRoma) {
        if (onlyMode.equals(state.onlyMode) && translationShown == state.translationShown
                && romanizationShown == state.romanizationShown
                && swapTransRoma == state.swapTransRoma) {
            return;
        }
        state.onlyMode = onlyMode;
        state.translationShown = translationShown;
        state.romanizationShown = romanizationShown;
        state.swapTransRoma = swapTransRoma;
        publish();
    }
}
