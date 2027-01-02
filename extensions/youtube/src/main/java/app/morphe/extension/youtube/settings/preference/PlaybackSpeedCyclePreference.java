/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.shared.settings.preference.SummaryLabels;
import app.morphe.extension.youtube.patches.playback.speed.CustomPlaybackSpeedPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the speeds the speed button cycles through from the custom playback speeds, in the order they
 * are cycled through. The setting keeps one speed per line.
 */
@SuppressWarnings({"unused", "deprecation"})
public class PlaybackSpeedCyclePreference extends Preference {

    private static final DecimalFormat SPEED_FORMAT = new DecimalFormat("0.##");

    public PlaybackSpeedCyclePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * @return The speed as the setting saves it, or null if it is not a speed.
     */
    private static String normalize(String speed) {
        try {
            return Float.toString(Float.parseFloat(speed.replace(',', '.')));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static List<String> savedSpeeds() {
        List<String> speeds = new ArrayList<>();
        for (String speed : Settings.PLAYBACK_SPEED_BUTTON_CYCLE_SPEEDS.get().trim().split("\\s+")) {
            String normalized = normalize(speed);
            if (normalized != null && !speeds.contains(normalized)) {
                speeds.add(normalized);
            }
        }
        return speeds;
    }

    private static String label(String speed) {
        return SPEED_FORMAT.format(Float.parseFloat(speed)) + "x";
    }

    @Override
    public CharSequence getSummary() {
        List<String> labels = new ArrayList<>();
        for (String speed : savedSpeeds()) {
            labels.add(label(speed));
        }
        return SummaryLabels.join(labels);
    }

    @Override
    protected void onClick() {
        List<String> saved = savedSpeeds();
        // A speed saved before it was removed from the custom speeds keeps its entry.
        Set<String> speeds = new LinkedHashSet<>(saved);
        for (float speed : CustomPlaybackSpeedPatch.customPlaybackSpeeds) {
            speeds.add(Float.toString(speed));
        }
        List<Choice> choices = new ArrayList<>(speeds.size());
        for (String speed : speeds) {
            choices.add(new Choice(speed, label(speed)));
        }
        choices.sort((first, second) -> Float.compare(
                Float.parseFloat(first.value()), Float.parseFloat(second.value())));

        new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, saved)
                .setMessage(str("morphe_playback_speed_button_cycle_speeds_summary"))
                .setOrdered(
                        str("morphe_playback_speed_button_cycle_speeds_picked"),
                        str("morphe_playback_speed_button_cycle_speeds_available"),
                        str("morphe_playback_speed_button_cycle_speeds_empty"))
                .setOnSave(picked -> {
                    // An empty cycle has nothing to tap through, so the default is used.
                    if (picked.isEmpty()) {
                        Settings.PLAYBACK_SPEED_BUTTON_CYCLE_SPEEDS.resetToDefault();
                    } else {
                        Settings.PLAYBACK_SPEED_BUTTON_CYCLE_SPEEDS.save(String.join("\n", picked));
                    }
                    notifyChanged();
                })
                .show();
    }
}
