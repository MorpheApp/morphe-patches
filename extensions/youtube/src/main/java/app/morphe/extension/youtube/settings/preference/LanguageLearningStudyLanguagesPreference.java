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
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.patches.languagelearning.LanguageLearningToolkit;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the languages the viewer studies, the ones whose words are coloured and paused after.
 */
@SuppressWarnings({"deprecation", "unused"})
public class LanguageLearningStudyLanguagesPreference extends Preference {

    public LanguageLearningStudyLanguagesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public CharSequence getSummary() {
        Set<String> studied = LanguageLearningToolkit.studyLanguages();
        Set<String> known = LanguageLearningToolkit.knownLanguages();
        if (studied.isEmpty()) {
            return str(known.isEmpty()
                    ? "morphe_language_learning_study_languages_summary_all"
                    : "morphe_language_learning_study_languages_summary_except_known");
        }

        String summary = labels(studied);
        Set<String> hidden = new LinkedHashSet<>(studied);
        hidden.retainAll(known);
        return hidden.isEmpty()
                ? summary
                : summary + "\n" + str("morphe_language_learning_study_languages_known_conflict", labels(hidden));
    }

    private static String labels(Set<String> languages) {
        List<String> labels = new ArrayList<>(languages.size());
        for (String language : languages) {
            labels.add(CaptionLanguage.nativeLanguageName(language));
        }
        return SummaryLabels.join(labels);
    }

    @Override
    protected void onClick() {
        List<String> studied = new ArrayList<>(LanguageLearningToolkit.studyLanguages());

        // A video is spoken in a language rather than in a region of one, so the codes are reduced.
        Set<String> codes = new LinkedHashSet<>(studied);
        for (String code : CaptionLanguage.pickerValues(List.of())) {
            codes.add(LanguageLearningToolkit.baseLanguage(code));
        }

        List<Choice> choices = new ArrayList<>(codes.size());
        for (String code : codes) {
            choices.add(new Choice(code, CaptionLanguage.nativeLanguageName(code), CaptionLanguage.searchTerms(code)));
        }
        Choice.sortByLabel(choices, getContext().getResources().getConfiguration().getLocales().get(0));

        CaptionDialogs.show(new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, studied)
                .setMessage(str("morphe_language_learning_study_languages_hint"))
                .setSearch(str("morphe_caption_language_search"), str("morphe_caption_language_no_matches"))
                .setOnSave(picked -> {
                    Settings.LANGUAGE_LEARNING_STUDY_LANGUAGES.save(String.join(",", picked));
                    notifyChanged();
                    // The rows of the word banks are made from the studied languages.
                    if (getPreferenceManager().findPreference("morphe_language_learning_word_banks")
                            instanceof LanguageLearningWordBanksPreference wordBanks) {
                        wordBanks.rebuild();
                    }
                }));
    }
}
