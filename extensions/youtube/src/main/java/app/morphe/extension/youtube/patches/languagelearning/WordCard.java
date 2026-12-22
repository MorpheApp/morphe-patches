/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The card a tapped word opens.
 */
final class WordCard {

    private static final int DRAWABLE_VOLUME = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_volume_on_white_24");
    private static final int DRAWABLE_RELOAD = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_arrow_repeat_white_24");
    private static final int DRAWABLE_PHRASE = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_message_bubble_overlap_white_24");
    private static final int DRAWABLE_PENCIL = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_pencil_white_24");

    /**
     * A card that is on screen, however it was put there.
     */
    interface Card {
        void dismiss();
    }

    /**
     * The card showing now, so that opening one takes the last one away.
     */
    @Nullable
    private static Card showing;

    /**
     * Takes away whatever card is on screen, if any.
     */
    static void dismissShowing() {
        Card card = showing;
        showing = null;
        if (card != null) {
            card.dismiss();
        }
    }

    /**
     * What a tap asks the card about.
     */
    static final class Request {
        final String word;
        final String targetLanguage;
        final boolean resumeOnClose;
        @Nullable
        final Rect anchor;

        /**
         * The whole subtitle line, which is the context a phrase is read out of and the example
         * kept beside whatever is saved. Null when the tap came from somewhere with no line.
         */
        @Nullable
        final String context;

        /**
         * Where in that line the tapped word begins, so the phrase button knows which word to
         * grow outwards from.
         */
        final int wordStart;

        /**
         * Whether what was tapped is already a phrase, which is what a tap inside a saved phrase
         * gives: the card opens on the phrase rather than on the word under the finger.
         */
        final boolean isPhrase;

        Request(String word, String targetLanguage, boolean resumeOnClose, @Nullable Rect anchor,
                @Nullable String context, int wordStart, boolean isPhrase) {
            this.word = word;
            this.targetLanguage = targetLanguage;
            this.resumeOnClose = resumeOnClose;
            this.anchor = anchor;
            this.context = context;
            this.wordStart = wordStart;
            this.isPhrase = isPhrase;
        }
    }

    private final Activity activity;
    private final Request request;
    private final int foreground;
    private final String targetLanguage;

    /**
     * Which bank the word belongs to, read once. The card outlives the tap, and the showing track
     * can change under it, so asking again when a button is pressed can file the word in one
     * language while the subtitles behind it are coloured from another - on screen, a word that
     * turns to its new colour and back on the next line.
     */
    @Nullable
    private final String bankLanguage;

    /**
     * The captions being read are the language being studied, so that is the voice to read a word
     * in. What the endpoint detects is only a fallback, for a word tapped while no track shows.
     */
    @Nullable
    private String spokenLanguage;

    /**
     * What the buttons would save, which is not known until the lookup lands.
     */
    @Nullable
    private String latestTranslation;

    /**
     * Until the dictionary answers, a word is filed under itself.
     */
    private String lemma;

    /**
     * Which part of the line the card is about. Outside phrase mode this is the tapped word.
     */
    private int selectionStart;
    private int selectionEnd;

    private boolean phraseMode;

    /**
     * Answers arriving late must not be written over a newer question. A lookup carries the
     * number the card had when it was asked, and is thrown away when the card has moved on.
     */
    private int question;

    private TextView headingText;
    private TextView senses;
    private TextView translation;
    private TextView example;
    private TextView sentence;
    private ImageView phraseButton;

    @Nullable
    private Card card;

    /**
     * Whether the translation was written by hand, and is not replaced by one looked up.
     */
    private boolean translationEdited;

    private WordCard(Activity activity, Request request) {
        this.activity = activity;
        this.request = request;
        this.targetLanguage = request.targetLanguage;
        this.foreground = ThemeUtils.getAppForegroundColor();
        this.lemma = request.word;

        String showingLanguage = CaptionLanguagePatch.showingCaptionLanguage();
        this.bankLanguage = showingLanguage != null
                ? showingLanguage
                : LanguageLearningToolkit.targetLanguage();
        this.spokenLanguage = showingLanguage;

        if (request.context != null) {
            this.selectionStart = request.wordStart;
            this.selectionEnd = Math.min(request.context.length(),
                    request.wordStart + request.word.length());
        }

        // A tap inside a saved phrase opens the phrase, and the sentence picker is how the viewer
        // sees which words it covers and changes them.
        this.phraseMode = request.isPhrase;
    }

    /**
     * Shows the card for what was tapped and looks it up in the background.
     */
    static void show(Request request) {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            Logger.printDebug(() -> "Cannot show a word card, there is no activity");
            return;
        }

        try {
            new WordCard(activity, request).open();
        } catch (Exception ex) {
            Logger.printException(() -> "Showing the word card failed", ex);
        }
    }

    private void open() {
        final boolean asBubble =
                Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_STYLE.get() == WordCardStyle.BUBBLE;

        // Only one card is on screen at a time, whichever way it is shown.
        dismissShowing();

        // Closing that card may have set playback going again; this card is the reason not to.
        LanguageLearningPlayback.cancelResume();

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        // The sheet has a drag handle above the text and needs no padding of its own there.
        content.setPadding(Dim.dp16, asBubble ? Dim.dp16 : 0, Dim.dp16, Dim.dp16);

        content.addView(makeHeading());

        senses = makeBody(14);
        senses.setAlpha(0.7f);
        senses.setVisibility(View.GONE);
        content.addView(senses);

        translation = makeBody(18);
        // Nothing is known yet, and saying so in words is a sentence to read and then unread a
        // moment later. Three dots say the same thing and are gone without being read.
        translation.setText("…");
        content.addView(translation);

        example = makeBody(14);
        example.setAlpha(0.7f);
        example.setVisibility(View.GONE);
        content.addView(example);

        sentence = makeBody(15);
        sentence.setVisibility(View.GONE);
        sentence.setMovementMethod(LinkMovementMethod.getInstance());
        // The picker is what a tap on one of its words reaches, and nothing about it should also
        // count as a tap on the card behind it.
        sentence.setHighlightColor(Color.TRANSPARENT);
        content.addView(sentence);

        if (Settings.LANGUAGE_LEARNING_WORD_BANK.get()) {
            content.addView(makeBankButtons());
        }

        // Closing the card is the viewer saying they are done reading, which is the same moment
        // they would have reached for play. A bubble is closed by the touch that reaches the word
        // under it, so there playback waits until that touch has had its chance to open the next
        // card rather than playing a fraction of a second of video between two words.
        Runnable onDismiss = !request.resumeOnClose
                ? null
                : asBubble
                ? LanguageLearningPlayback::resumeAfterTap
                : LanguageLearningPlayback::resume;

        if (asBubble) {
            card = WordBubble.show(activity, content, request.anchor, onDismiss);
        } else {
            LinearLayout root =
                    SheetBottomDialog.createMainLayout(activity);
            root.addView(content);

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(activity, root);
            card = dialog::dismiss;

            if (onDismiss != null) {
                dialog.setOnDismissListener(dismissed -> onDismiss.run());
            }

            dialog.show();
        }

        showing = card;

        if (phraseMode) {
            enterPhraseMode();
        } else {
            fill(false);
        }
    }

    // The word and the buttons that act on it.

    private View makeHeading() {
        LinearLayout heading = new LinearLayout(activity);
        heading.setOrientation(LinearLayout.HORIZONTAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(0, Dim.dp16, 0, Dim.dp8);

        headingText = new TextView(activity);
        headingText.setText(subject());
        headingText.setTextSize(24);
        headingText.setTypeface(Typeface.DEFAULT_BOLD);
        headingText.setTextColor(foreground);
        headingText.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        heading.addView(headingText);

        if (Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_SPEAK.get()) {
            heading.addView(makeIcon(DRAWABLE_VOLUME,
                    str("morphe_language_learning_tap_to_define_speak"),
                    () -> WordSpeaker.speak(subject(), spokenLanguage)));
        }

        if (Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_RELOAD.get()) {
            heading.addView(makeIcon(DRAWABLE_RELOAD,
                    str("morphe_language_learning_tap_to_define_reload"),
                    () -> fill(true)));
        }

        // Nothing to grow a phrase out of when the line the word came from is not known.
        if (Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_PHRASE.get() && request.context != null) {
            phraseButton = makeIcon(DRAWABLE_PHRASE,
                    str("morphe_language_learning_tap_to_define_phrase"),
                    this::togglePhraseMode);
            phraseButton.setAlpha(phraseMode ? 1f : 0.6f);
            heading.addView(phraseButton);
        }

        if (Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_EDIT.get()) {
            heading.addView(makeIcon(DRAWABLE_PENCIL,
                    str("morphe_language_learning_tap_to_define_edit"),
                    this::editTranslation));
        }

        return heading;
    }

    private ImageView makeIcon(int drawable, String description, Runnable onClick) {
        ImageView icon = new ImageView(activity);
        icon.setImageResource(drawable);
        icon.setColorFilter(foreground);
        icon.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        icon.setBackgroundColor(Color.TRANSPARENT);
        icon.setContentDescription(description);
        icon.setOnClickListener(v -> onClick.run());
        return icon;
    }

    /**
     * @return What the card is about: the tapped word, or the run of the line selected in phrase
     * mode.
     */
    private String subject() {
        if (request.context == null || selectionEnd <= selectionStart) {
            return request.word;
        }
        return request.context.substring(selectionStart, selectionEnd);
    }

    // Looking up what the card is about.

    /**
     * Asks about the subject and fills the card in when the answer arrives.
     *
     * @param fresh Whether to ask the service again rather than read back what was written down.
     */
    private void fill(boolean fresh) {
        final int asked = ++question;
        String subject = subject();
        final boolean isPhrase = subject.trim().indexOf(' ') >= 0;

        headingText.setText(subject);
        translation.setText("…");
        senses.setVisibility(View.GONE);

        if (Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_READS.get() && fresh) {
            WordSpeaker.speak(subject, spokenLanguage);
        }

        Utils.runOnBackgroundThread(() -> {
            try {
                if (isPhrase) {
                    fillPhrase(asked, subject);
                } else {
                    fillWord(asked, subject, fresh);
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Looking up \"" + subject + "\" failed", ex);
            }
        });
    }

    /**
     * A phrase has no dictionary form and is rarely in a translation service's dictionary, so it
     * is translated as text. The line it came from is translated with it, since a construction is
     * often only readable inside the sentence that carries it.
     */
    private void fillPhrase(int asked, String subject) {
        String translated = WordDefinition.translateText(subject, targetLanguage);
        List<String> lines = new ArrayList<>();
        if (bankLanguage != null) {
            lines.addAll(Lemmatizer.sensesOf(subject, bankLanguage));
        }

        String context = request.context;
        String wholeLine = context == null || context.equals(subject)
                ? null
                : WordDefinition.translateText(context, targetLanguage);

        Utils.runOnMainThread(() -> {
            if (asked != question) {
                return;
            }

            latestTranslation = translated;
            lemma = subject;
            translation.setText(translated == null
                    ? str("morphe_language_learning_tap_to_define_not_found")
                    : translated);
            showSenses(lines);
            showExample(wholeLine);
        });
    }

    private void fillWord(int asked, String subject, boolean fresh) {
        WordDefinition definition = WordDefinition.lookup(subject, targetLanguage, fresh);
        Lemmatizer.Lemma dictionaryForm = Lemmatizer.lookup(subject, bankLanguage);

        Utils.runOnMainThread(() -> {
            if (asked != question) {
                return;
            }

            translation.setText(definition.translation == null
                    ? str("morphe_language_learning_tap_to_define_not_found")
                    : definition.translation);

            if (Settings.LANGUAGE_LEARNING_LEMMATIZE.get()) {
                lemma = dictionaryForm.word;
            }

            // What the word is a form of comes first, being the more specific answer to what was
            // tapped, with what the term can mean under it.
            List<String> lines = new ArrayList<>();
            if (dictionaryForm.isInflection()) {
                lines.add(dictionaryForm.grammar);
            }
            lines.addAll(definition.senses);
            showSenses(lines);

            if (spokenLanguage == null) {
                spokenLanguage = definition.sourceLanguage;
            }
            latestTranslation = definition.translation;
        });
    }

    private void showSenses(List<String> lines) {
        if (lines.isEmpty() || !Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_SENSES.get()) {
            senses.setVisibility(View.GONE);
            return;
        }

        senses.setText(String.join("\n", lines));
        senses.setVisibility(View.VISIBLE);
    }

    private void showExample(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            example.setVisibility(View.GONE);
            return;
        }

        example.setText(text);
        example.setVisibility(View.VISIBLE);
    }

    // Phrases.

    private void togglePhraseMode() {
        if (phraseMode) {
            phraseMode = false;
            sentence.setVisibility(View.GONE);
            example.setVisibility(View.GONE);
            if (phraseButton != null) {
                phraseButton.setAlpha(0.6f);
            }

            // Back to the word that was tapped, whatever the selection was grown to.
            selectionStart = request.wordStart;
            selectionEnd = Math.min(request.context == null ? 0 : request.context.length(),
                    request.wordStart + request.word.length());
            fill(false);
            return;
        }

        enterPhraseMode();
    }

    private void enterPhraseMode() {
        phraseMode = true;
        if (phraseButton != null) {
            phraseButton.setAlpha(1f);
        }

        showSentence();
        fill(false);

        // The dictionary is asked which words belong together while the tapped word is already
        // being looked up, so the card says something either way and only grows if there is a
        // phrase to grow into. A phrase the viewer opened by tapping it is already the answer.
        if (request.isPhrase || request.context == null) {
            return;
        }

        String context = request.context;
        final int from = request.wordStart;
        String language = bankLanguage;

        Utils.runOnBackgroundThread(() -> {
            PhraseFinder.Range found = PhraseFinder.find(context, from, language);
            if (found == null) {
                return;
            }

            Utils.runOnMainThread(() -> {
                if (!phraseMode) {
                    return;
                }
                selectionStart = found.start;
                selectionEnd = found.end;
                showSentence();
                fill(false);
            });
        });
    }

    /**
     * Draws the line with the selected words marked, each word tappable so that the viewer can
     * say where the phrase really ends.
     */
    private void showSentence() {
        String context = request.context;
        if (context == null) {
            return;
        }

        SpannableString line = new SpannableString(context);
        final int highlight = Color.argb(70,
                Color.red(foreground), Color.green(foreground), Color.blue(foreground));

        for (PhraseFinder.Range word : PhraseFinder.words(context)) {
            line.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View view) {
                    extendTo(word);
                }

                @Override
                public void updateDrawState(TextPaint paint) {
                    // The default is a blue underline, which here would say these words lead
                    // somewhere else rather than that they can be picked.
                    paint.setUnderlineText(false);
                    paint.setColor(foreground);
                }
            }, word.start, word.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        if (selectionEnd > selectionStart) {
            line.setSpan(new BackgroundColorSpan(highlight), selectionStart, selectionEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            line.setSpan(new ForegroundColorSpan(foreground), selectionStart, selectionEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        sentence.setText(line);
        sentence.setVisibility(View.VISIBLE);
        sentence.setContentDescription(str("morphe_language_learning_tap_to_define_phrase_hint"));
    }

    /**
     * Grows or shrinks the phrase so that it reaches the word just tapped, which is the whole of
     * the picking: a phrase is a run of the line, so its two ends are the two words the viewer
     * touched.
     */
    private void extendTo(PhraseFinder.Range word) {
        if (word.start >= selectionStart && word.end <= selectionEnd
                && selectionEnd - selectionStart > word.end - word.start) {
            // Tapping inside a phrase that is too long cuts it back to the word touched, so a
            // selection can be made smaller without closing the card.
            selectionStart = word.start;
            selectionEnd = word.end;
        } else {
            selectionStart = Math.min(selectionStart, word.start);
            selectionEnd = Math.max(selectionEnd, word.end);
        }

        showSentence();
        fill(false);
    }

    // Changing the translation by hand.

    private void editTranslation() {
        EditText input = CustomDialog.createEditText(activity);
        input.setText(latestTranslation == null ? "" : latestTranslation);
        input.setHint(str("morphe_language_learning_word_bank_no_translation"));

        String subject = subject();

        new CustomDialog.Builder(activity)
                .setTitle(subject)
                .setEditText(input)
                .setOkButton(str("morphe_settings_save"), () -> {
                    String edited = input.getText().toString().trim();
                    latestTranslation = edited.isEmpty() ? null : edited;
                    translationEdited = latestTranslation != null;

                    // Answers still in flight are for the question this replaces.
                    question++;
                    translation.setText(edited.isEmpty()
                            ? str("morphe_language_learning_tap_to_define_not_found")
                            : edited);

                    // A word already in the bank is corrected there and then, since that is
                    // where the wrong translation would otherwise stay.
                    if (bankLanguage != null && Settings.LANGUAGE_LEARNING_WORD_BANK.get()) {
                        WordBank.of(bankLanguage).setTranslation(subject, latestTranslation);
                    }
                })
                .setCancelButton()
                .show();
    }

    // Saving.

    /**
     * The two ways a word leaves the card: as something to learn, or as something already known.
     */
    private View makeBankButtons() {
        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, Dim.dp16, 0, 0);

        buttons.addView(makeBankButton(str("morphe_language_learning_word_bank_learn"),
                () -> save(WordBank.State.LEARNING)));
        buttons.addView(makeBankButton(str("morphe_language_learning_word_bank_known"),
                () -> save(WordBank.State.KNOWN)));

        return buttons;
    }

    private void save(WordBank.State state) {
        if (bankLanguage == null) {
            return;
        }

        String subject = subject();
        WordBank bank = WordBank.of(bankLanguage);

        if (subject.trim().indexOf(' ') >= 0) {
            // A phrase is kept as it was written. Filing it under a dictionary form would file it
            // under the form of whichever of its words happened to be looked up.
            bank.put(subject, latestTranslation, request.context, state);
        } else {
            // Filed under the dictionary form, so that every way the word can be written counts
            // as the one word rather than as a bank full of near duplicates.
            bank.addForm(subject, lemma);
            if (lemma.equalsIgnoreCase(subject)) {
                bank.put(lemma, latestTranslation, request.context, state);
            } else {
                saveDictionaryForm(bank, lemma, state);
            }
        }

        // What is on screen is the form that was tapped, not the form it is filed under.
        WordColors.refresh(subject, bankLanguage);

        // Deciding what to do with the word is the end of reading about it, so the card goes away
        // and, if it stopped playback, lets it carry on.
        if (card != null) {
            card.dismiss();
        }
    }

    /**
     * Files the dictionary form of the tapped word. What is on the card translates the form that
     * was tapped, so it is only kept until the dictionary form itself is translated.
     */
    private void saveDictionaryForm(WordBank bank, String word, WordBank.State state) {
        if (bank.hasTranslation(word)) {
            bank.put(word, null, request.context, state);
            return;
        }

        bank.put(word, latestTranslation, request.context, state);
        if (translationEdited) {
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            String translated = WordDefinition.lookup(word, targetLanguage).translation;
            if (translated != null) {
                Utils.runOnMainThread(() -> bank.setTranslation(word, translated));
            }
        });
    }

    private View makeBankButton(String label, Runnable onClick) {
        TextView button = new TextView(activity);
        button.setText(label);
        button.setTextSize(15);
        button.setTextColor(foreground);
        button.setGravity(Gravity.CENTER);
        button.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        button.setAllCaps(false);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(Dim.dp4, 0, Dim.dp4, 0);
        button.setLayoutParams(params);

        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(Dim.dp24);
        background.setColor(Color.argb(30,
                Color.red(foreground), Color.green(foreground), Color.blue(foreground)));
        button.setBackground(background);
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    private TextView makeBody(int textSize) {
        return makeBody(activity, foreground, textSize);
    }

    private static TextView makeBody(Context context, int foreground, int textSize) {
        TextView view = new TextView(context);
        view.setTextSize(textSize);
        view.setTextColor(foreground);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp4, 0, Dim.dp4);
        view.setLayoutParams(params);
        return view;
    }
}
