/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import android.widget.ListView;

import java.util.Objects;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionVisibilityPreference extends CustomDialogListPreference {
    public CaptionVisibilityPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected boolean callChangeListener(Object newValue) {
        if (Objects.equals(getValue(), newValue) || !super.callChangeListener(newValue)) return false;
        AutoCaptionsPatch.resetRememberedChoices();
        if (getPreferenceManager().findPreference("morphe_caption_reset_cc")
                instanceof CaptionVisibilityResetPreference reset) reset.refresh();
        return true;
    }

    @Override
    protected void showDialog(Bundle state) {
        CharSequence[] values = getEntryValues();
        var dialog = createListDialog(getContext(), getTitle().toString(), getEntriesForDialog(),
                values, getValue(), index -> {
                    String value = values[index].toString();
                    if (callChangeListener(value)) setValue(value);
                });
        ListView list = dialog.findViewById(android.R.id.list);
        if (list != null && list.getParent() instanceof LinearLayout content) {
            var hint = CaptionEditorViews.secondaryLabel(getContext(), str("morphe_caption_visibility_reset_hint"));
            hint.setPadding(0, CaptionEditorViews.dp(getContext(), 8), 0, CaptionEditorViews.dp(getContext(), 8));
            content.addView(hint, content.indexOfChild(list), new LinearLayout.LayoutParams(-1, -2));
        }
        dialog.setOnDismissListener(ignored -> clearHighlightedEntriesForDialog());
        dialog.show();
    }
}
