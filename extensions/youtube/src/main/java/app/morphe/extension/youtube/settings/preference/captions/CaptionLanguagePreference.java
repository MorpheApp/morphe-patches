/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;


import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch;
import app.morphe.extension.youtube.patches.captions.CaptionOriginalLanguage;
import app.morphe.extension.youtube.settings.Settings;

/** Picker for the second language and the language choices shared by the list editors. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionLanguagePreference extends CustomDialogListPreference {
    public CaptionLanguagePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice("off", str("morphe_preferred_caption_language_entry_off")));
        choices.addAll(choices(context, List.of(Settings.SECONDARY_CAPTION_LANGUAGE.get()), false));
        setEntries(choices.stream().map(Choice::label).toArray(CharSequence[]::new));
        setEntryValues(choices.stream().map(Choice::value).toArray(CharSequence[]::new));
    }

    /**
     * @param concreteOnly If only real languages are listed, without the app or video language.
     * @return A dialog picking languages, for a caller to add what its own list needs.
     */
    static MultiChoiceDialog.Builder languagesDialog(Context context, CharSequence title,
                                                     List<String> selected, boolean concreteOnly) {
        return new MultiChoiceDialog.Builder(context, title, choices(context, selected, concreteOnly), selected)
                .setSearch(str("morphe_caption_language_search"), str("morphe_caption_language_no_matches"));
    }

    static List<Choice> choices(Context context, List<String> selected, boolean concreteOnly) {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        List<Choice> choices = new ArrayList<>();
        if (!concreteOnly) {
            choices.add(new Choice("default", label(context, "default")));
            if (CaptionOriginalLanguage.isPatchIncluded()) {
                choices.add(new Choice(CaptionLanguage.VIDEO_LANGUAGE,
                        label(context, CaptionLanguage.VIDEO_LANGUAGE)));
            }
        }
        List<Choice> languages = new ArrayList<>();
        for (String code : CaptionLanguage.pickerValues(selected)) {
            languages.add(new Choice(code, languageLabel(code, locale)));
        }
        Collator collator = Collator.getInstance(locale);
        languages.sort((first, second) -> collator.compare(first.label().toString(), second.label().toString()));
        choices.addAll(languages);
        return choices;
    }

    static String label(Context context, String code) {
        return switch (code) {
            case "default" -> str("morphe_caption_language_app");
            case CaptionLanguage.VIDEO_LANGUAGE -> str("morphe_caption_original_language");
            default -> languageLabel(code, context.getResources().getConfiguration().getLocales().get(0));
        };
    }

    private static String languageLabel(String code, Locale locale) {
        Locale language = Locale.forLanguageTag(code);
        if (!language.getCountry().isEmpty() || !language.getScript().isEmpty()) {
            return language.getDisplayName(locale);
        }
        String name = CaptionLanguage.translationLanguageName(code, locale);
        return name.isEmpty() ? code : name;
    }

    @Override
    protected void showDialog(Bundle state) {
        CharSequence[] entries = getEntriesForDialog();
        CharSequence[] values = getEntryValues();
        List<Choice> choices = new ArrayList<>(values.length);
        for (int i = 0; i < values.length; i++) {
            choices.add(new Choice(values[i].toString(), entries[i]));
        }
        clearHighlightedEntriesForDialog();
        String selected = findIndexOfValue(getValue()) >= 0 ? getValue() : "off";
        String message = str("morphe_caption_provider_disclosure");
        if (Settings.DUAL_CAPTIONS_ENABLED.get()) {
            message = str("morphe_caption_secondary_menu_on") + "\n" + message;
        }
        CaptionDialogs.show(new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, List.of(selected))
                .setMessage(message)
                .setSearch(str("morphe_caption_language_search"), str("morphe_caption_language_no_matches"))
                .setSingleChoice()
                .setOnSave(picked -> {
                    String value = picked.get(0);
                    if (!value.equals(getValue()) && callChangeListener(value)) setValue(value);
                    notifyChanged();
                }));
    }

    @Override
    public CharSequence getSummary() {
        CharSequence selected = getEntry();
        final boolean configured = selected != null && !"off".equalsIgnoreCase(getValue());
        if (!configured) {
            return str("morphe_preferred_caption_language_entry_off") + "\n" + str("morphe_caption_secondary_choose");
        }
        if (!Settings.DUAL_CAPTIONS_ENABLED.get()) {
            return selected + "\n" + str("morphe_caption_secondary_menu_hint");
        }
        return selected + "\n" + str("morphe_caption_secondary_menu_on")
                + "\n" + str("morphe_caption_provider_disclosure");
    }
}
