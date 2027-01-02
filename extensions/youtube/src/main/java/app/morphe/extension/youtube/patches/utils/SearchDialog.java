/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5200
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import androidx.annotation.Nullable;

import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Asks for the words to search, such as for a search of the comments, a channel or a playlist.
 */
public final class SearchDialog {

    private SearchDialog() {
    }

    /**
     * Shows an empty search field, whose hint is the title.
     *
     * @param onSearch Called with the trimmed words to search, if any were entered.
     */
    public static void show(Context context, String title, Consumer<String> onSearch) {
        show(context, title, title, "", text -> {
            String query = text.trim();
            if (!query.isEmpty()) {
                onSearch.accept(query);
            }
        }, null, null);
    }

    /**
     * @param text            Text the search field starts with, such as the words of the search that is shown.
     * @param onSearch        Called with the text of the search field as entered.
     * @param clearButtonText Text of a button that clears the search, or null for no such button.
     * @param onClear         Called when the search is cleared.
     */
    public static void show(Context context, String title, String hint, String text,
                            Consumer<String> onSearch,
                            @Nullable String clearButtonText, @Nullable Runnable onClear) {
        try {
            EditText editText = CustomDialog.createEditText(context);
            editText.setHint(hint);
            editText.setSingleLine(true);
            editText.setInputType(InputType.TYPE_CLASS_TEXT);
            editText.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            editText.setText(text);
            editText.setSelection(text.length());

            CustomDialog dialog = new CustomDialog.Builder(context)
                    .setTitle(title)
                    .setEditText(editText)
                    .setOkButton(str("morphe_search"), () -> onSearch.accept(editText.getText().toString()))
                    .setCancelButton()
                    .setNeutralButton(clearButtonText, onClear)
                    .build();
            // Otherwise the key only closes the keyboard, and nothing is searched.
            editText.setOnEditorActionListener((view, action, event) -> {
                final boolean isEnterKey = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
                if (action != EditorInfo.IME_ACTION_SEARCH && !isEnterKey) return false;
                // A physical key calls this when it's pressed and when it's released.
                if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) {
                    dialog.getOkButton().performClick();
                }
                return true;
            });
            dialog.showWithKeyboard(editText);
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }
}
