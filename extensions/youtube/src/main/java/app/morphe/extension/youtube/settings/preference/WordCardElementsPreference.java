/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Which buttons and information the tap-to-define word card shows.
 *
 * <p>Five switches of their own, one per element, made the toolkit's settings screen a switch
 * longer without saying anything a single row and a checklist could not: none of the five is worth
 * finding on its own, only as one decision about how the card should look.
 */
@SuppressWarnings({"deprecation", "unused"})
public class WordCardElementsPreference extends Preference {

    /**
     * One row of the checklist: the setting it changes and the label it is shown under.
     *
     * <p>The label is the same string the row had as its own preference title before the five were
     * folded into this one, so a viewer who remembers the old screen finds the same words here.
     */
    private static final class Element {
        final BooleanSetting setting;
        final String labelKey;

        Element(BooleanSetting setting, String labelKey) {
            this.setting = setting;
            this.labelKey = labelKey;
        }
    }

    private static final Element[] ELEMENTS = {
            new Element(Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_SPEAK,
                    "morphe_language_learning_tap_to_define_show_speak_title"),
            new Element(Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_RELOAD,
                    "morphe_language_learning_tap_to_define_show_reload_title"),
            new Element(Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_PHRASE,
                    "morphe_language_learning_tap_to_define_show_phrase_title"),
            new Element(Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_EDIT,
                    "morphe_language_learning_tap_to_define_show_edit_title"),
            new Element(Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE_SHOW_SENSES,
                    "morphe_language_learning_tap_to_define_show_senses_title"),
    };

    public WordCardElementsPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        updateSummary();
    }

    public WordCardElementsPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        updateSummary();
    }

    public WordCardElementsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        updateSummary();
    }

    public WordCardElementsPreference(Context context) {
        super(context);
        updateSummary();
    }

    @Override
    protected void onClick() {
        try {
            boolean[] checked = new boolean[ELEMENTS.length];
            for (int i = 0; i < ELEMENTS.length; i++) {
                checked[i] = ELEMENTS[i].setting.get();
            }

            new AlertDialog.Builder(getContext())
                    .setTitle(getTitle())
                    .setView(checklist(checked))
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> save(checked))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show the word card element picker", ex);
        }
    }

    private LinearLayout checklist(boolean[] checked) {
        Context context = getContext();

        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < ELEMENTS.length; i++) {
            rows.addView(row(context, i, checked));
        }

        return rows;
    }

    private LinearLayout row(Context context, int at, boolean[] checked) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final int edge = dp(context, 16);
        row.setPadding(edge, dp(context, 12), edge, dp(context, 12));

        TextView label = new TextView(context);
        label.setText(str(ELEMENTS[at].labelKey));
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        CheckBox box = new CheckBox(context);
        box.setChecked(checked[at]);
        box.setClickable(false);
        box.setFocusable(false);
        row.addView(box);

        row.setOnClickListener(ignored -> {
            checked[at] = !checked[at];
            box.setChecked(checked[at]);
        });

        return row;
    }

    private static int dp(Context context, int of) {
        return Math.round(of * context.getResources().getDisplayMetrics().density);
    }

    private void save(boolean[] checked) {
        for (int i = 0; i < ELEMENTS.length; i++) {
            ELEMENTS[i].setting.save(checked[i]);
        }
        updateSummary();
    }

    /**
     * @return How many elements are on, which is enough to judge the setting by at a glance
     * without a dialog full of switches back on the settings screen.
     */
    private void updateSummary() {
        int shown = 0;
        for (Element element : ELEMENTS) {
            if (element.setting.get()) {
                shown++;
            }
        }

        setSummary(shown == ELEMENTS.length
                ? str("morphe_language_learning_tap_to_define_elements_summary_all")
                : str("morphe_language_learning_tap_to_define_elements_summary_some",
                        shown, ELEMENTS.length));
    }
}
