/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5664
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import java.text.Collator;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch;

/**
 * Localized list of the languages YouTube offers, for the audio track of in-app downloads.
 * Audio tracks use the same language codes, sometimes with a region, such as "es-US" for "es".
 */
@SuppressWarnings({"unused", "deprecation"})
public final class DownloadAudioLanguagePreference extends CustomDialogListPreference {

    public DownloadAudioLanguagePreference(Context context, AttributeSet attrs) {
        super(context, attrs);

        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        String[] codes = AutoTranslateCaptionsPatch.translationLanguages(
                SharedYouTubeSettings.DOWNLOAD_AUDIO_LANGUAGE.get());
        Map<String, String> names = new HashMap<>();
        for (String code : codes) {
            names.put(code, Locale.forLanguageTag(code).getDisplayName(locale));
        }
        Collator collator = Collator.getInstance(locale);
        Arrays.sort(codes, (first, second) -> collator.compare(names.get(first), names.get(second)));

        CharSequence[] labels = new CharSequence[codes.length + 1];
        CharSequence[] values = new CharSequence[codes.length + 1];
        labels[0] = StringRef.str("morphe_download_audio_language_entry_default");
        values[0] = "";
        for (int i = 0; i < codes.length; i++) {
            labels[i + 1] = names.get(codes[i]);
            values[i + 1] = codes[i];
        }
        setEntries(labels);
        setEntryValues(values);
    }

    @Override
    public CharSequence getSummary() {
        CharSequence selected = getEntry();
        if (selected == null || getValue().isEmpty()) {
            return StringRef.str("morphe_download_audio_language_summary_default");
        }
        return selected + "\n" + StringRef.str("morphe_download_audio_language_summary");
    }
}
