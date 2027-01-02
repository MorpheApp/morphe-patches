/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;

/**
 * Searchable list of all languages, after the default and the language of the app.
 */
@SuppressWarnings("deprecation")
public final class TranslationLanguagePreference extends CustomDialogListPreference {

    public TranslationLanguagePreference(Context context) {
        super(context);
        setKey(Settings.TRANSLATION_LANGUAGE.key);
        setTitle(str(getKey() + "_title"));

        List<Choice> choices = languages(context.getResources().getConfiguration().getLocales().get(0));
        choices.add(0, new Choice("", str("morphe_translation_language_default")));
        setEntries(choices.stream().map(Choice::label).toArray(CharSequence[]::new));
        setEntryValues(choices.stream().map(Choice::value).toArray(CharSequence[]::new));
    }

    private static List<Choice> languages(Locale appLocale) {
        // Android can list a language with both its old and its new code, which have the same tag.
        Set<String> tags = new LinkedHashSet<>();
        for (String code : Locale.getISOLanguages()) {
            // Skip the many rare languages that only have a three letter code.
            if (code.length() == 2) tags.add(Locale.forLanguageTag(code).toLanguageTag());
        }

        String appLanguage = Locale.forLanguageTag(appLocale.getLanguage()).toLanguageTag();
        List<Choice> languages = new ArrayList<>(tags.size() + 1);
        for (String tag : tags) {
            languages.add(new Choice(tag, Locale.forLanguageTag(tag).getDisplayLanguage(appLocale)));
        }
        Choice.sortByLabel(languages, appLocale);

        for (int i = 0; i < languages.size(); i++) {
            if (languages.get(i).value().equals(appLanguage)) {
                languages.add(0, languages.remove(i));
                break;
            }
        }
        return languages;
    }

    @Override
    protected String getSearchHint() {
        return str("morphe_translation_language_search");
    }

    @Override
    public CharSequence getSummary() {
        return isEnabled() ? super.getSummary() : str("morphe_translation_language_requires_both");
    }

    /**
     * The languages come from Android, and not from an update of the patches.
     */
    @Override
    public boolean tracksNewEntries() {
        return false;
    }
}
