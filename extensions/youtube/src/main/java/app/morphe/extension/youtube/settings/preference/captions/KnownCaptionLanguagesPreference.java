/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public final class KnownCaptionLanguagesPreference extends Preference {
    public KnownCaptionLanguagesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private List<String> selected() {
        List<String> values = new ArrayList<>();
        for (String code : Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().split(",")) {
            if (!code.trim().isEmpty() && !values.contains(code)) values.add(code);
        }
        return values;
    }

    @Override
    public CharSequence getSummary() {
        List<String> values = selected();
        if (values.isEmpty()) return str("morphe_caption_known_audio_languages_summary");
        List<String> labels = new ArrayList<>();
        for (String code : values) labels.add(CaptionLanguagePreference.label(getContext(), code));
        return String.join(str("morphe_caption_language_separator"), labels);
    }

    @Override
    protected void onClick() {
        CaptionDialogs.show(CaptionLanguagePreference.languagesDialog(getContext(), getTitle(), selected(), true)
                .setMessage(str("morphe_caption_known_picker_hint"))
                .setOnSave(values -> {
                    Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.save(String.join(",", values));
                    notifyChanged();
                }));
    }
}
