/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.patches.languagelearning.WordBank.Entry;
import app.morphe.extension.youtube.patches.languagelearning.WordBank.State;

/**
 * The words kept for one language, most often met first.
 */
public final class WordBankPage {

    private static final int DRAWABLE_VOLUME = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_volume_on_white_24");
    private static final int DRAWABLE_SHARE = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_share_white_24");
    private static final int DRAWABLE_TRASH = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_trash_can_white_24");

    private static final int LIST_HEIGHT_PERCENT = 50;

    private final Context context;
    private final WordBank bank;
    private final SheetBottomDialog.SlideDialog dialog;
    private final TextView countView;
    private final TextView messageView;
    private final ListView listView;
    private final WordAdapter adapter = new WordAdapter();

    private String query = "";
    /**
     * State of the words listed, or null for all of them.
     */
    @Nullable
    private State filter;

    public static void show(Context context, String language) {
        try {
            new WordBankPage(context, WordBank.of(language)).dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "Showing the word bank failed", ex);
        }
    }

    private WordBankPage(Context context, WordBank bank) {
        this.context = context;
        this.bank = bank;

        LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context);
        SheetBottomDialog.setContentPadding(mainLayout);

        countView = CustomDialog.createSecondaryText(context, "", 14);
        mainLayout.addView(createHeader());

        messageView = CustomDialog.createEmptyText(context, "");
        listView = new ListView(context);
        listView.setDivider(null);
        listView.setDividerHeight(Dim.dp8);
        listView.setVerticalScrollBarEnabled(false);
        listView.setSelector(android.R.color.transparent);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, row, position, id) -> edit(adapter.getItem(position)));

        if (bank.isEmpty()) {
            // Nothing to search, so the sheet is only as tall as the message.
            mainLayout.addView(messageView);
        } else {
            EditText search = CustomDialog.createSearchBar(context,
                    str("morphe_language_learning_word_bank_search"), text -> {
                        query = text.trim().toLowerCase(Locale.ROOT);
                        refresh();
                    });
            mainLayout.addView(search, spaced(Dim.dp12));

            ChoiceGroup<State> filters = ChoiceGroup.chips(context, picked -> {
                filter = picked;
                refresh();
            });
            filters.setOptions(Arrays.asList(null, State.LEARNING, State.KNOWN), state -> state == null
                    ? str("morphe_language_learning_word_bank_filter_all")
                    : stateLabel(state));
            mainLayout.addView(filters.getView(), spaced(Dim.dp12));

            // The height is fixed, so the sheet does not move while typing.
            FrameLayout content = new FrameLayout(context);
            content.addView(messageView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            content.addView(listView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mainLayout.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.pctHeight(LIST_HEIGHT_PERCENT)));
        }

        dialog = SheetBottomDialog.createSlideDialog(context, mainLayout);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        refresh();
    }

    private static LinearLayout.LayoutParams spaced(int bottomMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = bottomMargin;
        return params;
    }

    private static String stateLabel(State state) {
        return str(state == State.KNOWN
                ? "morphe_language_learning_word_bank_state_learned"
                : "morphe_language_learning_word_bank_state_learning");
    }

    /**
     * The language and how many words it holds, with the buttons that write them out and clear them.
     */
    private View createHeader() {
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, Dim.dp12, 0, Dim.dp12);

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(CustomDialog.toSingleLine(CustomDialog.createBoldText(
                context, CaptionLanguage.nativeLanguageName(bank.language()), 20)));
        titles.addView(countView);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (!bank.isEmpty()) {
            header.addView(createIcon(DRAWABLE_SHARE,
                    str("morphe_language_learning_word_bank_export"), () -> export(context, bank)));
        }
        header.addView(createIcon(DRAWABLE_TRASH,
                str("morphe_language_learning_word_bank_reset"), this::confirmReset));
        return header;
    }

    private ImageView createIcon(int drawable, String description, @Nullable Runnable onClick) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(drawable);
        icon.setColorFilter(ThemeUtils.getDialogTextColor());
        icon.setPadding(Dim.dp10, Dim.dp10, Dim.dp10, Dim.dp10);
        icon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(44), Dim.dp(44)));
        icon.setBackgroundResource(ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackgroundBorderless));
        icon.setContentDescription(description);
        if (onClick != null) icon.setOnClickListener(v -> onClick.run());
        return icon;
    }

    /**
     * Lists the words again, after one of them, the search or the filter changed.
     */
    private void refresh() {
        List<Entry> shown = new ArrayList<>();
        int learned = 0;
        List<Entry> all = bank.byRelevance();
        for (Entry entry : all) {
            if (entry.state == State.KNOWN) learned++;
            if ((filter == null || filter == entry.state) && matches(entry)) shown.add(entry);
        }

        countView.setText(str("morphe_language_learning_word_bank_count",
                String.valueOf(all.size() - learned), String.valueOf(learned)));
        messageView.setText(str(all.isEmpty()
                ? "morphe_language_learning_word_bank_empty"
                : "morphe_language_learning_word_bank_no_matches"));
        messageView.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.setEntries(shown);
    }

    private boolean matches(Entry entry) {
        return query.isEmpty() || contains(entry.word) || contains(entry.translation) || contains(entry.example);
    }

    private boolean contains(@Nullable String text) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(query);
    }

    private record RowViews(View row, View dot, TextView word, TextView count, TextView translation,
                            TextView example, View speak) {
    }

    private final class WordAdapter extends BaseAdapter {
        private List<Entry> entries = List.of();

        void setEntries(List<Entry> entries) {
            this.entries = entries;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public Entry getItem(int position) {
            return entries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, @Nullable View recycled, ViewGroup parent) {
            RowViews views = recycled == null ? createRow() : (RowViews) recycled.getTag();
            Entry entry = entries.get(position);

            // The same colour the word is drawn in on screen, as a dot since a colour picked to be
            // read over a video can be unreadable on the sheet.
            views.dot.setBackground(ColorDot.createColorDotDrawable(WordColors.colourOf(entry.state)));
            views.dot.setContentDescription(stateLabel(entry.state));
            views.word.setText(entry.word);
            views.count.setText("×" + entry.count);
            views.translation.setText(TextUtils.isEmpty(entry.translation)
                    ? str("morphe_language_learning_word_bank_no_translation")
                    : entry.translation);
            // The line the word was met in, which is what makes an entry answerable months later:
            // a phrase without its sentence is a string of words, and a word without one has lost
            // the case and the company that decided what it meant.
            views.example.setText(entry.example);
            views.example.setVisibility(TextUtils.isEmpty(entry.example) ? View.GONE : View.VISIBLE);
            views.speak.setOnClickListener(v -> WordSpeaker.speak(entry.word, bank.language()));
            return views.row;
        }

        private RowViews createRow() {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            CustomDialog.styleCard(row);
            // A focusable button inside a row takes the taps of the row away from the list.
            row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);

            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            LinearLayout title = new LinearLayout(context);
            title.setGravity(Gravity.CENTER_VERTICAL);
            texts.addView(title);

            View dot = new View(context);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(Dim.dp10, Dim.dp10);
            dotParams.setMarginEnd(Dim.dp8);
            title.addView(dot, dotParams);

            TextView word = CustomDialog.createBoldText(context, "", 16);
            title.addView(word, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));

            TextView count = CustomDialog.createSecondaryText(context, "", 12);
            count.setSingleLine(true);
            count.setPaddingRelative(Dim.dp8, 0, 0, 0);
            title.addView(count);

            TextView translation = CustomDialog.createText(context, "", 14);
            translation.setPadding(0, Dim.dp2, 0, 0);
            texts.addView(translation);

            TextView example = CustomDialog.createSecondaryText(context, "", 13);
            example.setMaxLines(2);
            example.setEllipsize(TextUtils.TruncateAt.END);
            example.setPadding(0, Dim.dp4, 0, 0);
            texts.addView(example);

            View speak = createIcon(DRAWABLE_VOLUME, str("morphe_language_learning_tap_to_define_speak"), null);
            row.addView(speak);

            RowViews views = new RowViews(row, dot, word, count, translation, example, speak);
            row.setTag(views);
            return views;
        }
    }

    /**
     * Changes what a word means, whether it is still being learned, or whether it is kept at all.
     */
    private void edit(Entry entry) {
        LinearLayout fields = new LinearLayout(context);
        fields.setOrientation(LinearLayout.VERTICAL);

        EditText translation = addField(fields, "morphe_language_learning_word_bank_translation_label",
                "morphe_language_learning_word_bank_no_translation", entry.translation);
        EditText example = addField(fields, "morphe_language_learning_word_bank_example_label",
                "morphe_language_learning_word_bank_no_example", entry.example);

        fields.addView(CustomDialog.createSectionTitle(context, str("morphe_language_learning_word_bank_state_label")));
        ChoiceGroup<State> state = ChoiceGroup.chips(context);
        state.setOptions(List.of(State.LEARNING, State.KNOWN), WordBankPage::stateLabel);
        state.setChecked(entry.state);
        fields.addView(state.getView(), spaced(Dim.dp8));

        new CustomDialog.Builder(context)
                .setTitle(entry.word)
                .addScrollableContent(fields)
                .setOkButton(str("morphe_settings_save"), () -> {
                    bank.setTranslation(entry.word, translation.getText().toString().trim());
                    bank.setExample(entry.word, example.getText().toString().trim());
                    State picked = state.getChecked();
                    if (picked != null) bank.setState(entry, picked);
                    refresh();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_language_learning_word_bank_forget"), () -> {
                    bank.remove(entry.word);
                    Utils.showToastShort(str("morphe_language_learning_word_bank_forgotten"));
                    refresh();
                })
                .show();
    }

    private EditText addField(LinearLayout fields, String labelKey, String hintKey, @Nullable String text) {
        fields.addView(CustomDialog.createSectionTitle(context, str(labelKey)));
        EditText field = CustomDialog.createEditText(context);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setMaxLines(4);
        field.setHint(str(hintKey));
        field.setText(text);
        fields.addView(field, spaced(0));
        return field;
    }

    /**
     * Asks before throwing away everything kept for a language, which cannot be undone.
     */
    private void confirmReset() {
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_language_learning_word_bank_reset"))
                .setMessage(str("morphe_language_learning_word_bank_reset_confirm"))
                .setOkButton(str("morphe_language_learning_word_bank_reset"), () -> {
                    bank.reset();
                    Utils.showToastShort(str("morphe_language_learning_word_bank_reset_done"));
                    dialog.dismiss();
                })
                .setCancelButton()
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
