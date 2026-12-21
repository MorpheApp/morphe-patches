/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.TwoStatePreference;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import android.widget.Switch;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Switches shown as one row with how many of them are on. Tapping the row shows them in a dialog.
 * The switches stay in the hierarchy, so they keep their settings and the search finds each of them.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SwitchesDialogPreference extends PreferenceGroup {

    public SwitchesDialogPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SwitchesDialogPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SwitchesDialogPreference(Context context, AttributeSet attrs) {
        // Styled as a plain preference row, not as a category.
        super(context, attrs, android.R.attr.preferenceStyle);
    }

    @Override
    protected boolean isOnSameScreenAsChildren() {
        return false;
    }

    private List<TwoStatePreference> getSwitches() {
        List<TwoStatePreference> switches = new ArrayList<>();
        for (int i = 0, count = getPreferenceCount(); i < count; i++) {
            if (getPreference(i) instanceof TwoStatePreference twoState) {
                switches.add(twoState);
            }
        }
        return switches;
    }

    /**
     * A switch added to the group asks this while the group has no enabled switch yet,
     * so it is answered without them, or every switch would stay disabled.
     */
    @Override
    public boolean shouldDisableDependents() {
        return !super.isEnabled();
    }

    @Override
    public boolean isEnabled() {
        if (!super.isEnabled()) return false;
        for (TwoStatePreference twoState : getSwitches()) {
            if (twoState.isEnabled()) return true;
        }
        return false;
    }

    @Override
    public CharSequence getSummary() {
        List<TwoStatePreference> switches = getSwitches();
        int checked = 0;
        for (TwoStatePreference twoState : switches) {
            if (twoState.isChecked()) checked++;
        }
        return str("morphe_switches_dialog_summary", checked, switches.size());
    }

    @Override
    protected void onClick() {
        showDialog();
    }

    public void showDialog() {
        Context context = getContext();
        List<TwoStatePreference> switches = getSwitches();
        List<Switch> toggles = new ArrayList<>(switches.size());
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        for (TwoStatePreference twoState : switches) {
            Switch toggle = CustomDialog.createSwitch(context, twoState.getTitle(), twoState.isChecked());
            toggle.setEnabled(twoState.isEnabled());
            toggles.add(toggle);
            content.addView(toggle);
        }

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(getTitle())
                .setOkButton(() -> {
                    for (int i = 0, count = switches.size(); i < count; i++) {
                        setChecked(switches.get(i), toggles.get(i).isChecked());
                    }
                    notifyChanged();
                })
                .setCancelButton()
                .build();

        dialog.addScrollableContent(content);
        dialog.show();
    }

    /**
     * Changes the switch the way a tap on it does, so the settings screen saves the setting.
     */
    private static void setChecked(TwoStatePreference twoState, boolean checked) {
        if (twoState.isChecked() == checked) return;
        twoState.setChecked(checked);
        Preference.OnPreferenceChangeListener listener = twoState.getOnPreferenceChangeListener();
        if (listener != null) {
            listener.onPreferenceChange(twoState, checked);
        }
    }
}
