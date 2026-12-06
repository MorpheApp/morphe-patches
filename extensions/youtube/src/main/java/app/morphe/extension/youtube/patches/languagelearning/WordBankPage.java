/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.videoplayer.LegacyPlayerControlButton.fadeInDuration;
import static app.morphe.extension.youtube.videoplayer.LegacyPlayerControlButton.getDialogBackgroundColor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.languagelearning.WordBank.Entry;
import app.morphe.extension.youtube.patches.languagelearning.WordBank.State;

/**
 * The words kept for one language, most often met first.
 *
 * <p>Ordering by how often a word has turned up is what makes the list worth reading top down: the
 * word met twenty times is the one worth learning before the word met once.
 */
public final class WordBankPage {

    private static final int DRAWABLE_VOLUME = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_volume_on_white_24");
    private static final int DRAWABLE_PENCIL = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_pencil_white_24");
    private static final int DRAWABLE_SHARE = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_share_white_24");
    private static final int DRAWABLE_TRASH = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_trash_can_white_24");

    private WordBankPage() {
    }

    public static void show(Context context, String language) {
        try {
            final int foreground = ThemeUtils.getAppForegroundColor();
            WordBank bank = WordBank.of(language);

            SheetBottomDialog.DraggableLinearLayout root =
                    SheetBottomDialog.createMainLayout(context, getDialogBackgroundColor());

            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);

            // The page closes itself once its contents are thrown away, rather than being left
            // showing a list that no longer exists.
            SheetBottomDialog.SlideDialog[] page = { null };
            content.addView(makeHeader(context, bank, foreground, page));

            List<Entry> words = bank.byRelevance();
            if (words.isEmpty()) {
                TextView empty = new TextView(context);
                empty.setText(str("morphe_language_learning_word_bank_empty"));
                empty.setTextColor(foreground);
                empty.setAlpha(0.7f);
                empty.setPadding(0, Dim.dp16, 0, Dim.dp16);
                content.addView(empty);
            } else {
                LinearLayout list = new LinearLayout(context);
                list.setOrientation(LinearLayout.VERTICAL);
                for (Entry entry : words) {
                    list.addView(makeRow(context, bank, entry, foreground));
                }

                ScrollView scroll = new ScrollView(context);
                scroll.addView(list);
                content.addView(scroll);
            }

            root.addView(content);

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, root, fadeInDuration);
            page[0] = dialog;
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "Showing the word bank failed", ex);
        }
    }

    /**
     * The language and how many words it holds, with the button that writes them out.
     */
    private static View makeHeader(Context context, WordBank bank, int foreground,
                                   SheetBottomDialog.SlideDialog[] page) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, Dim.dp16, 0, Dim.dp8);

        TextView title = new TextView(context);
        title.setText(bank.language() + "  ·  " + bank.size());
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(foreground);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);

        header.addView(makeIcon(context, DRAWABLE_TRASH, foreground,
                str("morphe_language_learning_word_bank_reset"),
                () -> confirmReset(context, bank, page)));

        header.addView(makeIcon(context, DRAWABLE_SHARE, foreground,
                str("morphe_language_learning_word_bank_export"),
                () -> export(context, bank)));

        return header;
    }

    /**
     * One word: what it is, what it means, hearing it, and changing it.
     */
    private static View makeRow(Context context, WordBank bank, Entry entry, int foreground) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView word = new TextView(context);
        word.setText(entry.word);
        word.setTextSize(17);
        // The same colour the word is drawn in on screen, so the list reads as the subtitles do.
        word.setTextColor(WordColors.colourOf(entry.state));
        text.addView(word);

        TextView translation = new TextView(context);
        translation.setText(entry.translation == null || entry.translation.isEmpty()
                ? str("morphe_language_learning_word_bank_no_translation")
                : entry.translation);
        translation.setTextSize(14);
        translation.setTextColor(foreground);
        translation.setAlpha(0.7f);
        text.addView(translation);

        // The line the word was met in, which is what makes an entry answerable months later:
        // a phrase without its sentence is a string of words, and a word without one has lost the
        // case and the company that decided what it meant.
        TextView example = new TextView(context);
        example.setTextSize(13);
        example.setTextColor(foreground);
        example.setAlpha(0.5f);
        showExample(example, entry);
        text.addView(example);

        row.addView(text);
        row.addView(makeIcon(context, DRAWABLE_VOLUME, foreground,
                str("morphe_language_learning_tap_to_define_speak"),
                () -> WordSpeaker.speak(entry.word, bank.language())));
        row.addView(makeIcon(context, DRAWABLE_PENCIL, foreground,
                str("morphe_language_learning_word_bank_edit"),
                () -> edit(context, bank, entry, word, translation, example, foreground)));

        return row;
    }

    private static void showExample(TextView view, Entry entry) {
        if (entry.example == null || entry.example.isEmpty()) {
            view.setVisibility(View.GONE);
            return;
        }

        view.setText(entry.example);
        view.setVisibility(View.VISIBLE);
    }

    private static ImageView makeIcon(Context context, int drawable, int foreground,
                                      String description, Runnable onClick) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(drawable);
        icon.setColorFilter(foreground);
        icon.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        icon.setContentDescription(description);
        icon.setOnClickListener(v -> onClick.run());
        return icon;
    }

    /**
     * Changes what a word means, whether it is still being learned, or whether it is kept at all.
     */
    private static void edit(Context context, WordBank bank, Entry entry,
                             TextView wordView, TextView translationView, TextView exampleView,
                             int foreground) {
        LinearLayout fields = new LinearLayout(context);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(Dim.dp16, 0, Dim.dp16, 0);

        EditText input = new EditText(context);
        input.setText(entry.translation == null ? "" : entry.translation);
        input.setTextColor(foreground);
        input.setHint(str("morphe_language_learning_word_bank_no_translation"));
        fields.addView(input);

        EditText exampleInput = new EditText(context);
        exampleInput.setText(entry.example == null ? "" : entry.example);
        exampleInput.setTextColor(foreground);
        exampleInput.setHint(str("morphe_language_learning_word_bank_no_example"));
        fields.addView(exampleInput);

        final boolean known = entry.state == State.KNOWN;

        new AlertDialog.Builder(context)
                .setTitle(entry.word)
                .setView(fields)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    bank.setTranslation(entry.word, input.getText().toString().trim());
                    bank.setExample(entry.word, exampleInput.getText().toString().trim());
                    translationView.setText(entry.translation == null || entry.translation.isEmpty()
                            ? str("morphe_language_learning_word_bank_no_translation")
                            : entry.translation);
                    showExample(exampleView, entry);
                })
                .setNeutralButton(str(known
                        ? "morphe_language_learning_word_bank_learn"
                        : "morphe_language_learning_word_bank_known"), (dialog, which) -> {
                    bank.put(entry.word, entry.translation, known ? State.LEARNING : State.KNOWN);
                    wordView.setTextColor(WordColors.colourOf(entry.state));
                })
                .setNegativeButton(str("morphe_language_learning_word_bank_forget"),
                        (dialog, which) -> {
                            bank.remove(entry.word);
                            Utils.showToastShort(str("morphe_language_learning_word_bank_forgotten"));
                        })
                .show();
    }

    /**
     * Asks before throwing away everything kept for a language, which cannot be undone.
     */
    private static void confirmReset(Context context, WordBank bank,
                                     SheetBottomDialog.SlideDialog[] page) {
        new AlertDialog.Builder(context)
                .setTitle(str("morphe_language_learning_word_bank_reset"))
                .setMessage(str("morphe_language_learning_word_bank_reset_confirm"))
                .setPositiveButton(str("morphe_language_learning_word_bank_reset"),
                        (dialog, which) -> {
                            bank.reset();
                            Utils.showToastShort(str("morphe_language_learning_word_bank_reset_done"));

                            if (page[0] != null) {
                                page[0].dismiss();
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Hands the bank to whatever the viewer wants to do with it.
     */
    private static void export(Context context, WordBank bank) {
        Utils.runOnBackgroundThread(() -> {
            String name = "morphe-wordbank-" + bank.language() + ".csv";
            String csv = bank.toCsv();

            try {
                Uri uri = writeShareable(context, name, csv.getBytes(StandardCharsets.UTF_8));
                Utils.runOnMainThread(() -> share(context, name, uri, csv));
            } catch (Exception ex) {
                Logger.printException(() -> "Exporting the " + bank.language() + " word bank failed", ex);
                Utils.showToastShort(str("morphe_language_learning_word_bank_export_failed"));
            }
        });
    }

    private static void share(Context context, String name, @Nullable Uri uri, String csv) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.putExtra(Intent.EXTRA_SUBJECT, name);

            if (uri != null) {
                intent.setType("text/csv");
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                // Nowhere to put a file that another app is allowed to read, so the words go as
                // text. Still pasteable into a flashcard program, just not as a file.
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TEXT, csv);
            }

            Intent chooser = Intent.createChooser(
                    intent, str("morphe_language_learning_word_bank_export"));

            Activity activity = Utils.getActivity();
            if (activity != null) {
                activity.startActivity(chooser);
            } else {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(chooser);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Sharing the word bank failed", ex);
            Utils.showToastShort(str("morphe_language_learning_word_bank_export_failed"));
        }
    }

    /**
     * Puts the words somewhere another app is allowed to read them from.
     *
     * @return The file, or null when there is nowhere to put one that can be shared.
     */
    @Nullable
    private static Uri writeShareable(Context context, String name, byte[] csv) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Older versions need a declared file provider to share a file of ours, and the patch
            // adds no manifest entries.
            return null;
        }

        // Downloads is reachable without asking for a permission, and is where a person would look
        // for a file they meant to keep.
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, "text/csv");

        Uri uri = context.getContentResolver()
                .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            return null;
        }

        try (OutputStream stream = context.getContentResolver().openOutputStream(uri)) {
            if (stream == null) {
                return null;
            }
            stream.write(csv);
        }

        return uri;
    }
}
