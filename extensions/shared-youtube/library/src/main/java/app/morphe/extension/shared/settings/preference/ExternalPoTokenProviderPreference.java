/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;

@SuppressWarnings({"deprecation", "unused"})
public class ExternalPoTokenProviderPreference extends BooleanSettingPreference {

    /**
     * Callback when the app is resumed. Used to enable preference switch after helper is installed.
     */
    private final PreferenceResumeCallbacks resumeCallbacks = new PreferenceResumeCallbacks(this, this::updateUI);

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        resumeCallbacks.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        resumeCallbacks.unregister();
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        updateUI(); // Needed to update summary after Spoof stream is disabled but not restarted.
    }

    private void updateUI() {
        final boolean available = SharedYouTubeSettings.EXTERNAL_POTOKEN_PROVIDER.isAvailable();
        super.setEnabled(available);

        String summaryKey = available
                    ? "morphe_external_potoken_provider_summary"
                    : "morphe_external_potoken_provider_unavailable_summary";
        setSummary(str(summaryKey));
    }

    public ExternalPoTokenProviderPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public ExternalPoTokenProviderPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public ExternalPoTokenProviderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ExternalPoTokenProviderPreference(Context context) {
        super(context);
    }
}
