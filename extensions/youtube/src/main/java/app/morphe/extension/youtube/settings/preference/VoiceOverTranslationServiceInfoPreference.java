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

import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.settings.preference.URLLinkPreference;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Opens the website of a translation service, and is enabled only while that service translates.
 */
@SuppressWarnings("deprecation")
abstract class VoiceOverTranslationServiceInfoPreference extends URLLinkPreference {
    private final SettingsChangeListener listener = new SettingsChangeListener(this::updateUI);

    /**
     * @return The translation service of the setting, see the services of TranscriptTranslator.
     */
    abstract String getService();

    private void updateUI() {
        setEnabled(Settings.VOT_ENABLED.get() && Settings.VOT_TRANSLATION_SERVICE.get().equals(getService()));
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateUI();
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        listener.unregister();
    }

    VoiceOverTranslationServiceInfoPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    VoiceOverTranslationServiceInfoPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    VoiceOverTranslationServiceInfoPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    VoiceOverTranslationServiceInfoPreference(Context context) {
        super(context);
    }
}
