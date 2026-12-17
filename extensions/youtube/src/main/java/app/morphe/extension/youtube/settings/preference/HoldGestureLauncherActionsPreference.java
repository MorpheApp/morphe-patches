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
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.Switch;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.settings.preference.ButtonsOrderPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.holdgesture.LauncherAction;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the actions of the launcher of the hold gesture with switches, and sorts them by dragging.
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
        return String.join(str("morphe_caption_language_separator"), titles);
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        List<LauncherAction> saved = LauncherAction.fromSettings();
        // The picked actions first, in their order.
        List<LauncherAction> listed = new ArrayList<>(saved);
        for (LauncherAction action : LauncherAction.values()) {
            if (action.isAvailable() && !listed.contains(action)) {
                listed.add(action);
            }
        }

        final int textColor = ThemeUtils.getDialogTextColor();
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (LauncherAction action : listed) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setTag(action);

            Switch toggle = CustomDialog.createSwitch(context, action.title(), saved.contains(action));
            row.addView(toggle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.addView(ButtonsOrderPreference.createDragHandle(rows, row, textColor),
                    new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
            rows.addView(row);
        }

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(getTitle())
                .setOkButton(() -> {
                    List<LauncherAction> picked = new ArrayList<>();
                    for (int i = 0, count = rows.getChildCount(); i < count; i++) {
                        LinearLayout row = (LinearLayout) rows.getChildAt(i);
                        if (((Switch) row.getChildAt(0)).isChecked()) {
                            picked.add((LauncherAction) row.getTag());
                        }
                    }
                    Settings.HOLD_GESTURE_LAUNCHER_ACTIONS.save(LauncherAction.toValue(picked));
                    notifyChanged();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    Settings.HOLD_GESTURE_LAUNCHER_ACTIONS.resetToDefault();
                    notifyChanged();
                })
                .build();

        dialog.addScrollableContent(rows);
        dialog.show();
    }
}
