/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.content.Context;
import android.text.Editable;
import android.text.Selection;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.widget.EditText;

import app.morphe.extension.shared.misc.MediaTime;

/**
 * Text field for a timestamp, to read with {@link MediaTime#parse(CharSequence)}.
 */
public final class TimestampInput {

    private TimestampInput() {
    }

    /**
     * @param text The initial timestamp, or an empty string.
     */
    public static EditText create(Context context, String hint, String text) {
        EditText input = CustomDialog.createEditText(context);
        input.setSingleLine(true);
        input.setKeyListener(DigitsKeyListener.getInstance("0123456789:"));
        input.setHint(hint);
        input.addTextChangedListener(new ColonWatcher());
        input.setText(text);
        input.setSelection(input.length());
        return input;
    }

    /**
     * Number keyboards such as Gboard have no colon key, so the colons are added while typing.
     */
    private static final class ColonWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable text) {
            String formatted = MediaTime.formatTyped(text);
            if (formatted.contentEquals(text)) return;

            final int cursor = Selection.getSelectionEnd(text);
            int digitsAfterCursor = 0;
            for (int i = cursor < 0 ? text.length() : cursor; i < text.length(); i++) {
                if (text.charAt(i) != ':') digitsAfterCursor++;
            }

            text.replace(0, text.length(), formatted);

            int newCursor = formatted.length();
            while (newCursor > 0 && digitsAfterCursor > 0) {
                newCursor--;
                if (formatted.charAt(newCursor) != ':') digitsAfterCursor--;
            }
            // Before the colon, otherwise backspace only removes the colon that is added again.
            if (newCursor > 0 && formatted.charAt(newCursor - 1) == ':') newCursor--;
            Selection.setSelection(text, newCursor);
        }
    }
}
