/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.util.AttributeSet;

import java.util.LinkedHashSet;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.patches.languagelearning.LanguageLearningToolkit;
import app.morphe.extension.youtube.patches.languagelearning.WordBank;
import app.morphe.extension.youtube.patches.languagelearning.WordBankPage;

/**
 * One row per target language, each opening the words kept for it.
 */
@SuppressWarnings({"deprecation", "unused"})
public class LanguageLearningWordBanksPreference extends PreferenceCategory {

    private boolean built;

    public LanguageLearningWordBanksPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public LanguageLearningWordBanksPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public LanguageLearningWordBanksPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public LanguageLearningWordBanksPreference(Context context) {
        super(context);
    }

    @Override
    protected void onAttachedToActivity() {
        super.onAttachedToActivity();

        // The languages can change while the settings are open, so the rows are rebuilt rather
        // than only added the first time.
        removeAll();
        built = false;
        build();
    }

    private void build() {
        if (built) {
            return;
        }
        built = true;

        try {
            // Words are also saved while every language is studied, which names none of them.
            Set<String> languages = new LinkedHashSet<>(LanguageLearningToolkit.studyLanguages());
            languages.addAll(WordBank.savedLanguages());
            if (languages.isEmpty()) {
                Preference none = new Preference(getContext());
                none.setTitle(str("morphe_language_learning_word_bank_no_languages"));
                none.setSelectable(false);
                addPreference(none);
                return;
            }

            for (String language : languages) {
                Preference row = new Preference(getContext());
                row.setTitle(CaptionLanguage.nativeLanguageName(language));
                row.setOnPreferenceClickListener(preference -> {
                    WordBankPage.show(getContext(), language);
                    return true;
                });
                addPreference(row);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Building the word bank list failed", ex);
        }
    }
}
