/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.EditText;

import app.morphe.extension.shared.settings.StringSetting;

/**
 * Edits a text of several lines.
 */
@SuppressWarnings("deprecation")
abstract class LyricsTextPreference extends Preference {

    private final StringSetting setting;
    private final int minLines;
    private final int maxLines;

    /**
     * @param setting The title and label of the dialog are the strings of its key
     *                with {@code _title} and {@code _label}.
     */
    LyricsTextPreference(Context context, AttributeSet attrs, StringSetting setting, int minLines, int maxLines) {
        super(context, attrs);
        this.setting = setting;
        this.minLines = minLines;
        this.maxLines = maxLines;
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        LyricsFieldsDialog dialog = new LyricsFieldsDialog(getContext());
        EditText input = dialog.addInput(setting.key + "_label", setting.get(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setSingleLine(false);
        input.setMinLines(minLines);
        input.setMaxLines(maxLines);
        dialog.show(setting.key + "_title",
                () -> setting.save(input.getText().toString().trim()),
                setting::resetToDefault);
    }
}
