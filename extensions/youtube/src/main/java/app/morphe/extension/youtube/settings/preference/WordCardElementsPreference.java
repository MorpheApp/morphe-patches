/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Which buttons and information the tap-to-define word card shows.
 */
@SuppressWarnings({"deprecation", "unused"})
public class WordCardElementsPreference extends Preference {

    /**
     * One row of the checklist: the setting it changes and the label it is shown under.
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

    public WordCardElementsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        List<Choice> choices = new ArrayList<>(ELEMENTS.length);
        List<String> shown = new ArrayList<>(ELEMENTS.length);
        for (Element element : ELEMENTS) {
            choices.add(new Choice(element.setting.key, str(element.labelKey)));
            if (element.setting.get()) shown.add(element.setting.key);
        }

        CaptionDialogs.show(new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, shown)
                .setOnSave(picked -> {
                    for (Element element : ELEMENTS) {
                        element.setting.save(picked.contains(element.setting.key));
                    }
                    notifyChanged();
                }));
    }

    /**
     * @return How many elements are on, which is enough to judge the setting by at a glance
     * without a dialog full of switches back on the settings screen.
     */
    @Override
    public CharSequence getSummary() {
        int shown = 0;
        for (Element element : ELEMENTS) {
            if (element.setting.get()) {
                shown++;
            }
        }

        return shown == ELEMENTS.length
                ? str("morphe_language_learning_tap_to_define_elements_summary_all")
                : str("morphe_language_learning_tap_to_define_elements_summary_some",
                        shown, ELEMENTS.length);
    }
}
