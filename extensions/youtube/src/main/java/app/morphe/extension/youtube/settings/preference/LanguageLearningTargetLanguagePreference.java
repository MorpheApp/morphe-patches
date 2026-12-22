/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;

/**
 * Picks the language words are translated into, with the searchable dialog of the caption languages.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LanguageLearningTargetLanguagePreference extends CustomDialogListPreference {

    public LanguageLearningTargetLanguagePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void showDialog(Bundle state) {
        CharSequence[] entries = getEntriesForDialog();
        CharSequence[] values = getEntryValues();
        List<Choice> choices = new ArrayList<>(values.length);
        for (int i = 0; i < values.length; i++) {
            String value = values[i].toString();
            choices.add(new Choice(value, entries[i], CaptionLanguage.searchTerms(value)));
        }
        clearHighlightedEntriesForDialog();

        List<String> selected = findIndexOfValue(getValue()) >= 0 ? List.of(getValue()) : List.of();
        CaptionDialogs.show(new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, selected)
                .setSearch(str("morphe_caption_language_search"), str("morphe_caption_language_no_matches"))
                .setSingleChoice()
                .setOnSave(picked -> {
                    if (picked.isEmpty()) return;
                    String value = picked.get(0);
                    if (!value.equals(getValue()) && callChangeListener(value)) setValue(value);
                    notifyChanged();
                }));
    }
}
