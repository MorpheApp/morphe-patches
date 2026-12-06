/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.graphics.Color;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.youtube.patches.languagelearning.WordBank.State;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Colours a subtitle line by what the viewer already knows.
 *
 * <p>The line view draws the visible text with the spans it was given and the outline behind it
 * with those spans removed, so a colour set here reaches the text and leaves its outline alone.
 */
final class WordColors {

    /**
     * Lines coloured recently, so that the same line drawn again is drawn the same way.
     *
     * <p>A cue is built more than once, and the first drawing is what turns a new word into a seen
     * one. Without this a word would be new for one drawing and seen for the next, which is the
     * flicker of a word changing colour while it is on screen.
     */
    private static final Map<String, CharSequence> recentlyColoured =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(20));

    /**
     * The lines on screen, so that a word saved while one of them is showing changes colour there
     * and then rather than on the next line.
     */
    private static final Set<View> lines =
            Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Every line this track has been coloured into, held weakly.
     *
     * <p>Colouring happens where a cue is built, not where it is drawn, so a cue carries the
     * colours the bank had when it was made and keeps them for as long as the cue lives. Marking
     * a word therefore reached the line on screen and nothing else: the cue after it had already
     * been built, in the old colour, and putting it on screen took the word straight back. It
     * looked like the bank was only read when the video started, which is very nearly what was
     * happening.
     *
     * <p>So the lines are kept and re-coloured together. Weakly, because the cues themselves
     * decide how long a line lives, and a track that has been left behind must not be held here.
     */
    private static final Set<Spannable> coloured =
            Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The words the line before this one was drawing as new.
     *
     * <p>A line of automatic subtitles is the line before it with another word or two added, so
     * the same word is coloured again and again while it sits on screen. Meeting it is what turns
     * it from new to seen, and without this the word the viewer is being shown as new turns white
     * under them as soon as the speaker says the next one. A word carried over from the line
     * before is still the same word on screen, so it is left as it was drawn.
     */
    private static volatile Set<String> shownAsNew = Collections.emptySet();

    private WordColors() {
    }

    /**
     * Remembers a cue as it was built, so that marking a word reaches the cues waiting to be
     * shown as well as the one being shown now.
     *
     * <p>Called with the cue as it will be rendered, which with bilingual captions is a copy of the
     * coloured line rather than the line itself.
     */
    static void remember(CharSequence rendered) {
        if (Settings.LANGUAGE_LEARNING_WORD_BANK.get() && rendered instanceof Spannable) {
            synchronized (coloured) {
                coloured.add((Spannable) rendered);
            }
        }
    }

    /**
     * Called as each subtitle line is given text.
     */
    static void registerLine(View line) {
        if (!Settings.LANGUAGE_LEARNING_WORD_BANK.get()) {
            return;
        }

        synchronized (lines) {
            lines.add(line);
        }
    }

    /**
     * Re-colours {@code word} in every line of this track.
     *
     * <p>The colour is changed on the text objects the cues are already holding rather than by
     * rebuilding them: a cue is built once, the colour of a word does not change where any of it
     * sits, and the line on screen is drawn from the same object. So the lines already made are
     * corrected and the one being shown is redrawn.
     */
    static void refresh(String word, String language) {
        recentlyColoured.clear();

        if (!Settings.LANGUAGE_LEARNING_WORD_BANK.get()) {
            return;
        }

        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                final int colour = colourOf(WordBank.of(language).stateOf(word));

                int changed = 0;
                for (Spannable line : colouredLines()) {
                    if (recolour(line, word, colour)) {
                        changed++;
                    }
                }

                // The line on screen is drawn from a text object of the view's own, which a cue
                // is copied into rather than shared with. So it is corrected in its own right, and
                // told to draw itself again.
                for (View line : onScreen()) {
                    if (!(line instanceof SubtitleLineView)) continue;

                    CharSequence text = ((SubtitleLineView) line).patch_getSubtitleText();
                    // A line can be showing the translation of bilingual captions by now.
                    if (text instanceof Spannable && LanguageLearningToolkit.isStudyLane(text)) {
                        recolour((Spannable) text, word, colour);
                        line.invalidate();
                    }
                }

                final int lines = changed;
                Logger.printDebug(() -> "Recoloured " + word + " in " + lines + " lines of "
                        + language);
            } catch (Exception ex) {
                Logger.printException(() -> "Recolouring " + word + " failed", ex);
            }
        });
    }

    private static List<View> onScreen() {
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }

    private static List<Spannable> colouredLines() {
        synchronized (coloured) {
            return new ArrayList<>(coloured);
        }
    }

    /**
     * @return Whether the word was found and given the new colour.
     */
    private static boolean recolour(Spannable text, String word, int colour) {
        boolean changed = false;
        String haystack = text.toString().toLowerCase();
        String needle = word.toLowerCase();

        int from = haystack.indexOf(needle);
        while (from >= 0) {
            final int end = from + needle.length();

            // Only a whole word, so that colouring "он" does not colour it inside "она".
            final boolean whole =
                    (from == 0 || !Words.isWordCharacter(text.charAt(from - 1)))
                            && (end == text.length() || !Words.isWordCharacter(text.charAt(end)));

            if (whole) {
                for (ForegroundColorSpan span
                        : text.getSpans(from, end, ForegroundColorSpan.class)) {
                    text.removeSpan(span);
                }
                text.setSpan(new ForegroundColorSpan(colour), from, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                changed = true;
            }

            from = haystack.indexOf(needle, end);
        }

        return changed;
    }

    /**
     * @return {@code text} with each word coloured by what is known of it, or the text unchanged
     * when the word bank is off or the language is not being studied.
     */
    static CharSequence colour(CharSequence text, String language) {
        if (!Settings.LANGUAGE_LEARNING_WORD_BANK.get()
                || text == null || text.length() == 0) {
            return text;
        }

        try {
            String plain = text.toString();
            CharSequence cached = recentlyColoured.get(plain);
            if (cached != null) {
                return cached;
            }

            SpannableString line = apply(text, WordBank.of(language));
            synchronized (coloured) {
                coloured.add(line);
            }
            recentlyColoured.put(plain, line);
            return line;
        } catch (Exception ex) {
            Logger.printException(() -> "Colouring a subtitle line failed", ex);
            return text;
        }
    }

    /**
     * When each word was last counted as met, so that a word being drawn over and over is counted
     * once.
     *
     * <p>Automatic captions arrive as one line rewritten again and again as more of the sentence
     * is recognised, and a cue long enough to wrap is handed here as one line view per line, so
     * the same word comes past a dozen times over while it sits on screen. Counting each of those
     * as another meeting is what carries every word past the threshold within seconds of the video
     * starting - on screen, subtitles that are white from the first line and never anything else.
     *
     * <p>A word said twice inside the window is counted once, which is the price of not counting
     * one word twenty times. Cues last a few seconds, so a genuine second meeting almost always
     * falls outside it.
     */
    private static final Map<String, Long> countedAt =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(500));

    /**
     * How long a word met once is not counted again for.
     */
    private static final long COUNT_AGAIN_AFTER_MS = 10_000;

    private static SpannableString apply(CharSequence text, WordBank bank) {
        SpannableString coloured = new SpannableString(text);

        Set<String> carriedOver = shownAsNew;
        Set<String> nowNew = new HashSet<>();

        final long now = System.currentTimeMillis();

        // A phrase is coloured as one thing across all of its words, because that is what saving
        // it as a phrase said it was. Its words are left out of the colouring and the counting
        // below: they are being met inside a construction the viewer already knows, and counting
        // them as met on their own would carry them past the threshold without ever having been
        // read as words.
        List<Phrases.Span> phrases = Phrases.in(text, bank);
        for (Phrases.Span phrase : phrases) {
            coloured.setSpan(new ForegroundColorSpan(colourOf(bank.stateOf(phrase.phrase))),
                    phrase.start, phrase.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        int index = 0;
        while (index < text.length()) {
            Phrases.Span covering = coveringPhrase(phrases, index);
            if (covering != null) {
                index = covering.end;
                continue;
            }

            if (!Words.isWordCharacter(text.charAt(index))) {
                index++;
                continue;
            }

            final int end = Words.endOfWord(text, index);
            String word = Words.trimmed(text, index, end);
            if (word != null) {
                // Asked before it is recorded, since recording is what makes a new word a seen one.
                State state = bank.stateOf(word);

                String key = word.toLowerCase();
                Long counted = countedAt.get(key);
                if (counted == null || now - counted > COUNT_AGAIN_AFTER_MS) {
                    countedAt.put(key, now);
                    bank.record(word);
                }

                if (state == State.SEEN && carriedOver.contains(key)) {
                    // Still the word that was drawn as new a moment ago, on the same screen.
                    state = State.NEW;
                }
                if (state == State.NEW) {
                    nowNew.add(key);
                }

                // Which word this one belongs to is worth knowing before it is met again, and
                // finding out costs a request, so it is asked for away from here.
                if (state != State.LEARNING && state != State.KNOWN) {
                    LemmaResolver.resolve(word, bank.language());
                }

                coloured.setSpan(new ForegroundColorSpan(colourOf(state)),
                        index, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            index = end;
        }

        shownAsNew = nowNew;
        return coloured;
    }

    @Nullable
    private static Phrases.Span coveringPhrase(List<Phrases.Span> phrases, int offset) {
        for (Phrases.Span phrase : phrases) {
            if (phrase.covers(offset)) {
                return phrase;
            }
        }
        return null;
    }

    static int colourOf(State state) {
        switch (state) {
            case NEW:
                return parse(Settings.LANGUAGE_LEARNING_COLOR_NEW, Color.rgb(255, 167, 38));
            case LEARNING:
                return parse(Settings.LANGUAGE_LEARNING_COLOR_LEARNING, Color.rgb(255, 213, 79));
            case KNOWN:
                return parse(Settings.LANGUAGE_LEARNING_COLOR_KNOWN, Color.rgb(100, 181, 246));
            default:
                return parse(Settings.LANGUAGE_LEARNING_COLOR_SEEN, Color.WHITE);
        }
    }

    /**
     * @return The colour the setting holds, or {@code fallback} when it holds something that is
     * not a colour. A subtitle that stopped being drawn because of a typed setting would be a poor
     * trade for the setting being editable.
     */
    private static int parse(StringSetting setting, int fallback) {
        try {
            return Color.parseColor(setting.get());
        } catch (Exception ex) {
            return fallback;
        }
    }

    /**
     * Forgets the lines coloured for the video just left, whose words are no longer on screen.
     */
    static void clearCache() {
        recentlyColoured.clear();
        synchronized (coloured) {
            coloured.clear();
        }
        shownAsNew = Collections.emptySet();
        countedAt.clear();
    }
}
