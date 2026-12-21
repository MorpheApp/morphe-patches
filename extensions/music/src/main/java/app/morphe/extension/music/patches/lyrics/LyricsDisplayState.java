/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.music.patches.lyrics.model.CreditInfo;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.RubyGenerator;

public final class LyricsDisplayState {

    public interface Listener {
        void onDisplayStateChanged();
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public record Snapshot(
            @Nullable String videoId,
            @Nullable TrackInfo trackProvider,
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
            int offsetMs,
            @Nullable List<SkipSegments.Seg> segs,
            boolean capitalize,
            boolean stripPunctuation,
            int hanMode,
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
        @Nullable String videoId;
        @Nullable TrackInfo track;
        @Nullable Lyrics displayLyrics;
        @Nullable Lyrics exportLyrics;
        @Nullable Lyrics rawLyrics;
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
        int offsetMs;
        @Nullable List<SkipSegments.Seg> segs;
        boolean capitalize;
        boolean stripPunctuation;
        int hanMode;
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
                state.videoId, state.track, state.displayLyrics, state.exportLyrics,
                state.translatedLines, state.translatedLang,
                state.romanizedLines, state.romanizedLang,
                state.perWordRomaji, state.rubyHidden, state.appliedRubyLanguage,
                state.translatedFromGoogle, state.translatedFromAI, state.translatedAiModel,
                state.romanizedFromGoogle, state.romanizedFromAI, state.romanizedFromEmbedded,
                state.romanizedAiModel, state.romanizedLocalDictionary,
                creditInfo(state), state.offsetMs, state.segs,
                state.capitalize, state.stripPunctuation, state.hanMode,
                state.onlyMode, state.translationShown, state.romanizationShown,
                state.swapTransRoma);
        for (Listener listener : listeners) {
            listener.onDisplayStateChanged();
        }
    }

    @Nullable
    private static CreditInfo creditInfo(State state) {
        final String translator = creditOf(state.translatedFromGoogle, state.translatedFromAI,
                state.translatedAiModel, null);
        final String romanizer = creditOf(state.romanizedFromGoogle, state.romanizedFromAI,
                state.romanizedAiModel, state.romanizedLocalDictionary);
        return translator == null && romanizer == null ? null : new CreditInfo(translator, romanizer);
    }

    @Nullable
    private static String creditOf(boolean fromGoogle, boolean fromAI, @Nullable String aiModel,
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

    public void loaded(@Nullable Lyrics lyrics, @Nullable String videoId, @Nullable TrackInfo track,
                       int offsetMs, @Nullable List<SkipSegments.Seg> segs) {
        state.displayLyrics = lyrics;
        state.exportLyrics = lyrics;
        state.rawLyrics = lyrics;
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
        state.videoId = videoId;
        state.track = track;
        state.offsetMs = offsetMs;
        state.segs = segs;
        publish();
    }

    public void rebuilt(@Nullable Lyrics lyrics) {
        state.exportLyrics = lyrics;
        state.displayLyrics = state.rubyHidden && lyrics != null
                ? RubyGenerator.stripRuby(lyrics) : lyrics;
        state.rawLyrics = lyrics;
        publish();
    }

    @Nullable
    public Lyrics rawLyrics() {
        return state.rawLyrics;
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

    private static boolean hasRuby(Lyrics lyrics) {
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
                || lineTextsDiffer(stashed.sourceLyrics(), current)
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
                state.appliedRubyLanguage,
                hasRubyOrNull(state.displayLyrics), state.displayLyrics, cacheSignature);
    }

    public void dropStashedRomanization() {
        state.stashedRomanization = null;
    }

    public boolean restoreRomanization(@Nullable Lyrics current, @Nullable String cacheSignature) {
        final StashedRomanization stashed = state.stashedRomanization;
        if (stashed == null || stashed.sourceLyrics() == null || current == null
                || lineTextsDiffer(stashed.sourceLyrics(), current)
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

    @Nullable
    private static Lyrics hasRubyOrNull(@Nullable Lyrics lyrics) {
        return lyrics != null && hasRuby(lyrics) ? lyrics : null;
    }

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
                updated = new java.util.ArrayList<>(base.size());
                for (int j = 0; j < i; j++) {
                    updated.add(base.get(j));
                }
            }
            updated.add(new LyricsLine(b.startTimeMs(), b.endTimeMs(), b.text(), b.words(),
                    b.agentId(), b.isDuet(), b.isBG(), part));
        }
        return updated != null ? target.withLines(updated) : target;
    }

    private static boolean lineTextsDiffer(Lyrics left, Lyrics right) {
        if (left.lines().size() != right.lines().size()) {
            return true;
        }
        for (int i = 0; i < left.lines().size(); i++) {
            if (!Objects.equals(left.lines().get(i).text(), right.lines().get(i).text())) {
                return true;
            }
        }
        return false;
    }

    public void context(@Nullable String videoId, @Nullable TrackInfo track,
                        int offsetMs, @Nullable List<SkipSegments.Seg> segs) {
        state.videoId = videoId;
        state.track = track;
        state.offsetMs = offsetMs;
        state.segs = segs;
        publish();
    }

    public void formatting(boolean capitalize, boolean stripPunctuation, int hanMode) {
        state.capitalize = capitalize;
        state.stripPunctuation = stripPunctuation;
        state.hanMode = hanMode;
        publish();
    }

    public void renderMode(@Nullable String onlyMode, boolean translationShown,
                           boolean romanizationShown, boolean swapTransRoma) {
        state.onlyMode = onlyMode == null || onlyMode.isEmpty() ? "NONE" : onlyMode;
        state.translationShown = translationShown;
        state.romanizationShown = romanizationShown;
        state.swapTransRoma = swapTransRoma;
        publish();
    }
}
