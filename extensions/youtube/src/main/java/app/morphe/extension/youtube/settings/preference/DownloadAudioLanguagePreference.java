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
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch;

/**
 * Localized list of the languages YouTube offers, for the audio track of in-app downloads,
 * after the default and the original audio track of the video.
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

        final int firstLanguageIndex = 2;
        CharSequence[] labels = new CharSequence[codes.length + firstLanguageIndex];
        CharSequence[] values = new CharSequence[codes.length + firstLanguageIndex];
        labels[0] = StringRef.str("morphe_download_audio_language_entry_default");
        values[0] = "";
        labels[1] = StringRef.str("morphe_download_audio_language_entry_original");
        values[1] = BaseInAppDownloadsPatch.ORIGINAL_AUDIO_LANGUAGE;
        for (int i = 0; i < codes.length; i++) {
            labels[i + firstLanguageIndex] = names.get(codes[i]);
            values[i + firstLanguageIndex] = codes[i];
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
        if (BaseInAppDownloadsPatch.ORIGINAL_AUDIO_LANGUAGE.equals(getValue())) {
            return StringRef.str("morphe_download_audio_language_summary_original");
        }
        return selected + "\n" + StringRef.str("morphe_download_audio_language_summary");
    }
}
