/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.graphics.Rect;
import android.text.StaticLayout;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Opens a card for a word tapped in the subtitles.
 *
 * <p>A subtitle line draws its own text rather than being a text view, so there is no span to make
 * clickable. What it does have is the layout it drew with, which turns the point touched back into
 * a character, and from there into the word around it.
 *
 * <p>Only a touch that lands on a word is taken. A touch anywhere else in the line is left alone,
 * so tapping beside the text still reaches the player and shows the controls.
 */
@SuppressWarnings("unused")
public final class TapToDefine {

    /**
     * Whether a subtitle line was given a touch listener, which then has to be taken off again
     * once tapping is turned off.
     */
    private static volatile boolean madeTappable;

    /**
     * A word under a touch, and where it is on screen so a card can point at it.
     */
    private static final class Tapped {
        final String word;
        final Rect bounds;

        /**
         * The whole line the word was read from, which is the context a phrase is found in and
         * the example kept beside whatever the viewer saves.
         */
        final String line;

        /**
         * Where in that line the word begins.
         */
        final int start;

        /**
         * Whether the touch landed inside a phrase already in the bank, in which case the card is
         * about the phrase rather than about the word under the finger.
         */
        final boolean isPhrase;

        Tapped(String word, Rect bounds, String line, int start, boolean isPhrase) {
            this.word = word;
            this.bounds = bounds;
            this.line = line;
            this.start = start;
            this.isPhrase = isPhrase;
        }
    }

    private TapToDefine() {
    }

    /**
     * Injection point.
     *
     * <p>Called whenever a subtitle line is given text, which is often, so this only replaces the
     * listener it set last time.
     */
    public static void onSubtitleLine(View line) {
        try {
            // Kept whether or not tapping is on, so that a word saved from the bank page still
            // changes colour on the line showing it.
            WordColors.registerLine(line);
            SubtitleTimeline.registerLine(line);

            if (!Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE.get()) {
                if (madeTappable) {
                    // Lines outlive the setting, so a line made tappable earlier is given back.
                    line.setOnTouchListener(null);
                }
                return;
            }

            // Prepare while subtitles are being drawn, so the engine is ready by the time a word
            // is tapped rather than making the first tap wait for Android to create it.
            if (wordsAreSpoken()) {
                WordSpeaker.prepare();
            }
            line.setOnTouchListener(TapToDefine::onTouch);
            madeTappable = true;
        } catch (Exception ex) {
            Logger.printException(() -> "Making a subtitle line tappable failed", ex);
        }
    }

    private static boolean onTouch(View line, MotionEvent event) {
        try {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // Claiming the touch only when a word is under it leaves every other tap on
                    // the player alone. Returning false here also gives up the rest of the
                    // gesture, which is what should happen when there is no word to define.
                    return wordAt(line, event.getX(), event.getY()) != null;

                case MotionEvent.ACTION_UP:
                    // The touch was claimed on the way down, so the player never sees a long
                    // press that starts on a word and does not change speed for it. Such a press
                    // is still not a tap, so it does not open a card either.
                    if (event.getEventTime() - event.getDownTime()
                            > ViewConfiguration.getLongPressTimeout()) {
                        return true;
                    }

                    Tapped tapped = wordAt(line, event.getX(), event.getY());
                    if (tapped != null) {
                        define(tapped);
                    }
                    return true;

                default:
                    return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Handling a subtitle tap failed", ex);
            return false;
        }
    }

    private static void define(Tapped tapped) {
        String word = tapped.word;
        Logger.printDebug(() -> "Defining " + word);

        String targetLanguage = LanguageLearningToolkit.targetLanguage();
        if (targetLanguage == null) {
            return;
        }

        // Spoken before anything else, and before playback is asked to stop: pausing hands the
        // media session a real pause to carry out, and starting speech only after asking for that
        // makes the word wait behind it for the system to hand TTS the audio focus playback was
        // just holding. Asked for first, the word is already sounding by the time the video stops.
        if (wordsAreSpoken()) {
            WordSpeaker.prepare();
        }
        if (Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_READS.get()) {
            WordSpeaker.speak(word, CaptionLanguagePatch.showingCaptionLanguage());
        }

        // Looking a word up takes as long as it takes, and the line it was read from is gone by
        // then unless playback waits.
        final boolean paused = Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_PAUSES.get()
                && LanguageLearningPlayback.pause();

        WordCard.show(new WordCard.Request(word, targetLanguage,
                paused && Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_RESUMES.get(),
                tapped.bounds, tapped.line, tapped.start, tapped.isPhrase));
    }

    /**
     * @return The word drawn at this point of the line, or null if nothing is drawn there.
     */
    @Nullable
    private static Tapped wordAt(View line, float x, float y) {
        if (!(line instanceof SubtitleLineView)) {
            return null;
        }

        SubtitleLineView subtitleLine = (SubtitleLineView) line;
        StaticLayout layout = subtitleLine.patch_getSubtitleLayout();
        CharSequence text = subtitleLine.patch_getSubtitleText();
        if (layout == null || text == null || text.length() == 0) {
            return null;
        }

        // The translation line of bilingual captions is in a language the viewer already reads.
        // Lines are reused for either language, so this is decided by what the line shows now.
        if (!LanguageLearningToolkit.isStudyLane(text)) {
            return null;
        }

        final int lineIndex = layout.getLineForVertical((int) y);

        // Points past the end of a line map to its last character, which would define the last
        // word of a line whenever the empty space after it is touched.
        if (x < layout.getLineLeft(lineIndex) || x > layout.getLineRight(lineIndex)) {
            return null;
        }

        final int offset = layout.getOffsetForHorizontal(lineIndex, x);
        if (offset < 0 || offset >= text.length()) {
            return null;
        }

        // A phrase already in the bank answers as a whole, whichever of its words was touched:
        // that is what saving it as a phrase asked for, and its translation is not the
        // translation of any one of the words in it.
        String bankLanguage = CaptionLanguagePatch.showingCaptionLanguage();
        if (bankLanguage != null && Settings.LANGUAGE_LEARNING_WORD_BANK.get()) {
            Phrases.Span phrase = Phrases.at(text, offset, WordBank.of(bankLanguage));
            if (phrase != null) {
                return new Tapped(
                        text.subSequence(phrase.start, phrase.end).toString(),
                        boundsOf(line, layout, lineIndex, phrase.start, phrase.end),
                        text.toString(), phrase.start, true);
            }
        }

        int[] range = wordAround(text, offset);
        if (range == null) {
            return null;
        }

        return new Tapped(
                text.subSequence(range[0], range[1]).toString(),
                boundsOf(line, layout, lineIndex, range[0], range[1]),
                text.toString(), range[0], false);
    }

    /**
     * @return Where the drawn word sits on the screen, which is what a card points at.
     */
    @SuppressWarnings("unused")
    private static Rect boundsOf(View line, StaticLayout layout, int lineIndex,
                                 int start, int end) {
        // A phrase can run past the end of the row it starts on, and a horizontal asked for a
        // character on another row answers where that row draws it - which is a card pointing at
        // the wrong place. Kept to the row that was touched.
        final int rowStart = layout.getLineStart(lineIndex);
        final int rowEnd = layout.getLineEnd(lineIndex);
        final float left = layout.getPrimaryHorizontal(clamp(start, rowStart, rowEnd));
        final float right = layout.getPrimaryHorizontal(clamp(end, rowStart, rowEnd));

        final int[] lineOnScreen = new int[2];
        line.getLocationOnScreen(lineOnScreen);

        // Across is the word, but down is the whole line rather than the row the word is on, so
        // that a card placed above the word is above the subtitle instead of over the rest of it.
        // Right to left text draws the end of a word to the left of its start.
        return new Rect(
                (int) Math.min(left, right) + lineOnScreen[0],
                lineOnScreen[1],
                (int) Math.max(left, right) + lineOnScreen[0],
                lineOnScreen[1] + line.getHeight());
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    /**
     * @return Where the word surrounding {@code offset} starts and ends, or null if that
     *         character is not part of one.
     */
    @Nullable
    private static int[] wordAround(CharSequence text, int offset) {
        final int start = Words.startOfWord(text, offset);
        if (start < 0) {
            return null;
        }

        final int end = Words.endOfWord(text, start);

        // A word can end up wrapped in the characters that are only part of one in the middle,
        // and where one word ends has to be the same answer here as where the colours put it.
        int trimmedStart = start;
        int trimmedEnd = end;
        while (trimmedStart < trimmedEnd
                && !Character.isLetterOrDigit(text.charAt(trimmedStart))) {
            trimmedStart++;
        }
        while (trimmedEnd > trimmedStart
                && !Character.isLetterOrDigit(text.charAt(trimmedEnd - 1))) {
            trimmedEnd--;
        }

        return trimmedEnd > trimmedStart ? new int[] { trimmedStart, trimmedEnd } : null;
    }

    /**
     * Records what sits above the subtitles in the player, once per run.
     *
     * <p>A tap only reaches the line when nothing above it claims the touch first, and what is
     * above it is not something the patch can see from the bytecode.
     */
    /**
     * @return Whether a word card can speak, so a text to speech engine is worth starting.
     */
    private static boolean wordsAreSpoken() {
        return Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_READS.get()
                || Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_SPEAK.get();
    }
}
