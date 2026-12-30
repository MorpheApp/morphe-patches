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

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.shared.settings.preference.SummaryLabels;
import app.morphe.extension.youtube.holdgesture.LauncherAction;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the actions of the launcher of the hold gesture, in the order the launcher shows them.
 * Actions of patches that were not used on the app are left out.
 */
@SuppressWarnings({"unused", "deprecation"})
public class HoldGestureLauncherActionsPreference extends Preference {

    public HoldGestureLauncherActionsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public CharSequence getSummary() {
        List<String> titles = new ArrayList<>();
        for (LauncherAction action : LauncherAction.fromSettings()) {
            titles.add(action.title());
        }
        return SummaryLabels.join(titles);
    }

    @Override
    protected void onClick() {
        List<Choice> choices = new ArrayList<>();
        for (LauncherAction action : LauncherAction.values()) {
            if (action.isAvailable()) {
                choices.add(new Choice(action.name(), action.title()));
            }
        }
        List<String> saved = new ArrayList<>();
        for (LauncherAction action : LauncherAction.fromSettings()) {
            saved.add(action.name());
        }

        new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, saved)
                .setOrdered(getTitle(),
                        str("morphe_hold_gesture_launcher_actions_available"),
                        str("morphe_hold_gesture_launcher_actions_empty"))
                .setOnSave(picked -> {
                    Settings.HOLD_GESTURE_LAUNCHER_ACTIONS.save(String.join(",", picked));
                    notifyChanged();
                })
                .show();
    }
}
