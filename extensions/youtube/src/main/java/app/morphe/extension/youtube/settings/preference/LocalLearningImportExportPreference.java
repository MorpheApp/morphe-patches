/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;
import android.preference.EditTextPreference;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.EditText;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.learning.LocalLearning;

/**
 * EditTextPreference for the Local learning profile. Shows the profile as text on click, lets the user
 * copy it, and replaces the profile with pasted text. The text lists the words and channels of what
 * was watched, so it is as private as the watch history.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LocalLearningImportExportPreference extends EditTextPreference {

    public LocalLearningImportExportPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        configure();
    }

    public LocalLearningImportExportPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        configure();
    }

    public LocalLearningImportExportPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        configure();
    }

    public LocalLearningImportExportPreference(Context context) {
        super(context);
        configure();
    }

    private void configure() {
        EditText editText = getEditText();
        editText.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setAutofillHints((String) null);
        editText.setTextSize(14);

        setSummary(str("morphe_local_learning_ie_summary"));

        setOnPreferenceClickListener(p -> {
            getEditText().setText(LocalLearning.exportProfile());
            return true;
        });
        setOnPreferenceChangeListener((p, newValue) -> {
            final boolean imported = LocalLearning.importProfile((String) newValue);
            Utils.showToastShort(str(imported
                    ? "morphe_local_learning_import_success"
                    : "morphe_local_learning_import_failed"));
            return imported;
        });
    }

    @Override
    protected void showDialog(@Nullable Bundle state) {
        try {
            Context context = getContext();
            EditText editText = getEditText();

            editText.setInputType(editText.getInputType() | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editText.setTextSize(14);

            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_local_learning_ie_title"))
                    .setEditText(editText)
                    .setOkButton(str("morphe_settings_import"), () -> {
                        String newValue = editText.getText().toString();
                        if (getOnPreferenceChangeListener() != null) {
                            getOnPreferenceChangeListener().onPreferenceChange(this, newValue);
                        }
                    })
                    .setCancelButton()
                    .setNeutralButton(str("morphe_settings_copy"), () -> {
                        try {
                            Utils.setClipboard(editText.getText());
                        } catch (Exception ex) {
                            Logger.printException(() -> "Copy import/export failure", ex);
                        }
                    })
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }
}
