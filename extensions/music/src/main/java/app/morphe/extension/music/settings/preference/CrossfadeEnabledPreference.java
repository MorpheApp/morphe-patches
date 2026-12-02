/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.util.AttributeSet;
import android.util.Pair;
import android.widget.LinearLayout;

import app.morphe.extension.music.patches.CrossfadePatch.CrossfadeAvailability;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * The crossfade switch. Crossfade plays two songs at once, which SABR streaming cannot, so it
 * needs Spoof video streams with a client without SABR. The switch shows whether crossfade runs:
 * with streaming that cannot crossfade it is off, and turning it on sets that streaming up.
 * The saved choice is kept, so crossfade runs again once the streaming allows it.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeEnabledPreference extends BooleanSettingPreference {

    /**
     * The client crossfade sets up. visionOS also has no SABR, but falls back to SABR during
     * playback often enough that crossfade turns itself off.
     */
    static final ClientType CROSSFADE_CLIENT = ClientType.TV_SIMPLY;

    public CrossfadeEnabledPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public CrossfadeEnabledPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public CrossfadeEnabledPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public CrossfadeEnabledPreference(Context context) {
        super(context);
    }

    static boolean streamingSupportsCrossfade() {
        return new CrossfadeAvailability().isAvailable();
    }

    /**
     * Turns on Spoof video streams with the crossfade client. Both restart the app, as crossfade does.
     */
    static void applyCrossfadeStreaming() {
        Settings.SPOOF_VIDEO_STREAMS.save(true);
        Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.save(CROSSFADE_CLIENT);
        Logger.printInfo(() -> "Crossfade: set Spoof video streams to " + CROSSFADE_CLIENT);
    }

    @Override
    protected void onClick() {
        if (!isChecked() && !streamingSupportsCrossfade()) {
            showSetupDialog();
            return;
        }
        super.onClick();
    }

    private void showSetupDialog() {
        Context context = getContext();
        if (!SpoofVideoStreamsPatch.isPatchIncluded()) {
            Pair<Dialog, LinearLayout> dialog = CustomDialog.create(
                    context,
                    str("morphe_music_crossfade_setup_dialog_title"),
                    str("morphe_music_crossfade_setup_unavailable_message"),
                    null, null, () -> {}, null, null, null, false);
            dialog.first.show();
            return;
        }

        String message = str("morphe_music_crossfade_setup_dialog_message");
        if (SharedYouTubeSettings.EXTERNAL_POTOKEN_PROVIDER.get()) {
            message += "\n\n" + str("morphe_music_crossfade_setup_dialog_potoken");
        }
        Pair<Dialog, LinearLayout> dialog = CustomDialog.create(
                context,
                str("morphe_music_crossfade_setup_dialog_title"),
                message,
                null,
                str("morphe_music_crossfade_setup_dialog_confirm"),
                () -> {
                    applyCrossfadeStreaming();
                    // The streaming applies after a restart. Crossfade itself may already be
                    // saved on, which then asks for no restart by itself.
                    AbstractPreferenceFragment.setRestartNeeded();
                    super.onClick();
                    updateSummary();
                },
                () -> {},
                null, null, false);
        dialog.first.show();
    }

    /**
     * Set while the switch is shown off for streaming that cannot crossfade. setChecked also
     * saves the value, and the saved choice must be kept for when the streaming allows crossfade.
     */
    private boolean showingOffOnly;

    @Override
    public void updateFromSetting() {
        super.updateFromSetting();
        if (!streamingSupportsCrossfade() && isChecked()) {
            // Crossfade does not run, so the switch is off whatever was saved.
            showingOffOnly = true;
            try {
                setChecked(false);
            } finally {
                showingOffOnly = false;
            }
        }
        updateSummary();
    }

    @Override
    protected boolean persistBoolean(boolean value) {
        if (showingOffOnly) {
            return true;
        }
        return super.persistBoolean(value);
    }

    /**
     * Says what turning crossfade on sets up. A switch shows its off summary in place of the
     * plain summary, so that is set.
     */
    private void updateSummary() {
        setSummaryOff(streamingSupportsCrossfade() ? null : str("morphe_music_crossfade_enabled_summary_unavailable"));
    }
}
