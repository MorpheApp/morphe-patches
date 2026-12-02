/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4213
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;

import androidx.annotation.NonNull;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch;
import app.morphe.extension.youtube.patches.captions.CaptionOriginalLanguage;
import app.morphe.extension.youtube.settings.Settings;

/** Picker for the second language and the language choices shared by the list editors. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionLanguagePreference extends CustomDialogListPreference {
    record Choice(String code, String label) {}

    public CaptionLanguagePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice("off", str("morphe_preferred_caption_language_entry_off")));
        choices.addAll(choices(context, List.of(Settings.SECONDARY_CAPTION_LANGUAGE.get()), false, false));
        setEntries(choices.stream().map(Choice::label).toArray(CharSequence[]::new));
        setEntryValues(choices.stream().map(Choice::code).toArray(CharSequence[]::new));
    }

    /**
     * @param languagesOnly    If only languages are included, without the app language.
     * @param originalLanguage If the original language of the video is included.
     */
    static List<Choice> choices(Context context, List<String> selected, boolean languagesOnly,
                                boolean originalLanguage) {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        List<Choice> choices = new ArrayList<>();
        if (!languagesOnly) {
            choices.add(new Choice("default", label(context, "default")));
            if (originalLanguage) {
                choices.add(new Choice(CaptionOriginalLanguage.VIDEO_LANGUAGE,
                        label(context, CaptionOriginalLanguage.VIDEO_LANGUAGE)));
            }
        }
        List<Choice> languages = new ArrayList<>();
        for (String code : AutoTranslateCaptionsPatch.translationLanguages("")) {
            languages.add(new Choice(code, languageLabel(code, locale)));
        }
        for (String code : selected) {
            if (!"off".equals(code) && !"default".equals(code)
                    && !CaptionOriginalLanguage.VIDEO_LANGUAGE.equals(code)
                    && languages.stream().noneMatch(choice -> choice.code().equals(code))) {
                languages.add(new Choice(code, languageLabel(code, locale)));
            }
        }
        Collator collator = Collator.getInstance(locale);
        languages.sort((first, second) -> collator.compare(first.label(), second.label()));
        choices.addAll(languages);
        return choices;
    }

    static String label(Context context, String code) {
        return switch (code) {
            case "default" -> str("morphe_caption_language_app");
            case CaptionOriginalLanguage.VIDEO_LANGUAGE -> str("morphe_caption_original_language");
            default -> languageLabel(code, context.getResources().getConfiguration().getLocales().get(0));
        };
    }

    private static String languageLabel(String code, Locale locale) {
        Locale language = Locale.forLanguageTag(code);
        if (!language.getCountry().isEmpty() || !language.getScript().isEmpty()) {
            return language.getDisplayName(locale);
        }
        String name = AutoTranslateCaptionsPatch.translationLanguageName(code, locale);
        return name.isEmpty() ? code : name;
    }

    @Override
    protected void showDialog(Bundle state) {
        CaptionLanguagePicker.show(getContext(), getTitle(), CaptionLanguagePicker.Mode.SECONDARY,
                List.of(Settings.SECONDARY_CAPTION_LANGUAGE.get()), selected -> {
                    String value = selected.get(0);
                    if (!value.equals(getValue()) && callChangeListener(value)) setValue(value);
                }, this::notifyChanged);
    }

    @NonNull
    @Override
    public CharSequence getSummary() {
        CharSequence selected = getEntry();
        if (selected == null || "off".equalsIgnoreCase(getValue())) {
            selected = str("morphe_preferred_caption_language_entry_off");
        }
        return selected + "\n" + str("morphe_caption_secondary_menu_hint");
    }
}
