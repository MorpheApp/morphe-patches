/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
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
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.shared.utils.StringLists;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the languages that are not translated. The languages are saved as comma separated codes
 * without a region or script, as the translator detects {@code zh-CN} where YouTube lists {@code zh-Hans}.
 */
@SuppressWarnings({"unused", "deprecation"})
public class TranslateExcludedLanguagesPreference extends Preference {

    public TranslateExcludedLanguagesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private static List<String> savedLanguages() {
        return StringLists.splitDistinct(Settings.TRANSLATE_EXCLUDE.get(), ",");
    }

    private Locale getLocale() {
        return getContext().getResources().getConfiguration().getLocales().get(0);
    }

    private static String label(String code, Locale locale) {
        final String name = Locale.forLanguageTag(code).getDisplayName(locale);
        return name.isEmpty() ? code : name;
    }

    @Override
    public CharSequence getSummary() {
        List<String> saved = savedLanguages();
        if (saved.isEmpty()) {
            return str("morphe_live_chat_translate_exclude_summary");
        }
        Locale locale = getLocale();
        List<String> labels = new ArrayList<>(saved.size());
        for (String code : saved) {
            labels.add(label(code, locale));
        }
        return SummaryLabels.join(labels);
    }

    @Override
    protected void onClick() {
        List<String> saved = savedLanguages();
        // Codes typed before the list keep their own entry, such as one with a region.
        Set<String> codes = new LinkedHashSet<>(saved);
        for (String code : CaptionLanguage.pickerValues(List.of())) {
            codes.add(code.split("-")[0].toLowerCase(Locale.ROOT));
        }

        Locale locale = getLocale();
        List<Choice> choices = new ArrayList<>(codes.size());
        for (String code : codes) {
            choices.add(new Choice(code, label(code, locale), CaptionLanguage.searchTerms(code)));
        }
        Choice.sortByLabel(choices, locale);

        new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, saved)
                .setSearch(str("morphe_caption_language_search"), str("morphe_caption_language_no_matches"))
                .setOnSave(picked -> {
                    Settings.TRANSLATE_EXCLUDE.save(String.join(",", picked));
                    notifyChanged();
                })
                .show();
    }
}
