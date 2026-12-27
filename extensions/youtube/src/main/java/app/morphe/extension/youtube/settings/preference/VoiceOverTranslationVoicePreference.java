/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.preference.SelfUpdatingPreference;
import app.morphe.extension.youtube.patches.voiceovertranslation.EdgeTtsVoiceRepository;
import app.morphe.extension.youtube.patches.voiceovertranslation.VOTBottomSheet;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Shows the selected voice, and opens the same list of voices as the player button.
 */
@SuppressWarnings({"unused", "deprecation"})
public class VoiceOverTranslationVoicePreference extends SelfUpdatingPreference {

    public VoiceOverTranslationVoicePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        // Can download the list, which is not needed if the feature is off.
        if (Settings.VOT_ENABLED.get()) {
            EdgeTtsVoiceRepository.load(getContext(), this::updateUI);
        }
    }

    @Override
    protected void updateUI() {
        setSummary(VOTBottomSheet.getSelectedVoiceName());
    }

    @Override
    protected void onClick() {
        VOTBottomSheet.showVoicePicker(getContext());
    }
}
